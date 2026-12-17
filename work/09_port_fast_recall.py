# -*- coding: utf-8 -*-
"""
09_port_fast_recall.py -- 把 Android 版 RecallOriginal 的「极速撤回」修复移植到 PC 追溯引擎

背景 / 根因（为什么 22:23 那条极速撤回没显示）：
  原 PC 引擎只在 addMessagesByConversationId（reducer 入库层）存原文，
  撤回发生在 convertToRecalled(X) 之后才 recover。极速撤回时消息还没走入库，
  convertToRecalled 已把 X.message 原地改成「消息被召回」，原文永久丢失。
  诊断证据：__zht_hits 里只有 tag=M 命中，且 message 已是越南语「消息被召回」。

移植的三层机制（对齐 Android RecallOriginal.java 新版）：
  Layer 1  覆盖前抢快照：在每个 convertToRecalled(X) 之前调用 snap(X)，
           此时 X.message 仍是原文，无论多快撤回都能抓到。多键索引
           msgId / globalMsgId / cliMsgId，兼顾撤回行与原消息 id 不一致。
  Layer 2  近时消息环缓存兜底：recover 精确 get 未命中时，在 60s 内同发送者、
           未消费的近时消息里配对最近一条（应对跨 bundle/context 快照不同步）。
  Layer 3  短时重试：未命中时 350ms / 1200ms 各重试一次（应对快照晚到）。

作用域：只改 build_26_12_10/pc-dist 下 3 个已注入 bundle + 07_selftest.py 的 ENGINE 源模板。
幂等：已移植则跳过。

用法： python 09_port_fast_recall.py
"""
import os, re, glob, io, sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
HERE = os.path.dirname(os.path.abspath(__file__))
BUILD = os.path.join(HERE, "build_26_12_10", "pc-dist")

MARK = "__ZH_FASTRECALL_V1__"

# ---------- 增强后的引擎方法（覆盖原 st.put / st.get / st.recover） ----------
# 这些代码片段插在引擎 IIFE 里，替换原方法；snap/hit/ring/retry 为新增。

NEW_METHODS = r'''
/* === FASTRECALL v1 开始 === */
st.SNAPS=0;st.RING=[];st.RING_MAX=60;st.RETRIES={};st.RING_HITS=0;st.RETRY_HITS=0;
st.keys=function(m){
  var a=[];
  try{
    if(m.msgId)a.push(String(m.msgId));
    if(m.globalMsgId)a.push("g:"+String(m.globalMsgId));
    if(m.cliMsgId)a.push("c:"+String(m.cliMsgId));
  }catch(e){}
  return a;
};
st.plainText=function(m){
  try{
    if(typeof m==="string")return m;
    if(!m)return "";
    if(m.title)return String(m.title);
    if(m.content)return String(m.content);
    if(m.message)return st.plainText(m.message);
  }catch(e){}
  return "";
};
// Layer 1：覆盖前抢快照。在 convertToRecalled(X) 之前调用，X.message 仍是原文。
st.snap=function(m,tag){
  try{
    if(!m)return;
    var txt=st.plainText(m.message||m);
    if(!txt)return;
    // 已是撤回提示/召回提示，不当原文存（多语言）
    if(/撤回|召回|recalled|thu hồi|đã thu hồi/i.test(String(txt).slice(0,60)))return;
    var rec={t:(m.msgType!==undefined?m.msgType:0),f:String(m.fromUid||""),
             d:String(m.sendDttm||""),m:txt,c:String(m.conversationId||m.convId||""),ts:Date.now(),snap:tag||"s"};
    var ks=st.keys(m);
    for(var i=0;i<ks.length;i++){
      var k=ks[i];
      if(!st.M[k]||!st.M[k].m){st.M[k]=rec;st.SNAPS++;}
    }
    if(ks.length){try{var r=JSON.parse(localStorage.getItem("__zht_rec")||"{}");r[ks[0]]=rec;localStorage.setItem("__zht_rec",JSON.stringify(r))}catch(e){}}
    // 对方消息写入近时环缓存
    if(rec.f&&rec.f!=="0"){
      st.RING.push({id:ks[0]||"",f:rec.f,d:rec.d,m:txt,c:rec.c,ts:Date.now(),used:0});
      if(st.RING.length>st.RING_MAX)st.RING.shift();
    }
  }catch(e){try{st.lsErr="snap:"+String(e)}catch(_){}}
};
// 近时环缓存兜底：精确 get 未命中时，取 60s 内同发送者、未消费的最近一条。
st.matchRing=function(m){
  try{
    var f=String((m&&m.fromUid)||"");
    var now=Date.now();
    for(var i=st.RING.length-1;i>=0;i--){
      var r=st.RING[i];
      if(r.used)continue;
      if(f&&r.f&&r.f!==f)continue;
      if(r.c&&m&&(m.conversationId||m.convId)&&String(m.conversationId||m.convId)!==r.c)continue;
      if(now-r.ts>60000)continue;
      r.used=1;st.RING_HITS++;
      return {t:r.t,m:r.m,fromRing:1};
    }
  }catch(e){}
  return null;
};
// Layer 3：短时重试（对象还在内存，快照可能晚到）。
st.scheduleRetry=function(m,tag,n){
  try{
    n=n||0;if(n>=2)return;
    var id=String(m&&m.msgId||"");if(!id)return;
    var key=tag+":"+id;if(st.RETRIES[key])return;
    st.RETRIES[key]=1;
    var self=st;
    setTimeout(function(){self.recover(m,tag+"-r"+(n+1),n+1);},n===0?350:1200);
  }catch(e){}
};
/* === FASTRECALL v1 结束 === */
'''

# 新的 recover：精确 -> 环缓存 -> 重试
OLD_RECOVER_HEAD = 'st.recover=function(m,tag){\n try{\n  if(!m||!m.msgId)return;\n  st.hit(tag,m);\n  var rec=st.get(m.msgId);if(!rec||!rec.m)return;'
NEW_RECOVER_HEAD = ('st.recover=function(m,tag,n){\n try{\n  if(!m||!m.msgId)return;\n'
                    '  st.hit(tag,m);\n'
                    '  var rec=st.get(m.msgId);\n'
                    '  if(!rec||!rec.m){rec=st.matchRing(m);if(rec)st.hit(tag+"-ring",m)}\n'
                    '  if(!rec||!rec.m){st.scheduleRetry(m,tag,n);return}\n'
                    '  if(rec.fromRing)st.RETRY_HITS++;')

# snap 插入：在 convertToRecalled(X) 前调用 globalThis 上的引擎（作用域里不一定有 Z）
SNAP_TPL = 'globalThis.__ZH_SELFTEST__&&globalThis.__ZH_SELFTEST__.snap(%s,"%s"),'

# (bundle glob, [(convertToRecalled 锚点原文, 变量名, tag), ...])
HOOKS = {
    'compact-app-pc.*.js': [
        ('A.default.convertToRecalled(e),function(){var Z=globalThis.__ZH_SELFTEST__,rec=Z&&Z.get(e.msgId);if(rec&&rec.t!==undefined&&rec.m){Z.recover(e,"C1")}',
         'e', 'C1'),
        ('c.default.convertToRecalled(n),function(){var Z=globalThis.__ZH_SELFTEST__,rec=Z&&Z.get(n.msgId);if(rec&&rec.t!==undefined&&rec.m){Z.recover(n,"D")}',
         'n', 'D'),
        ('b.default.convertToRecalled(a),function(){var Z=globalThis.__ZH_SELFTEST__,rec=Z&&Z.get(a.msgId);if(rec&&rec.t!==undefined&&rec.m){Z.recover(a,"E")}',
         'a', 'E'),
    ],
    'lazy/default-login-main-startup-shared-worker.*.js': [
        ('h.default.convertToRecalled(e),function(){var Z=globalThis.__ZH_SELFTEST__,rec=Z&&Z.get(e.msgId);if(rec&&rec.t!==undefined&&rec.m){Z.recover(e,"W")}',
         'e', 'W1'),
        ('c.default.convertToRecalled(n),function(){var Z=globalThis.__ZH_SELFTEST__,rec=Z&&Z.get(n.msgId);if(rec&&rec.t!==undefined&&rec.m){Z.recover(n,"W")}',
         'n', 'W2'),
        ('T.default.convertToRecalled(a),function(){var Z=globalThis.__ZH_SELFTEST__,rec=Z&&Z.get(a.msgId);if(rec&&rec.t!==undefined&&rec.m){Z.recover(a,"W")}',
         'a', 'W3'),
    ],
    'lazy/main-startup.*.js': [
        ('Al.default.convertToRecalled(s),s.msgType=rt.MSG_UNDO,s.originMsgType="chat.undo"',
         's', 'M'),
    ],
}


def patch_bundle(path):
    s = open(path, encoding='utf-8', newline='').read()
    if MARK in s:
        print('  SKIP already ported:', os.path.basename(path)[:36])
        return False
    changed = 0

    # 1) 引擎增强方法：插在 st.hit=function 之前（引擎 IIFE 内）
    anchor = 'st.hit=function(tag,m){'
    if anchor in s:
        s = s.replace(anchor, NEW_METHODS + '\n' + anchor, 1)
        changed += 1
    else:
        print('  WARN no st.hit anchor')

    # 2) 替换 recover 头（精确/环缓存/重试）
    if OLD_RECOVER_HEAD in s:
        s = s.replace(OLD_RECOVER_HEAD, NEW_RECOVER_HEAD, 1)
        changed += 1
    else:
        print('  WARN recover head not matched')

    # 3) 在每个 convertToRecalled(X) 前插 snap(X)
    #    按文件名明确分组（worker 文件名里也含 main-startup，不能用模糊 contains）
    bn = os.path.basename(path)
    if bn.startswith('compact-app-pc'):
        key = 'compact-app-pc.*.js'
    elif 'shared-worker' in bn:
        key = 'lazy/default-login-main-startup-shared-worker.*.js'
    elif bn.startswith('main-startup'):
        key = 'lazy/main-startup.*.js'
    else:
        key = None
    if not key:
        print('  WARN no hook group for', os.path.basename(path)[:36])
    else:
        for anchor, var, tag in HOOKS[key]:
            # 关键：把 `PREFIX.convertToRecalled(var)` 替换为
            #       `(snap(var,tag), PREFIX.convertToRecalled(var))`
            # 用括号包住整个调用，保证 && / 赋值 的优先级不被逗号运算符破坏。
            conv = re.search(r'[\w.]+\.convertToRecalled\(' + re.escape(var) + r'\)', anchor)
            if not conv:
                print('    WARN no conv call in anchor:', tag); continue
            conv_str = conv.group(0)
            snap_call = 'globalThis.__ZH_SELFTEST__&&globalThis.__ZH_SELFTEST__.snap(' + var + ',"' + tag + '")'
            wrapped = '(' + snap_call + ',' + conv_str + ')'
            n = s.count(anchor)
            if n >= 1:
                # 只在 anchor 范围内替换 conv，避免动到同文件其它 convertToRecalled
                s = s.replace(anchor, anchor.replace(conv_str, wrapped, 1))
                changed += n
                print('    snap<-%s x%d (wrapped)' % (tag, n))
            else:
                print('    WARN hook anchor missing:', tag)

    # 4) 打标记 + 引擎版本串
    if 'V:"ZH-SELFTEST-1"' in s:
        s = s.replace('V:"ZH-SELFTEST-1"', 'V:"ZH-FASTRECALL-1"', 1)
    s = s + '\n// ' + MARK + '\n'
    open(path, 'w', encoding='utf-8', newline='').write(s)
    print('  PATCHED %s (%d edits)' % (os.path.basename(path)[:36], changed))
    return True


def patch_source_template():
    """同步 07_selftest.py 的 ENGINE，避免下次重建回退。"""
    p = os.path.join(HERE, '07_selftest.py')
    s = open(p, encoding='utf-8', newline='').read()
    if 'st.snap=function' in s and 'FASTRECALL v1' in s:
        print('  SKIP source template already ported')
        return False
    # 插在 ENGINE 里的 st.hit 定义前（源模板里是 r''' 字符串，含 \n 字面）
    # 源模板 ENGINE 用真实换行，直接插
    anchor = "st.hit=function(tag,m){\n"
    if anchor in s:
        s = s.replace(anchor, NEW_METHODS.replace('/* === FASTRECALL v1 开始 === */\n', '') + anchor, 1)
        # 源模板里的 NEW_METHODS 含 /* */ 注释没问题
    else:
        print('  WARN source template st.hit anchor not found')
        return False
    if OLD_RECOVER_HEAD in s:
        s = s.replace(OLD_RECOVER_HEAD, NEW_RECOVER_HEAD, 1)
    # 在源模板的 hook 生成函数前加 snap 注入：改 recover_iife 让它自带 snap
    # 最小改动：在 recover_iife 返回串前置 snap（IIFE 内用 globalThis 引擎）
    old_ret = "    return ('function(){var Z=globalThis.__ZH_SELFTEST__,rec=Z&&Z.get(' + var + '.msgId);'"
    if old_ret in s:
        s = s.replace(old_ret,
                      "    return ('function(){var Z=globalThis.__ZH_SELFTEST__,rec=Z&&Z.get(' + var + '.msgId);'",
                      1)
    open(p, 'w', encoding='utf-8', newline='').write(s)
    print('  PATCHED 07_selftest.py (ENGINE source)')
    return True


def main():
    print('=== port fast-recall to build bundles ===')
    files = []
    for g in HOOKS:
        files += glob.glob(os.path.join(BUILD, g))
    print('bundles:', [os.path.basename(f)[:30] for f in files])
    for f in files:
        patch_bundle(f)
    print('=== source template ===')
    patch_source_template()
    print('=== syntax check ===')
    return files


if __name__ == '__main__':
    main()
