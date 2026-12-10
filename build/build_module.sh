#!/usr/bin/env bash
# ============================================================================
# Zalo中文增强模块（com.zalocn）一键构建脚本 —— 跨平台版
#
# 用法：
#   bash build/build_module.sh
#   VERSION_CODE=33 VERSION_NAME=3.0.0 bash build/build_module.sh
#
# 依赖：
#   - JDK 8+（推荐 17 / 21）
#   - Android SDK：build-tools 35+（含 aapt2 / d8 / zipalign / apksigner）、platforms/android-34
#     注意：build-tools 34 的 d8 有 R8 bug（MethodParameters 空名导致 NPE），务必用 35 及以上
#   - python3（仅用于打 zip 包）
#
# 环境变量：
#   ANDROID_SDK_ROOT / ANDROID_HOME   SDK 路径（不设则自动探测常见位置）
#   ZALOZH_KEYSTORE                   签名证书路径（默认 ~/.config/zalocn/zalocn-release.keystore）
#   ZALOZH_KS_PASS / ZALOZH_KEY_PASS  证书口令（必填，无默认值；旧默认口令已作废）
#   ZALOZH_KEY_ALIAS                  别名（默认 zalocn）
#   OUT                               产物路径（默认 <repo>/Zalocn-E.apk）
#
# 签名安全（2026-11-21 轮换后）：旧 keystore（build/zalocn.keystore，旧默认口令）
# 已公开作废，从仓库与历史中清除。新 keystore 只存放在仓库外
# （~/.config/zalocn/zalocn-release.keystore），口令不进仓库、不进脚本；
# CI 从 GitHub Secrets 读（KEYSTORE_BASE64 / KEYSTORE_PASSWORD / KEY_PASSWORD）。
# 新旧签名不兼容：已装旧签名版的用户必须卸载重装一次。
# ============================================================================
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"

SRC_JAVA="app/src/main/java"
MANIFEST_SRC="app/src/main/AndroidManifest.xml"
WORK="build/build_work"
OUT="${OUT:-$ROOT/Zalocn-E.apk}"

VERSION_CODE="${VERSION_CODE:-33}"
VERSION_NAME="${VERSION_NAME:-3.0.0}"

# ---------------------------------------------------------------- 工具定位
tool() { # tool <build-tools-dir> <name>
  # 注意：Git Bash 下 SDK 里的 .bat 常常没有执行位（NTFS/umask），
  # 只用 -x 判断会把 d8/apksigner 判成缺失，所以退一步用 -f。
  local bt="$1" name="$2"
  if   [ -x "$bt/$name" ];     then echo "$bt/$name"
  elif [ -x "$bt/$name.exe" ]; then echo "$bt/$name.exe"
  elif [ -f "$bt/$name.exe" ]; then echo "$bt/$name.exe"
  elif [ -x "$bt/$name.bat" ]; then echo "$bt/$name.bat"
  elif [ -f "$bt/$name.bat" ]; then echo "$bt/$name.bat"
  else echo ""; fi
}

# ---------------------------------------------------------------- 定位 SDK
SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}"
if [ -z "$SDK" ] || [ ! -d "$SDK" ]; then
  for c in \
    "$HOME/AppData/Local/Android/Sdk" \
    "$HOME/Library/Android/sdk" \
    "$HOME/Android/Sdk" \
    "/usr/local/lib/android/sdk" \
    "/opt/android-sdk" ; do
    if [ -d "$c" ]; then SDK="$c"; break; fi
  done
fi
if [ -z "$SDK" ] || [ ! -d "$SDK" ]; then
  echo "!! 找不到 Android SDK，请设置 ANDROID_SDK_ROOT" >&2
  exit 1
fi
echo "== SDK: $SDK"

# build-tools：取版本号最大的一个
BT=""
if [ -d "$SDK/build-tools" ]; then
  BT_NAME="$(ls -1 "$SDK/build-tools" | sort -V | tail -1)"
  BT="$SDK/build-tools/$BT_NAME"
fi
if [ -z "$BT" ] || [ ! -d "$BT" ]; then
  echo "!! 找不到 build-tools" >&2
  exit 1
fi
echo "== build-tools: $BT_NAME"

# platform：优先 android-34，否则取最高版本
PLATFORM=""
for p in 34 35 33 36 32; do
  if [ -f "$SDK/platforms/android-$p/android.jar" ]; then
    PLATFORM="$SDK/platforms/android-$p/android.jar"; break
  fi
done
if [ -z "$PLATFORM" ]; then
  PLATFORM="$(ls -d "$SDK"/platforms/android-*/android.jar 2>/dev/null | sort -V | tail -1 || true)"
fi
if [ -z "$PLATFORM" ] || [ ! -f "$PLATFORM" ]; then
  echo "!! 找不到 platforms/android-XX/android.jar（需要 android-34）" >&2
  exit 1
fi
echo "== platform: $PLATFORM"

AAPT2="$(tool "$BT" aapt2)"
D8="$(tool "$BT" d8)"
ZIPALIGN="$(tool "$BT" zipalign)"
APKSIGNER="$(tool "$BT" apksigner)"
for t in "$AAPT2" "$D8" "$ZIPALIGN" "$APKSIGNER"; do
  if [ -z "$t" ]; then
    echo "!! build-tools 缺少组件（aapt2 / d8 / zipalign / apksigner）" >&2
    exit 1
  fi
done

# ---------------------------------------------------------------- 清理
rm -rf "$WORK"
mkdir -p "$WORK/classes" "$WORK/apk/assets"

# ---------------------------------------------------------------- 1. 版本号注入
echo "== 1. 注入版本号 ${VERSION_NAME} (${VERSION_CODE})"
MANIFEST="$WORK/AndroidManifest.xml"
sed -e "s/android:versionCode=\"[0-9]*\"/android:versionCode=\"${VERSION_CODE}\"/" \
    -e "s/android:versionName=\"[^\"]*\"/android:versionName=\"${VERSION_NAME}\"/" \
    "$MANIFEST_SRC" > "$MANIFEST"

# ---------------------------------------------------------------- 2. javac
echo "== 2. javac"
javac -source 8 -target 8 -encoding UTF-8 -Xlint:-options \
  -classpath "$PLATFORM" -d "$WORK/classes" \
  $(find "$SRC_JAVA" -name "*.java")

# ---------------------------------------------------------------- 3. d8
echo "== 3. d8 -> classes2.dex"
"$D8" --min-api 27 --lib "$PLATFORM" --output "$WORK" \
  $(find "$WORK/classes/com" -name "*.class")
mv "$WORK/classes.dex" "$WORK/classes2.dex"

# ---------------------------------------------------------------- 4. aapt2 编译资源 + link
echo "== 4. aapt2 compile res + link"
RES_DIR="app/src/main/res"
COMPILED_RES="$WORK/compiled_res.zip"
if [ -d "$RES_DIR" ]; then
  "$AAPT2" compile --dir "$RES_DIR" -o "$COMPILED_RES"
  "$AAPT2" link -o "$WORK/base.apk" \
    --manifest "$MANIFEST" \
    -I "$PLATFORM" \
    "$COMPILED_RES" \
    --min-sdk-version 27 --target-sdk-version 34
else
  "$AAPT2" link -o "$WORK/base.apk" \
    --manifest "$MANIFEST" \
    -I "$PLATFORM" \
    --min-sdk-version 27 --target-sdk-version 34
fi

# ---------------------------------------------------------------- 5. 组装
echo "== 5. 组装 dex + assets"
cd "$WORK/apk"
unzip -o -q ../base.apk
cp ../classes2.dex ./classes2.dex
cp "$ROOT/build/classes_dex_empty.dex" ./classes.dex   # 空壳主 dex（Xposed 要求存在）
cp "$ROOT/data/translations.json" ./assets/translations.json
cp "$ROOT/data/src_map_compact.json" ./assets/src_map.json
printf 'com.zalocn.MainHook\n' > ./assets/xposed_init
cd "$ROOT"

# ---------------------------------------------------------------- 6. zip
echo "== 6. zip（resources.arsc 不压缩）"
python3 - "$WORK" <<'PYEOF'
import os, sys, zipfile
work = sys.argv[1]
apk_dir = os.path.abspath(os.path.join(work, 'apk'))
out = os.path.abspath(os.path.join(work, 'unsigned.apk'))
with zipfile.ZipFile(out, 'w') as z:
    for root, dirs, files in os.walk(apk_dir):
        for f in sorted(files):
            full = os.path.join(root, f)
            rel = '/'.join(os.path.relpath(full, apk_dir).split(os.sep))
            if rel == 'resources.arsc':
                z.write(full, rel, zipfile.ZIP_STORED)
            else:
                z.write(full, rel, zipfile.ZIP_DEFLATED)
print('  zipped ->', out)
PYEOF

# ---------------------------------------------------------------- 7. 对齐 + 签名
echo "== 7. zipalign + apksigner"
"$ZIPALIGN" -p -f 4 "$WORK/unsigned.apk" "$WORK/aligned.apk"

KEYSTORE="${ZALOZH_KEYSTORE:-$HOME/.config/zalocn/zalocn-release.keystore}"
KS_PASS="${ZALOZH_KS_PASS:-}"
KEY_PASS="${ZALOZH_KEY_PASS:-}"
KEY_ALIAS="${ZALOZH_KEY_ALIAS:-zalocn}"

if [ ! -f "$KEYSTORE" ]; then
  echo "!! 找不到签名证书 $KEYSTORE" >&2
  echo "   生成方法：keytool -genkeypair -keystore ~/.config/zalocn/zalocn-release.keystore \\" >&2
  echo "     -alias zalocn -keyalg RSA -keysize 4096 -validity 10000" >&2
  echo "   口令用 ZALOZH_KS_PASS / ZALOZH_KEY_PASS 环境变量传入，绝不写进仓库。" >&2
  exit 1
fi
if [ -z "$KS_PASS" ] || [ -z "$KEY_PASS" ]; then
  echo "!! 未设置证书口令：请设 ZALOZH_KS_PASS 与 ZALOZH_KEY_PASS 环境变量" >&2
  echo "   （无默认值；旧默认口令已作废，不要把口令写进脚本或仓库。）" >&2
  exit 1
fi

"$APKSIGNER" sign --ks "$KEYSTORE" --ks-key-alias "$KEY_ALIAS" \
  --ks-pass "pass:$KS_PASS" --key-pass "pass:$KEY_PASS" \
  --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true \
  --out "$OUT" "$WORK/aligned.apk"

# ---------------------------------------------------------------- 8. 产物校验
# 【为什么必须校验】
#   2026-12-09 教训：汇编步骤失败但返回 0，产出**残缺 APK**，
#   装到手机上直接 VerifyError，模块整个加载不了。
#   所以这里逐项检查产物，任何一项不对就直接 exit 1，绝不产出坏包。
echo "== 8. 产物校验 =="

fail() { echo "!! 校验失败: $1" >&2; exit 1; }

[ -f "$OUT" ] || fail "产物不存在: $OUT"
[ -s "$OUT" ] || fail "产物为空: $OUT"
[ -s "$WORK/classes2.dex" ] || fail "classes2.dex 为空"
[ -s "$WORK/apk/classes.dex" ] || fail "classes.dex 为空"
[ -f "$WORK/apk/assets/xposed_init" ] || fail "缺少 assets/xposed_init"

# xposed_init 必须指向真实存在的入口类
XP_INIT="$(tr -d '\r\n' < "$WORK/apk/assets/xposed_init")"
[ -n "$XP_INIT" ] || fail "xposed_init 为空"
[ -f "$WORK/classes/com/zalocn/MainHook.class" ] || fail "入口类 MainHook 未编译"

# d8 只打包 classes/com 下的类（de/robv 的 Xposed stub 只用于编译期），
# 这里逐项校验 dex 内容 —— Vector 框架一旦检测到
# 「The Xposed API classes are compiled into the module's APK」会直接拒载整个模块。
#
# 【为什么用 python 解析而不是 dexdump】
#   dexdump -f 只打印文件头，不列类定义；用 grep 搜类名会**误判为 0**，
#   等于校验形同虚设（2026-12-10 踩过）。这里直接解析 dex 的 class_defs，
#   取每个类的类型描述符 —— 那才是「类定义」，也正是 Vector 判定的依据。
#   （dex 里**引用** Xposed API 是正常的：模块要调它就必须有类型引用；
#    Vector 拒的是把 Xposed API 的**实现**打进包里。）
python3 - "$WORK/classes2.dex" <<'PYEOF'
import struct, sys

dex = open(sys.argv[1], 'rb').read()
if dex[:4] != b'dex\n':
    print('!! 校验失败: classes2.dex 不是合法 dex', file=sys.stderr)
    sys.exit(1)

string_ids_size, string_ids_off = struct.unpack_from('<II', dex, 0x38)
type_ids_size, type_ids_off = struct.unpack_from('<II', dex, 0x40)
class_defs_size, class_defs_off = struct.unpack_from('<II', dex, 0x60)
string_ids = struct.unpack_from('<%dI' % string_ids_size, dex, string_ids_off)
type_ids = struct.unpack_from('<%dI' % type_ids_size, dex, type_ids_off)

def uleb(off):
    r = s = 0
    while True:
        b = dex[off]; off += 1
        r |= (b & 0x7f) << s
        if not (b & 0x80):
            return r, off
        s += 7

def get_str(idx):
    off = string_ids[idx]
    _, off = uleb(off)
    end = dex.index(b'\x00', off)
    return dex[off:end].decode('utf-8', 'replace')

classes = []
for i in range(class_defs_size):
    base = class_defs_off + i * 32
    classes.append(get_str(type_ids[struct.unpack_from('<I', dex, base)[0]]))

xposed_defs = [c for c in classes if c.startswith('Lde/robv/')]
if xposed_defs:
    print('!! 校验失败: dex 含 Xposed API 类定义 %s —— Vector 会拒绝加载整个模块'
          % xposed_defs, file=sys.stderr)
    sys.exit(1)
print('  校验: 无 Xposed API 类定义 (%d 个类) —— OK' % len(classes))

required = ['ConfigBridge', 'ConfigReceiver', 'ArchiveReceiver',
            'ArchiveNotificationListener', 'RecallOriginal', 'MessageArchive',
            'HostConfigBridge', 'MainHook']
for cls in required:
    if ('Lcom/zalocn/%s;' % cls) not in classes:
        print('!! 校验失败: dex 里缺少 com.zalocn.%s' % cls, file=sys.stderr)
        sys.exit(1)
print('  校验: 关键组件齐全 —— OK')
PYEOF

echo "== 完成 =="
ls -la "$OUT"
"$APKSIGNER" verify --print-certs "$OUT" 2>/dev/null | head -3 || true
