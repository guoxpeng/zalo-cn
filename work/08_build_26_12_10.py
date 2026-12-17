# -*- coding: utf-8 -*-
"""
08_build_26_12_10.py -- 为 26.12.10 一次性构建：汉化 + 译按钮 + 自检追溯

源：work/_src_26_12_10（从 26.12.10 官方 app.asar 解包）
输出：work/dist_26_12_10/app_zh.asar

步骤：
  1) 用 zh_dict.json / zh_text.json 汉化 lang-vi chunk 与 inline vi 字段
  2) 改语言菜单标签为「中文」
  3) 把 zalocn-translate.js 复制进来，并在 index.html / compact-app.html 加引用
  4) 在 3 个含撤回逻辑的 bundle 注入自检引擎 + 原文恢复 + 诊断面板
"""
import os, re, sys, io, glob, json, shutil, subprocess

HERE = os.path.dirname(os.path.abspath(__file__))
SRC = os.path.join(HERE, "_src_26_12_10")
BUILD = os.path.join(HERE, "build_26_12_10")
DIST = os.path.join(HERE, "dist_26_12_10")
OLD_TRANSLATE = os.path.join(HERE, "_selftest_src", "pc-dist", "zalocn-translate.js")
MARK = "__ZH_SELFTEST_V2__"

# 复用 07_selftest.py 里的引擎/面板/恢复函数。
# 用 exec 加载并去掉它顶部的 stdout 重定向与 main 调用，避免污染本进程 stdout。
_src07 = open(os.path.join(HERE, "07_selftest.py"), encoding="utf-8").read()
_src07 = _src07.replace('sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")', '')
_src07 = _src07.replace('if __name__ == "__main__":\n    main()', '')
_ns = {"__file__": os.path.join(HERE, "07_selftest.py"), "__name__": "_st_lib"}
exec(compile(_src07, "07_selftest.py", "exec"), _ns)


class _ST:
    ENGINE = _ns["ENGINE"]; PANEL = _ns["PANEL"]
    hook_put = staticmethod(_ns["hook_put"])
    recover_iife = staticmethod(_ns["recover_iife"])
    inject_engine = staticmethod(_ns["inject_engine"])
    process_compact = staticmethod(_ns["process_compact"])

st = _ST()


def js_unescape(s):
    out = []
    i = 0
    mp = {"n": "\n", "t": "\t", "r": "\r", '"': '"', "\\": "\\", "/": "/", "b": "\b", "f": "\f", "0": "\0"}
    while i < len(s):
        c = s[i]
        if c == "\\" and i + 1 < len(s):
            n = s[i + 1]
            if n == "u":
                try:
                    out.append(chr(int(s[i+2:i+6], 16))); i += 6; continue
                except ValueError:
                    pass
            if n == "x":
                try:
                    out.append(chr(int(s[i+2:i+4], 16))); i += 4; continue
                except ValueError:
                    pass
            out.append(mp.get(n, n)); i += 2; continue
        out.append(c); i += 1
    return "".join(out)


def js_quote(content):
    s = content.replace("\\", "\\\\").replace('"', '\\"')
    s = s.replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t")
    s = s.replace("\u2028", "\\u2028").replace("\u2029", "\\u2029")
    return '"' + s + '"'


def main():
    assert os.path.isdir(SRC), "缺少 _src_26_12_10"
    # 避免 shutil.rmtree 触发宿主 safe-delete 闸；已存在则直接复用原始副本
    if not os.path.isdir(BUILD):
        shutil.copytree(SRC, BUILD)
    print("源目录就绪:", BUILD)

    zh_dict = json.load(open(os.path.join(HERE, "zh_dict.json"), encoding="utf-8"))
    zh_text = json.load(open(os.path.join(HERE, "zh_text.json"), encoding="utf-8"))
    vi_dict = json.load(open(os.path.join(HERE, "lang_vi.json"), encoding="utf-8"))

    # ---- 1) 汉化 lang-vi chunk ----
    chunk = glob.glob(os.path.join(BUILD, "pc-dist", "lazy", "lang-vi.*.js"))[0]
    src = open(chunk, encoding="utf-8").read()
    marker = "JSON.parse('"
    i = src.index(marker) + len(marker)
    j = i
    while True:
        if src[j] == "\\": j += 2; continue
        if src[j] == "'": break
        j += 1
    inner = src[i:j]
    mp = {"n": "\n", "t": "\t", "r": "\r", '"': '"', "\\": "\\", "/": "/", "b": "\b", "f": "\f", "0": "\0"}
    out = []; k = 0
    while k < len(inner):
        c = inner[k]
        if c == "\\" and k + 1 < len(inner):
            n = inner[k+1]
            if n == "u": out.append(chr(int(inner[k+2:k+6], 16))); k += 6; continue
            if n == "x": out.append(chr(int(inner[k+2:k+4], 16))); k += 4; continue
            out.append(mp.get(n, n)); k += 2; continue
        out.append(c); k += 1
    vi_live = json.loads("".join(out))
    new_dict = {}
    changed = 0
    for key, val in vi_live.items():
        zh = zh_dict.get(key)
        if zh is not None and zh != val: changed += 1
        new_dict[key] = zh if zh is not None else val
    new_json = json.dumps(new_dict, ensure_ascii=False, separators=(",", ":"))
    esc = new_json.replace("\\", "\\\\").replace("'", "\\'")
    assert js_unescape(esc) == new_json, "escaping round-trip failed"
    open(chunk, "w", encoding="utf-8", newline="").write(src[:i] + esc + src[j:])
    print("lang-vi 汉化: keys=%d changed=%d" % (len(new_dict), changed))

    # ---- 2) inline vi 字段 ----
    FLAT = re.compile(r"\{[^{}]*\}")
    PROP = re.compile(r"\b(vi)\b\s*:\s*(\"(?:[^\"\\]|\\.)*\")")
    inline_map = json.load(open(os.path.join(HERE, "inline.json"), encoding="utf-8"))
    total = 0
    for rel in inline_map.keys():
        # hash 可能变，用同前缀重新定位
        base = re.sub(r"\.[0-9a-f]{20}\.js$", "", rel)
        hits = glob.glob(os.path.join(BUILD, base + ".*.js"))
        if not hits:
            continue
        p = hits[0]
        s = open(p, encoding="utf-8").read()
        repl = []
        for om in FLAT.finditer(s):
            for m in PROP.finditer(om.group(0)):
                val = js_unescape(m.group(2)[1:-1])
                if val in zh_text and zh_text[val] != val:
                    repl.append((om.start() + m.start(2) + 1, om.start() + m.end(2) - 1, zh_text[val]))
        for a, b, zh in sorted(repl, reverse=True):
            s = s[:a] + js_quote(zh)[1:-1] + s[b:]
        if repl:
            open(p, "w", encoding="utf-8", newline="").write(s)
            total += len(repl)
    print("inline vi 字段替换:", total)

    # ---- 3) 语言菜单标签 ----
    labels = 0
    for base in ("pc-dist", "main-dist"):
        root = os.path.join(BUILD, base)
        if not os.path.isdir(root): continue
        for dp, _dn, fns in os.walk(root):
            for fn in fns:
                if not fn.endswith(".js"): continue
                p = os.path.join(dp, fn)
                s = open(p, encoding="utf-8").read()
                n = s.count('text:"Tiếng Việt"') + s.count('text:"Ti\\u1ebfng Vi\\u1ec7t"')
                if n:
                    s = s.replace('text:"Tiếng Việt"', 'text:"中文"').replace('text:"Ti\\u1ebfng Vi\\u1ec7t"', 'text:"中文"')
                    open(p, "w", encoding="utf-8", newline="").write(s)
                    labels += n
    print("语言标签替换:", labels)

    # ---- 4) 译按钮脚本 + HTML 引用 ----
    assert os.path.exists(OLD_TRANSLATE), "缺少旧版 zalocn-translate.js"
    shutil.copy2(OLD_TRANSLATE, os.path.join(BUILD, "pc-dist", "zalocn-translate.js"))
    # 关键：聊天主 UI 在 shared-worker.html（加载 default-login-main-startup-shared-worker
    # 那个 17.9MB bundle，内含 .normal-buttons-group 输入框工具栏）。只注 index/compact
    # 的话脚本只在登录页跑，聊天窗口根本没有注入 → 译按钮/齿轮/译文全不出。
    # 稳妥起见给所有 HTML 都注入，避免再漏窗口。
    for html in sorted(os.listdir(os.path.join(BUILD, "pc-dist"))):
        if not html.endswith(".html"):
            continue
        p = os.path.join(BUILD, "pc-dist", html)
        s = open(p, encoding="utf-8").read()
        if "zalocn-translate.js" not in s and "</body>" in s:
            s = s.replace("</body>", '<script src="zalocn-translate.js"></script></body>')
            open(p, "w", encoding="utf-8", newline="").write(s)
            print("HTML 注入译脚本:", html)

    # ---- 5) 自检追溯注入（3 个 bundle） ----
    compact = glob.glob(os.path.join(BUILD, "pc-dist", "compact-app-pc.*.js"))[0]
    worker = glob.glob(os.path.join(BUILD, "pc-dist", "lazy", "default-login-main-startup-shared-worker.*.js"))[0]
    startup = glob.glob(os.path.join(BUILD, "pc-dist", "lazy", "main-startup.*.js"))[0]

    # compact：保持 __SCRIPT_TYPE__="renderer", 开头原样，引擎插在其后
    s = open(compact, encoding="utf-8").read()
    head = '__SCRIPT_TYPE__="renderer",'
    assert s.startswith(head), "compact 开头不符"
    eng = st.ENGINE.replace("__BID__", "compact")
    s2, ci = st.process_compact(s)     # 它会在开头放引擎、末尾放 PANEL
    assert s2.startswith(eng + ";"), "引擎前缀不符"
    s2 = head + s2[len(eng) + 1:]      # 把引擎挪到 head 之后
    s2, nput = st.hook_put(s2)
    open(compact, "w", encoding="utf-8", newline="").write(s2)
    print("compact 注入:", ci, "put hooks:", nput)

    # worker：注入点变量可能不同，先探测再替换（通用 convertToRecalled 包裹）
    s = open(worker, encoding="utf-8").read()
    winfo = {"W": 0}
    # 通用模式：X.default.convertToRecalled(Y) 且后跟 Y.msgType= 的，用函数包裹
    pat = re.compile(r'(\w+)\.default\.convertToRecalled\((\w+)\)')
    def repl(m):
        obj, var = m.group(1), m.group(2)
        winfo["W"] += 1
        return (obj + '.default.convertToRecalled(' + var + '),' + st.recover_iife(var, 'W'))
    s = pat.sub(repl, s)
    # 去掉对 convertToRecalled 定义自身的误伤（签名 convertToRecalled(t){ 不匹配上面正则）
    s, nput = st.hook_put(s)
    s = st.inject_engine(s, "worker")
    open(worker, "w", encoding="utf-8", newline="").write(s)
    print("worker 注入:", winfo, "put hooks:", nput)

    # startup：modifyMessageData recall case
    s = open(startup, encoding="utf-8").read()
    # 用正则定位 case"recall" 中的 convertToRecalled 调用，在整条表达式末尾恢复
    m = re.search(r'(case"recall":[^;]{0,600}?convertToRecalled\(s\)[^;]*?)(;break;)', s)
    if m:
        s = s[:m.start(2)] + ',' + st.recover_iife('s', 'M') + s[m.start(2):]
        print("startup recall 注入成功")
    else:
        print("WARN: startup recall 模式未匹配")
    s = st.inject_engine(s, "startup")
    open(startup, "w", encoding="utf-8", newline="").write(s)

    # 标记
    for p in (compact, worker, startup):
        with open(p, "a", encoding="utf-8") as f:
            f.write("\n// " + MARK + "\n")

    # 语法校验
    for p in (compact, worker, startup):
        r = subprocess.run(["node", "--check", p], capture_output=True, text=True)
        if r.returncode != 0:
            print("SYNTAX ERROR", p, r.stderr[-500:]); sys.exit(1)
    print("语法校验通过")

    # ---- 6) 打包 ----
    if os.path.exists(DIST): shutil.rmtree(DIST)
    os.makedirs(DIST)
    out = os.path.join(DIST, "app_zh.asar")
    node_dir = os.path.dirname(shutil.which("node") or r"D:\Program Files\nodejs\node.exe")
    env = dict(os.environ); env["PATH"] = node_dir + os.pathsep + env.get("PATH", "")
    npx = os.path.join(node_dir, "npx.cmd")
    r = subprocess.run([npx, "--yes", "@electron/asar", "pack", BUILD, out, "--unpack", "**/native/**"],
                       capture_output=True, text=True, env=env, timeout=1200)
    if r.returncode != 0:
        print(r.stdout[-3000:]); print(r.stderr[-3000:]); sys.exit(1)
    print("输出:", out, os.path.getsize(out), "bytes")


if __name__ == "__main__":
    main()
