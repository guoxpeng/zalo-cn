# -*- coding: utf-8 -*-
"""
09_port_fast_recall.py (v10) -- 零卡顿修复 Zalo PC v1.0.16 极速撤回 + 跨线程 IndexedDB 持久还原 + 彻底消除双译文

v10 修复说明（根治“无 DevTools / file:// 环境下切换对话框回来仍显示消息被召回”）：
  1. **新增独立跨线程 IndexedDB 持久层（`__zht_recall_db__`）**：
     - Electron `file://` 下 SharedWorker 无 `localStorage` 且 `BroadcastChannel` 可能被隔离，
       导致后台线程 `st.snap` / `st.recover` 捕获的原文与确认时间桶无法落盘到主窗口；
     - v10 在 SharedWorker 与主窗口间建立完全独立的 `__zht_recall_db__`（绝不触碰 Zalo 原生库，零转圈风险），
       实时写入原文键与已确认时间桶，切回对话时自动回灌到主窗口内存与 `localStorage`。
  2. **彻底重构气泡发现与容器归并**：
     - `listRoot()` 优先定位 `.message-view__list` / `.message-view__scroll__inner`（与 `zalocn-translate.js` 一致），
       不再被 `#messageView` 底部工具栏/输入框节点挤掉；
     - 改用 `TreeWalker(SHOW_TEXT)` 全量扫描文本节点，彻底消除“450 节点截断 / 含子元素跳过 / 仅扫 span,div,p”漏检；
     - `[data-qId]` / `#message-frame_*` 不再因内部嵌套 `.card` 被误杀；放宽 `isRecallText` 支持多行/标点/变体。
  3. **增强时间提取与无时钟分组气泡还原**：
     - `extractBubbleTime` 支持从相邻同组气泡与上方日期条（如 `08:56 今天`）提取时间；
     - 实时撤回时若气泡暂无时钟，保底用当前分钟写入 `confirmed:1`，绝不静默丢弃；
     - `collectSameMinuteContext` 将当前可见的全部正常消息纳入排除集（含无时钟的首条同组消息），防止误配正常消息。
  4. **无 DevTools 诊断通道**：定期把诊断与原始撤回 DOM 结构写入 `localStorage.__zht_diag`，
     在 Zalo PC 中按 `Ctrl+Shift+Alt+D` 可一键复制诊断 JSON 到剪贴板（平时零 UI 干扰）。
  5. **完整保留 v9 + v8 + v7 全部修复**：黄框+蓝框双译文彻底消除、100% 只读钩子零转圈加载、支持从 v2..v9 / 干净 v1.0.16 原地无损升级。

用法：
  python 09_port_fast_recall.py --dry-run
  python 09_port_fast_recall.py
"""
import argparse
import glob
import io
import os
import re
import shutil
import subprocess
import sys
import tempfile

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
HERE = os.path.dirname(os.path.abspath(__file__))
DEFAULT_BUILD = os.path.join(HERE, "build_26_12_10", "pc-dist")

MARK = "__ZH_FASTRECALL_V10__"

COMPACT_SHIM = (
    ';(function(){if(globalThis.__ZH_SNAP__)return;'
    'globalThis.__ZH_SNAP__=function(m,tag){try{'
    'var Z=globalThis.__ZH_SELFTEST__;if(Z&&Z.snap){Z.snap(m,tag);return;}'
    'if(!m)return;'
    'var q=globalThis.__ZH_PRE_SNAP__||(globalThis.__ZH_PRE_SNAP__=[]);'
    'var raw=m.message;var copy=(raw&&typeof raw==="object")?Object.assign({},raw):raw;'
    'q.push({msgId:m.msgId,globalMsgId:m.globalMsgId,cliMsgId:m.cliMsgId,'
    'originMsgId:m.originMsgId,realMsgId:m.realMsgId,clientId:m.clientId,'
    'msgType:m.msgType,fromUid:m.fromUid,sendDttm:m.sendDttm,ts:m.ts,'
    'conversationId:m.conversationId||m.convId,message:copy,tag:tag||"pre",_ts:Date.now()});'
    'if(q.length>80)q.shift();'
    '}catch(e){}};})();\n'
)

NEW_METHODS = r'''
/* === FASTRECALL v10 开始 === */
st.SNAPS=0;st.IDB_SNAPS=0;st.PORT_SNAPS=0;st.DOM_SNAPS=0;st.DOM_PATCHED=0;st.TR_PATCHED=0;st.TIME_HITS=0;
st.UNDO_SEEN=0;st.UNDO_MISS=0;st.LAST_CONV="";st._lastUndoInfo=null;st.IDB_DB_WRITES=0;st.IDB_DB_HITS=0;
st.RING=[];st.RING_MAX=160;st.RETRIES={};st.RING_HITS=0;st.RETRY_HITS=0;st.BC_HITS=0;
st._trCache=Object.create(null);st._trPending=Object.create(null);st._lsSaved=Object.create(null);
st._idbDb=null;st._idbOpening=false;st._idbQueue=[];st._idbHydrating=false;
st._pushKey=function(a,val,prefix){
  if(val===undefined||val===null)return;
  var s=String(val).trim();
  if(!s||s==="0"||s==="undefined"||s==="null")return;
  var full=(prefix||"")+s;
  if(a.indexOf(full)<0)a.push(full);
  var base=s.replace(/[_-]\d+$/,"");
  if(base&&base!==s&&/^\d{6,}$/.test(base)){
    var bfull=(prefix||"")+base;
    if(a.indexOf(bfull)<0)a.push(bfull);
  }
  if(/[_:-]/.test(s)){
    var segs=s.split(/[_:-]+/);
    for(var si=0;si<segs.length;si++){
      var seg=segs[si];
      if(seg&&seg!==s&&/^\d{6,}$/.test(seg)){
        var sfull=(prefix||"")+seg;
        if(a.indexOf(sfull)<0)a.push(sfull);
      }
    }
  }
};
st._pushSubIds=function(a,obj){
  try{
    if(!obj)return;
    var o=obj;
    if(typeof o==="string"){
      var t=o.trim();
      if(t.charAt(0)==="{"){try{o=JSON.parse(t);}catch(e){return;}}
      else return;
    }
    if(!o||typeof o!=="object")return;
    st._pushKey(a,o.msgId,"");
    st._pushKey(a,o.globalMsgId,"g:");
    st._pushKey(a,o.globalMsgId,"");
    st._pushKey(a,o.cliMsgId,"c:");
    st._pushKey(a,o.cliMsgId,"");
    st._pushKey(a,o.clientId,"c:");
    st._pushKey(a,o.clientId,"");
    st._pushKey(a,o.originMsgId,"");
    st._pushKey(a,o.realMsgId,"");
    st._pushKey(a,o.undoMsgId,"");
    st._pushKey(a,o.targetMsgId,"");
    st._pushKey(a,o.refMsgId,"");
    if(o.quote&&typeof o.quote==="object"){
      st._pushKey(a,o.quote.globalMsgId,"g:");
      st._pushKey(a,o.quote.cliMsgId,"c:");
    }
  }catch(e){}
};
st.keys=function(m){
  var a=[];
  try{
    if(!m)return a;
    st._pushKey(a,m.msgId,"");
    st._pushKey(a,m.globalMsgId,"g:");
    st._pushKey(a,m.globalMsgId,"");
    st._pushKey(a,m.cliMsgId,"c:");
    st._pushKey(a,m.cliMsgId,"");
    st._pushKey(a,m.clientId,"c:");
    st._pushKey(a,m.clientId,"");
    st._pushKey(a,m.originMsgId,"");
    st._pushKey(a,m.realMsgId,"");
    st._pushKey(a,m.undoMsgId,"");
    st._pushKey(a,m.targetMsgId,"");
    st._pushKey(a,m.refMsgId,"");
    st._pushKey(a,m.qId,"");
    st._pushKey(a,m.id,"");
    if(m.params)st._pushSubIds(a,m.params);
    if(m.content)st._pushSubIds(a,m.content);
    var dttm=m.sendDttm||m.dTime||m.ts;
    var uid=m.fromUid||m.uidFrom||m.senderId||"";
    if(dttm&&/^\d{10,16}$/.test(String(dttm))){
      if(uid&&String(uid)!=="0")st._pushKey(a,String(uid)+":"+String(dttm),"ts:");
      st._pushKey(a,String(dttm),"ts:");
    }
    if(m.quote&&m.quote.globalMsgId)st._pushKey(a,m.quote.globalMsgId,"g:");
    if(m.quote&&m.quote.cliMsgId)st._pushKey(a,m.quote.cliMsgId,"c:");
  }catch(e){}
  return a;
};
st.formatHm=function(ms){
  try{
    var n=Number(ms);
    if(!n||isNaN(n))return "";
    if(n>=1000000000&&n<100000000000)n=n*1000;
    if(n<1000000000000)return "";
    var d=new Date(n);
    return ("0"+d.getHours()).slice(-2)+":"+("0"+d.getMinutes()).slice(-2);
  }catch(e){return "";}
};
st.isTracedText=function(txt){
  if(!txt)return false;
  var s=String(txt);
  return s.indexOf("【已撤回·原文追溯】")>=0||s.indexOf("【ZH自检")>=0;
};
st.cleanUiText=function(raw){
  try{
    if(!raw)return "";
    var lines=String(raw).split(/\r?\n/).map(function(x){return x.trim();}).filter(Boolean);
    lines=lines.filter(function(s){
      if(/^\d{1,2}:\d{2}(\s*(AM|PM))?$/i.test(s))return false;
      if(/^\d{1,2}:\d{2}\s+(今天|昨天|Today|Yesterday)$/i.test(s))return false;
      if(/^(上午|下午|昨天|今天)(\s*\d{1,2}:\d{2})?$/.test(s))return false;
      if(/^(已读|已送达|已发送|Seen|Sent|Delivered|Đã xem|Đã nhận|Đã gửi)$/i.test(s))return false;
      if(/^\d+$/.test(s))return false;
      if(/^\/-[a-z0-9_-]{1,20}$/i.test(s))return false;
      if(/^(?::>|:o|:-\(\(|:-h|:\)|:\(|:d|;\)|:p|:-p|:-\)|:-\(|<3|:\*|=d|:'\()$/i.test(s))return false;
      return true;
    });
    return lines.join("\n").trim();
  }catch(e){return String(raw||"").trim();}
};
st.extractTracedOriginal=function(txt){
  try{
    if(!txt)return "";
    var s=st.cleanUiText(txt);
    var idx=s.lastIndexOf("【已撤回·原文追溯】");
    if(idx>=0)s=s.slice(idx+"【已撤回·原文追溯】".length).trim();
    else{
      var idx2=s.lastIndexOf("【ZH自检");
      if(idx2>=0){
        var end2=s.indexOf("】",idx2);
        if(end2>=0)s=s.slice(end2+1).trim();
      }
    }
    s=s.replace(/^原文[:：]\s*/,"").trim();
    var trIdx=s.search(/\n\s*译文(?:\s*[·•\-—]?\s*[^\n:：]{0,16})?\s*[:：]/);
    if(trIdx>=0)s=s.slice(0,trIdx).trim();
    return s;
  }catch(e){return "";}
};
st.isRecallText=function(txt){
  try{
    if(!txt)return false;
    if(st.isTracedText(txt))return true;
    var s=st.cleanUiText(txt);
    if(!s||s.length>140)return false;
    var lines=s.split(/\r?\n/);
    for(var i=0;i<lines.length;i++){
      var line=lines[i].trim()
        .replace(/\s*\d{1,2}:\d{2}(?:\s*(?:AM|PM))?$/i,"")
        .replace(/^[\[\(（【]+|[\]\)）】。.!！…]+$/g,"")
        .trim();
      if(/^((此|该|这条)?(消息|信息)已?被?(撤回|召回)|对方已?撤回了一条?(消息|信息)|你已?撤回了一条?(消息|信息)|(recalled message|message (was |has been )?recalled|this message (was |has been )?(recalled|unsent))|tin nhắn đã (được |bị )?thu hồi|tin nhắn .*bị thu hồi)$/i.test(line)){
        if(lines.length<=4&&s.length<=100)return true;
      }
    }
    return false;
  }catch(e){return false;}
};
st.isRecallObj=function(m){
  try{
    if(!m||typeof m!=="object")return false;
    if(m.msgType===36||m.msgType==="36"||m.msgType==="chat.undo"||m.originMsgType==="chat.undo")return true;
    if(m.action==="chat.undo"||m.action==="undo")return true;
    if(m.isRecalled===true||m.recalled===true||m.isUndo===true||m.undo===1||m.undo===true)return true;
    if(m.status===-128||m.msgStatus===-128)return true;
    var txt=st.plainText(m.message!==undefined?m.message:m,m.msgType);
    return !!(txt&&st.isRecallText(txt));
  }catch(e){return false;}
};
st.plainText=function(m,msgType){
  try{
    if(typeof m==="string")return m.trim();
    if(!m)return "";
    if(typeof m.title==="string"&&m.title.trim())return m.title.trim();
    if(typeof m.content==="string"&&m.content.trim())return m.content.trim();
    if(typeof m.caption==="string"&&m.caption.trim())return m.caption.trim();
    if(typeof m.description==="string"&&m.description.trim())return m.description.trim();
    if(typeof m.text==="string"&&m.text.trim())return m.text.trim();
    if(m.message!==undefined&&m.message!==m){
      var inner=st.plainText(m.message,m.msgType!==undefined?m.msgType:msgType);
      if(inner)return inner;
    }
    if(typeof m.href==="string"&&m.href.trim())return "[链接] "+m.href.trim();
    var mt=String(m.msgType!==undefined?m.msgType:(msgType!==undefined?msgType:"")).toLowerCase();
    if(mt.indexOf("photo")>=0||mt.indexOf("img")>=0||mt==="1"||mt==="2")return "[图片]";
    if(mt.indexOf("voice")>=0||mt.indexOf("audio")>=0||mt==="3")return "[语音]";
    if(mt.indexOf("video")>=0||mt==="4")return "[视频]";
    if(mt.indexOf("sticker")>=0||mt==="5"||mt==="6")return "[贴纸]";
    if(mt.indexOf("file")>=0||mt.indexOf("share")>=0)return "[文件]";
  }catch(e){}
  return "";
};
st.cleanPollutedLS=function(){
  try{
    if(typeof localStorage==="undefined")return;
    var raw=localStorage.getItem("__zht_rec");
    if(!raw)return;
    var r=JSON.parse(raw);
    if(!r||typeof r!=="object")return;
    var dirty=false;
    var ks=Object.keys(r);
    for(var i=0;i<ks.length;i++){
      var k=ks[i],v=r[k];
      if(!v||!v.m||typeof v.m!=="string"){delete r[k];dirty=true;continue;}
      if(st.isTracedText(v.m)||/^原文[:：]\s*/.test(v.m)){delete r[k];dirty=true;continue;}
      if(/\/-strong|\/-heart|:-\(\(/.test(v.m)){
        var cleaned=st.cleanUiText(v.m);
        if(!cleaned||st.isRecallText(cleaned)){delete r[k];}
        else{v.m=cleaned;}
        dirty=true;
      }
    }
    if(dirty)localStorage.setItem("__zht_rec",JSON.stringify(r));
  }catch(e){}
};
st.cleanPollutedLS();
st.saveRecLS=function(ks,rec){
  try{
    if(typeof localStorage==="undefined"||!ks||!ks.length)return;
    var r=JSON.parse(localStorage.getItem("__zht_rec")||"{}");
    for(var i=0;i<ks.length;i++){
      if(ks[i])r[ks[i]]=rec;
    }
    var allKeys=Object.keys(r);
    if(allKeys.length>1000){
      allKeys.sort(function(a,b){return ((r[a]&&r[a].ts)||0)-((r[b]&&r[b].ts)||0);});
      var drop=allKeys.length-850;
      for(var j=0;j<drop;j++)delete r[allKeys[j]];
    }
    localStorage.setItem("__zht_rec",JSON.stringify(r));
  }catch(e){}
};
st.readRecLS=function(ks){
  try{
    if(typeof localStorage==="undefined"||!ks||!ks.length)return null;
    var r=JSON.parse(localStorage.getItem("__zht_rec")||"{}");
    for(var i=0;i<ks.length;i++){
      var hit=r[ks[i]];
      if(hit&&hit.m&&!st.isRecallText(hit.m)&&!st.isTracedText(hit.m))return hit;
    }
  }catch(e){}
  return null;
};
st.findBySendDttmLS=function(fmsg){
  try{
    if(!fmsg)return null;
    var dttm=Number(fmsg.sendDttm||fmsg.dTime||fmsg.ts||0);
    if(!dttm||dttm<1000000000000)return null;
    var uid=String(fmsg.fromUid||fmsg.uidFrom||fmsg.senderId||"");
    var best=null,bestDiff=3500;
    function scanMap(r){
      if(!r||typeof r!=="object")return;
      var ks=Object.keys(r);
      for(var i=0;i<ks.length;i++){
        var v=r[ks[i]];
        if(!v||!v.m||!v.d||st.isRecallText(v.m)||st.isTracedText(v.m))continue;
        if(uid&&uid!=="0"&&v.f&&v.f!=="0"&&v.f!==uid)continue;
        var vd=Number(v.d);
        if(!vd)continue;
        var diff=Math.abs(vd-dttm);
        if(diff<bestDiff){bestDiff=diff;best=v;}
      }
    }
    scanMap(st.M);
    if(!best&&typeof localStorage!=="undefined"){
      scanMap(JSON.parse(localStorage.getItem("__zht_rec")||"{}"));
    }
    return best;
  }catch(e){return null;}
};
st.saveTimeBucket=function(convKeys,hm,entry){
  try{
    if(typeof localStorage==="undefined"||!hm||!entry||!entry.m)return;
    var cleanM=st.cleanUiText(entry.m);
    if(!cleanM||st.isRecallText(cleanM)||st.isTracedText(cleanM))return;
    var listKeys=Array.isArray(convKeys)?convKeys:[convKeys||"_"];
    var map=JSON.parse(localStorage.getItem("__zht_rec_time")||"{}");
    for(var ci=0;ci<listKeys.length;ci++){
      var ck=listKeys[ci];
      if(!ck)continue;
      var bkey=ck+"|"+hm;
      var arr=Array.isArray(map[bkey])?map[bkey]:[];
      var found=false;
      for(var i=0;i<arr.length;i++){
        if(arr[i]&&arr[i].m===cleanM){
          if(entry.confirmed)arr[i].confirmed=1;
          if(entry.tr&&!arr[i].tr)arr[i].tr=entry.tr;
          if(entry.dir&&!arr[i].dir)arr[i].dir=entry.dir;
          arr[i].ts=entry.ts||Date.now();
          found=true;break;
        }
      }
      if(!found){
        arr.push({m:cleanM,tr:entry.tr||"",dir:entry.dir||"",confirmed:entry.confirmed?1:0,ts:entry.ts||Date.now()});
        if(arr.length>24)arr.shift();
      }
      map[bkey]=arr;
    }
    var bkeys=Object.keys(map);
    if(bkeys.length>300){
      bkeys.sort(function(a,b){
        var aa=map[a],bb=map[b];
        var ta=(aa&&aa.length)?(aa[aa.length-1].ts||0):0;
        var tb=(bb&&bb.length)?(bb[bb.length-1].ts||0):0;
        return ta-tb;
      });
      for(var j=0;j<bkeys.length-240;j++)delete map[bkeys[j]];
    }
    localStorage.setItem("__zht_rec_time",JSON.stringify(map));
  }catch(e){}
};
st.readTimeBucket=function(convKeys,hm){
  try{
    if(typeof localStorage==="undefined"||!hm)return [];
    var map=JSON.parse(localStorage.getItem("__zht_rec_time")||"{}");
    var listKeys=Array.isArray(convKeys)?convKeys:[convKeys||"_"];
    var out=[];
    for(var ci=0;ci<listKeys.length;ci++){
      var ck=listKeys[ci];
      if(!ck)continue;
      var arr=map[ck+"|"+hm];
      if(Array.isArray(arr)){
        for(var i=0;i<arr.length;i++){
          var dup=false;
          for(var j=0;j<out.length;j++){if(out[j].m===arr[i].m){dup=true;break;}}
          if(!dup)out.push(arr[i]);
        }
      }
    }
    return out;
  }catch(e){return [];}
};
st.withIdb=function(fn){
  try{
    if(typeof indexedDB==="undefined"||!indexedDB||typeof indexedDB.open!=="function")return;
    if(st._idbDb){try{fn(st._idbDb);}catch(e){}return;}
    st._idbQueue.push(fn);
    if(st._idbQueue.length>120)st._idbQueue.shift();
    if(st._idbOpening)return;
    st._idbOpening=true;
    var req=indexedDB.open("__zht_recall_db__",1);
    req.onupgradeneeded=function(ev){
      try{
        var db=ev&&ev.target&&ev.target.result;
        if(!db)return;
        if(!db.objectStoreNames.contains("rec"))db.createObjectStore("rec",{keyPath:"k"});
        if(!db.objectStoreNames.contains("time"))db.createObjectStore("time",{keyPath:"bkey"});
      }catch(e){}
    };
    req.onsuccess=function(ev){
      try{
        st._idbOpening=false;
        var db=ev&&ev.target&&ev.target.result;
        if(!db)return;
        st._idbDb=db;
        var q=st._idbQueue.splice(0);
        for(var i=0;i<q.length;i++){try{q[i](db);}catch(e){}}
      }catch(e){}
    };
    req.onerror=function(){st._idbOpening=false;st._idbQueue.length=0;};
  }catch(e){st._idbOpening=false;}
};
st.saveIdbRec=function(ks,rec){
  try{
    if(!ks||!ks.length||!rec||!rec.m)return;
    var copy={t:rec.t||0,f:rec.f||"",d:rec.d||"",m:rec.m,tr:rec.tr||"",c:rec.c||"",dir:rec.dir||"",ts:rec.ts||Date.now(),snap:rec.snap||"",__zhtOwn:1};
    var keysCopy=ks.slice(0,16);
    st.withIdb(function(db){
      try{
        var tx=db.transaction("rec","readwrite");
        var os=tx.objectStore("rec");
        for(var i=0;i<keysCopy.length;i++){
          var k=keysCopy[i];
          if(!k)continue;
          var item=Object.assign({k:k},copy);
          os.put(item);
        }
        st.IDB_DB_WRITES++;
      }catch(e){}
    });
  }catch(e){}
};
st.saveIdbTime=function(convKeys,hm,entry){
  try{
    if(!hm||!entry||!entry.m)return;
    var cleanM=st.cleanUiText(entry.m);
    if(!cleanM||st.isRecallText(cleanM)||st.isTracedText(cleanM))return;
    var listKeys=(Array.isArray(convKeys)?convKeys:[convKeys||"_"]).slice(0,6);
    st.withIdb(function(db){
      try{
        var tx=db.transaction("time","readwrite");
        var os=tx.objectStore("time");
        for(var i=0;i<listKeys.length;i++){
          var ck=listKeys[i];
          if(!ck)continue;
          (function(bkey){
            var g=os.get(bkey);
            g.onsuccess=function(){
              try{
                var cur=g.result;
                var arr=(cur&&Array.isArray(cur.arr))?cur.arr:[];
                var found=false;
                for(var j=0;j<arr.length;j++){
                  if(arr[j]&&arr[j].m===cleanM){
                    if(entry.confirmed)arr[j].confirmed=1;
                    if(entry.tr&&!arr[j].tr)arr[j].tr=entry.tr;
                    if(entry.dir&&!arr[j].dir)arr[j].dir=entry.dir;
                    arr[j].ts=entry.ts||Date.now();
                    found=true;break;
                  }
                }
                if(!found){
                  arr.push({m:cleanM,tr:entry.tr||"",dir:entry.dir||"",confirmed:entry.confirmed?1:0,ts:entry.ts||Date.now()});
                  if(arr.length>24)arr.shift();
                }
                os.put({bkey:bkey,arr:arr,ts:Date.now(),__zhtOwn:1});
                st.IDB_DB_WRITES++;
              }catch(e){}
            };
          })(ck+"|"+hm);
        }
      }catch(e){}
    });
  }catch(e){}
};
st.hydrateFromIdb=function(cb){
  try{
    if(typeof indexedDB==="undefined"||st._idbHydrating){if(cb)cb();return;}
    st._idbHydrating=true;
    st.withIdb(function(db){
      try{
        var doneRec=false,doneTime=false;
        function finish(){
          if(doneRec&&doneTime){
            st._idbHydrating=false;
            if(cb)try{cb();}catch(e){}
          }
        }
        var tx=db.transaction(["rec","time"],"readonly");
        var rReq=tx.objectStore("rec").getAll();
        rReq.onsuccess=function(){
          try{
            var rows=rReq.result||[];
            var lsMap=(typeof localStorage!=="undefined")?JSON.parse(localStorage.getItem("__zht_rec")||"{}"):null;
            var lsDirty=false;
            for(var i=0;i<rows.length;i++){
              var row=rows[i];
              if(!row||!row.k||!row.m||st.isRecallText(row.m)||st.isTracedText(row.m))continue;
              var rec={t:row.t||0,f:row.f||"",d:row.d||"",m:row.m,tr:row.tr||"",c:row.c||"",dir:row.dir||"",ts:row.ts||Date.now(),snap:row.snap||"idb-db"};
              if(!st.M[row.k]||!st.M[row.k].m){st.M[row.k]=rec;st.IDB_DB_HITS++;}
              else if(rec.tr&&!st.M[row.k].tr){st.M[row.k].tr=rec.tr;}
              if(lsMap&&(!lsMap[row.k]||!lsMap[row.k].m||(rec.tr&&!lsMap[row.k].tr))){
                lsMap[row.k]=rec;st._lsSaved[row.k]=1;lsDirty=true;
              }
            }
            if(lsMap&&lsDirty&&typeof localStorage!=="undefined"){
              localStorage.setItem("__zht_rec",JSON.stringify(lsMap));
            }
          }catch(e){}
          doneRec=true;finish();
        };
        rReq.onerror=function(){doneRec=true;finish();};
        var tReq=tx.objectStore("time").getAll();
        tReq.onsuccess=function(){
          try{
            var trows=tReq.result||[];
            if(typeof localStorage!=="undefined"&&trows.length){
              var tMap=JSON.parse(localStorage.getItem("__zht_rec_time")||"{}");
              var tDirty=false;
              for(var i=0;i<trows.length;i++){
                var tr=trows[i];
                if(!tr||!tr.bkey||!Array.isArray(tr.arr))continue;
                var cur=Array.isArray(tMap[tr.bkey])?tMap[tr.bkey]:[];
                for(var j=0;j<tr.arr.length;j++){
                  var it=tr.arr[j];
                  if(!it||!it.m)continue;
                  var found=false;
                  for(var k=0;k<cur.length;k++){
                    if(cur[k]&&cur[k].m===it.m){
                      if(it.confirmed&&!cur[k].confirmed){cur[k].confirmed=1;tDirty=true;}
                      if(it.tr&&!cur[k].tr){cur[k].tr=it.tr;tDirty=true;}
                      found=true;break;
                    }
                  }
                  if(!found){cur.push(it);if(cur.length>24)cur.shift();tDirty=true;st.IDB_DB_HITS++;}
                }
                tMap[tr.bkey]=cur;
              }
              if(tDirty)localStorage.setItem("__zht_rec_time",JSON.stringify(tMap));
            }
          }catch(e){}
          doneTime=true;finish();
        };
        tReq.onerror=function(){doneTime=true;finish();};
      }catch(e){st._idbHydrating=false;if(cb)cb();}
    });
  }catch(e){st._idbHydrating=false;if(cb)cb();}
};
st.recordTimeFromMsg=function(m,text,tr,confirmed){
  try{
    if(!text)return;
    var ms=(m&&(m.sendDttm||m.dTime||m.ts))||(confirmed?Date.now():0);
    var hm=st.formatHm(ms);
    if(!hm)return;
    var cks=[];
    var cid=m&&String(m.conversationId||m.convId||m.threadId||m.idTo||"");
    if(cid&&cid!=="0")cks.push("cid:"+cid);
    var title=(typeof st._getConvTitle==="function"?st._getConvTitle():st.LAST_CONV)||"";
    if(title&&title!=="_"&&cks.indexOf(title)<0)cks.push(title);
    if(cks.indexOf("_")<0)cks.push("_");
    var dir=(m&&(m.isMe===true||m.isSender===true||m.dir==="out"))?"out":((m&&m.dir==="in")?"in":"");
    var entry={m:text,tr:tr||"",dir:dir,confirmed:confirmed?1:0,ts:Date.now()};
    if(typeof localStorage!=="undefined")st.saveTimeBucket(cks,hm,entry);
    st.saveIdbTime(cks,hm,entry);
  }catch(e){}
};
st.indexRec=function(ks,rec,fromBC){
  try{
    if(!rec||!rec.m||st.isRecallText(rec.m)||st.isTracedText(rec.m)||/^原文[:：]\s*/.test(rec.m))return false;
    var cleaned=st.cleanUiText(rec.m);
    if(!cleaned||st.isRecallText(cleaned)||st.isTracedText(cleaned))return false;
    rec.m=cleaned;
    var stored=false;
    var updatedTr=false;
    var needLS=false;
    var hasLS=(typeof localStorage!=="undefined");
    for(var i=0;i<ks.length;i++){
      var k=ks[i];
      if(!k)continue;
      if(!st.M[k]||!st.M[k].m){st.M[k]=rec;stored=true;}
      else if(rec.tr&&!st.M[k].tr){st.M[k].tr=rec.tr;updatedTr=true;}
      if(hasLS&&!st._lsSaved[k])needLS=true;
    }
    if(stored||updatedTr||needLS){
      if(stored){
        st.SNAPS++;
        if(rec.snap==="idb"||rec.snap==="idb-get")st.IDB_SNAPS++;
        else if(rec.snap==="port")st.PORT_SNAPS++;
        else if(rec.snap==="dom"||rec.snap==="dom-fiber"||rec.snap==="dom-recovered")st.DOM_SNAPS++;
      }
      if(hasLS){
        st.saveRecLS(ks,rec);
        for(var li=0;li<ks.length;li++){if(ks[li])st._lsSaved[ks[li]]=1;}
      }
      if(stored||updatedTr)st.saveIdbRec(ks,rec);
      if(stored){
        var dup=false;
        for(var j=st.RING.length-1;j>=0&&j>=st.RING.length-20;j--){
          if((ks[0]&&st.RING[j].id===ks[0])||(rec.m&&st.RING[j].m===rec.m&&Date.now()-st.RING[j].ts<3000)){dup=true;break;}
        }
        if(!dup){
          st.RING.push({id:ks[0]||"",f:rec.f||"",d:rec.d||"",t:rec.t,m:rec.m,tr:rec.tr||"",c:rec.c||"",dir:rec.dir||"",ts:rec.ts||Date.now(),used:0});
          if(st.RING.length>st.RING_MAX)st.RING.shift();
        }
      }
      if((stored||updatedTr)&&!fromBC&&st._bc){
        try{st._bc.postMessage({k:"snap",keys:ks,rec:rec});}catch(e){}
      }
    }
    return stored;
  }catch(e){return false;}
};
st._broadcastHydrate=function(){
  try{
    if(typeof localStorage==="undefined"||!st._bc)return;
    var raw=localStorage.getItem("__zht_rec");
    if(!raw)return;
    var r=JSON.parse(raw);
    if(!r||typeof r!=="object")return;
    var ks=Object.keys(r);
    if(!ks.length)return;
    var pack={};
    var lim=Math.min(ks.length,400);
    for(var i=ks.length-lim;i<ks.length;i++){
      var k=ks[i],v=r[k];
      if(v&&v.m&&!st.isRecallText(v.m)&&!st.isTracedText(v.m))pack[k]=v;
    }
    st._bc.postMessage({k:"hydrate",map:pack,showRecall:st.isShowRecallEnabled()});
  }catch(e){}
};
st._workerShowRecall=true;
try{
  if(typeof BroadcastChannel!=="undefined"&&!st._bc){
    st._bc=new BroadcastChannel("__zht_fastrecall__");
    st._bc.onmessage=function(ev){
      try{
        var d=ev&&ev.data;
        if(!d)return;
        if(d.k==="snap"&&d.keys&&d.rec){
          if(st.indexRec(d.keys,d.rec,true))st.BC_HITS++;
          if(d.rec.d&&d.rec.m)st.recordTimeFromMsg({sendDttm:d.rec.d,conversationId:d.rec.c,dir:d.rec.dir},d.rec.m,d.rec.tr||"",0);
        }else if(d.k==="recovered"){
          if(d.keys&&d.text){
            st.indexRec(d.keys,{t:0,f:"",d:d.d||"",m:d.text,tr:d.tr||"",c:d.c||"",dir:d.dir||"",ts:Date.now(),snap:"bc-recovered"},true);
          }
          if(d.text){
            st.recordTimeFromMsg({sendDttm:d.d||Date.now(),conversationId:d.c||"",dir:d.dir||""},d.text,d.tr||"",1);
          }
          if(typeof st._onRecoveredDom==="function")st._onRecoveredDom();
        }else if(d.k==="need_hydrate"){
          st._broadcastHydrate();
        }else if(d.k==="hydrate"&&d.map){
          if(typeof d.showRecall==="boolean")st._workerShowRecall=d.showRecall;
          var mks=Object.keys(d.map);
          for(var hi=0;hi<mks.length;hi++){
            var hk=mks[hi],hv=d.map[hk];
            if(hv&&hv.m&&!st.M[hk]){st.M[hk]=hv;st.BC_HITS++;}
          }
        }
      }catch(e){}
    };
    if(typeof localStorage==="undefined"){
      try{st._bc.postMessage({k:"need_hydrate"});}catch(e){}
    }else{
      setTimeout(function(){st._broadcastHydrate();},300);
    }
  }
}catch(e){}
st.getAny=function(m){
  try{
    if(!m)return null;
    if(typeof m==="string"){
      var cands=[];
      st._pushKey(cands,m,"");
      st._pushKey(cands,m,"g:");
      st._pushKey(cands,m,"c:");
      for(var ci=0;ci<cands.length;ci++){
        var s1=st.M[cands[ci]];
        if(s1&&s1.m&&!st.isRecallText(s1.m)&&!st.isTracedText(s1.m))return s1;
      }
      var s2=st.get?st.get(m):null;
      if(s2&&s2.m&&!st.isRecallText(s2.m)&&!st.isTracedText(s2.m))return s2;
      var ls1=st.readRecLS(cands);
      if(ls1){st.M[m]=ls1;return ls1;}
      return null;
    }
    var ks=st.keys(m);
    for(var i=0;i<ks.length;i++){
      var v=st.M[ks[i]];
      if(v&&v.m&&!st.isRecallText(v.m)&&!st.isTracedText(v.m))return v;
    }
    if(st.get&&m.msgId){
      var g=st.get(m.msgId);
      if(g&&g.m&&!st.isRecallText(g.m)&&!st.isTracedText(g.m))return g;
    }
    var ls=st.readRecLS(ks);
    if(ls&&ls.m&&!st.isRecallText(ls.m)&&!st.isTracedText(ls.m)){
      for(var j=0;j<ks.length;j++){if(ks[j]&&!st.M[ks[j]])st.M[ks[j]]=ls;}
      return ls;
    }
    var byTs=st.findBySendDttmLS(m);
    if(byTs&&byTs.m)return byTs;
  }catch(e){}
  return null;
};
st.snap=function(m,tag){
  try{
    if(!m||typeof m!=="object")return;
    if(st.isRecallObj(m))return;
    var txt=st.plainText(m.message!==undefined?m.message:m,m.msgType);
    if(!txt||st.isRecallText(txt)||st.isTracedText(txt))return;
    var rec={
      t:(m.msgType!==undefined?m.msgType:0),
      f:String(m.fromUid||m.uidFrom||m.senderId||""),
      d:String(m.sendDttm||m.dTime||m.ts||""),
      m:txt,
      c:String(m.conversationId||m.convId||m.threadId||m.idTo||""),
      dir:(m.isMe===true||m.isSender===true)?"out":"",
      ts:Date.now(),
      snap:tag||"s"
    };
    var ks=st.keys(m);
    if(ks.length){
      st.indexRec(ks,rec,false);
    }else if(rec.f&&rec.f!=="0"){
      var cleaned=st.cleanUiText(txt);
      if(cleaned&&!st.isRecallText(cleaned)){
        st.RING.push({id:"",f:rec.f,d:rec.d,t:rec.t,m:cleaned,c:rec.c,dir:rec.dir,ts:rec.ts,used:0});
        if(st.RING.length>st.RING_MAX)st.RING.shift();
      }
    }
    if(rec.d&&rec.m)st.recordTimeFromMsg(m,rec.m,"",0);
  }catch(e){try{st.lsErr="snap:"+String(e);}catch(_){}}
};
// 100% 只读快照：绝不修改 Zalo 的任何 IndexedDB / MessagePort / Redux 原始对象，彻底杜绝对话框转圈卡死！
st.inspectPayload=function(val,tag,depth){
  try{
    var d=depth||0;
    if(!val||typeof val!=="object"||d>3)return;
    if(Array.isArray(val)){
      var lim=Math.min(val.length,32);
      for(var i=0;i<lim;i++)st.inspectPayload(val[i],tag,d+1);
      return;
    }
    if((val.msgId||val.cliMsgId||val.globalMsgId)&&(val.message!==undefined||val.content!==undefined||val.msgType!==undefined)){
      if(!st.isRecallObj(val))st.snap(val,tag);
      return;
    }
    if(d<3){
      if(val.data&&typeof val.data==="object")st.inspectPayload(val.data,tag,d+1);
      if(val.payload&&typeof val.payload==="object")st.inspectPayload(val.payload,tag,d+1);
      if(val.result&&typeof val.result==="object")st.inspectPayload(val.result,tag,d+1);
      if(val.msg&&typeof val.msg==="object")st.inspectPayload(val.msg,tag,d+1);
      if(val.message&&typeof val.message==="object"&&(val.message.msgId||val.message.cliMsgId))st.inspectPayload(val.message,tag,d+1);
      if(Array.isArray(val.messages))st.inspectPayload(val.messages,tag,d+1);
      if(Array.isArray(val.msgs))st.inspectPayload(val.msgs,tag,d+1);
      if(Array.isArray(val.items))st.inspectPayload(val.items,tag,d+1);
    }
  }catch(e){}
};
st.installIdbHook=function(){
  try{
    if(typeof IDBObjectStore!=="undefined"&&IDBObjectStore.prototype&&!IDBObjectStore.prototype.__zhFastRecallV10){
      IDBObjectStore.prototype.__zhFastRecallV10=1;
      var origPut=IDBObjectStore.prototype.put;
      var origAdd=IDBObjectStore.prototype.add;
      if(typeof origPut==="function"){
        IDBObjectStore.prototype.put=function(value){
          try{if(!(value&&value.__zhtOwn))st.inspectPayload(value,"idb",0);}catch(e){}
          return origPut.apply(this,arguments);
        };
      }
      if(typeof origAdd==="function"){
        IDBObjectStore.prototype.add=function(value){
          try{if(!(value&&value.__zhtOwn))st.inspectPayload(value,"idb",0);}catch(e){}
          return origAdd.apply(this,arguments);
        };
      }
    }
  }catch(e){}
};
st.installPortHook=function(){
  try{
    if(typeof MessagePort!=="undefined"&&MessagePort.prototype&&!MessagePort.prototype.__zhFastRecallV10){
      MessagePort.prototype.__zhFastRecallV10=1;
      var origPost=MessagePort.prototype.postMessage;
      if(typeof origPost==="function"){
        MessagePort.prototype.postMessage=function(data){
          try{st.inspectPayload(data,"port",0);}catch(e){}
          return origPost.apply(this,arguments);
        };
      }
    }
  }catch(e){}
};
st.installIdbHook();
st.installPortHook();
try{st.hydrateFromIdb();}catch(e){}
st.wrapPut=function(){
  try{
    if(st._putWrapped||typeof st.put!=="function")return;
    var origPut=st.put;
    st._putWrapped=1;
    st.put=function(m){
      try{
        if(m&&typeof m==="object"&&!st.isRecallObj(m)){
          st.snap(m,"put");
        }
      }catch(e){}
      return origPut.apply(this,arguments);
    };
  }catch(e){}
};
st.wrapPut();
try{setTimeout(function(){st.wrapPut();},0);setTimeout(function(){st.wrapPut();},500);}catch(e){}
try{
  if(Array.isArray(globalThis.__ZH_PRE_SNAP__)&&globalThis.__ZH_PRE_SNAP__.length){
    var pre=globalThis.__ZH_PRE_SNAP__.splice(0);
    for(var pi=0;pi<pre.length;pi++)st.snap(pre[pi],pre[pi].tag||"pre");
  }
}catch(e){}
globalThis.__ZH_SNAP__=function(m,tag){st.snap(m,tag);};
st.matchRing=function(m){
  try{
    var f=String((m&&(m.fromUid||m.uidFrom||m.senderId))||"");
    var cid=String((m&&(m.conversationId||m.convId||m.threadId))||"");
    var now=Date.now();
    for(var i=st.RING.length-1;i>=0;i--){
      var r=st.RING[i];
      if(r.used)continue;
      if(r.dir==="out")continue;
      if(now-r.ts>120000)continue;
      if(f&&r.f&&r.f!==f)continue;
      if(cid&&r.c&&r.c!==cid)continue;
      r.used=1;st.RING_HITS++;
      return {t:(r.t!==undefined?r.t:0),m:r.m,tr:r.tr||"",fromRing:1};
    }
  }catch(e){}
  return null;
};
st.scheduleRetry=function(m,tag,n){
  try{
    n=n||0;if(n>=2)return;
    var id=String((m&&(m.msgId||m.globalMsgId||m.cliMsgId))||"");
    if(!id)return;
    var key=tag+":"+id+":"+n;
    if(st.RETRIES[key])return;
    st.RETRIES[key]=1;
    var self=st;
    setTimeout(function(){self.recover(m,tag+"-r"+(n+1),n+1);},n===0?350:1200);
  }catch(e){}
};
st.readZaloCnConfig=function(){
  try{
    if(typeof localStorage==="undefined")return {};
    var raw=localStorage.getItem("zalocn-config")
      ||localStorage.getItem("zalocn_cfg")
      ||localStorage.getItem("zalocn_translate_cfg")
      ||localStorage.getItem("zalocn_config");
    if(raw){
      var cfg=JSON.parse(raw);
      if(cfg&&typeof cfg==="object")return cfg;
    }
  }catch(e){}
  return {};
};
st.isShowRecallEnabled=function(){
  try{
    if(typeof localStorage==="undefined")return st._workerShowRecall!==false;
    var cfg=st.readZaloCnConfig();
    if(cfg&&cfg.showRecall===false)return false;
    var flag=localStorage.getItem("__zht_show_recall");
    if(flag==="0"||flag==="false")return false;
  }catch(e){}
  return true;
};
st.getTargetLang=function(){
  var cfg=st.readZaloCnConfig();
  return String(cfg.incomingTarget||cfg.targetLang||"zh-hans");
};
st.isAutoTranslateEnabled=function(){
  var cfg=st.readZaloCnConfig();
  if(cfg.autoTranslate===false||cfg.enabled===false)return false;
  return true;
};
st.needsRecallTranslate=function(orig,target){
  try{
    if(!orig||orig.length<2||orig.length>2000)return false;
    if(/^\[(图片|语音|视频|贴纸|文件|链接)\]/.test(orig))return false;
    var visible=orig.replace(/\s/g,"");
    if(visible.length<2||/^[\d\W_]+$/.test(visible))return false;
    target=String(target||"zh-hans").toLowerCase();
    var cjkMatch=orig.match(/[\u4e00-\u9fff]/g);
    var cjk=cjkMatch?cjkMatch.length:0;
    if(target==="zh-hans"||target==="zh-hant"||target==="zh-cn"||target==="zh-tw"||target==="zh"){
      if((cjk/(visible.length||1))>=0.3)return false;
      return /[a-zA-Z\u00C0-\u024F\u1E00-\u1EFF\u0400-\u04FF\u3040-\u30FF\uAC00-\uD7AF\u0E00-\u0E7F]/.test(orig);
    }
    if(target==="en"){
      return /[\u4e00-\u9fff\u00C0-\u024F\u1E00-\u1EFF\u0400-\u04FF\u3040-\u30FF\uAC00-\uD7AF\u0E00-\u0E7F]/.test(orig);
    }
    if(target==="vi"){
      if(cjk>0)return true;
      return !/[àáâãèéêìíòóôõùúýỳỹỵựửữừứơớờởỡợảấầẩẫậắằẳẵặẹẻẽếềểễệỉịọỏốồổỗộớờởỡợụủứừửữựỳỵỷỹ]/i.test(orig);
    }
    return true;
  }catch(e){return false;}
};
st._tf=function(u,ms){
  try{
    if(typeof fetch!=="function")return Promise.reject(new Error("nofetch"));
    if(typeof AbortController==="undefined")return fetch(u);
    var c=new AbortController(),t=setTimeout(function(){try{c.abort();}catch(e){}},ms||3000);
    return fetch(u,{signal:c.signal}).then(function(r){clearTimeout(t);return r;},function(e){clearTimeout(t);throw e;});
  }catch(e){return Promise.reject(e);}
};
st.translateRecallText=function(orig,target,cb){
  try{
    if(!orig||typeof fetch!=="function"){if(cb)cb("");return;}
    target=String(target||"zh-hans");
    var ckey=target+"|"+orig;
    if(st._trCache[ckey]){if(cb)cb(st._trCache[ckey]);return;}
    if(st._trPending[ckey]){if(cb)st._trPending[ckey].push(cb);return;}
    st._trPending[ckey]=cb?[cb]:[];
    function finish(out){
      var list=st._trPending[ckey]||[];
      delete st._trPending[ckey];
      if(out&&out!==orig)st._trCache[ckey]=out;
      for(var i=0;i<list.length;i++){try{list[i](out||"");}catch(e){}}
    }
    function validOut(out){
      if(!out)return false;
      var t=String(out).trim();
      if(!t||t.toLowerCase()===orig.toLowerCase())return false;
      if(target.toLowerCase().indexOf("zh")===0&&!/[\u4e00-\u9fff]/.test(t))return false;
      return true;
    }
    function tryMyMemory(){
      try{
        var src=/[\u4e00-\u9fff]/.test(orig)?"zh-CN":(/[àáâãèéêìíòóôõùúýỳỹỵựửữừứơớờởỡợảấầẩẫậắằẳẵặẹẻẽếềểễệỉịọỏốồổỗộớờởỡợụủứừửữựỳỵỷỹ]/i.test(orig)?"vi":"en");
        var tgt=target==="zh-hans"?"zh-CN":(target==="zh-hant"?"zh-TW":target);
        if(src.toLowerCase()===tgt.toLowerCase()){finish("");return;}
        var url="https://api.mymemory.translated.net/get?q="+encodeURIComponent(orig)+"&langpair="+encodeURIComponent(src+"|"+tgt);
        st._tf(url,4000).then(function(r){return r.ok?r.json():null;}).then(function(j){
          var out=j&&j.responseData&&j.responseData.translatedText?String(j.responseData.translatedText).trim():"";
          if(out&&out.indexOf("MYMEMORY WARNING")<0&&validOut(out))finish(out);
          else finish("");
        }).catch(function(){finish("");});
      }catch(e){finish("");}
    }
    var tl=target==="zh-hans"?"zh-CN":(target==="zh-hant"?"zh-TW":target);
    var gurl="https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl="+encodeURIComponent(tl)+"&dt=t&q="+encodeURIComponent(orig);
    st._tf(gurl,2500).then(function(r){return r.ok?r.json():null;}).then(function(j){
      var out="";
      try{if(j&&Array.isArray(j[0]))out=j[0].map(function(x){return x&&x[0]?x[0]:"";}).join("").trim();}catch(e){}
      if(validOut(out))finish(out);
      else tryMyMemory();
    }).catch(function(){tryMyMemory();});
  }catch(e){if(cb)cb("");}
};
// Layer 2b：修复嵌套 ID 误杀 + 双向键收集 + 终极“消息被召回”叶子发现器 + 零重复翻译
st.installDomGuard=function(){
  try{
    if(typeof window==="undefined"||typeof document==="undefined")return;
    if(window.__ZH_DOM_GUARD_V10__)return;
    window.__ZH_DOM_GUARD_V10__=1;
    var nodePrevText=typeof WeakMap!=="undefined"?new WeakMap():null;
    var nodePrevTrans=typeof WeakMap!=="undefined"?new WeakMap():null;
    var textByKey=Object.create(null);
    var transByKey=Object.create(null);

    var SKIP_CLS=/zalocn-(?:trans|recall|undo)|zh-trans|reaction|react-|emoji-(?:list|picker|bar)|popover|tooltip|context-menu|action-bar|msg-action|message-action|hover-menu|quick-react/i;
    var TR_PREFIX_RE=/^译文(?:\s*[·•\-—]?\s*[^\n:：]{0,16})?\s*[:：]/;
    var TR_INLINE_RE=/译文(?:\s*[·•\-—]?\s*[^\n:：]{0,16})?\s*[:：]/;
    // 严格区分主消息容器（[data-qId] / message-frame_*）与内部子 ID（#bb_msg_id_* / #mtc-*），彻底杜绝自杀误判！
    var PRIMARY_MSG_SEL="[data-qId],[data-qid],[id^='message-frame_']";
    var INNER_ID_SEL="[id^='bb_msg_id_'],[id^='mtc-']";
    var UNDO_SEL="[data-id*='Undo'],[data-id*='undo'],.card--undo,[class*='card--undo'],[class*='msg-undo'],[class*='message-undo']";
    var COMBINED_SEL=PRIMARY_MSG_SEL+","+INNER_ID_SEL+","+UNDO_SEL;

    function collectCleanText(root){
      var parts=[];
      function walk(node){
        if(!node)return;
        if(node.nodeType===3){
          var v=node.nodeValue;
          if(v)parts.push(v);
          return;
        }
        if(node.nodeType!==1)return;
        var tag=node.tagName?String(node.tagName).toUpperCase():"";
        if(tag==="SCRIPT"||tag==="STYLE"||tag==="SVG"||tag==="BUTTON")return;
        var cls=typeof node.className==="string"?node.className:"";
        if(cls&&SKIP_CLS.test(cls))return;
        var role=node.getAttribute&&node.getAttribute("role");
        if(role==="menu"||role==="tooltip"||role==="toolbar")return;
        if(tag==="BR"){parts.push("\n");return;}
        var isBlock=(tag==="DIV"||tag==="P"||tag==="LI"||tag==="SECTION"||tag==="ARTICLE")
          ||!!(cls&&/(?:^|[-_\s])(time|date|status|meta|sender|name|undo|recall|card-)/i.test(cls))
          ||(tag==="SPAN"&&node.childNodes&&node.childNodes.length<=1&&/^\s*\d{1,2}:\d{2}(?:\s*(?:AM|PM))?\s*$/i.test(String(node.textContent||"")));
        if(isBlock&&parts.length)parts.push("\n");
        var ch=node.childNodes;
        if(ch&&ch.length){
          for(var i=0;i<ch.length;i++)walk(ch[i]);
        }else if(typeof node.textContent==="string"&&node.textContent){
          parts.push(node.textContent);
        }
        if(isBlock)parts.push("\n");
      }
      walk(root);
      return parts.join("");
    }

    function getConvTitle(){
      try{
        var el=document.querySelector(".header-title")
          ||document.querySelector("[data-id='txt_Main_ChatName']")
          ||document.querySelector(".main-title-container .title")
          ||document.querySelector("#header .header-title")
          ||document.querySelector("#header .title")
          ||document.querySelector(".header-info .truncate");
        var t=el?String(el.innerText||el.textContent||"").trim():"";
        if(t){
          var clean=t.split(/\r?\n/)[0].trim().slice(0,48);
          if(clean){st.LAST_CONV=clean;return clean;}
        }
        var inp=document.querySelector("[placeholder*='发送消息到'],[placeholder*='Message '],[placeholder*='tin nhắn tới'],[data-placeholder*='发送消息到'],[data-placeholder*='Message '],[data-placeholder*='tin nhắn tới']");
        if(inp){
          var ph=String((inp.getAttribute&&(inp.getAttribute("placeholder")||inp.getAttribute("data-placeholder")))||"");
          var pm=ph.match(/(?:发送消息到|Message\s+|tin nhắn tới)\s*(.+)$/i);
          if(pm&&pm[1]){
            var c2=pm[1].trim().slice(0,48);
            if(c2){st.LAST_CONV=c2;return c2;}
          }
        }
      }catch(e){}
      return st.LAST_CONV||"_";
    }
    st._getConvTitle=getConvTitle;

    function convKeysOf(fmsg){
      var out=[];
      var cid=fmsg&&String(fmsg.conversationId||fmsg.convId||fmsg.threadId||"");
      if(cid&&cid!=="0")out.push("cid:"+cid);
      var title=getConvTitle();
      if(title&&title!=="_"&&out.indexOf(title)<0)out.push(title);
      if(!out.length)out.push("_");
      return out;
    }

    function formatHmFromMs(ms){
      return st.formatHm(ms);
    }

    function extractHmFromText(raw){
      var lines=String(raw||"").split(/\r?\n/).map(function(x){return x.trim();}).filter(Boolean);
      for(var i=lines.length-1;i>=0;i--){
        var m=lines[i].match(/^(\d{1,2}:\d{2})(?:\s*(?:AM|PM|今天|昨天|Today|Yesterday))?$/i);
        if(m)return m[1];
      }
      for(var j=lines.length-1;j>=0;j--){
        var m2=lines[j].match(/(?:^|\s|[^\d:])(\d{1,2}:\d{2})(?:\s*(?:AM|PM))?$/i);
        if(m2)return m2[1];
      }
      return "";
    }

    function extractBubbleTime(item,fmsg){
      try{
        var hm1=extractHmFromText(collectCleanText(item));
        if(hm1)return hm1;
        if(fmsg){
          var hm2=formatHmFromMs(fmsg.sendDttm||fmsg.dTime||fmsg.ts);
          if(hm2)return hm2;
        }
        // 连续同组气泡无时钟时，检查紧邻的兄弟气泡或上方日期分隔条（如 "08:56 今天"）
        var sib=item&&item.nextElementSibling;
        for(var s=0;s<2&&sib;s++,sib=sib.nextElementSibling){
          var stxt=String(sib.textContent||"").trim();
          if(stxt&&stxt.length<=160){
            var hm3=extractHmFromText(collectCleanText(sib));
            if(hm3)return hm3;
          }
        }
        var prev=item&&item.previousElementSibling;
        for(var p=0;p<3&&prev;p++,prev=prev.previousElementSibling){
          var ptxt=String(prev.textContent||"").trim();
          if(ptxt&&ptxt.length<=40){
            var dm=ptxt.match(/\b(\d{1,2}:\d{2})\b/);
            if(dm)return dm[1];
          }
        }
      }catch(e){}
      return "";
    }

    var LIST_WRAP_RE=/(?:^|[\s_-])(?:messageView|messageViewScroll|message-view__list|message-view__scroll|virtual-list|chat-list|scroll-container)(?:$|[\s_-])/i;

    function isMultiMessageWrapper(el){
      try{
        if(!el||el.nodeType!==1)return true;
        if(!el.querySelectorAll)return false;
        var qids=el.querySelectorAll("[data-qId],[data-qid]");
        if(qids&&qids.length>1)return true;
        var frames=el.querySelectorAll("[id^='message-frame_']");
        if(frames&&frames.length>1)return true;
        if(el.matches&&el.matches(PRIMARY_MSG_SEL)){
          // 主消息容器自身只按子主容器数量判断，不被内部嵌套 .card 误杀！
          return false;
        }
        var prims=el.querySelectorAll(PRIMARY_MSG_SEL);
        if(prims&&prims.length>1){
          if(!(frames&&frames.length===1&&qids&&qids.length===1&&frames[0].contains&&frames[0].contains(qids[0])))return true;
        }
        var bbs=el.querySelectorAll("[id^='bb_msg_id_']");
        if(bbs&&bbs.length>1)return true;
        var cards=el.querySelectorAll(".card");
        if(cards&&cards.length>1)return true;
        return false;
      }catch(e){return false;}
    }

    function normalizeBubbleNode(el){
      try{
        if(!el||el.nodeType!==1||el===document.body||el===document.documentElement)return null;
        var selfId=String(el.id||"");
        var selfCls=typeof el.className==="string"?el.className:"";
        if(LIST_WRAP_RE.test(selfId+" "+selfCls)&&!(el.matches&&el.matches(PRIMARY_MSG_SEL)))return null;
        // 1. el 本身是主消息容器（[data-qId] / message-frame_*），允许内部含单个子 [data-qId]
        if(el.matches&&el.matches(PRIMARY_MSG_SEL)){
          var outerFrame=el.parentElement&&el.parentElement.closest?el.parentElement.closest("[id^='message-frame_']"):null;
          if(outerFrame&&!isMultiMessageWrapper(outerFrame))return outerFrame;
          if(isMultiMessageWrapper(el))return null;
          return el;
        }
        // 2. el 在主消息容器内部（如 #bb_msg_id_* / #mtc-* / .card--undo / span）-> 提升到最外层单条主消息容器
        var primAnc=el.parentElement&&el.parentElement.closest?el.parentElement.closest(PRIMARY_MSG_SEL):null;
        if(primAnc){
          var outerFrame2=primAnc.parentElement&&primAnc.parentElement.closest?primAnc.parentElement.closest("[id^='message-frame_']"):null;
          if(outerFrame2&&!isMultiMessageWrapper(outerFrame2))return outerFrame2;
          if(!isMultiMessageWrapper(primAnc))return primAnc;
        }
        // 3. 无主消息容器（切对话后重载的历史撤回气泡无 data-qId / message-frame_*）-> 穿透无类名包装 div 向上找最多 5 层
        var bbAnc=el.closest?el.closest("[id^='bb_msg_id_']"):null;
        var best=(bbAnc&&!isMultiMessageWrapper(bbAnc))?bbAnc:el;
        var cur=best;
        for(var up=0;up<5&&cur&&cur.parentElement;up++){
          var p=cur.parentElement;
          if(p===document.body||p===document.documentElement||isMultiMessageWrapper(p))break;
          var pid=String(p.id||"");
          var pcls=typeof p.className==="string"?p.className:"";
          if(LIST_WRAP_RE.test(pid+" "+pcls))break;
          var ptxt=String(p.textContent||"").trim();
          if(ptxt.length>260)break;
          if(/chat-item|message-item|chat-message|msg-item|message-view__item|card|bubble|undo/i.test(pcls)||(/\b\d{1,2}:\d{2}\b/.test(ptxt)&&ptxt.length<=120)){
            best=p;
          }
          cur=p;
        }
        if(best.tagName&&String(best.tagName).toUpperCase()==="SPAN"&&best.parentElement&&best.parentElement!==document.body&&!isMultiMessageWrapper(best.parentElement)){
          var bp=best.parentElement;
          var bpid=String(bp.id||"");
          var bpcls=typeof bp.className==="string"?bp.className:"";
          if(!LIST_WRAP_RE.test(bpid+" "+bpcls))best=bp;
        }
        if(isMultiMessageWrapper(best))return null;
        return best;
      }catch(e){return null;}
    }

    function looksLikeMsgObj(o){
      return !!(o&&typeof o==="object"&&!Array.isArray(o)&&(o.msgId||o.cliMsgId||o.globalMsgId||o.originMsgId||o.realMsgId||o.clientId||(o.sendDttm&&o.msgType!==undefined)));
    }

    function findFiberMsg(el){
      try{
        var cur=el;
        var prefKeys=["message","msg","messageData","msgData","msgItem","messageObj","cMessage","undoMsg","item","data","model","info"];
        for(var up=0;up<10&&cur;up++){
          var ks=Object.keys(cur);
          for(var i=0;i<ks.length;i++){
            var k=ks[i];
            if(k.indexOf("__reactFiber$")===0||k.indexOf("__reactProps$")===0||k.indexOf("__reactInternalInstance$")===0){
              var f=cur[k];
              for(var hop=0;hop<24&&f;hop++){
                var p=f.memoizedProps||f.pendingProps||f;
                if(p&&typeof p==="object"){
                  if(looksLikeMsgObj(p))return p;
                  for(var ri=0;ri<prefKeys.length;ri++){
                    var rv=p[prefKeys[ri]];
                    if(looksLikeMsgObj(rv))return rv;
                  }
                  var pks=Object.keys(p);
                  for(var pi=0;pi<pks.length&&pi<30;pi++){
                    var v=p[pks[pi]];
                    if(looksLikeMsgObj(v))return v;
                  }
                }
                var ms=f.memoizedState;
                for(var si=0;si<6&&ms&&typeof ms==="object";si++){
                  if(looksLikeMsgObj(ms.memoizedState))return ms.memoizedState;
                  ms=ms.next;
                }
                f=f.return;
              }
            }
          }
          cur=cur.parentElement;
        }
      }catch(e){}
      return null;
    }

    // 上下双向收集同一条消息气泡上的全部 ID（data-qId / message-frame_* / bb_msg_id_* / mtc-*）
    function domKeysOf(el){
      var out=[];
      try{
        function readAttrKeys(node){
          if(!node||node.nodeType!==1)return;
          var qid=node.getAttribute&&(node.getAttribute("data-qId")||node.getAttribute("data-qid"));
          if(qid)st._pushKey(out,qid,"");
          var rawId=node.id||"";
          if(rawId){
            var stripped=rawId.replace(/^message-frame_/,"").replace(/^bb_msg_id_/,"").replace(/^mtc-/,"");
            if(stripped&&stripped!==rawId)st._pushKey(out,stripped,"");
            if(/^\d{6,}/.test(rawId))st._pushKey(out,rawId,"");
          }
          var did=node.getAttribute&&(node.getAttribute("data-id")||node.getAttribute("data-msg-id"));
          if(did&&!/^div_/i.test(did))st._pushKey(out,did,"");
        }
        var cur=el;
        for(var up=0;up<4&&cur;up++){
          readAttrKeys(cur);
          cur=cur.parentElement;
        }
        if(el&&el.querySelectorAll){
          var subs=el.querySelectorAll("[data-qId],[data-qid],[id^='bb_msg_id_'],[id^='mtc-'],[data-msg-id]");
          for(var si=0;si<subs.length&&si<12;si++)readAttrKeys(subs[si]);
        }
      }catch(e){}
      return out;
    }

    function isOutgoing(item,fmsg){
      try{
        if(fmsg&&(fmsg.isMe===true||fmsg.isSender===true))return true;
        if(fmsg&&(fmsg.isMe===false||fmsg.isSender===false))return false;
        var el=item;
        for(var i=0;i<5&&el;i++,el=el.parentElement){
          if(!el.classList)continue;
          if(el.classList.contains("to-me"))return false;
          if(el.classList.contains("me")||el.classList.contains("not-me")||el.classList.contains("is-me")||el.classList.contains("own"))return true;
          var did=el.getAttribute&&el.getAttribute("data-id");
          if(did&&/SentMsg/i.test(did))return true;
          if(did&&/ReceivedMsg/i.test(did))return false;
        }
      }catch(e){}
      return false;
    }

    function extractBubbleText(item){
      try{
        var cand=item.querySelector&&(
          item.querySelector(".msg-content")
          ||item.querySelector(".card-content")
          ||item.querySelector(".message-text")
          ||item.querySelector("[class*='message-text']")
          ||item.querySelector("[data-component='message-text-content']")
          ||item.querySelector(".card--undo")
          ||item.querySelector(".card")
        );
        var raw=cand?collectCleanText(cand):"";
        if(!st.cleanUiText(raw))raw=collectCleanText(item);
        return st.cleanUiText(raw);
      }catch(e){return "";}
    }

    function isExternalTransEl(el){
      try{
        if(!el||el.nodeType!==1)return false;
        if(el.classList&&(el.classList.contains("zalocn-recall-box")||el.classList.contains("zalocn-recall-tr")))return false;
        if(el.closest&&el.closest(".zalocn-recall-box,.zalocn-recall-tr"))return false;
        var dz=el.getAttribute&&el.getAttribute("data-zalocn");
        if(dz==="fail")return false;
        var cls=typeof el.className==="string"?el.className:"";
        if(cls&&/(?:zalocn-(?:trans|tr|recall-trans|undo-trans)|zh-trans)/i.test(cls))return true;
        if(dz||el.getAttribute&&el.getAttribute("data-zalocn-trans"))return true;
        var tag=el.tagName?String(el.tagName).toUpperCase():"";
        if(tag==="DIV"||tag==="P"||tag==="SPAN"){
          if(el.querySelector&&el.querySelector(PRIMARY_MSG_SEL))return false;
          var txt=String(el.textContent||"").trim();
          if(txt&&txt.length<=1500&&TR_PREFIX_RE.test(txt)&&!st.isTracedText(txt))return true;
        }
      }catch(e){}
      return false;
    }

    function findExternalTransEl(root){
      try{
        if(!root||!root.querySelectorAll)return null;
        var fast=root.querySelectorAll(".zalocn-trans-box,[class*='zalocn-trans'],[class*='zalocn-recall-trans'],[data-zalocn],[data-zalocn-trans]");
        for(var i=0;i<fast.length;i++){
          if(isExternalTransEl(fast[i]))return fast[i];
        }
        var divs=root.querySelectorAll("div,p,span");
        var lim=Math.min(divs.length,80);
        for(var j=0;j<lim;j++){
          if(isExternalTransEl(divs[j]))return divs[j];
        }
      }catch(e){}
      return null;
    }

    function extractExistingTrans(item){
      try{
        var tb=findExternalTransEl(item);
        if(!tb)return "";
        var divs=tb.querySelectorAll&&tb.querySelectorAll("div");
        if(divs&&divs.length>=2){
          var d1=(divs[1].innerText||divs[1].textContent||"").trim();
          if(d1)return d1;
        }
        var t=(tb.innerText||tb.textContent||"").trim();
        return t.replace(/^译文(?:\s*[·•\-—]?\s*[^\n:：]{0,16})?\s*[:：]\s*/,"").trim();
      }catch(e){return "";}
    }

    function insertAfterBubble(item,el){
      var anchor=(item.querySelector&&(item.querySelector(".card")||item.querySelector(".msg-content")))||item;
      if(anchor&&anchor!==item&&anchor.parentNode){
        anchor.parentNode.insertBefore(el,anchor.nextSibling);
      }else{
        item.appendChild(el);
      }
    }

    function listRoot(){
      // 与 zalocn-translate.js 一致：优先匹配消息列表内部容器，避免被底部工具栏/输入框节点淹没
      var r=document.querySelector(".message-view__list")
        ||document.querySelector(".message-view__scroll__inner")
        ||document.querySelector("#messageViewScroll")
        ||document.querySelector("#messageView")
        ||document.body;
      return r||document.body;
    }

    function collectSameMinuteContext(item,hm){
      var idx=0,visibleNormal=Object.create(null),visibleRecalls=Object.create(null);
      try{
        var root=listRoot();
        if(!root||!root.querySelectorAll)return {idx:0,visibleNormal:visibleNormal,visibleRecalls:visibleRecalls};
        var rawNodes=root.querySelectorAll(COMBINED_SEL);
        var seen=[];
        for(var i=0;i<rawNodes.length;i++){
          var b=normalizeBubbleNode(rawNodes[i]);
          if(!b||seen.indexOf(b)>=0)continue;
          seen.push(b);
          var bt=extractBubbleText(b);
          if(!bt)continue;
          if(st.isTracedText(bt)){
            var origTr=st.extractTracedOriginal(bt);
            if(origTr)visibleRecalls[origTr]=1;
            continue;
          }
          var existingBox=b.querySelector&&b.querySelector(".zalocn-recall-box");
          if(existingBox){
            var boxOrig=st.extractTracedOriginal(existingBox.textContent||"");
            if(boxOrig)visibleRecalls[boxOrig]=1;
          }
          if(st.isRecallText(bt)){
            if(hm&&extractBubbleTime(b,findFiberMsg(b))===hm){
              if(b===item)return {idx:idx,visibleNormal:visibleNormal,visibleRecalls:visibleRecalls};
              idx++;
            }
          }else{
            // 无论该正常消息自身是否打印时钟（如连续同组首条消息），只要当前可见就排除出撤回候选！
            visibleNormal[bt]=1;
          }
        }
      }catch(e){}
      return {idx:idx,visibleNormal:visibleNormal,visibleRecalls:visibleRecalls};
    }

    function shiftHm(hm,deltaMin){
      try{
        var m=String(hm||"").match(/^(\d{1,2}):(\d{2})$/);
        if(!m)return "";
        var mins=(parseInt(m[1],10)*60+parseInt(m[2],10)+deltaMin+1440)%1440;
        return ("0"+Math.floor(mins/60)).slice(-2)+":"+("0"+(mins%60)).slice(-2);
      }catch(e){return "";}
    }

    function matchConvConfirmedFallback(cks,ctx){
      try{
        if(typeof localStorage==="undefined")return null;
        var realCks=(cks||[]).filter(function(k){return k&&k!=="_";});
        if(!realCks.length)return null;
        var map=JSON.parse(localStorage.getItem("__zht_rec_time")||"{}");
        var keys=Object.keys(map);
        var cands=[];
        for(var i=0;i<keys.length;i++){
          var bk=keys[i];
          var matched=false;
          for(var ci=0;ci<realCks.length;ci++){
            if(bk.indexOf(realCks[ci]+"|")===0){matched=true;break;}
          }
          if(!matched)continue;
          var arr=map[bk];
          if(!Array.isArray(arr))continue;
          for(var j=0;j<arr.length;j++){
            var it=arr[j];
            if(it&&it.confirmed&&it.m&&!ctx.visibleNormal[it.m]&&!ctx.visibleRecalls[it.m]){
              cands.push(it);
            }
          }
        }
        if(!cands.length)return null;
        cands.sort(function(a,b){return (b.ts||0)-(a.ts||0);});
        st.TIME_HITS++;
        return {m:cands[0].m,tr:cands[0].tr||""};
      }catch(e){return null;}
    }

    function matchTimeBucket(item,fmsg,hm,dir){
      try{
        var cks=convKeysOf(fmsg);
        var ctx=collectSameMinuteContext(item,hm);
        if(!hm)return matchConvConfirmedFallback(cks,ctx);
        function tryHm(targetHm,onlyConfirmed){
          if(!targetHm)return null;
          var list=st.readTimeBucket(cks,targetHm);
          if((!list||!list.length)&&cks.indexOf("_")<0){
            list=st.readTimeBucket(["_"],targetHm);
          }
          if(!list||!list.length)return null;
          function pickFrom(strictDir){
            var confirmed=[];
            for(var i=0;i<list.length;i++){
              var it=list[i];
              if(!it||!it.confirmed||!it.m)continue;
              if(strictDir&&dir&&it.dir&&it.dir!==dir)continue;
              confirmed.push(it);
            }
            if(confirmed.length){
              var pick=confirmed[ctx.idx]||confirmed[confirmed.length-1];
              if(pick&&pick.m){st.TIME_HITS++;return {m:pick.m,tr:pick.tr||""};}
            }
            if(onlyConfirmed)return null;
            var missing=[];
            for(var j=0;j<list.length;j++){
              var it2=list[j];
              if(!it2||!it2.m)continue;
              if(strictDir&&dir&&it2.dir&&it2.dir!==dir)continue;
              if(!ctx.visibleNormal[it2.m])missing.push(it2);
            }
            if(missing.length){
              var pick2=missing[ctx.idx]||missing[missing.length-1];
              if(pick2&&pick2.m){st.TIME_HITS++;return {m:pick2.m,tr:pick2.tr||""};}
            }
            return null;
          }
          return pickFrom(true)||pickFrom(false);
        }
        return tryHm(hm,false)||tryHm(shiftHm(hm,-1),true)||tryHm(shiftHm(hm,1),true);
      }catch(e){}
      return null;
    }

    function persistResolvedRecall(item,fmsg,dkeys,orig,trans){
      try{
        var cleanOrig=st.isTracedText(orig)?st.extractTracedOriginal(orig):st.cleanUiText(orig);
        cleanOrig=cleanOrig.replace(/^原文[:：]\s*/,"").trim();
        if(!cleanOrig||st.isRecallText(cleanOrig)||st.isTracedText(cleanOrig))return;
        var allKeys=(dkeys||[]).slice();
        if(fmsg){
          var fks=st.keys(fmsg);
          for(var i=0;i<fks.length;i++){if(allKeys.indexOf(fks[i])<0)allKeys.push(fks[i]);}
        }
        var dir=isOutgoing(item,fmsg)?"out":"in";
        if(allKeys.length){
          st.indexRec(allKeys,{t:0,f:String((fmsg&&(fmsg.fromUid||fmsg.uidFrom))||""),d:String((fmsg&&(fmsg.sendDttm||fmsg.dTime))||""),m:cleanOrig,tr:trans||"",c:String((fmsg&&(fmsg.conversationId||fmsg.convId))||""),dir:dir,ts:Date.now(),snap:"dom-recovered"},false);
          for(var di=0;di<allKeys.length;di++){
            textByKey[allKeys[di]]=cleanOrig;
            if(trans)transByKey[allKeys[di]]=trans;
          }
        }
        var hm=extractBubbleTime(item,fmsg)||st.formatHm(Date.now());
        if(hm){
          var cks=convKeysOf(fmsg);
          if(cks.indexOf("_")<0)cks.push("_");
          var entry={m:cleanOrig,tr:trans||"",dir:dir,confirmed:1,ts:Date.now()};
          st.saveTimeBucket(cks,hm,entry);
          st.saveIdbTime(cks,hm,entry);
        }
      }catch(e){}
    }

    function hasValidTransBox(item){
      try{
        if(!item)return false;
        if(findExternalTransEl(item))return true;
        var p=item.parentNode;
        if(p&&p.childNodes&&!isMultiMessageWrapper(p)){
          for(var j=0;j<p.childNodes.length;j++){
            var ch=p.childNodes[j];
            if(ch&&ch!==item&&isExternalTransEl(ch))return true;
          }
        }
      }catch(e){}
      return false;
    }

    function dedupeTranslations(item){
      try{
        if(!item||!item.querySelectorAll)return;
        var hasTrans=hasValidTransBox(item);
        var trs=[];
        var inner=item.querySelectorAll(".zalocn-recall-tr");
        for(var k=0;k<inner.length;k++)trs.push(inner[k]);
        var p=item.parentNode;
        if(p&&p.childNodes&&!isMultiMessageWrapper(p)){
          for(var s=0;s<p.childNodes.length;s++){
            var ch=p.childNodes[s];
            if(ch&&ch.nodeType===1&&ch.classList&&ch.classList.contains("zalocn-recall-tr")&&trs.indexOf(ch)<0)trs.push(ch);
          }
        }
        if(hasTrans){
          for(var i=0;i<trs.length;i++){
            if(trs[i]&&trs[i].parentNode)trs[i].parentNode.removeChild(trs[i]);
          }
        }else if(trs.length>1){
          for(var j=1;j<trs.length;j++){
            if(trs[j]&&trs[j].parentNode)trs[j].parentNode.removeChild(trs[j]);
          }
        }
      }catch(e){}
    }

    function attachBoxTranslation(box,item,fmsg,dkeys,orig){
      try{
        if(!box||!st.isAutoTranslateEnabled())return;
        if(hasValidTransBox(item)||(box.querySelector&&box.querySelector(".zalocn-recall-tr")))return;
        var target=st.getTargetLang();
        if(!st.needsRecallTranslate(orig,target))return;
        setTimeout(function(){
          if(!box.isConnected||!item.isConnected)return;
          if(hasValidTransBox(item)||(box.querySelector&&box.querySelector(".zalocn-recall-tr"))){
            dedupeTranslations(item);
            return;
          }
          if(item.setAttribute)item.setAttribute("data-zalocn-done","1");
          st.translateRecallText(orig,target,function(out){
            try{
              if(!out)return;
              persistResolvedRecall(item,fmsg,dkeys,orig,out);
              if(!box.isConnected||!item.isConnected)return;
              if(hasValidTransBox(item)||(box.querySelector&&box.querySelector(".zalocn-recall-tr"))){
                dedupeTranslations(item);
                return;
              }
              var trEl=document.createElement("div");
              trEl.className="zalocn-recall-tr";
              trEl.textContent="译文: "+out;
              trEl.style.cssText="margin-top:4px;padding-top:4px;border-top:1px dashed #e5e7eb;color:#1d4ed8;";
              box.appendChild(trEl);
              if(item.setAttribute)item.setAttribute("data-zalocn-done","1");
              st.TR_PATCHED++;
              dedupeTranslations(item);
            }catch(e){}
          });
        },700);
      }catch(e){}
    }

    function ensureNativeTracedTranslation(item,rawTxt,fmsg,dkeys){
      try{
        if(!item||!item.isConnected)return;
        dedupeTranslations(item);
        var orig=st.extractTracedOriginal(rawTxt);
        var existingTr=extractExistingTrans(item);
        if(orig){
          persistResolvedRecall(item,fmsg,dkeys,orig,existingTr);
        }
        if(!st.isAutoTranslateEnabled())return;
        if(item.getAttribute&&item.getAttribute("data-zh-recall-tr"))return;
        if(hasValidTransBox(item)||(item.querySelector&&(item.querySelector(".zalocn-recall-tr")||item.querySelector(".zalocn-recall-box"))))return;
        if(TR_INLINE_RE.test(rawTxt))return;
        var cfg=st.readZaloCnConfig();
        if(isOutgoing(item,fmsg)&&cfg.translateOwn===false)return;
        var target=st.getTargetLang();
        if(!orig||!st.needsRecallTranslate(orig,target)){
          if(item.setAttribute)item.setAttribute("data-zh-recall-tr","skip");
          return;
        }
        if(item.setAttribute)item.setAttribute("data-zh-recall-tr","waiting");
        setTimeout(function(){
          try{
            if(!item.isConnected)return;
            if(hasValidTransBox(item)||(item.querySelector&&item.querySelector(".zalocn-recall-tr"))){
              if(item.setAttribute)item.setAttribute("data-zh-recall-tr","delegated");
              dedupeTranslations(item);
              return;
            }
            var preTr=(nodePrevTrans&&nodePrevTrans.get(item))||"";
            if(!preTr&&fmsg){var r1=st.getAny(fmsg);if(r1&&r1.tr)preTr=r1.tr;}
            if(!preTr&&dkeys){
              for(var i=0;i<dkeys.length;i++){
                if(transByKey[dkeys[i]]){preTr=transByKey[dkeys[i]];break;}
              }
            }
            function renderTrNode(trText){
              try{
                if(!trText)return;
                persistResolvedRecall(item,fmsg,dkeys,orig,trText);
                if(!item.isConnected)return;
                if(hasValidTransBox(item)||(item.querySelector&&item.querySelector(".zalocn-recall-tr"))){
                  dedupeTranslations(item);
                  return;
                }
                var trBox=document.createElement("div");
                trBox.className="zalocn-recall-tr";
                trBox.setAttribute("data-zalocn-recall-tr","1");
                trBox.style.cssText="margin:5px 0 2px 0;padding:6px 10px;border:1px solid #dbeafe;border-left:3px solid #2563eb;border-radius:8px;background:#f8fafc;font-size:13px;line-height:1.55;color:#1e3a8a;white-space:pre-wrap;word-break:break-word;max-width:100%;";
                trBox.textContent="译文: "+trText;
                insertAfterBubble(item,trBox);
                if(item.setAttribute){
                  item.setAttribute("data-zh-recall-tr","1");
                  item.setAttribute("data-zalocn-done","1");
                }
                st.TR_PATCHED++;
                dedupeTranslations(item);
              }catch(e){}
            }
            if(preTr){renderTrNode(preTr);return;}
            if(item.setAttribute)item.setAttribute("data-zh-recall-tr","pending");
            st.translateRecallText(orig,target,function(out){
              if(out){renderTrNode(out);}
              else if(item.setAttribute){item.setAttribute("data-zh-recall-tr","fail");}
            });
          }catch(e){}
        },1500);
      }catch(e){}
    }

    function renderRecallBox(item,fmsg,dkeys,orig,trans){
      try{
        if(!item||!item.isConnected||isMultiMessageWrapper(item))return;
        if(item.querySelector&&item.querySelector(".zalocn-recall-box")){dedupeTranslations(item);return;}
        var cleanOrig=st.isTracedText(orig)?st.extractTracedOriginal(orig):st.cleanUiText(orig);
        cleanOrig=cleanOrig.replace(/^原文[:：]\s*/,"").trim();
        if(!cleanOrig)return;
        var existingText=collectCleanText(item);
        if(st.isTracedText(existingText)){
          ensureNativeTracedTranslation(item,existingText,fmsg,dkeys);
          return;
        }
        persistResolvedRecall(item,fmsg,dkeys,cleanOrig,trans);

        var box=document.createElement("div");
        box.className="zalocn-recall-box";
        box.setAttribute("data-zalocn-recall","1");
        box.style.cssText="display:block;box-sizing:border-box;margin:6px 0 2px 0;padding:7px 10px;border:1px solid #f59e0b66;border-left:3px solid #f59e0b;border-radius:8px;background:#fefce8;font-size:13px;line-height:1.55;color:#1f2937;white-space:pre-wrap;word-break:break-word;max-width:100%;";
        var head=document.createElement("div");
        head.textContent="【已撤回·原文追溯】";
        head.style.cssText="font-size:11px;font-weight:600;color:#b45309;margin-bottom:3px;";
        var body=document.createElement("div");
        body.textContent="原文: "+cleanOrig;
        box.appendChild(head);
        box.appendChild(body);
        var hasTransBox=hasValidTransBox(item);
        if(trans&&trans!==cleanOrig&&!hasTransBox){
          var trEl=document.createElement("div");
          trEl.className="zalocn-recall-tr";
          trEl.textContent="译文: "+trans;
          trEl.style.cssText="margin-top:4px;padding-top:4px;border-top:1px dashed #e5e7eb;color:#1d4ed8;";
          box.appendChild(trEl);
          if(item.setAttribute)item.setAttribute("data-zalocn-done","1");
        }
        insertAfterBubble(item,box);
        st.DOM_PATCHED++;
        dedupeTranslations(item);
        if(!trans&&!hasTransBox){
          attachBoxTranslation(box,item,fmsg,dkeys,cleanOrig);
        }
      }catch(e){}
    }

    function applyDomFallback(item,attempt){
      try{
        if(!item||!item.isConnected||isMultiMessageWrapper(item)||!st.isShowRecallEnabled())return;
        if(item.querySelector&&item.querySelector(".zalocn-recall-box")){dedupeTranslations(item);return;}
        var curTxt=extractBubbleText(item);
        if(!curTxt)return;
        var fmsg=findFiberMsg(item);
        var dkeys=domKeysOf(item);
        if(st.isTracedText(curTxt)){
          ensureNativeTracedTranslation(item,curTxt,fmsg,dkeys);
          return;
        }
        if(!st.isRecallText(curTxt))return;
        if((attempt||0)===0)st.UNDO_SEEN++;
        var isOut=isOutgoing(item,fmsg);
        var dir=isOut?"out":"in";

        var found=null;
        var foundTrans="";
        var matchedBy="";
        var hm=extractBubbleTime(item,fmsg);
        // 1. 深层 React Fiber 多键（含 sendDttm 精确 & ±3s 容差，不因误判收发而跳过）
        if(fmsg){
          var r1=st.getAny(fmsg);
          if(r1&&r1.m){found=r1.m;foundTrans=r1.tr||"";matchedBy="fiber";}
        }
        // 2. 同 DOM 节点原地变更前的快照
        if(!found&&nodePrevText){
          var prev=nodePrevText.get(item);
          if(prev&&!st.isRecallText(prev)&&!st.isTracedText(prev)){
            found=prev;
            foundTrans=(nodePrevTrans&&nodePrevTrans.get(item))||"";
            matchedBy="nodePrev";
          }
        }
        // 3. DOM 双向全部标识（data-qId / message-frame_* / bb_msg_id_* / mtc-*，内存 + localStorage）
        if(!found){
          for(var i=0;i<dkeys.length;i++){
            var dk=dkeys[i];
            var r2=st.getAny(dk);
            if(r2&&r2.m){found=r2.m;foundTrans=r2.tr||transByKey[dk]||"";matchedBy="domKey";break;}
            if(textByKey[dk]&&!st.isRecallText(textByKey[dk])&&!st.isTracedText(textByKey[dk])){
              found=textByKey[dk];foundTrans=transByKey[dk]||"";matchedBy="textByKey";break;
            }
          }
        }
        // 4. 会话 + 气泡时间（HH:MM 及 ±1 分钟 confirmed）持久化表（切对话框回来 100% 还原）
        if(!found){
          var rTime=matchTimeBucket(item,fmsg,hm,dir);
          if(rTime&&rTime.m){found=rTime.m;foundTrans=rTime.tr||"";matchedBy="timeBucket";}
        }
        // 5. 近时环缓存兜底（实时极速撤回，仅对方消息）
        if(!found&&!isOut&&fmsg){
          var r3=st.matchRing(fmsg);
          if(r3&&r3.m){found=r3.m;foundTrans=r3.tr||"";matchedBy="ring";}
        }
        try{
          st._lastUndoInfo={
            tag:item.tagName||"",
            id:String(item.id||"").slice(0,48),
            cls:String(typeof item.className==="string"?item.className:"").slice(0,80),
            text:String(curTxt||"").slice(0,40),
            dkeys:dkeys.slice(0,6),
            hasFmsg:!!fmsg,
            fmsgKeys:fmsg?st.keys(fmsg).slice(0,6):[],
            hm:hm,
            conv:getConvTitle(),
            dir:dir,
            matchedBy:matchedBy||"miss",
            found:!!found,
            ts:Date.now()
          };
          if(typeof st._saveDiagLS==="function")st._saveDiagLS();
        }catch(e){}
        if(!found){
          if((attempt||0)===0){
            st.hydrateFromIdb(function(){
              setTimeout(function(){applyDomFallback(item,1);},60);
            });
          }else if((attempt||0)<4){
            var delays=[150,400,900,1800];
            setTimeout(function(){applyDomFallback(item,(attempt||0)+1);},delays[attempt||0]);
          }else{
            st.UNDO_MISS++;
          }
          return;
        }
        renderRecallBox(item,fmsg,dkeys,found,foundTrans);
      }catch(e){}
    }

    function inspectBubble(rawNode){
      try{
        var item=normalizeBubbleNode(rawNode);
        if(!item)return;
        dedupeTranslations(item);
        var txt=extractBubbleText(item);
        if(!txt||txt.length>2500)return;
        var fmsg=findFiberMsg(item);
        var dkeys=domKeysOf(item);
        if(st.isTracedText(txt)){
          ensureNativeTracedTranslation(item,txt,fmsg,dkeys);
          return;
        }
        if(st.isRecallText(txt)){
          if(!(item.querySelector&&item.querySelector(".zalocn-recall-box"))){
            setTimeout(function(){applyDomFallback(item,0);},60);
          }
          return;
        }
        // 正常消息：立刻多键快照 + 会话时间桶记录（双方都按 dir 记录）
        var tr=extractExistingTrans(item);
        var dir=isOutgoing(item,fmsg)?"out":"in";
        if(nodePrevText&&txt.length<=1200)nodePrevText.set(item,txt);
        if(tr&&nodePrevTrans)nodePrevTrans.set(item,tr);
        var allKeys=dkeys.slice();
        var cleanSaved=txt;
        if(fmsg&&!st.isRecallObj(fmsg)){
          var fks=st.keys(fmsg);
          for(var fi=0;fi<fks.length;fi++){if(allKeys.indexOf(fks[fi])<0)allKeys.push(fks[fi]);}
          var ftxt=st.plainText(fmsg.message!==undefined?fmsg.message:txt,fmsg.msgType)||txt;
          var rec={
            t:fmsg.msgType!==undefined?fmsg.msgType:0,
            f:String(fmsg.fromUid||fmsg.uidFrom||""),
            d:String(fmsg.sendDttm||fmsg.dTime||""),
            m:ftxt,
            tr:tr,
            c:String(fmsg.conversationId||fmsg.convId||""),
            dir:dir,
            ts:Date.now(),
            snap:"dom-fiber"
          };
          if(allKeys.length)st.indexRec(allKeys,rec,false);
          cleanSaved=rec.m;
          for(var di=0;di<dkeys.length;di++){
            textByKey[dkeys[di]]=rec.m;
            if(tr)transByKey[dkeys[di]]=tr;
          }
        }else if(allKeys.length){
          var rec2={t:0,f:"",m:txt,tr:tr,c:"",dir:dir,ts:Date.now(),snap:"dom"};
          st.indexRec(allKeys,rec2,false);
          cleanSaved=rec2.m;
          for(var dj=0;dj<dkeys.length;dj++){
            textByKey[dkeys[dj]]=rec2.m;
            if(tr)transByKey[dkeys[dj]]=tr;
          }
        }
        if(cleanSaved&&!st.isRecallText(cleanSaved)){
          var hm=extractBubbleTime(item,fmsg);
          if(hm)st.saveTimeBucket(convKeysOf(fmsg),hm,{m:cleanSaved,tr:tr,dir:dir,confirmed:0,ts:Date.now()});
        }
      }catch(e){}
    }

    var SIDEBAR_SKIP_SEL="#conversationListId,.conv-item,[class*='conv-item'],[class*='conversation-list'],[data-id*='ConvItem'],[role='listbox'],aside,nav";
    // 终极兜底：使用 TreeWalker(SHOW_TEXT) 全量扫描聊天区所有文本节点（无节点数上限、不因含子元素/标签名漏检）
    function findLooseUndoBubbles(root,seen){
      var count=0;
      try{
        if(!root)return 0;
        function handleUndoEl(el){
          if(!el||el.nodeType!==1)return;
          if(el.closest&&(el.closest(SIDEBAR_SKIP_SEL)||el.closest(".zalocn-recall-box,.zalocn-recall-tr")))return;
          var b=normalizeBubbleNode(el);
          if(!b){
            b=(String(el.tagName||"").toUpperCase()==="SPAN"&&el.parentElement&&el.parentElement!==document.body&&!isMultiMessageWrapper(el.parentElement))?el.parentElement:el;
          }
          if(!b||seen.indexOf(b)>=0)return;
          if(b.querySelector&&b.querySelector(".zalocn-recall-box"))return;
          seen.push(b);
          count++;
          inspectBubble(b);
        }
        if(typeof document.createTreeWalker==="function"){
          var tw=document.createTreeWalker(root,4,null,false);
          var tn;
          while((tn=tw.nextNode())){
            var v=tn.nodeValue;
            if(!v||v.length>100)continue;
            if(!/(召回|撤回|recalled|unsent|thu hồi)/i.test(v))continue;
            var raw=v.trim();
            if(!raw||st.isTracedText(raw)||!st.isRecallText(raw))continue;
            handleUndoEl(tn.parentElement);
          }
          return count;
        }
        if(root.querySelectorAll){
          var elems=root.querySelectorAll("span,div,p,label,li,section,em,small");
          for(var i=0;i<elems.length;i++){
            var el=elems[i];
            if(!el||el.nodeType!==1)continue;
            if(el.closest&&el.closest(SIDEBAR_SKIP_SEL))continue;
            var raw2=(el.textContent||"").trim();
            if(!raw2||raw2.length>100)continue;
            if(!/(召回|撤回|recalled|unsent|thu hồi)/i.test(raw2))continue;
            if(st.isTracedText(raw2)||!st.isRecallText(raw2))continue;
            handleUndoEl(el);
          }
        }
      }catch(e){}
      return count;
    }

    st._collectUndoSamples=function(){
      var samples=[];
      try{
        if(typeof document==="undefined"||!document.body)return samples;
        function pushSample(el,raw){
          if(!el||samples.length>=3)return;
          var chain=[];
          var c=el;
          for(var k=0;k<5&&c&&c!==document.body;k++,c=c.parentElement){
            chain.push((c.tagName||"")+(c.id?("#"+c.id):"")+(typeof c.className==="string"&&c.className?("."+c.className.trim().split(/\s+/).slice(0,2).join(".")):""));
          }
          var norm=normalizeBubbleNode(el);
          samples.push({
            raw:String(raw||"").slice(0,36),
            chain:chain.join(" < "),
            norm:norm?((norm.tagName||"")+(norm.id?("#"+norm.id):"")):"null",
            hasBox:!!(norm&&norm.querySelector&&norm.querySelector(".zalocn-recall-box"))
          });
        }
        if(typeof document.createTreeWalker==="function"){
          var tw=document.createTreeWalker(document.body,4,null,false);
          var tn;
          while((tn=tw.nextNode())&&samples.length<3){
            var v=(tn.nodeValue||"").trim();
            if(!v||v.length>80||!/(召回|撤回|recalled|unsent|thu hồi)/i.test(v)||st.isTracedText(v))continue;
            var pe=tn.parentElement;
            if(pe&&pe.closest&&pe.closest(SIDEBAR_SKIP_SEL))continue;
            pushSample(pe,v);
          }
        }
      }catch(e){}
      return samples;
    };

    var scanTimer=null;
    function scanRecent(limit){
      try{
        var seen=[];
        // 1. 直接全文档扫描主消息容器（与 zalocn-translate.js 一致）
        var primNodes=document.querySelectorAll(PRIMARY_MSG_SEL);
        var pStart=Math.max(0,primNodes.length-(limit||80));
        for(var p=pStart;p<primNodes.length;p++){
          var bp=normalizeBubbleNode(primNodes[p]);
          if(!bp||seen.indexOf(bp)>=0)continue;
          seen.push(bp);
          inspectBubble(bp);
        }
        // 2. 扫描撤回专用选择器与内部 ID
        var root=listRoot();
        if(root&&root.querySelectorAll){
          var undoNodes=root.querySelectorAll(UNDO_SEL+","+INNER_ID_SEL);
          var uStart=Math.max(0,undoNodes.length-(limit||80));
          for(var u=uStart;u<undoNodes.length;u++){
            var bu=normalizeBubbleNode(undoNodes[u]);
            if(!bu||seen.indexOf(bu)>=0)continue;
            seen.push(bu);
            inspectBubble(bu);
          }
          // 3. TreeWalker 全量文本扫描兜底（若当前 root 未发现，再补扫全 document.body 并跳过侧边栏）
          var looseHits=findLooseUndoBubbles(root,seen);
          if(root!==document.body&&looseHits===0){
            findLooseUndoBubbles(document.body,seen);
          }
        }
      }catch(e){}
    }
    function scheduleBurstScan(){
      if(scanTimer)clearTimeout(scanTimer);
      st.hydrateFromIdb();
      scanTimer=setTimeout(function(){
        scanRecent(100);
        setTimeout(function(){scanRecent(100);},420);
        setTimeout(function(){scanRecent(100);},1000);
      },80);
    }
    st._onRecoveredDom=scheduleBurstScan;
    st._saveDiagLS=function(){
      try{
        if(typeof localStorage==="undefined"||typeof globalThis.__ZH_DIAG__!=="function")return;
        localStorage.setItem("__zht_diag",JSON.stringify(globalThis.__ZH_DIAG__()));
      }catch(e){}
    };
    function installDiagHotkey(){
      try{
        if(typeof window==="undefined"||!window.addEventListener)return;
        window.addEventListener("keydown",function(ev){
          try{
            if(!(ev&&ev.ctrlKey&&ev.shiftKey&&ev.altKey&&(ev.key==="D"||ev.key==="d"||ev.code==="KeyD")))return;
            var txt=JSON.stringify(globalThis.__ZH_DIAG__(),null,2);
            if(typeof navigator!=="undefined"&&navigator.clipboard&&navigator.clipboard.writeText){
              navigator.clipboard.writeText(txt).catch(function(){});
            }else if(document.body){
              var ta=document.createElement("textarea");
              ta.value=txt;ta.style.cssText="position:fixed;left:-9999px;top:0;";
              document.body.appendChild(ta);ta.select();
              try{document.execCommand("copy");}catch(e){}
              document.body.removeChild(ta);
            }
            if(document.body){
              var toast=document.createElement("div");
              toast.textContent="已复制撤回诊断 JSON (v10)";
              toast.style.cssText="position:fixed;right:18px;bottom:18px;z-index:999999;background:#111827;color:#fff;padding:8px 14px;border-radius:8px;font-size:12px;box-shadow:0 4px 12px rgba(0,0,0,.25);";
              document.body.appendChild(toast);
              setTimeout(function(){if(toast.parentNode)toast.parentNode.removeChild(toast);},2200);
            }
          }catch(e){}
        },true);
      }catch(e){}
    }
    function startObs(){
      if(!document.body)return setTimeout(startObs,300);
      st.hydrateFromIdb(function(){scanRecent(120);});
      scanRecent(120);
      installDiagHotkey();
      var mo=new MutationObserver(function(muts){
        var bigChange=false;
        for(var i=0;i<muts.length;i++){
          var m=muts[i];
          if(m.type==="characterData"&&m.target&&m.target.parentElement){
            var p=m.target.parentElement.closest?m.target.parentElement.closest(COMBINED_SEL):null;
            if(p)inspectBubble(p);
          }else if(m.addedNodes&&m.addedNodes.length){
            if(m.addedNodes.length>=3)bigChange=true;
            for(var j=0;j<m.addedNodes.length;j++){
              var nd=m.addedNodes[j];
              if(!nd||nd.nodeType!==1)continue;
              if(nd.classList&&(nd.classList.contains("zalocn-recall-box")||nd.classList.contains("zalocn-recall-tr")))continue;
              if(isExternalTransEl(nd)){
                var tbAnc=nd.closest&&nd.closest(COMBINED_SEL);
                if(tbAnc)dedupeTranslations(normalizeBubbleNode(tbAnc)||tbAnc);
                else if(nd.parentElement)dedupeTranslations(nd.parentElement);
                continue;
              }
              if(nd.matches&&nd.matches(COMBINED_SEL)){
                inspectBubble(nd);
              }else{
                var anc=nd.closest&&nd.closest(COMBINED_SEL);
                if(anc){
                  inspectBubble(anc);
                }else if(nd.querySelectorAll){
                  var sub=nd.querySelectorAll(COMBINED_SEL);
                  if(sub.length>=2)bigChange=true;
                  for(var k=0;k<sub.length&&k<80;k++)inspectBubble(sub[k]);
                  if(sub.length===0&&nd.textContent&&/(召回|撤回|recalled|thu hồi)/i.test(nd.textContent))bigChange=true;
                }
              }
            }
          }
        }
        if(bigChange)scheduleBurstScan();
      });
      mo.observe(document.body,{childList:true,subtree:true,characterData:true});
      var evScanTimer=null;
      function scheduleEventScan(){
        if(evScanTimer)return;
        evScanTimer=setTimeout(function(){evScanTimer=null;try{scanRecent(80);}catch(e){}try{st._saveDiagLS();}catch(e){}},250);
      }
      try{document.addEventListener("click",scheduleEventScan,true);document.addEventListener("scroll",scheduleEventScan,true);}catch(e){}
    }
    startObs();
  }catch(e){}
};
st.installDomGuard();
globalThis.__ZH_DIAG__=function(){
  var lsRec=0,lsTime=0;
  try{lsRec=Object.keys(JSON.parse(localStorage.getItem("__zht_rec")||"{}")).length;}catch(e){}
  try{lsTime=Object.keys(JSON.parse(localStorage.getItem("__zht_rec_time")||"{}")).length;}catch(e){}
  var rootDesc="none";
  try{
    if(typeof document!=="undefined"){
      var r=document.querySelector(".message-view__list")||document.querySelector(".message-view__scroll__inner")||document.querySelector("#messageViewScroll")||document.querySelector("#messageView");
      if(r)rootDesc=(r.id?("#"+r.id):"")+(typeof r.className==="string"&&r.className?("."+r.className.trim().split(/\s+/).slice(0,2).join(".")):"");
    }
  }catch(e){}
  return {
    V:st.V,snaps:st.SNAPS,idbSnaps:st.IDB_SNAPS,portSnaps:st.PORT_SNAPS,
    domSnaps:st.DOM_SNAPS,domPatched:st.DOM_PATCHED,
    trPatched:st.TR_PATCHED,undoSeen:st.UNDO_SEEN,undoMiss:st.UNDO_MISS,
    timeHits:st.TIME_HITS,bcHits:st.BC_HITS,idbDbWrites:st.IDB_DB_WRITES,idbDbHits:st.IDB_DB_HITS,
    ringLen:st.RING.length,ringHits:st.RING_HITS,retryHits:st.RETRY_HITS,
    memKeys:Object.keys(st.M||{}).length,lsRec:lsRec,lsTime:lsTime,lastConv:st.LAST_CONV,
    root:rootDesc,lastUndoInfo:st._lastUndoInfo||null,
    undoSamples:(typeof st._collectUndoSamples==="function")?st._collectUndoSamples():[]
  };
};
/* === FASTRECALL v10 结束 === */
'''

OLD_RECOVER_HEAD_V0 = (
    'st.recover=function(m,tag){\n'
    ' try{\n'
    '  if(!m||!m.msgId)return;\n'
    '  st.hit(tag,m);\n'
    '  var rec=st.get(m.msgId);if(!rec||!rec.m)return;'
)

NEW_RECOVER_HEAD = (
    'st.recover=function(m,tag,n){\n'
    ' try{\n'
    '  st.wrapPut();\n'
    '  if(!m||(!m.msgId&&!m.globalMsgId&&!m.cliMsgId))return;\n'
    '  st.hit(tag,m);\n'
    '  var rec=st.getAny(m);\n'
    '  if(!rec||!rec.m){rec=st.matchRing(m);if(rec)st.hit(tag+"-ring",m);}\n'
    '  if(!rec||!rec.m){st.scheduleRetry(m,tag,n);return;}\n'
    '  if(n>0||rec.fromRing)st.RETRY_HITS++;\n'
    '  var _rd=String(m.sendDttm||m.dTime||m.ts||rec.d||Date.now());\n'
    '  var _rc=String(m.conversationId||m.convId||m.threadId||rec.c||"");\n'
    '  var _rdir=(m.isMe===true||m.isSender===true)?"out":(rec.dir||"in");\n'
    '  try{var rk=st.keys(m);if(rk.length)st.indexRec(rk,{t:rec.t||0,f:String(m.fromUid||m.uidFrom||rec.f||""),d:_rd,m:rec.m,tr:rec.tr||"",c:_rc,dir:_rdir,ts:Date.now(),snap:"rec"},false);}catch(e){}\n'
    '  try{if(st.recordTimeFromMsg)st.recordTimeFromMsg({sendDttm:_rd,conversationId:_rc,dir:_rdir},rec.m,rec.tr||"",1);}catch(e){}\n'
    '  try{if(st._bc)st._bc.postMessage({k:"recovered",keys:st.keys(m),msgId:m.msgId,d:_rd,c:_rc,dir:_rdir,text:rec.m,tr:rec.tr||"",tag:tag});}catch(e){}'
)

HOOKS = {
    'compact-app-pc.*.js': [
        (
            'A.default.convertToRecalled(e),function(){var Z=globalThis.__ZH_SELFTEST__,rec=Z&&Z.get(e.msgId);if(rec&&rec.t!==undefined&&rec.m){Z.recover(e,"C1")}',
            'A.default.convertToRecalled(e)', 'e', 'C1', 'C1', True,
        ),
        (
            'c.default.convertToRecalled(n),function(){var Z=globalThis.__ZH_SELFTEST__,rec=Z&&Z.get(n.msgId);if(rec&&rec.t!==undefined&&rec.m){Z.recover(n,"D")}',
            'c.default.convertToRecalled(n)', 'n', 'D', 'D', True,
        ),
        (
            'b.default.convertToRecalled(a),function(){var Z=globalThis.__ZH_SELFTEST__,rec=Z&&Z.get(a.msgId);if(rec&&rec.t!==undefined&&rec.m){Z.recover(a,"E")}',
            'b.default.convertToRecalled(a)', 'a', 'E', 'E', True,
        ),
    ],
    'lazy/default-login-main-startup-shared-worker.*.js': [
        (
            'h.default.convertToRecalled(e),function(){var Z=globalThis.__ZH_SELFTEST__,rec=Z&&Z.get(e.msgId);if(rec&&rec.t!==undefined&&rec.m){Z.recover(e,"W")}',
            'h.default.convertToRecalled(e)', 'e', 'W', 'W1', True,
        ),
        (
            'c.default.convertToRecalled(n),function(){var Z=globalThis.__ZH_SELFTEST__,rec=Z&&Z.get(n.msgId);if(rec&&rec.t!==undefined&&rec.m){Z.recover(n,"W")}',
            'c.default.convertToRecalled(n)', 'n', 'W', 'W2', True,
        ),
        (
            'T.default.convertToRecalled(a),function(){var Z=globalThis.__ZH_SELFTEST__,rec=Z&&Z.get(a.msgId);if(rec&&rec.t!==undefined&&rec.m){Z.recover(a,"W")}',
            'T.default.convertToRecalled(a)', 'a', 'W', 'W3', True,
        ),
    ],
    'lazy/main-startup.*.js': [
        (
            'Al.default.convertToRecalled(s),s.msgType=rt.MSG_UNDO,s.originMsgType="chat.undo"',
            'Al.default.convertToRecalled(s)', 's', 'M', 'M', False,
        ),
    ],
}


def build_replacement(anchor, conv_str, var, old_tag, new_tag, has_guard, is_compact):
    if is_compact:
        snap_call = 'globalThis.__ZH_SNAP__&&globalThis.__ZH_SNAP__(' + var + ',"' + new_tag + '")'
    else:
        snap_call = 'globalThis.__ZH_SELFTEST__&&globalThis.__ZH_SELFTEST__.snap(' + var + ',"' + new_tag + '")'
    wrapped_conv = '(' + snap_call + ',' + conv_str + ')'
    out = anchor.replace(conv_str, wrapped_conv, 1)
    if has_guard:
        old_guard = (
            'rec=Z&&Z.get(' + var + '.msgId);'
            'if(rec&&rec.t!==undefined&&rec.m){Z.recover(' + var + ',"' + old_tag + '")}'
        )
        new_guard = (
            'rec=Z&&(Z.getAny?Z.getAny(' + var + '):Z.get(' + var + '.msgId));'
            'if(Z&&Z.recover){Z.recover(' + var + ',"' + new_tag + '")}'
        )
        assert old_guard in out, "guard mismatch for " + new_tag
        out = out.replace(old_guard, new_guard, 1)
    return out


def node_syntax_check(js_text, label):
    node = shutil.which("node")
    if not node:
        print("  INFO node not found on PATH, skipped syntax check for", label)
        return True
    tmp_path = None
    try:
        with tempfile.NamedTemporaryFile("w", suffix=".js", encoding="utf-8", delete=False) as tf:
            tf.write(js_text)
            tmp_path = tf.name
        r = subprocess.run([node, "--check", tmp_path], capture_output=True, text=True)
        if r.returncode != 0:
            print("  ERROR node --check FAILED for", label)
            print(r.stderr[:600])
            return False
        print("  OK node --check passed:", label)
        return True
    finally:
        if tmp_path and os.path.exists(tmp_path):
            try:
                os.remove(tmp_path)
            except OSError:
                pass


def classify_bundle(path):
    bn = os.path.basename(path)
    if bn.startswith('compact-app-pc'):
        return 'compact-app-pc.*.js'
    if 'shared-worker' in bn:
        return 'lazy/default-login-main-startup-shared-worker.*.js'
    if bn.startswith('main-startup'):
        return 'lazy/main-startup.*.js'
    return None


def upgrade_prev_block(s):
    """若文件已打过 v2..v9 补丁，原地平滑升级为 v10。"""
    pat = re.compile(r'/\* === FASTRECALL v(?:[2-9]|1\d) 开始 === \*/.*?/\* === FASTRECALL v(?:[2-9]|1\d) 结束 === \*/', re.S)
    if pat.search(s):
        return pat.sub(lambda _: NEW_METHODS.strip(), s, count=1), True
    return s, False


def upgrade_recover_head(s):
    """把旧版 v2..v9 的 st.recover 头部同步升级到 v10。"""
    pat = re.compile(
        r'st\.recover=function\(m,tag,n\)\{\n try\{\n  st\.wrapPut\(\);.*?'
        r'try\{if\(st\._bc\)st\._bc\.postMessage\(\{k:"recovered"[^\n]*\}',
        re.S,
    )
    if pat.search(s):
        return pat.sub(lambda _: NEW_RECOVER_HEAD, s, count=1), True
    return s, False


def patch_bundle(path, dry_run=False):
    bn = os.path.basename(path)
    s = open(path, encoding='utf-8', newline='').read()
    if MARK in s:
        print('  SKIP already ported v10:', bn[:44])
        return True
    if '__ZH_FASTRECALL_V1__' in s:
        print('  ERROR found legacy v1 mark in', bn[:44], '-- restore from build_26_12_10_pre_port first!')
        return False

    key = classify_bundle(path)
    if not key:
        print('  WARN unknown bundle:', bn[:44])
        return True

    is_compact = (key == 'compact-app-pc.*.js')
    is_upgrade = any(m in s for m in (
        '__ZH_FASTRECALL_V2__', '__ZH_FASTRECALL_V3__', '__ZH_FASTRECALL_V4__',
        '__ZH_FASTRECALL_V5__', '__ZH_FASTRECALL_V6__', '__ZH_FASTRECALL_V7__',
        '__ZH_FASTRECALL_V8__', '__ZH_FASTRECALL_V9__',
    ))
    changed = 0

    if is_upgrade:
        s, replaced = upgrade_prev_block(s)
        if replaced:
            changed += 1
            print('    upgraded prev engine block -> v10')
        s, rec_up = upgrade_recover_head(s)
        if rec_up:
            changed += 1
            print('    upgraded recover head -> v10')
        s_new = re.sub(r'V:"ZH-FASTRECALL-(?:[2-9]|1\d)"', 'V:"ZH-FASTRECALL-10"', s)
        s_new = re.sub(r'// __ZH_FASTRECALL_V(?:[2-9]|1\d)__', '// ' + MARK, s_new)
        if s_new != s:
            changed += 1
            s = s_new
        if MARK not in s:
            s = s + '\n// ' + MARK + '\n'
            changed += 1
    else:
        hit_anchor = 'st.hit=function(tag,m){'
        if hit_anchor in s:
            s = s.replace(hit_anchor, NEW_METHODS + '\n' + hit_anchor, 1)
            changed += 1
        elif is_compact:
            if '__ZH_SNAP__' not in s:
                s = COMPACT_SHIM + s
                changed += 1
                print('    injected COMPACT_SHIM (pre-snap queue)')
        else:
            print('  WARN no st.hit anchor in', bn[:44])

        if OLD_RECOVER_HEAD_V0 in s:
            s = s.replace(OLD_RECOVER_HEAD_V0, NEW_RECOVER_HEAD, 1)
            changed += 1
        elif not is_compact:
            print('  WARN recover head not matched in', bn[:44])

        for anchor, conv_str, var, old_tag, new_tag, has_guard in HOOKS[key]:
            n = s.count(anchor)
            if n >= 1:
                rep = build_replacement(anchor, conv_str, var, old_tag, new_tag, has_guard, is_compact)
                s = s.replace(anchor, rep)
                changed += n
                print('    hook<-%s x%d (wrapped%s)' % (new_tag, n, ' + guard-unlocked' if has_guard else ''))
            elif key == 'lazy/main-startup.*.js':
                pat = re.compile(r'([A-Za-z_$][\w$]*\.default\.convertToRecalled\(' + re.escape(var) + r'\)),' + re.escape(var) + r'\.msgType=rt\.MSG_UNDO,' + re.escape(var) + r'\.originMsgType="chat\.undo"')
                m = pat.search(s)
                if m:
                    dyn_anchor = m.group(0)
                    dyn_conv = m.group(1)
                    rep = build_replacement(dyn_anchor, dyn_conv, var, old_tag, new_tag, has_guard, is_compact)
                    s = s[:m.start()] + rep + s[m.end():]
                    changed += 1
                    print('    hook<-%s x1 (dynamic %s)' % (new_tag, dyn_conv))
                else:
                    print('    WARN hook anchor missing:', new_tag)
            else:
                print('    WARN hook anchor missing:', new_tag)

        if 'V:"ZH-SELFTEST-1"' in s:
            s = s.replace('V:"ZH-SELFTEST-1"', 'V:"ZH-FASTRECALL-10"', 1)
        s = s + '\n// ' + MARK + '\n'

    if not node_syntax_check(s, bn[:44]):
        return False

    if dry_run:
        print('  DRY-RUN OK %s (%d edits%s)' % (bn[:44], changed, ', upgrade->v10' if is_upgrade else ''))
        return True

    open(path, 'w', encoding='utf-8', newline='').write(s)
    print('  PATCHED %s (%d edits%s)' % (bn[:44], changed, ', upgrade->v10' if is_upgrade else ''))
    return True


def patch_source_template(here, dry_run=False):
    p = os.path.join(here, '07_selftest.py')
    if not os.path.isfile(p):
        print('  INFO 07_selftest.py not found, skip source template sync')
        return True
    s = open(p, encoding='utf-8', newline='').read()
    if 'FASTRECALL v10' in s:
        print('  SKIP source template already ported v10')
        return True

    s2, upgraded = upgrade_prev_block(s)
    if upgraded:
        s2, _ = upgrade_recover_head(s2)
        s2 = re.sub(r'V:"ZH-FASTRECALL-(?:[2-9]|1\d)"', 'V:"ZH-FASTRECALL-10"', s2)
    else:
        anchor = "st.hit=function(tag,m){\n"
        if anchor not in s2:
            print('  WARN source template st.hit anchor not found')
            return True
        s2 = s2.replace(anchor, NEW_METHODS.lstrip('\n') + '\n' + anchor, 1)
        if OLD_RECOVER_HEAD_V0 in s2:
            s2 = s2.replace(OLD_RECOVER_HEAD_V0, NEW_RECOVER_HEAD, 1)
        old_iife = (
            "rec=Z&&Z.get(' + var + '.msgId);if(rec&&rec.t!==undefined&&rec.m){Z.recover(' + var + ',"
        )
        new_iife = (
            "rec=Z&&(Z.getAny?Z.getAny(' + var + '):Z.get(' + var + '.msgId));if(Z&&Z.recover){Z.recover(' + var + ',"
        )
        if old_iife in s2:
            s2 = s2.replace(old_iife, new_iife, 1)
        if 'V:"ZH-SELFTEST-1"' in s2:
            s2 = s2.replace('V:"ZH-SELFTEST-1"', 'V:"ZH-FASTRECALL-10"', 1)

    if dry_run:
        print('  DRY-RUN OK 07_selftest.py (ENGINE source v10)')
        return True

    open(p, 'w', encoding='utf-8', newline='').write(s2)
    print('  PATCHED 07_selftest.py (ENGINE source v10)')
    return True


def main():
    parser = argparse.ArgumentParser(description='Port fast-recall v10 (IndexedDB cross-thread bridge + TreeWalker recall discovery + zero-DevTools diag + dedupe translations) to v1.0.16')
    parser.add_argument('--build-dir', default=DEFAULT_BUILD, help='Path to build_26_12_10/pc-dist')
    parser.add_argument('--dry-run', action='store_true', help='Validate without modifying files')
    args = parser.parse_args()

    print('=== port fast-recall v10 (%s) ===' % ('DRY-RUN' if args.dry_run else 'APPLY'))
    files = []
    for g in HOOKS:
        files += sorted(glob.glob(os.path.join(args.build_dir, g)))
    if not files:
        print('ERROR no target bundles found under:', args.build_dir)
        sys.exit(1)
    print('bundles:', [os.path.basename(f)[:40] for f in files])

    ok = True
    for f in files:
        if not patch_bundle(f, dry_run=args.dry_run):
            ok = False

    print('=== source template ===')
    if not patch_source_template(HERE, dry_run=args.dry_run):
        ok = False

    if not ok:
        print('FAILED: see errors above.')
        sys.exit(1)
    print('ALL DONE cleanly.')


if __name__ == '__main__':
    main()
