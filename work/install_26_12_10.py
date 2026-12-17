# -*- coding: utf-8 -*-
"""26.12.10 完整补丁安装：关 fuse -> 备份 -> 换包 -> 同步校验 -> 启动冒烟。
关键教训：26.12.10 exe 默认开 EnableEmbeddedAsarIntegrityValidation，
不先关掉它，任何重打包的 app.asar 都会导致启动失败。"""
import os, re, sys, time, shutil, hashlib, subprocess

ROOT = r"D:\Zalo\Zalo-26.12.10"
EXE = os.path.join(ROOT, "Zalo.exe")
RES = os.path.join(ROOT, "resources")
ASAR = os.path.join(RES, "app.asar")
META = os.path.join(ROOT, "update_meta.json")
SRC = os.path.join(os.path.dirname(os.path.abspath(__file__)), "dist_26_12_10", "app_zh.asar")


def npx():
    node_dir = os.path.dirname(shutil.which("node") or r"D:\Program Files\nodejs\node.exe")
    return os.path.join(node_dir, "npx.cmd")


def run(args, timeout=300):
    r = subprocess.run(args, capture_output=True, text=True, timeout=timeout,
                       encoding="utf-8", errors="replace")
    return r.returncode, (r.stdout or "") + (r.stderr or "")


def fuse_state():
    rc, out = run([npx(), "--yes", "@electron/fuses", "read", "--app", EXE])
    if "EnableEmbeddedAsarIntegrityValidation is Enabled" in out:
        return True
    if "EnableEmbeddedAsarIntegrityValidation is Disabled" in out:
        return False
    return None


def kill_zalo():
    run(["taskkill", "/F", "/IM", "Zalo.exe"], timeout=60)
    run(["taskkill", "/F", "/IM", "ZaloCap.exe"], timeout=60)
    time.sleep(2)


def main():
    assert os.path.isfile(SRC), "缺少补丁包: " + SRC
    kill_zalo()

    # 1) 关 fuse（只关 integrity，OnlyLoadAppFromAsar 保持开启）
    st = fuse_state()
    if st is True:
        bak = EXE + ".orig"
        if not os.path.exists(bak):
            shutil.copy2(EXE, bak)
        rc, out = run([npx(), "--yes", "@electron/fuses", "write", "--app", EXE,
                       "EnableEmbeddedAsarIntegrityValidation=off"], timeout=600)
        if rc != 0 or fuse_state() is not False:
            print("关闭 fuse 失败:", out[-1000:]); sys.exit(1)
        print("fuse: integrity validation -> Disabled")
    elif st is False:
        print("fuse: 已是 Disabled，跳过")
    else:
        print("fuse: 无法读取状态，放弃以免启动失败"); sys.exit(1)

    # 2) 备份并替换 asar
    ts = time.strftime("%Y%m%d_%H%M%S")
    shutil.copy2(ASAR, ASAR + ".bak_" + ts)
    shutil.copy2(SRC, ASAR)
    sha = hashlib.sha1(open(ASAR, "rb").read()).hexdigest()
    print("asar 已替换, sha1 =", sha)

    # 3) 同步 update_meta.json 校验值
    if os.path.isfile(META):
        s = open(META, encoding="utf-8").read()
        s2 = re.sub(r'("sha1":")[0-9a-f]{40}', lambda m: m.group(1) + sha, s)
        if s2 != s:
            shutil.copy2(META, META + ".bak_" + ts)
            open(META, "w", encoding="utf-8", newline="").write(s2)
        print("meta sha1 已同步")

    # 4) 启动冒烟
    subprocess.Popen(["explorer.exe", r"D:\Zalo\Zalo.exe"], shell=False)
    for _ in range(20):
        time.sleep(1)
        rc, out = run(["tasklist", "/FI", "IMAGENAME eq Zalo.exe"], timeout=30)
        if out.lower().count("zalo.exe") >= 3:
            print("启动成功（Zalo 进程已就绪）")
            return
    print("警告：20 秒内未检测到 Zalo 进程，请手动检查")


if __name__ == "__main__":
    main()
