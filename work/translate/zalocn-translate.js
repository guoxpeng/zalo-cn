// Zalo PC 翻译注入 v1.0.25 — 听（收消息自动翻）+ 说（译按钮）+ 设置面板（全事件驱动）
// 注入方式：index.html 与 compact-app.html 里加 <script src="zalocn-translate.js">
// （v1.0.1：主窗口加载 index.html，只注 compact-app 的话主窗口不加载）
// v1.0.2：按钮持久化（切换会话重装）、观察器重挂、翻译失败重试 3 次后显示提示
// v1.0.3：fetch 加 15 秒超时（API 挂起会卡死整个翻译队列）、boot 各步独立容错
// v1.0.4：根因修复——主窗口正常消息走 Frame 布局，容器是
//   [data-component="message-content-view"][data-qId]（id=message-frame_*），
//   根本没有 .chat-item 类，旧选择器 .chat-item.to-me 一条都找不到。
//   改用 [data-qId] 选全部消息容器，按 me / not-me 类判断收发。
// v1.0.5：v1.0.4 自动翻译已通，但点「译」报“找不到输入框”。
//   getEditor 改从按钮就近找：按钮在 .normal-buttons-group 里，
//   同属 .chat-input-container，左栏 #chat-input-content-id 就是输入区，
//   在里面找可编辑元素（contenteditable/textarea/role=textbox），
//   再加全局兜底；setEditorText 同时支持 contenteditable 与 textarea。
// v1.0.6：两件事——① 自己发的越南语也翻译（translateOwn，默认开）；
//   ② 设置面板（齿轮按钮+浮层：收/说语言、API、提示词、自动翻译、
//   翻译自己消息、测试；改完自动保存，立即生效）。
// v1.0.7：补“‘译’按钮同时保留原文”选项（和安卓面板同名选项一致，
//   默认开：中文一行 + 越南语一行填回；关了只填越南语）。
// v1.0.13：设置面板交互——边输边自动保存（input 防抖）、点面板外任意位置
//   自动保存并关闭、Esc 关闭；不再必须点齿轮或 × 才能关。
// v1.0.16：迁移历史已渲染的自检标记（DOM 文本节点就地替换）+ 引擎剥旧前缀。
// v1.0.15：撤回追溯气泡正式文案（去自检标记）+ 设置面板显示开关(showRecall)
//   + 撤回原文非默认语言自动翻译。
// v1.0.14：合并 zip(zalo-cn-modified) 里的有效修复——翻译缓存 key 带目标语言，
//   切换「收到的消息翻译成」后同一原文重新翻译，避免命中旧语言译文。
//   注意：该 zip 的 PC 其余部分是旧版（丢了 fuse/CSP/面板交互），未整包套用。
// v1.0.17：自动翻译提速 + 修复 API 全失败：
//   实测 bilibili 公开接口长期返回 invalid_request，MyMemory 免费额度每天用尽（H429/QUOTA），
//   translate.googleapis.com gtx 被限流 429 且要等 13 秒；三个引擎依次试完一条消息要 17 秒以上。
//   改为 clients5.google.com（免密钥、实测可用）优先，并给每个引擎加失败冷却（熔断），
//   失败引擎短期内不再重复请求；并发从 3 提到 4，超时缩短，成功即清冷却。
// v1.0.18：修复 v1.0.17 的“翻译失败”级联：
//   实测本机到 clients5 约 1/4 的新连接 TLS 握手失败（HTTP 000）。v1.0.17 一旦失败就把
//   clients5 冷却 15 秒，且所有引擎都在冷却时立即返回 all-cooling 失败，导致随后整批消息
//   瞬间失败（状态 ok=9 fail=30 last=all-cooling）。现在：
//   - 所有引擎冷却时不再立即失败，而是等最短冷却结束（≤1.5 秒）后重试；
//   - 单条消息最多 3 轮真实请求：clients5 dict-chrome-ex → clients5 single gtx → Google gtx，
//     失败只短暂冷却 1.5 秒，不再出现 all-cooling 级联；
//   - 译文与原文相同视为“无需翻译”成功，不再把接口判失败；
//   - 整条任务 14 秒上限，超时 3.5~5.5 秒，避免无限等待。
// v1.0.19：解决“等半天才跳译文”：
//   实测本机到 Google 单个连接偶发卡 5~9 秒或 TLS 失败；v1.0.18 按顺序等 3.5 秒才换下一个，
//   12 条消息花了约 67 秒。现在每条消息同时竞速 3 个 Google 接口（clients5 dict / clients5 single /
//   translate.googleapis gtx），谁先返回有效译文就用谁；单请求超时 2.4 秒，最多 8 条并发；
//   译文缓存写入 localStorage，重开/切会话/历史消息直接显示，不再重新等网络。
// v1.0.20：队列优先级。新收到的消息（观察器新增节点）和「译」按钮插到队首，不等历史消息；
//   打开会话时历史消息按从新到旧顺序翻译，当前最新消息最先出译文。
// v1.0.23：模块自检修复：
//   ① 改用独立标记属性 data-zlt-done / data-zlt-skip / data-zlt-recall-done，
//      避免与撤回追溯模块写的 data-zlt-done 冲突导致消息被误判“已完成”而不翻译。
//   ② 记录消息文本签名与 qId；虚拟列表复用节点或消息被编辑时自动清旧标记/旧译文框并重译。
//   ③ 翻译完成后核对原文是否已变，变了就丢弃旧译文重来；切换目标语言时作废旧语言在途回调，
//      清掉旧语言译文框并重译当前可见消息（用户主动操作触发，一次）。
//   ④ 修正设置面板保存时用旧值写撤回开关的问题；修正目标语言为越南语时的 needsTranslate。
//   ⑤ 监听器忽略撤回追溯模块插入的框，避免多余扫描。
// v1.0.24：修复国内网络“自动翻译失败”：实测本机到所有 Google 翻译接口均超时（HTTP 000），
//   v1.0.23 只走 Google 三接口导致全部失败。现将 MyMemory 加入默认竞速引擎（支持 CORS、
//   国内可直连），超时放宽到 6.5 秒，超过 450 字节的长消息自动分段翻译；
//   非配额类失败只冷却 1.5 秒，不再整批 30 秒不可用。
// v1.0.25：修复用户配置的国内 API 没被使用：v1.0.22 起只有填了密钥或改了 API 地址才启用
//   bilibili 引擎，而默认地址（index-translate.bilibili.com，国内可用）+ 只改模型/提示词时
//   被排除，自动翻译只剩 MyMemory/Google。现在配置的 API 始终是首选引擎，先等它返回
//   （自定义模型和地名提示词生效），失败或超时才用 MyMemory/Google 兜底；优先引擎超时放宽到
//   6.5 秒，失败只冷却 1.5 秒（限流/拒绝 10 秒），设置保存后清空冷却立即生效。
// v1.0.22：稳定 + 禁止无限重试/查询（全事件驱动）：
//   ① 去掉 1 秒定时巡检和自动重试；只在启动、消息变化（MutationObserver）、滚动、点击（切换会话）时扫描。
//   ② 自己发的含中文消息（中文+越南语双语）不再送去翻译，避免被反复重试占满队列。
//   ③ 配置里只有模型名不同（如 Index-Translate-9B）不再把不稳定的 bilibili 公共接口加进竞速；
//      只有填了 API 密钥或改了 API 地址才用自定义 API。
//   ④ 每条消息最多翻译 1 次（内部最多 2 轮）；失败显示可点击的提示，点击才重试，不会自动循环查询。
//   ⑤ 译文为原文/无需翻译的消息打上 skip 标记，不会每次扫描重复请求；缓存命中的译文框被清掉只本地补回，不发请求。
// v1.0.21：修复“不翻译/不稳定”：
//   ① Zalo/React 重渲染消息列表时会清掉插入的译文框，但节点上的 data-zlt-done 还在，
//     旧逻辑因此永不补回。现在每轮扫描核对译文框是否存在，缺失时用缓存立即补回，没缓存就重新翻译。
//   ② 新消息节点刚插入时文字可能还没渲染（空文本），旧逻辑直接 markDone 锁死。现在空文本不标记，等文字出现再翻。
//   ③ 观察器增加 characterData 与消息子树变动监听，重渲染后 200~300ms 内补回译文，不再等 2 秒巡检。
//   ④ 提速：单请求超时 2.4→1.8 秒、总预算 8→5 秒、最多 2 轮重试；新消息/「译」按钮允许越过并发上限 4 个立即开始；巡检 2→1 秒。
//   ⑤ shared-worker/child 等辅助页面不再执行聊天翻译脚本，避免覆盖诊断状态。
(function () {
  'use strict';
  if (window.__zalocn_translate_loaded) return;
  window.__zalocn_translate_loaded = true;
  // v1.0.21：辅助页面（shared worker 宿主、通知、sqlite、登录页等）没有聊天界面，直接退出。
  try {
    var _p = String((window.location && window.location.pathname) || '');
    if (/shared-worker|znotification|sqlite|child\.html|login\.html/i.test(_p)) return;
  } catch (e) {}
  try { localStorage.setItem('zalocn-status', 'ZALOCN boot v1.0.25 ' + Date.now()); } catch (e) {}

  // ---------- 配置（默认；可用 localStorage zalocn-config 覆盖） ----------
  var DEFAULTS = {
    apiUrl: 'https://index-translate.bilibili.com/v1/chat/completions',
    apiKey: '',
    model: 'Index-Translate-35B-A3B',
    incomingTarget: 'zh-hans',   // 听：收到的消息翻成中文
    outgoingTarget: 'vi',        // 说：译按钮把中文翻成越南语
    autoTranslate: true,
    showRecall: true,            // 显示撤回信息：撤回后在气泡追溯原文（关掉则保持 Zalo 原生“已撤回”）
    translateOwn: true,          // 自己发的消息也翻（翻成 incomingTarget，方便核对）
    keepOriginal: true,          // “译”按钮同时保留原文：中文一行 + 越南语一行；关了只填越南语
    customPrompt: ''             // 追加提示词（地名对照等）
  };
  function loadConfig() {
    var cfg = {};
    try {
      var raw = localStorage.getItem('zalocn-config');
      if (raw) cfg = JSON.parse(raw) || {};
    } catch (e) {}
    if (window.ZALOCN_CONFIG) {
      for (var k in window.ZALOCN_CONFIG) cfg[k] = window.ZALOCN_CONFIG[k];
    }
    var out = {};
    for (var k in DEFAULTS) out[k] = (cfg[k] !== undefined && cfg[k] !== null && cfg[k] !== '') ? cfg[k] : DEFAULTS[k];
    return out;
  }
  var CFG = loadConfig();

  // ---------- 工具 ----------
  function log() { try { console.log.apply(console, ['[ZALOCN]'].concat([].slice.call(arguments))); } catch (e) {} }
  // 取元素文本：innerText 为空时（隐藏元素/某些环境）回落到 textContent。
  function getText(el) { try { return (el.innerText || el.textContent || ''); } catch (e) { return ''; } }
  function isChinese(s) { var m = s.match(/[\u4e00-\u9fff]/g); return m && m.length >= s.replace(/\s/g, '').length * 0.5; }
  function hasCJK(s) { return /[\u4e00-\u9fff]/.test(s); }
  function langName(code) {
    return { 'zh-hans': '中文', 'zh-hant': '繁體中文', 'vi': '越南语', 'en': '英语', 'ko': '韩语', 'th': '泰语', 'lo': '老挝语', 'km': '高棉语', 'my': '缅甸语', 'ms': '马来语', 'id': '印尼语', 'ja': '日语' }[code] || code;
  }
  // 设置面板下拉框的语言列表（和安卓面板一致）
  var LANGS = [
    ['zh-hans', '中文（简体）'], ['zh-hant', '中文（繁體）'], ['vi', '越南语'],
    ['en', '英语'], ['ko', '韩语'], ['th', '泰语'], ['lo', '老挝语'],
    ['km', '高棉语'], ['my', '缅甸语'], ['ms', '马来语'], ['id', '印尼语'], ['ja', '日语']
  ];

  // ---------- 翻译 ----------
  var inflight = 0, queue = [];
  function translateText(text, targetLang, cb, urgent) {
    var job = { text: text, target: targetLang, cb: cb, urgent: !!urgent };
    if (urgent) queue.unshift(job); else queue.push(job);
    pump();
  }
  // v1.0.8：原来的 bilibili 公开接口已不稳定（对普通请求返回 invalid_request，
  // 或直接回原文），而 Google gtx 在本机被拦，导致“译文·中文”里显示原越南语。
  // 现在：MyMemory（无需密钥，实测可用）优先 → bilibili → Google，且每一步都
  // 校验译文是否真的换成了目标语言，没换就当失败继续兜底。
  function srcCode(text) {
    if (/[\u4e00-\u9fff]/.test(text)) return 'zh-CN';
    if (/[\u0103\u00e2\u0111\u00ea\u00f4\u01a1\u01b0\u00e0-\u1ef9]/i.test(text)) return 'vi';
    return 'en';
  }
  function tgtCode(target) {
    if (target === 'zh-hans') return 'zh-CN';
    if (target === 'zh-hant') return 'zh-TW';
    return target;
  }
  // 纯数字/表情/极短消息不需要翻译，静默跳过（避免满屏“翻译失败”）。
  function worthTranslating(text) {
    var t = String(text || '').trim();
    if (t.length < 4) return false;
    return /[A-Za-z\u00C0-\u1EF9]{2,}/.test(t);
  }
  function normText(s) { return String(s || '').replace(/\s+/g, ' ').trim(); }
  function sameText(a, b) { return normText(a).toLowerCase() === normText(b).toLowerCase(); }
  function isValidTranslation(src, target, out) {
    if (!out) return false;
    var b = normText(out);
    if (!b) return false;
    if (sameText(src, b)) return false;
    if (target.indexOf('zh') === 0) return /[\u4e00-\u9fff]/.test(b);
    if (target === 'vi') return /[a-zA-Z\u00C0-\u1EF9]/.test(b) && !/[\u4e00-\u9fff]/.test(b);
    return true;
  }
  // v1.0.24：MyMemory 单次最多 500 字节，长消息按句子/字符切成 <=450 字节分段并发翻译。
  function utf8Len(s) {
    try { return new TextEncoder().encode(s).length; } catch (e) { return unescape(encodeURIComponent(s)).length; }
  }
  function splitForMyMemory(text, maxBytes) {
    maxBytes = maxBytes || 450;
    var parts = [], cur = '';
    function flush() { if (cur.trim()) parts.push(cur.trim()); cur = ''; }
    function pushSeg(seg) {
      if (!seg) return;
      if (utf8Len(cur + seg) <= maxBytes) { cur += seg; return; }
      flush();
      if (utf8Len(seg) <= maxBytes) { cur = seg; return; }
      var chars = Array.from ? Array.from(seg) : seg.split('');
      var piece = '';
      for (var i = 0; i < chars.length; i++) {
        if (piece && utf8Len(piece + chars[i]) > maxBytes) { parts.push(piece); piece = ''; }
        piece += chars[i];
      }
      cur = piece;
    }
    var segs = String(text || '').match(/[^.!?。！？;；\n]*[.!?。！？;；\n]+|[^.!?。！？;；\n]+/g) || [String(text || '')];
    for (var i = 0; i < segs.length; i++) pushSeg(segs[i]);
    flush();
    return parts;
  }
  function callMyMemory(text, target, cb) {
    var pair = srcCode(text) + '|' + tgtCode(target);
    var parts = splitForMyMemory(text, 450);
    if (!parts.length) { cb(false, 'EMPTY'); return; }
    var results = new Array(parts.length);
    var left = parts.length, finished = false;
    function fail(reason) { if (finished) return; finished = true; cb(false, reason || 'E'); }
    for (var i = 0; i < parts.length; i++) {
      (function (idx) {
        var url = 'https://api.mymemory.translated.net/get?q=' + encodeURIComponent(parts[idx]) +
          '&langpair=' + encodeURIComponent(pair);
        fetchWithTimeout(url, null, 6500, function (ok, j) {
          if (finished) return;
          if (!ok || !j) { fail(typeof j === 'string' ? j : 'E'); return; }
          var d = j.responseData || {};
          var out = d.translatedText || '';
          var st = Number(j.responseStatus || 0);
          if (j.quotaFinished || (st && st !== 200) ||
              (out && /INVALID|QUOTA|MYMEMORY WARNING|LIMIT EXCEEDED/i.test(out))) {
            fail('QUOTA'); return;
          }
          if (!out) { fail('EMPTY'); return; }
          results[idx] = String(out).trim();
          left--;
          if (left === 0) { finished = true; cb(true, results.join(' ')); }
        });
      })(i);
    }
  }
  // v1.0.17：clients5.google.com 免密钥翻译接口（实测可用、速度快）。
  // 返回格式：sl=auto 时是 [["译文","检测源语"]]，指定 sl 时是 ["译文"]，统一解析。
  function callClients5(text, target, cb) {
    var url = 'https://clients5.google.com/translate_a/t?client=dict-chrome-ex&sl=auto&tl=' +
      encodeURIComponent(tgtCode(target)) + '&q=' + encodeURIComponent(text);
    fetchWithTimeout(url, null, 1800, function (ok, j) {
      if (!ok || !j) { cb(false, typeof j === 'string' ? j : 'E'); return; }
      var out = '';
      try {
        if (typeof j === 'string') {
          out = j;
        } else if (Object.prototype.toString.call(j) === '[object Array]') {
          var parts = [];
          for (var i = 0; i < j.length; i++) {
            var x = j[i];
            if (typeof x === 'string') {
              parts.push(x);
            } else if (x && typeof x === 'object') {
              if (typeof x[0] === 'string') parts.push(x[0]);
              else if (x[0] && typeof x[0] === 'object' && typeof x[0][0] === 'string') parts.push(x[0][0]);
            }
          }
          out = parts.join('');
        }
      } catch (e) {}
      out = String(out || '').trim();
      if (out) cb(true, out); else cb(false, 'EMPTY');
    });
  }
  // 解析 Google /translate_a/single?client=gtx 的返回：[[["译文","原文",...], ...], ...]
  function parseSingleTranslation(j) {
    var out = '';
    try {
      var rows = j && j[0];
      if (Object.prototype.toString.call(rows) === '[object Array]') {
        var parts = [];
        for (var i = 0; i < rows.length; i++) {
          var x = rows[i];
          if (typeof x === 'string') parts.push(x);
          else if (x && typeof x[0] === 'string') parts.push(x[0]);
        }
        out = parts.join('');
      }
    } catch (e) {}
    return String(out || '').trim();
  }
  // v1.0.18：clients5 的 single gtx 接口，返回完整译文，作为 dict-chrome-ex 的第一备选。
  function callClients5Single(text, target, cb) {
    var url = 'https://clients5.google.com/translate_a/single?client=gtx&sl=auto&tl=' +
      encodeURIComponent(tgtCode(target)) + '&dt=t&q=' + encodeURIComponent(text);
    fetchWithTimeout(url, null, 1800, function (ok, j) {
      if (!ok || !j) { cb(false, typeof j === 'string' ? j : 'E'); return; }
      var out = parseSingleTranslation(j);
      if (out) cb(true, out); else cb(false, 'EMPTY');
    });
  }
  // v1.0.11：引擎顺序改为 bilibili 优先。
  // 实测（2026-11-27）：MyMemory 免费额度按 IP 每天限额，超额后 200 返回 "MYMEMORY WARNING"；
  // Google gtx 在本机被限流成 429；bilibili index-translate 无密钥可用且译文质量更好。
  // 另外把状态写进 document.title，便于外部（自动化/支持）读到翻译是否在跑。
  var STAT = { ok: 0, fail: 0, skip: 0, last: '', lastSrc: '', lastEngine: '', sumMs: 0, maxMs: 0 };
  var MAX_INFLIGHT = 8;
  var MAX_URGENT_EXTRA = 4; // 新消息/「译」按钮可越过并发上限的额外槽位
  var MAX_ROUNDS = 2;
  var JOB_BUDGET_MS = 12000;
  // 引擎失败冷却（熔断）：失败过的引擎在冷却期内跳过；所有引擎都在冷却时会等待最短冷却，
  // 不会像 v1.0.17 那样直接返回 all-cooling 失败。
  var engineCooldown = {};
  function engineBlocked(name) {
    return engineCooldown[name] && Date.now() < engineCooldown[name];
  }
  function blockEngine(name, ms) {
    engineCooldown[name] = Date.now() + ms;
  }
  function clearEngine(name) {
    delete engineCooldown[name];
  }
  function customApiConfigured() {
    // v1.0.22：只有填了密钥或改了 API 地址才用自定义 API；仅模型名不同（旧配置残留 Index-Translate-9B）
    // 不再把不稳定的 bilibili 公共接口加进竞速。
    return !!(CFG.apiKey && String(CFG.apiKey).trim())
      || !!(CFG.apiUrl && CFG.apiUrl !== DEFAULTS.apiUrl);
  }
  function engineList() {
    // v1.0.25：配置的 API（默认国内 bilibili index-translate，国内可直连）始终作为首选引擎，
    // 自定义模型/地名提示词由它生效；它失败或超时后才用 MyMemory/Google 兜底。
    return ['bilibili', 'mymemory', 'clients5', 'clients5s', 'google'];
  }
  function callEngine(name, text, target, cb) {
    if (name === 'bilibili') callBilibili(text, target, cb);
    else if (name === 'clients5') callClients5(text, target, cb);
    else if (name === 'clients5s') callClients5Single(text, target, cb);
    else if (name === 'google') callGoogle(text, target, cb);
    else if (name === 'mymemory') callMyMemory(text, target, cb);
    else cb(false, 'NOENGINE');
  }
  // 失败后的冷却时间：Google 系只短暂冷却，避免一次 TLS 抖动让整批消息失败。
  function cooldownEngine(name, reason) {
    // v1.0.25：首选 API 失败只短冷却，避免一次抖动让整批消息改走没有提示词的免费接口；
    // 限流/拒绝（429/412/403/401）冷却 10 秒。
    if (name === 'bilibili') blockEngine(name, /H429|H412|H403|H401|QUOTA/i.test(reason) ? 10000 : 1500);
    else if (name === 'mymemory') blockEngine(name, /H429|QUOTA/i.test(reason) ? 1800000 : 1500);
    else if (/H429/.test(reason)) blockEngine(name, 5000);
    else blockEngine(name, 800);
  }
  // 所有可用引擎都在冷却时，返回最早解封还要等多久（最多等 1.5 秒，避免长阻塞）。
  function nextAllowedMs(names) {
    var now = Date.now(), min = Infinity;
    for (var i = 0; i < names.length; i++) {
      var t = engineCooldown[names[i]];
      if (!t || t <= now) return 0;
      if (t - now < min) min = t - now;
    }
    return Math.min(min === Infinity ? 0 : min, 1000);
  }
  function tel() {
    var doneCount = STAT.ok + STAT.skip;
    var line = 'ZALOCN v1.0.25 ok=' + STAT.ok + ' fail=' + STAT.fail + ' skip=' + STAT.skip + ' q=' + queue.length +
      (doneCount ? ' avg=' + Math.round(STAT.sumMs / doneCount) + ' max=' + Math.round(STAT.maxMs) : '') +
      (STAT.lastEngine ? ' eng=' + STAT.lastEngine : '') +
      (STAT.last ? ' last=' + STAT.last : '') +
      (STAT.lastSrc ? ' src=' + STAT.lastSrc : '');
    try { localStorage.setItem('zalocn-status', line + ' t=' + Date.now()); } catch (e) {}
  }
  function pump() {
    if (!queue.length) return;
    var cap = MAX_INFLIGHT + (queue[0].urgent ? MAX_URGENT_EXTRA : 0);
    if (inflight >= cap) return;
    var job = queue.shift();
    inflight++;
    var started = job.startedAt || (job.startedAt = Date.now());
    var round = job.round || 0;
    var names = engineList();
    var reasons = [];
    var finished = false;
    var pending = 0;
    var launched = 0;
    var launchedPref = false; // 首选 API（bilibili）是否已发出
    var prefFinished = false; // 首选 API 是否已回包（成功/失败）
    var alt = null;           // 兜底引擎先拿到的有效译文，等首选 API 失败/超时才用
    if (job.sawSame === undefined) job.sawSame = false;

    function done(ok, out, engine) {
      if (finished) return;
      finished = true;
      inflight--;
      if (ok) {
        var jobMs = Date.now() - started;
        STAT.sumMs += jobMs;
        if (jobMs > STAT.maxMs) STAT.maxMs = jobMs;
        if (sameText(out, job.text)) STAT.skip++;
        else STAT.ok++;
        if (engine) STAT.lastEngine = engine;
        STAT.last = '';
        STAT.lastSrc = '';
      } else {
        STAT.fail++;
        STAT.last = 'failed(' + reasons.slice(-8).join(',') + ')';
        if (!STAT.lastSrc) STAT.lastSrc = String(job.text).replace(/\s+/g, ' ').slice(0, 28);
      }
      tel();
      job.cb(ok, out);
      pump();
    }

    function retryLater(ms, keepRound) {
      if (finished) return;
      finished = true;
      inflight--;
      job.round = keepRound ? round : round + 1;
      setTimeout(function () { queue.unshift(job); pump(); }, Math.max(150, ms));
      pump();
    }

    function roundFinished() {
      if (finished || pending > 0) return;
      if (job.sawSame) { done(true, job.text, ''); return; }
      if (alt) { done(true, alt.out, alt.engine); return; }
      if (!launched) {
        // 全部引擎都在冷却：不消耗轮次、不判失败，等最早解封后重试。
        if (Date.now() - started >= JOB_BUDGET_MS) { done(false, ''); return; }
        var waitAll = Math.max(200, nextAllowedMs(engineList()));
        if (Date.now() - started + waitAll > JOB_BUDGET_MS) { done(false, ''); return; }
        retryLater(Math.min(waitAll, 1000), true);
        return;
      }
      if (round + 1 >= MAX_ROUNDS || Date.now() - started >= JOB_BUDGET_MS) { done(false, ''); return; }
      var wait = Math.max(250, nextAllowedMs(engineList()));
      if (Date.now() - started + wait > JOB_BUDGET_MS) { done(false, ''); return; }
      retryLater(Math.min(wait, 1000));
    }

    function launch(name) {
      if (finished || engineBlocked(name)) return;
      if (name === 'bilibili') { launchedPref = true; prefFinished = false; }
      launched++;
      pending++;
      callEngine(name, job.text, job.target, function (ok, out) {
        if (finished) return;
        pending--;
        if (ok && out) {
          if (sameText(job.text, out)) {
            // 原文已是目标语言 / 专有名词：继续等其他引擎；全都相同则按“无需翻译”成功处理。
            clearEngine(name);
            job.sawSame = true;
            if (reasons.length < 12) reasons.push(name + ':same');
          } else if (isValidTranslation(job.text, job.target, out)) {
            clearEngine(name);
            if (name === 'bilibili') {
              done(true, out, name);
              return;
            }
            if (launchedPref && !prefFinished) {
              // v1.0.25：首选 API 还在路上，先记下兜底译文，等它返回失败/超时再用，
              // 保证自定义模型和提示词优先。
              if (!alt) alt = { out: out, engine: name };
            } else {
              done(true, out, name);
              return;
            }
          } else {
            if (reasons.length < 12) reasons.push(name + ':bad');
            blockEngine(name, 800);
          }
        } else {
          var reason = (typeof out === 'string' && out.length <= 10 && out) ? out : 'E';
          if (reasons.length < 12) reasons.push(name + ':' + reason);
          cooldownEngine(name, reason);
        }
        if (name === 'bilibili') prefFinished = true;
        if (prefFinished && alt) { done(true, alt.out, alt.engine); return; }
        if (Date.now() - started >= JOB_BUDGET_MS) {
          if (job.sawSame) done(true, job.text, '');
          else if (alt) done(true, alt.out, alt.engine);
          else done(false, '');
          return;
        }
        roundFinished();
      });
    }

    // v1.0.19：所有可用 Google 接口同时竞速，谁先返回有效译文就用谁，跳过卡 5~9 秒的连接。
    for (var i = 0; i < names.length; i++) launch(names[i]);
    roundFinished();
  }
  // v1.0.9：bilibili 官方用法是“把指令写在 user 消息里”，而不是 system role
  // （模型会对纯 system 指令给出“保留原文/只润色”的结果）。同时带上官方要求的
  // chat_template_kwargs.enable_thinking=false，避免思考文本替代译文。
  function systemPrompt(target) {
    var p = '请将以下文本翻译为' + langName(target) +
      '，直接输出翻译结果，不要进行任何解释。保留占位符、数字、链接与换行不变。';
    if (CFG.customPrompt) p += '\n另外，请遵守以下翻译要求：' + CFG.customPrompt;
    return p;
  }
  // fetch 超时：API 挂起（一直不回）会卡死翻译队列，15 秒没回就当失败，
  // 走兜底或重试，绝不无限等。
  function fetchWithTimeout(url, opts, ms, cb) {
    var done = false;
    var timer = null;
    var ctrl = null;
    try {
      if (window.AbortController) {
        ctrl = new AbortController();
        opts = opts || {};
        opts.signal = ctrl.signal;
      }
    } catch (e) {}
    function finish(ok, val) {
      if (done) return;
      done = true;
      if (timer) clearTimeout(timer);
      cb(ok, val);
    }
    if (ctrl) {
      timer = setTimeout(function () { try { ctrl.abort(); } catch (e) {} finish(false, 'T'); }, ms);
    } else {
      timer = setTimeout(function () { finish(false, 'T'); }, ms);
    }
    fetch(url, opts)
      .then(function (r) { if (!r.ok) throw new Error('H' + r.status); return r.json(); })
      .then(function (j) { finish(true, j); })
      .catch(function (e) { finish(false, String((e && e.message) || 'E').slice(0, 8)); });
  }
  function callBilibili(text, target, cb) {
    var headers = { 'Content-Type': 'application/json' };
    if (CFG.apiKey) headers['Authorization'] = 'Bearer ' + CFG.apiKey;
    fetchWithTimeout(CFG.apiUrl, {
      method: 'POST', headers: headers,
      body: JSON.stringify({
        model: CFG.model,
        messages: [
          { role: 'user', content: systemPrompt(target) + '\n\n' + text }
        ],
        temperature: 0.0,
        max_tokens: 1024,
        stream: false,
        chat_template_kwargs: { enable_thinking: false }
      })
    }, 6500, function (ok, j) {
      if (!ok || !j) { cb(false, typeof j === 'string' ? j : 'E'); return; }
      var out = j && j.choices && j.choices[0] && j.choices[0].message && j.choices[0].message.content;
      if (out) {
        out = String(out).trim()
          .replace(/^```[a-zA-Z]*\s*/, '').replace(/\s*```$/, '')
          .replace(/^(译文|翻译结果|Translation)\s*[:：]\s*/i, '')
          .trim();
      }
      if (out) cb(true, out); else cb(false, 'EMPTY');
    });
  }
  function callGoogle(text, target, cb) {
    var tl = tgtCode(target);
    fetchWithTimeout('https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl=' + encodeURIComponent(tl) + '&dt=t&q=' + encodeURIComponent(text),
      null, 1800, function (ok, j) {
      if (!ok || !j) { cb(false, typeof j === 'string' ? j : 'E'); return; }
      var out = parseSingleTranslation(j);
      if (out) cb(true, out); else cb(false, 'EMPTY');
    });
  }

  // ---------- 听：收消息自动翻 ----------
  var translatedIds = {};   // data-qId -> true
  var textCache = {};      // 原文 -> 译文（同时持久化到 localStorage）
  var CACHE_KEY = 'zalocn-translate-cache';
  var CACHE_MAX = 300;
  function loadCache() {
    try {
      var raw = localStorage.getItem(CACHE_KEY);
      if (!raw) return;
      var obj = JSON.parse(raw);
      if (obj && typeof obj === 'object') {
        for (var k in obj) {
          if (typeof obj[k] === 'string' && obj[k] && !textCache[k]) textCache[k] = obj[k];
        }
      }
    } catch (e) {}
  }
  function saveCache() {
    try {
      var keys = Object.keys(textCache);
      if (keys.length > CACHE_MAX) {
        for (var i = 0; i < keys.length - CACHE_MAX; i++) delete textCache[keys[i]];
      }
      localStorage.setItem(CACHE_KEY, JSON.stringify(textCache));
    } catch (e) {
      try {
        var ks = Object.keys(textCache);
        for (var j = 0; j < ks.length - 80; j++) delete textCache[ks[j]];
        localStorage.setItem(CACHE_KEY, JSON.stringify(textCache));
      } catch (e2) {}
    }
  }
  loadCache();
  var translatingIds = {}; // data-qId -> true（正在翻译中，防止重复请求）
  var failCount = {};      // data-qId -> 失败次数（满 3 次后显示“翻译失败”并停止重试）

  function listContainer() {
    return document.querySelector('.message-view__list')
      || document.querySelector('.message-view__scroll__inner')
      || document.querySelector('#messageView')
      || document.body;
  }
  // 提取一条消息的纯文本（只处理纯文字消息）
  function extractText(item) {
    // 跳过带图片/文件/视频/语音/贴纸等非文字内容的消息
    if (item.querySelector('img.chat-message-picture__photo, video, audio, .chat-message-picture, .file-item, .sticker, [class*="sticker"]')) {
      // 有图也可能带文字说明；先只跳过纯媒体消息：若文字极短则跳过
      var t0 = getText(item).trim();
      if (t0.length < 2) return '';
    }
    // 优先找消息正文容器
    var cand = item.querySelector('.msg-content')
      || item.querySelector('.card-content')
      || item.querySelector('.message-text')
      || item.querySelector('[class*="message-text"]')
      || item.querySelector('[data-component="message-text-content"]');
    var text = '';
    if (cand) text = getText(cand).trim();
    if (!text) {
      // 兜底：取整条 innerText，去掉时间/已读/反应计数等噪音行
      var lines = getText(item).split('\n').map(function (s) { return s.trim(); }).filter(Boolean);
      lines = lines.filter(function (s) {
        if (/^\d{1,2}:\d{2}$/.test(s)) return false;                 // 纯时间 23:18
        if (/^(上午|下午|昨天|今天)/.test(s)) return false;           // 日期词
        if (/^(已读|Seen|Đã xem|Đã nhận)$/i.test(s)) return false;   // 已读回执
        if (/^\d+$/.test(s)) return false;                           // 反应计数
        if (/^[👍❤️😂😮😢🙏👏🥰😍🤣😆😊]+$/.test(s)) return false;    // 纯表情
        return true;
      });
      text = lines.join('\n').trim();
    }
    return text;
  }
  // 判断一条消息是不是自己发的。Frame 布局：自己消息的容器带 me 类，
  // 对方消息没有；chat-item 布局：自己是 not-me，对方是 to-me。
  // Custom 布局的方向类可能在父级，往上查两层。
  function isOutgoing(item) {
    var el = item;
    for (var i = 0; i < 3 && el; i++, el = el.parentElement) {
      if (!el.classList) continue;
      if (el.classList.contains('me') || el.classList.contains('not-me')) return true;
      if (el.classList.contains('to-me')) return false;
    }
    return false;
  }
  function needsTranslate(text, target) {
    if (!text || text.length < 1) return false;
    if (text.length > 2000) return false;
    if (target === 'zh-hans' || target === 'zh-hant') {
      // v1.0.12：自己发的消息是「中文 + 越南语」双语（保留原文发送），
      // 用 isChinese（≥50%）判定不够，会把混合消息排进翻译队列 →
      // 三个引擎都返回原文 → 判定失败 → 3 次后给用户自己的消息盖上"翻译失败"。
      // 改成 CJK 占比 ≥ 30% 就认为已经是中文，不翻。
      var m = text.match(/[\u4e00-\u9fff]/g);
      var cjk = m ? m.length : 0;
      var visible = text.replace(/\s/g, '').length || 1;
      return (cjk / visible) < 0.3;
    }
    if (target === 'vi') return !hasVietnamese(text);
    return true;
  }
  function insertTranslation(item, translated) {
    if (item.querySelector('.zalocn-trans-box')) return;
    var oldFail = item.querySelector('[data-zalocn="fail"]');
    if (oldFail && oldFail.parentNode) oldFail.parentNode.removeChild(oldFail);
    var box = document.createElement('div');
    box.className = 'zalocn-trans-box';
    box.setAttribute('data-zalocn', '1');
    box.style.cssText = 'margin:6px 0 2px 0;padding:8px 10px;border:1px solid #e5e7eb;border-left:3px solid #0068FF;border-radius:8px;background:#f8fafc;font-size:13px;line-height:1.6;color:#1f2937;white-space:pre-wrap;word-break:break-word;max-width:100%;';
    var label = document.createElement('div');
    label.textContent = '译文 · ' + langName(CFG.incomingTarget);
    label.style.cssText = 'font-size:11px;color:#0068FF;margin-bottom:4px;font-weight:600;';
    var body = document.createElement('div');
    body.textContent = translated;
    box.appendChild(label);
    box.appendChild(body);
    // 插到消息气泡后面（消息内容容器的父级末尾）
    var anchor = item.querySelector('.card') || item.querySelector('.msg-content') || item;
    if (anchor && anchor !== item && anchor.parentNode) {
      anchor.parentNode.insertBefore(box, anchor.nextSibling);
    } else {
      item.appendChild(box);
    }
  }
  // 撤回追溯气泡：worker 把 message 改成带标记的文本，原文可能是外语（越南语等）。
  // 非默认语言（incomingTarget，通常中文）时自动翻译并追加译文行。
  var RECALL_PREFIX = '【已撤回·原文追溯】原文: ';
  var OLD_RECALL_RE = /【ZH自检·[^】]*】原文:/g;
  // 历史消息在旧版渲染时已把自检标记写进 DOM，换 bundle 不会自动刷新。
  // 扫描文本节点就地替换成正式文案（只改文本节点，不动结构，React 不会察觉冲突）。
  function migrateOldRecallMarks() {
    try {
      var root = listContainer();
      if (!root || !root.querySelectorAll) return;
      var walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT, null, false);
      var n, changed = 0;
      while ((n = walker.nextNode())) {
        var v = n.nodeValue;
        if (v && OLD_RECALL_RE.test(v)) {
          n.nodeValue = v.replace(OLD_RECALL_RE, '【已撤回·原文追溯】原文:');
          changed++;
        }
      }
      if (changed) log('migrated old recall marks:', changed);
    } catch (e) { log('migrate old marks error', e); }
  }
  function getRecallOriginal(item) {
    var txt = getText(item);
    var i = txt.indexOf(RECALL_PREFIX);
    if (i < 0) return '';
    return txt.slice(i + RECALL_PREFIX.length).split('\n')[0].trim();
  }
  function insertRecallTranslation(item, translated) {
    if (item.querySelector(':scope > .zalocn-recall-trans')) return;
    var box = document.createElement('div');
    box.className = 'zalocn-recall-trans';
    box.setAttribute('data-zalocn', 'recall');
    box.style.cssText = 'margin:4px 0 2px 0;padding:6px 10px;border:1px solid #e5e7eb;border-left:3px solid #f59e0b;border-radius:8px;background:#fffbeb;font-size:13px;line-height:1.6;color:#1f2937;white-space:pre-wrap;word-break:break-word;max-width:100%;';
    box.textContent = '译文 · ' + langName(CFG.incomingTarget) + ': ' + translated;
    var anchor = item.querySelector('.card') || item.querySelector('.msg-content') || item;
    if (anchor && anchor !== item && anchor.parentNode) {
      anchor.parentNode.insertBefore(box, anchor.nextSibling);
    } else {
      item.appendChild(box);
    }
  }
  // 返回 true 表示这是撤回追溯气泡，已接管（普通自动翻译不再处理，避免重复翻整串带标记文本）
  function tryTranslateRecall(item, urgent) {
    var txt = getText(item);
    if (txt.indexOf(RECALL_PREFIX) < 0) return false;
    var qid = item.getAttribute('data-qId') || '';
    if (item.getAttribute('data-zlt-recall-done')) return true;
    var orig = getRecallOriginal(item);
    // 原文为空或已是默认语言（中文）→ 不翻，标记完成
    if (!orig || isChinese(orig) || !worthTranslating(orig)) {
      item.setAttribute('data-zlt-recall-done', '1');
      return true;
    }
    if (qid && translatingIds[qid]) return true;
    item.setAttribute('data-zlt-recall-done', '1');
    if (qid) translatingIds[qid] = true;
    var ck = 'recall|' + (CFG.incomingTarget || 'zh-hans') + '|' + orig;
    if (textCache[ck]) { insertRecallTranslation(item, textCache[ck]); return true; }
    translateText(orig, CFG.incomingTarget, function (ok, out) {
      if (qid) delete translatingIds[qid];
      if (!ok || !out || !document.contains(item)) return;
      if (out === orig) return;
      textCache[ck] = out;
      saveCache();
      insertRecallTranslation(item, out);
    }, urgent);
    return true;
  }
  function insertFailNote(item, qid) {
    if (item.querySelector('.zalocn-trans-box') || item.querySelector('.zalocn-recall-trans')) return;
    if (isOutgoing(item)) return;   // 自己的消息不插"翻译失败"，避免误伤
    var box = document.createElement('div');
    box.className = 'zalocn-trans-box';
    box.setAttribute('data-zalocn', 'fail');
    box.style.cssText = 'margin:6px 0 2px 0;padding:4px 10px;font-size:12px;color:#9ca3af;cursor:pointer;';
    box.textContent = '翻译失败，点击重试';
    // v1.0.22：失败后不自动重试；只有用户点击才重新翻译一次
    box.addEventListener('click', function (ev) {
      try {
        ev.preventDefault(); ev.stopPropagation();
        if (qid) delete failCount[qid];
        if (box.parentNode) box.parentNode.removeChild(box);
        item.removeAttribute('data-zlt-done');
        if (qid) delete translatedIds[qid];
        processItem(item, true);
      } catch (e) {}
    });
    var anchor = item.querySelector('.card') || item.querySelector('.msg-content') || item;
    if (anchor && anchor !== item && anchor.parentNode) {
      anchor.parentNode.insertBefore(box, anchor.nextSibling);
    } else {
      item.appendChild(box);
    }
  }
  function markDone(item, qid) {
    item.setAttribute('data-zlt-done', '1');
    if (qid) { translatedIds[qid] = true; delete translatingIds[qid]; }
  }
  function markSkip(item, qid) {
    // v1.0.22：无需翻译/译文与原文相同，打 skip 标记，之后扫描不再发请求
    item.setAttribute('data-zlt-skip', '1');
    markDone(item, qid);
  }
  function hasVietnamese(s) { return /[\u0103\u00e2\u0111\u00ea\u00f4\u01a1\u01b0\u00e0-\u1ef9]/i.test(String(s || '')); }
  var cfgGen = 0; // 切换“收到的消息翻译成”语言时自增，旧语言在途回调作废
  function textSig(s) {
    s = String(s || '');
    var h = s.length >>> 0;
    var step = Math.max(1, Math.floor(s.length / 24));
    for (var i = 0; i < s.length; i += step) h = ((h * 31) + s.charCodeAt(i)) >>> 0;
    return s.length + ':' + h.toString(36);
  }
  function removeOwnBoxes(item) {
    try {
      var boxes = item.querySelectorAll('.zalocn-trans-box');
      for (var i = 0; i < boxes.length; i++) {
        if (boxes[i].parentNode) boxes[i].parentNode.removeChild(boxes[i]);
      }
    } catch (e) {}
  }
  function resetVisibleTranslations() {
    cfgGen++;
    try {
      var items = document.querySelectorAll('[data-qId]');
      for (var i = 0; i < items.length; i++) {
        var el = items[i];
        var q = el.getAttribute('data-qId') || '';
        removeOwnBoxes(el);
        el.removeAttribute('data-zlt-done');
        el.removeAttribute('data-zlt-skip');
        el.removeAttribute('data-zlt-sig');
        if (q) { delete translatedIds[q]; delete failCount[q]; delete translatingIds[q]; }
      }
      scanAll();
    } catch (e) {}
  }
  function processItem(item, urgent) {
    if (!item.getAttribute) return;
    // 撤回追溯气泡优先处理（独立于 autoTranslate 开关，撤回翻译跟随 showRecall 语义）
    try { if (tryTranslateRecall(item, urgent)) return; } catch (e) { log('recall translate error', e); }
    if (!CFG.autoTranslate) return;
    // 自己发的消息：translateOwn 开时也翻（翻成 incomingTarget，方便核对自己发了什么）；
    // 关时跳过。已是目标语言的（比如自己发的中文）由 needsTranslate 挡下，不会重复翻。
    if (isOutgoing(item) && !CFG.translateOwn) return;
    var qid = item.getAttribute('data-qId') || '';
    var text = extractText(item);
    // 节点刚插入时文字可能还没渲染（空文本），不标记，等文字出现后的变更事件再处理。
    if (!text) return;
    var sig = textSig(text);
    var prevSig = item.getAttribute('data-zlt-sig') || '';
    var prevQid = item.getAttribute('data-zlt-qid') || '';
    // v1.0.23：虚拟列表复用节点/消息被编辑（qId 或文本变了）时，清掉旧标记与旧译文框，重新处理。
    if (prevSig && (prevSig !== sig || (qid && prevQid && prevQid !== qid))) {
      removeOwnBoxes(item);
      item.removeAttribute('data-zlt-done');
      item.removeAttribute('data-zlt-skip');
      if (prevQid) { delete translatedIds[prevQid]; delete failCount[prevQid]; }
      if (qid) { delete translatedIds[qid]; delete failCount[qid]; }
    }
    item.setAttribute('data-zlt-sig', sig);
    item.setAttribute('data-zlt-qid', qid);
    if (item.getAttribute('data-zlt-done')) {
      if (item.getAttribute('data-zlt-skip')) return;
      if (item.querySelector('.zalocn-trans-box, .zalocn-recall-trans')) return; // 已有译文框或失败提示
      // React 重渲染清掉译文框后，只从本地缓存补回，绝不自动再发网络请求；
      // 失败提示也只补回来，重试必须由用户点击触发。
      var doneKey = (CFG.incomingTarget || 'zh-hans') + '|' + text;
      if (textCache[doneKey]) { insertTranslation(item, textCache[doneKey]); return; }
      if (qid && failCount[qid] >= 1 && !isOutgoing(item)) { insertFailNote(item, qid); }
      return;
    }
    if (qid && translatedIds[qid]) { markDone(item, qid); return; }
    if (qid && translatingIds[qid]) return;                  // 正在翻译中，等回调
    // 自己发的含中文消息（通常是中文+越南语双语）不再送去翻译，避免被反复请求占满队列。
    if (isOutgoing(item) && CFG.incomingTarget.indexOf('zh') === 0 && hasCJK(text)) {
      markSkip(item, qid);
      return;
    }
    if (!needsTranslate(text, CFG.incomingTarget) || !worthTranslating(text)) {
      markSkip(item, qid);
      return;
    }
    // 缓存 key 带目标语言。切换「收到的消息翻译成」语言后，同一句原文重新翻译。
    var cacheKey = (CFG.incomingTarget || 'zh-hans') + '|' + text;
    if (textCache[cacheKey]) { insertTranslation(item, textCache[cacheKey]); markDone(item, qid); return; }
    var genAt = cfgGen;
    if (qid) translatingIds[qid] = true;
    translateText(text, CFG.incomingTarget, function (ok, out) {
      if (qid) delete translatingIds[qid];
      if (genAt !== cfgGen) return; // 目标语言已切换，旧请求作废
      if (!document.contains(item)) return;
      if (extractText(item) !== text) { item.removeAttribute('data-zlt-done'); processItem(item, true); return; }
      if (ok && out) {
        // 译文与原文相同（本来就是目标语言/专有名词）：打 skip 标记，不再重复请求
        if (sameText(out, text)) { markSkip(item, qid); return; }
        if (out !== text) {
          textCache[cacheKey] = out;
          saveCache();
          insertTranslation(item, out);
        }
        markDone(item, qid);
        return;
      }
      // 失败不再自动重试，避免无限循环请求；显示可点击提示，点击才重试。
      var n = (qid ? (failCount[qid] || 0) : 0) + 1;
      if (qid) failCount[qid] = n;
      log('translate failed for qid', qid, 'attempt', n);
      insertFailNote(item, qid);
      markDone(item, qid);
    }, urgent);
  }
  function scanAll() {
    // 主窗口正常消息走 Frame 布局，容器是 [data-qId]（id=message-frame_*），
    // 没有 .chat-item 类；chat-item 只用于非 Frame/非 Custom 布局。
    // 所以用 [data-qId] 选全部消息容器，收发由 isOutgoing 判断。
    var items = document.querySelectorAll('[data-qId]');
    if (items.length && !scanAll._logged) { scanAll._logged = true; log('scanAll found', items.length, 'messages (data-qId)'); }
    // 从新到旧入队：当前会话最新的消息优先翻译，历史消息随后补齐。
    for (var i = items.length - 1; i >= 0; i--) processItem(items[i], false);
  }
  var observer = null, observedRoot = null;
  var pendingRescan = null;
  function scheduleRescan(ms) {
    if (pendingRescan) return;
    pendingRescan = setTimeout(function () {
      pendingRescan = null;
      try { installTranslateButton(); } catch (e) {}
      try { scanAll(); } catch (e) {}
      try { writeBootDiag(); } catch (e) {}
    }, ms || 150);
  }
  function nearestMsg(n) {
    var el = n && n.nodeType === 1 ? n : (n && n.parentNode);
    while (el && el !== document.body) {
      if (el.getAttribute && el.getAttribute('data-qId')) return el;
      el = el.parentElement;
    }
    return null;
  }
  var eventsBound = false;
  function bindEvents() {
    if (eventsBound) return;
    eventsBound = true;
    // v1.0.22：事件驱动（点击切换会话/按钮、滚动加载历史消息）触发一次扫描，不再定时轮询。
    try { document.addEventListener('click', function () { scheduleRescan(150); }, true); } catch (e) {}
    try { document.addEventListener('scroll', function () { scheduleRescan(200); }, true); } catch (e) {}
  }
  function startObserver() {
    var root = document.body || document.documentElement;
    if (!root) return;
    if (observer && observedRoot === root && document.contains(root)) return;
    if (observer) observer.disconnect();
    observedRoot = root;
    observer = new MutationObserver(function (muts) {
      var needScan = false;
      for (var i = 0; i < muts.length; i++) {
        var m = muts[i];
        if (m.type === 'characterData') {
          var owner0 = nearestMsg(m.target);
          if (owner0) { processItem(owner0, true); needScan = true; }
          continue;
        }
        for (var r = 0; r < m.removedNodes.length; r++) {
          var rn = m.removedNodes[r];
          if (rn.nodeType === 1 && rn.classList && rn.classList.contains('zalocn-trans-box')) needScan = true; // 译文框被清，稍后从缓存补回
        }
        for (var j = 0; j < m.addedNodes.length; j++) {
          var n = m.addedNodes[j];
          if (n.nodeType === 3) {
            var ownerT = nearestMsg(m.target);
            if (ownerT) { processItem(ownerT, true); needScan = true; }
            continue;
          }
          if (n.nodeType !== 1) continue;
          if (n.classList && (n.classList.contains('zalocn-trans-box') || n.classList.contains('zalocn-settings-panel') || n.classList.contains('zalocn-recall-box') || n.classList.contains('zalocn-recall-tr') || n.classList.contains('zalocn-recall-trans'))) continue;
          needScan = true;
          if (n.getAttribute && n.getAttribute('data-qId')) {
            processItem(n, true);
          } else if (n.querySelectorAll) {
            var subs = n.querySelectorAll('[data-qId]');
            if (subs.length) {
              for (var k = subs.length - 1; k >= 0; k--) processItem(subs[k], true);
            } else {
              var owner = nearestMsg(m.target);
              if (owner) processItem(owner, true);
            }
          }
        }
      }
      if (needScan) scheduleRescan(120);
    });
    observer.observe(root, { childList: true, subtree: true, characterData: true });
    log('observer started on', root.tagName);
  }

  // ---------- 说：译按钮 ----------
  // 找输入框：优先从按钮就近找——按钮在 .normal-buttons-group 里，
  // 同属 .chat-input-container，左栏 #chat-input-content-id 就是输入区；
  // 在里面找可编辑元素（contenteditable / textarea / role=textbox）。
  // 再加全局兜底（.zcinput-root、ProseMirror、任意 contenteditable）。
  function getEditor(fromBtn) {
    var container = null;
    if (fromBtn && fromBtn.closest) {
      try { container = fromBtn.closest('.chat-input-container'); } catch (e) {}
    }
    if (!container) container = document.querySelector('.chat-input-container');
    if (container) {
      var ed = container.querySelector('[contenteditable]:not([contenteditable="false"])')
        || container.querySelector('textarea')
        || container.querySelector('[role="textbox"]');
      if (ed) return ed;
      // 输入区容器本身也可能就是可编辑元素
      var content = container.querySelector('#chat-input-content-id')
        || container.querySelector('.chat-input-content')
        || container.querySelector('.chat-input-scrollable');
      if (content) {
        var inner = content.querySelector('[contenteditable]') || content.querySelector('textarea');
        if (inner) return inner;
        if (content.isContentEditable) return content;
      }
    }
    var root = document.querySelector('.zcinput-root[data-component="rtf-container"]')
      || document.querySelector('.zcinput-root');
    if (root) {
      var ed2 = root.querySelector('[contenteditable]:not([contenteditable="false"])');
      if (ed2) return ed2;
    }
    return document.querySelector('.ProseMirror[contenteditable="true"]')
      || document.querySelector('.chat-input-container [contenteditable="true"]')
      || document.querySelector('[contenteditable="true"]')
      || document.querySelector('[contenteditable]:not([contenteditable="false"])')
      || document.querySelector('textarea');
  }
  function getEditorText(ed) {
    if (!ed) return '';
    // textarea/input 用 value，contenteditable 用 innerText/textContent
    if (ed.tagName === 'TEXTAREA' || ed.tagName === 'INPUT') return (ed.value || '').trim();
    return getText(ed).replace(/\u200b/g, '').trim();
  }
  function setEditorText(ed, text) {
    if (!ed) return false;
    // textarea/input：直接设 value 并派发 input 事件
    if (ed.tagName === 'TEXTAREA' || ed.tagName === 'INPUT') {
      try {
        ed.focus();
        ed.value = text;
        ed.dispatchEvent(new Event('input', { bubbles: true }));
        ed.dispatchEvent(new Event('change', { bubbles: true }));
        return true;
      } catch (e) { return false; }
    }
    try { ed.focus(); } catch (e) {}
    var ok = false;
    try {
      var sel = window.getSelection();
      sel.selectAllChildren(ed);
      ok = document.execCommand('insertText', false, text);
    } catch (e) {}
    if (!ok) {
      // 兜底：先清后填，再派发 input 事件让 ProseMirror 同步状态
      try {
        document.execCommand('selectAll', false, null);
        ok = document.execCommand('insertText', false, text);
      } catch (e2) {}
    }
    if (!ok) {
      try {
        ed.textContent = text;
        ed.dispatchEvent(new Event('input', { bubbles: true }));
        ok = true;
      } catch (e3) {}
    }
    try { ed.focus(); } catch (e) {}
    return ok;
  }
  // 持久化安装：切换会话时输入区会重建，按钮会被一起销毁；
  // 每轮检查按钮是否还在 DOM 里，不在就重装（不靠一次性 flag）。
  function installTranslateButton() {
    var existing = document.querySelector('.zalocn-translate-btn');
    if (existing && document.contains(existing)) return true;
    var group = document.querySelector('.normal-buttons-group')
      || document.querySelector('.chat-input-btns')
      || document.querySelector('.rtf-buttons-group');
    var ed = getEditor();
    if (!group || !ed) return false;
    var btn = document.createElement('button');
    btn.type = 'button';
    btn.className = 'zalocn-translate-btn';
    btn.textContent = '译';
    btn.title = '翻译成' + langName(CFG.outgoingTarget) + '（填回输入框，不自动发）';
    btn.style.cssText = 'margin:0 4px;padding:2px 10px;border:1px solid #0068FF;border-radius:6px;background:#fff;color:#0068FF;font-size:13px;font-weight:600;cursor:pointer;flex:none;';
    btn.addEventListener('click', function (ev) {
      ev.preventDefault(); ev.stopPropagation();
      var editor = getEditor(btn);
      // 各失败分支给明确提示，不静默：找不到输入框 / 没输文字 / 翻译失败
      if (!editor) { btn.textContent = '找不到输入框'; log('translate button: editor not found'); setTimeout(function () { btn.textContent = '译'; }, 2000); return; }
      var text = getEditorText(editor);
      if (!text) { btn.textContent = '先输入文字'; setTimeout(function () { btn.textContent = '译'; }, 1500); return; }
      if (CFG.outgoingTarget === 'zh-hans' && isChinese(text)) { btn.textContent = '已是中文'; setTimeout(function () { btn.textContent = '译'; }, 1500); return; }
      btn.textContent = '翻译中…'; btn.disabled = true;
      translateText(text, CFG.outgoingTarget, function (ok, out) {
        btn.disabled = false; btn.textContent = '译';
        if (!ok || !out) { btn.textContent = '翻译失败'; log('translate button: api failed'); setTimeout(function () { btn.textContent = '译'; }, 2000); return; }
        if (String(out).trim() === text.trim()) { btn.textContent = '已是目标语言'; setTimeout(function () { btn.textContent = '译'; }, 1500); return; }
        // keepOriginal 开：原文一行 + 译文一行填回；关：只填译文（和安卓面板同名选项一致）
        var filled = CFG.keepOriginal ? (text + '\n' + out) : out;
        if (!setEditorText(getEditor(btn), filled)) { btn.textContent = '填回失败'; log('translate button: setEditorText failed'); setTimeout(function () { btn.textContent = '译'; }, 2000); }
      }, true);
    });
    group.insertBefore(btn, group.firstChild);
    installSettingsButton(group);
    log('translate button installed');
    return true;
  }

  // ---------- 设置面板（和安卓面板一样可调） ----------
  // 浮层挂在 document.body 下（React 管不着，不会被重渲染删掉）；
  // 齿轮按钮和「译」按钮一起装在 .normal-buttons-group 里，同样走持久化重装。
  var panelEl = null;
  function escAttr(s) {
    return String(s || '').replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');
  }
  function langOptionsHtml(selected) {
    var h = '';
    for (var i = 0; i < LANGS.length; i++) {
      h += '<option value="' + LANGS[i][0] + '"' + (LANGS[i][0] === selected ? ' selected' : '') + '>' + LANGS[i][1] + '</option>';
    }
    return h;
  }
  function buildSettingsPanel() {
    if (panelEl && document.contains(panelEl)) return panelEl;
    var p = document.createElement('div');
    p.className = 'zalocn-settings-panel';
    p.style.cssText = 'position:fixed;right:16px;bottom:96px;width:340px;max-height:72vh;overflow-y:auto;z-index:999999;background:#fff;border:1px solid #e5e7eb;border-radius:12px;box-shadow:0 8px 32px rgba(0,0,0,.18);padding:16px;font-family:inherit;font-size:13px;color:#1f2937;display:none;';
    p.innerHTML =
      '<div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:10px;">' +
        '<div style="font-size:15px;font-weight:700;">翻译设置</div>' +
        '<button type="button" data-act="close" style="border:none;background:none;font-size:18px;cursor:pointer;color:#6b7280;">×</button>' +
      '</div>' +
      '<div style="color:#6b7280;font-size:12px;margin-bottom:12px;">边输边自动保存；点面板外或按 Esc 自动关闭。</div>' +
      '<label style="display:block;margin-bottom:4px;font-weight:600;">收到的消息翻译成</label>' +
      '<select data-field="incomingTarget" style="width:100%;padding:6px;border:1px solid #d1d5db;border-radius:6px;margin-bottom:10px;">' + langOptionsHtml(CFG.incomingTarget) + '</select>' +
      '<label style="display:block;margin-bottom:4px;font-weight:600;">“译”按钮翻译成</label>' +
      '<select data-field="outgoingTarget" style="width:100%;padding:6px;border:1px solid #d1d5db;border-radius:6px;margin-bottom:10px;">' + langOptionsHtml(CFG.outgoingTarget) + '</select>' +
      '<label style="display:block;margin-bottom:10px;"><input type="checkbox" data-field="autoTranslate"' + (CFG.autoTranslate ? ' checked' : '') + '> 信息自动翻译（收到消息自动出译文）</label>' +
      '<label style="display:block;margin-bottom:10px;"><input type="checkbox" data-field="showRecall"' + (CFG.showRecall ? ' checked' : '') + '> 显示撤回信息（撤回后在气泡追溯原文，可关）</label>' +
      '<label style="display:block;margin-bottom:12px;"><input type="checkbox" data-field="translateOwn"' + (CFG.translateOwn ? ' checked' : '') + '> 翻译自己发送的消息（自己发的越南语也翻成中文，方便核对）</label>' +
      '<label style="display:block;margin-bottom:12px;"><input type="checkbox" data-field="keepOriginal"' + (CFG.keepOriginal ? ' checked' : '') + '> “译”按钮同时保留原文（中文一行 + 越南语一行；不勾只填越南语）</label>' +
      '<label style="display:block;margin-bottom:4px;font-weight:600;">API 地址</label>' +
      '<input type="text" data-field="apiUrl" value="' + escAttr(CFG.apiUrl) + '" style="width:100%;padding:6px;border:1px solid #d1d5db;border-radius:6px;margin-bottom:10px;box-sizing:border-box;">' +
      '<label style="display:block;margin-bottom:4px;font-weight:600;">API 密钥（可空）</label>' +
      '<input type="password" data-field="apiKey" value="' + escAttr(CFG.apiKey) + '" placeholder="bilibili 公开接口不用填" style="width:100%;padding:6px;border:1px solid #d1d5db;border-radius:6px;margin-bottom:10px;box-sizing:border-box;">' +
      '<label style="display:block;margin-bottom:4px;font-weight:600;">模型</label>' +
      '<input type="text" data-field="model" value="' + escAttr(CFG.model) + '" style="width:100%;padding:6px;border:1px solid #d1d5db;border-radius:6px;margin-bottom:10px;box-sizing:border-box;">' +
      '<label style="display:block;margin-bottom:4px;font-weight:600;">翻译提示词（只对大模型生效）</label>' +
      '<textarea data-field="customPrompt" rows="3" placeholder="地名对照合并写，如 老街-Lào Cai，河内-Hà Nội" style="width:100%;padding:6px;border:1px solid #d1d5db;border-radius:6px;margin-bottom:12px;box-sizing:border-box;resize:vertical;"></textarea>' +
      '<div style="display:flex;gap:8px;align-items:center;">' +
        '<button type="button" data-act="test" style="padding:6px 14px;border:1px solid #0068FF;border-radius:6px;background:#0068FF;color:#fff;font-size:13px;cursor:pointer;">测试当前配置</button>' +
        '<span data-role="saved" style="font-size:12px;color:#16a34a;"></span>' +
      '</div>' +
      '<div data-role="test-result" style="margin-top:8px;font-size:12px;color:#374151;white-space:pre-wrap;word-break:break-word;"></div>';
    p.querySelector('[data-field="customPrompt"]').value = CFG.customPrompt || '';
    // 自动保存：change（下拉/勾选/失焦）+ input（文本框边输边存，防抖 400ms）
    p.addEventListener('change', function () { saveFromPanel(); });
    var saveTimer = null;
    p.addEventListener('input', function () {
      if (saveTimer) clearTimeout(saveTimer);
      saveTimer = setTimeout(function () { saveTimer = null; saveFromPanel(true); }, 400);
    });
    p.querySelector('[data-act="close"]').addEventListener('click', function () { saveFromPanel(); closeSettings(); });
    p.querySelector('[data-act="test"]').addEventListener('click', function () { testFromPanel(); });
    // 点击面板外 / 齿轮外：先保存再关闭（不用再点齿轮或 ×）
    // 用 mousedown 捕获阶段，避免 Zalo 自己的 handler stopPropagation 吞掉事件。
    // 齿轮 click 已 stopPropagation，但这里用 mousedown 仍需显式排除齿轮本身，
    // 否则「点齿轮关面板」会变成 mousedown 关、click 又开，出现闪一下。
    setTimeout(installOutsideCloser, 0);
    document.body.appendChild(p);
    panelEl = p;
    return p;
  }
  var outsideCloserInstalled = false;
  function installOutsideCloser() {
    if (outsideCloserInstalled) return;
    outsideCloserInstalled = true;
    // mousedown 捕获：先于 React/Zalo 的 click 处理，避免被 stopPropagation 吞掉
    document.addEventListener('mousedown', function (ev) {
      if (!panelEl || panelEl.style.display !== 'block') return;
      var t = ev.target;
      if (!t) return;
      // 面板内点击不关（含下拉、测试按钮、输入框）
      if (panelEl.contains && panelEl.contains(t)) return;
      // 齿轮本身不关：交给它自己的 click toggle，避免闪一下
      var gear = document.querySelector('.zalocn-settings-btn');
      if (gear && (gear === t || (gear.contains && gear.contains(t)))) return;
      saveFromPanel();
      closeSettings();
    }, true);
    // Esc 也能关（顺手），同样保存
    document.addEventListener('keydown', function (ev) {
      if (!panelEl || panelEl.style.display !== 'block') return;
      if (ev.key === 'Escape' || ev.keyCode === 27) { saveFromPanel(); closeSettings(); }
    }, true);
    log('outside-click closer installed');
  }
  // silent=true：打字防抖保存时不弹“已保存”提示，避免每敲一个字闪一次
  function saveFromPanel(silent) {
    var p = panelEl;
    if (!p || !document.contains(p)) return;
    var cfg = {};
    try { cfg = JSON.parse(localStorage.getItem('zalocn-config') || '{}') || {}; } catch (e) { cfg = {}; }
    var fields = p.querySelectorAll('[data-field]');
    for (var i = 0; i < fields.length; i++) {
      var f = fields[i], k = f.getAttribute('data-field');
      if (f.type === 'checkbox') cfg[k] = !!f.checked;
      else cfg[k] = f.value;
    }
    try { localStorage.setItem('zalocn-config', JSON.stringify(cfg)); } catch (e) {}
    // 撤回追溯引擎跑在 worker 上下文，可能与 renderer 的 localStorage 隔离；
    // 双写独立 key，并尝试 BroadcastChannel 通知，确保开关立即生效。
    // v1.0.23：用刚保存的新值 cfg 而不是旧 CFG，否则开关要再点一次才生效。
    try { localStorage.setItem('zalocn-recall-trace', cfg.showRecall === false ? '0' : '1'); } catch (e) {}
    try {
      if (window.BroadcastChannel) {
        var bc = new BroadcastChannel('zalocn-config');
        bc.postMessage({ showRecall: cfg.showRecall !== false });
        setTimeout(function () { try { bc.close(); } catch (e) {} }, 100);
      }
    } catch (e) {}
    var prevIncoming = CFG.incomingTarget;
    var prevAuto = CFG.autoTranslate;
    CFG = loadConfig();
    engineCooldown = {}; // v1.0.25：配置已变，清空引擎冷却立即生效
    if (prevIncoming !== CFG.incomingTarget) resetVisibleTranslations();
    else if (!prevAuto && CFG.autoTranslate) scheduleRescan(50);
    // 「译」按钮标题跟着新目标语言走
    var btn = document.querySelector('.zalocn-translate-btn');
    if (btn) btn.title = '翻译成' + langName(CFG.outgoingTarget) + '（填回输入框，不自动发）';
    var saved = p.querySelector('[data-role="saved"]');
    if (saved && !silent) {
      saved.textContent = '已保存';
      setTimeout(function () { if (saved) saved.textContent = ''; }, 1500);
    }
    log('settings saved, incoming->' + CFG.incomingTarget + ', outgoing->' + CFG.outgoingTarget);
  }
  function testFromPanel() {
    var p = panelEl;
    if (!p) return;
    saveFromPanel();
    var res = p.querySelector('[data-role="test-result"]');
    if (res) res.textContent = '正在测试…';
    // 测中文→“译”按钮目标语言，能通就说明 API 配置可用
    translateText('你好，今天天气怎么样？', CFG.outgoingTarget, function (ok, out) {
      if (!res || !document.contains(res)) return;
      if (ok && out) res.textContent = '当前配置能正常使用。测试译文：' + out;
      else res.textContent = '测试失败：API 不通或配置有误，请检查 API 地址/密钥/模型与网络。';
    }, true);
  }
  function openSettings() {
    var p = buildSettingsPanel();
    // 每次打开都按当前配置刷新表单值
    var fields = p.querySelectorAll('[data-field]');
    for (var i = 0; i < fields.length; i++) {
      var f = fields[i], k = f.getAttribute('data-field');
      if (f.type === 'checkbox') f.checked = !!CFG[k];
      else if (f.tagName === 'SELECT' || f.tagName === 'INPUT' || f.tagName === 'TEXTAREA') f.value = CFG[k] || '';
    }
    var res = p.querySelector('[data-role="test-result"]');
    if (res) res.textContent = '';
    p.style.display = 'block';
  }
  function closeSettings() {
    if (panelEl) panelEl.style.display = 'none';
  }
  function toggleSettings() {
    if (panelEl && panelEl.style.display === 'block') closeSettings();
    else openSettings();
  }
  // 齿轮按钮：和「译」按钮一起装，点开设置面板
  function installSettingsButton(group) {
    if (document.querySelector('.zalocn-settings-btn')) return true;
    if (!group) return false;
    var btn = document.createElement('button');
    btn.type = 'button';
    btn.className = 'zalocn-settings-btn';
    btn.textContent = '⚙';
    btn.title = '翻译设置';
    btn.style.cssText = 'margin:0 4px;padding:2px 8px;border:1px solid #d1d5db;border-radius:6px;background:#fff;color:#374151;font-size:13px;cursor:pointer;flex:none;';
    btn.addEventListener('click', function (ev) {
      ev.preventDefault(); ev.stopPropagation();
      toggleSettings();
    });
    group.appendChild(btn);
    return true;
  }

  // ---------- 启动 ----------
  function writeBootDiag() {
    // 诊断用：把 DOM 观测结果落到 localStorage（只在启动和事件触发的扫描时更新，不再定时写）
    try {
      var _c = listContainer();
      localStorage.setItem('zalocn-boot', JSON.stringify({
        v: '1.0.25',
        msgs: document.querySelectorAll('[data-qId]').length,
        list: _c ? String(_c.id || _c.className || _c.tagName).slice(0, 60) : 'none',
        btn: !!document.querySelector('.zalocn-translate-btn'),
        group: !!document.querySelector('.normal-buttons-group'),
        auto: CFG.autoTranslate,
        href: location.href.slice(-40)
      }));
    } catch (e) {}
  }
  function boot() {
    // v1.0.22：不再使用 setInterval 定时巡检；全部由启动 / DOM 变化 / 点击 / 滚动事件触发。
    try { migrateOldRecallMarks(); } catch (e) { log('boot migrate error', e); }
    try { scanAll(); } catch (e) { log('boot scanAll error', e); }
    try { startObserver(); } catch (e) { log('boot observer error', e); }
    try { installTranslateButton(); } catch (e) { log('boot button error', e); }
    try { bindEvents(); } catch (e) { log('boot events error', e); }
    try { writeBootDiag(); } catch (e) {}
    log('zalocn translate v1.0.25 ready, incoming->' + CFG.incomingTarget + ', outgoing->' + CFG.outgoingTarget);
  }
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', boot);
  else boot();
})();
