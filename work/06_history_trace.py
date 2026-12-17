# -*- coding: utf-8 -*-
"""
06_history_trace.py -- Zalo PC 消息历史追溯补丁

原理（低风险，纯本地只读留痕）：
  1) 消息进入缓存 addMessagesByConversationId 时，把原文[id,conv,from,ts,type,msg]
     存入内存 Map，并写入 localStorage 的滚动缓冲（含"已撤回原文"专项）。
  2) 撤回发生 convertToRecalled(t) 时，先用 t.msgId 从存档取回原文，
     把原文写回 t.message 并加可识别标记，再执行原撤回逻辑。
     因为气泡/搜索层读的就是 t.message，所以原文会"原地"显示，UI 组件无需改动。
  3) 全程不碰网络、账号、加密、协议 —— 服务端无感，撤回照常成功。

注入点（均在 pc-dist/compact-app-pc.<hash>.js，renderer 进程）：
  A. 文件最开头（__SCRIPT_TYPE__="renderer" 之后）注入全局存档对象定义。
  B. addMessagesByConversationId(e,t,{...}={}){ 函数体开头插入存档调用（消息入库主入口，
     addMessages 也经它）。
  C. undoMessages 缓存层撤回：convertToRecalled(e),e.msgType=n.msgType 处恢复原文+原类型。
  D. mergeUndo / mergeUndoMulti Redux reducer：两处
     "0"!==X.fromUid&&(X=c.default.convertToRecalled(X)) 之后恢复原文+原类型
     （服务端推送撤回走这条，UI 从 Redux state 渲染，必须覆盖）。

电源/备份：pre_trace 备份写到 build 目录之外（work/trace_backups/），
     避免被 04_pack 整目录打包时收进 asar。

幂等：检测到标记 __ZH_TRACE_INJECTED__ 则跳过。
"""
import os, re, sys, glob, shutil, datetime

HERE = os.path.dirname(os.path.abspath(__file__))
BUILD = os.environ.get("ZALOPC_BUILDDIR") or os.path.normpath(os.path.join(HERE, "..", "build_app"))
PCDIST = os.path.join(BUILD, "pc-dist")
TARGET = glob.glob(os.path.join(PCDIST, "compact-app-pc.*.js"))

MARK = "__ZH_TRACE_INJECTED__"

# ---------- 注入的存档引擎（纯 JS，无外部依赖） ----------
ENGINE = r'''(function(){if(globalThis.__ZH_TRACE__)return;globalThis.__ZH_TRACE__={M:new Map(),LS:"__zht_logger_v1",R:"__zht_recalled_v1",N:8000,
 put:function(m){try{if(!m||!m.msgId||typeof m.msgId!=="string"&&typeof m.msgId!=="number")return;var id=String(m.msgId),typ=m.msgType;
   if(typ===undefined)return;if(this.M.has(id))return;
   var rec={t:typ,f:String(m.fromUid||""),d:String(m.sendDttm||""),m:m.message,g:String(m.toUid||"")};
   this.M.set(id,rec);if(this.M.size>this.N){var k=this.M.keys().next().value;this.M.delete(k)}
   try{var b=JSON.parse(localStorage.getItem(this.LS)||"[]");b.push([id,rec]);if(b.length>this.N)b=b.slice(-this.N);localStorage.setItem(this.LS,JSON.stringify(b))}catch(e){}
 }catch(e){}},
 mark:function(id,rec){try{var r=JSON.parse(localStorage.getItem(this.R)||"{}");r[id]=rec;var ks=Object.keys(r);if(ks.length>3000)delete r[ks[0]];localStorage.setItem(this.R,JSON.stringify(r))}catch(e){}},
 get:function(id){try{id=String(id);var rec=this.M.get(id);if(!rec){var b=JSON.parse(localStorage.getItem(this.LS)||"[]");for(var i=b.length-1;i>=0;i--)if(b[i][0]===id){rec=b[i][1];break}}
   if(!rec){var r=JSON.parse(localStorage.getItem(this.R)||"{}");rec=r[id]||null}
   return rec}catch(e){return null}},
 restore:function(t){try{if(!t||!t.msgId)return;var rec=this.get(t.msgId);if(!rec||!rec.m)return;
   var msg=rec.m, txt=(typeof msg==="string")?msg:(msg&&typeof msg==="object"?(msg.title||msg.content||""):"");
   if(!txt)return;try{var r=JSON.parse(localStorage.getItem(this.R)||"{}");r[String(t.msgId)]={m:msg,t:rec.t,d:rec.d,f:rec.f};localStorage.setItem(this.R,JSON.stringify(r))}catch(e){}
   t.__zh_trace=1; t.message=txt+"  〔已撤回·原文追溯〕";
 }catch(e){}}
};globalThis.__ZH_TRACE_INJECTED__=1;})()'''

# 注入点 B: addMessagesByConversationId 的函数体最前（存档）
B_OLD = 'addMessagesByConversationId(e,t,{newJoin:n=!1,oldJoin:a=!1,fromServer:r=!1}={}){'
B_NEW = B_OLD + 'try{var ZH=globalThis.__ZH_TRACE__;if(ZH&&Array.isArray(e))for(var zi=0;zi<e.length;zi++)ZH.put(e[zi])}catch(ze){}'

# 注入点 C: undoMessages 中撤回时把 msgType 设为 MSG_UNDO 的那一步。
# 气泡渲染对 MSG_UNDO 是硬编码"已撤回"、不读 message，所以必须在这里改:
#   有存档原文 -> 恢复原 msgType + 原文 + 标记（气泡走正常文本渲染，原地显示原文）
#   无存档      -> 保持官方撤回行为不变
C_OLD = 'convertToRecalled(e),e.msgType=n.msgType,e.v=n.v,r=e.sendDttm'
C_NEW = ('convertToRecalled(e),'
         'function(){var ZH=globalThis.__ZH_TRACE__,rec=ZH&&ZH.get(e.msgId);'
         'if(rec&&rec.t!==undefined&&rec.m){'
         'e.msgType=rec.t;'
         'e.message=(typeof rec.m==="string"?rec.m:(rec.m&&rec.m.title)||"")+"  〔已撤回·原文追溯〕";'
         'e.__zh_trace=1;ZH.mark(e.msgId,rec)'
         '}else{e.msgType=n.msgType}}(),'
         'e.v=n.v,r=e.sendDttm')

# 注入点 D: mergeUndo / mergeUndoMulti 的 Redux reducer。
# 这里 n 是新建的撤回版对象（Object.assign({},e) 后 convertToRecalled），
# 撤回后紧接返回 n 进 state → UI 渲染。必须在 convertToRecalled(n) 之后恢复。
# 两个 reducer 变量分别是 n（mergeUndo）和 n（mergeUndoMulti），模式相同，共 2 处。
D_OLD = '"0"!==n.fromUid&&(n=c.default.convertToRecalled(n))'
D_NEW = ('"0"!==n.fromUid&&(n=c.default.convertToRecalled(n),'
         'function(){var ZH=globalThis.__ZH_TRACE__,rec=ZH&&ZH.get(n.msgId);'
         'if(rec&&rec.t!==undefined&&rec.m){'
         'n.msgType=rec.t;'
         'n.message=(typeof rec.m==="string"?rec.m:(rec.m&&rec.m.title)||"")+"  〔已撤回·原文追溯〕";'
         'n.__zh_trace=1;ZH.mark(n.msgId,rec)}}())')

# 注入点 E: 本地撤回/另一处 reducer（变量 a，方法 b.default）
E_OLD = '"0"!==a.fromUid&&(a=b.default.convertToRecalled(a))'
E_NEW = ('"0"!==a.fromUid&&(a=b.default.convertToRecalled(a),'
         'function(){var ZH=globalThis.__ZH_TRACE__,rec=ZH&&ZH.get(a.msgId);'
         'if(rec&&rec.t!==undefined&&rec.m){'
         'a.msgType=rec.t;'
         'a.message=(typeof rec.m==="string"?rec.m:(rec.m&&rec.m.title)||"")+"  〔已撤回·原文追溯〕";'
         'a.__zh_trace=1;ZH.mark(a.msgId,rec)}}())')


def main():
    if not TARGET:
        print("ERROR: 找不到 compact-app-pc.*.js")
        sys.exit(1)
    path = TARGET[0]
    src = open(path, encoding="utf-8").read()
    if MARK in src:
        print("已注入，跳过（幂等）:", os.path.basename(path))
        return

    # 校验注入点唯一性
    assert src.count(B_OLD) == 1, "addMessagesByConversationId 注入点数量=%d" % src.count(B_OLD)
    assert src.count(C_OLD) == 1, "undoMessages 注入点数量=%d" % src.count(C_OLD)
    nd = src.count(D_OLD)
    assert nd == 2, "mergeUndo/mergeUndoMulti 注入点数量=%d (期望2)" % nd
    assert src.count(E_OLD) == 1, "本地撤回注入点数量=%d" % src.count(E_OLD)

    # 备份到 build 目录之外，避免被 04_pack 整目录打包收进 asar
    ts = datetime.datetime.now().strftime("%Y%m%d_%H%M%S")
    bakdir = os.path.join(HERE, "trace_backups")
    os.makedirs(bakdir, exist_ok=True)
    bak = os.path.join(bakdir, os.path.basename(path) + ".pre_trace_" + ts)
    shutil.copy2(path, bak)
    print("备份:", bak)

    # 1) 引擎放在 __SCRIPT_TYPE__="renderer", 之后，保持开头赋值结构完整
    head = '__SCRIPT_TYPE__="renderer",'
    assert src.startswith(head), "文件开头结构与预期不符"
    # 保持逗号表达式链: head 已含尾逗号, ENGINE 后必须再补一个逗号接回 function(e){...}
    out = head + ENGINE + ',' + src[len(head):]

    # 2) 存档调用
    assert out.count(B_OLD) == 1
    out = out.replace(B_OLD, B_NEW, 1)

    # 3) undoMessages 缓存层恢复
    assert out.count(C_OLD) == 1
    out = out.replace(C_OLD, C_NEW, 1)

    # 4) mergeUndo / mergeUndoMulti Redux reducer 恢复（2 处）
    assert out.count(D_OLD) == 2
    out = out.replace(D_OLD, D_NEW, 2)

    # 5) 本地撤回路径恢复（1 处）
    assert out.count(E_OLD) == 1
    out = out.replace(E_OLD, E_NEW, 1)

    open(path, "w", encoding="utf-8", newline="").write(out)
    print("注入完成: %s" % os.path.basename(path))
    print("  - 存档引擎已注入")
    print("  - addMessagesByConversationId: 存档调用 x1")
    print("  - undoMessages: 恢复调用 x1")
    print("  - mergeUndo/mergeUndoMulti: 恢复调用 x2")
    print("  - 本地撤回: 恢复调用 x1")
    print("文件大小: %d -> %d" % (len(src), len(out)))


if __name__ == "__main__":
    main()
