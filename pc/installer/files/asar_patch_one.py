#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
surgical asar patch —— 只替换 app.asar 里一个文件的字节，其它文件原样搬运。

为什么要自己写：整套 asar 重打包（13k 文件、158MB）在 Windows 上要跑几十分钟，
而我们只需要换 /pc-dist/zalocn-translate.js 这 30~60KB。

asar 布局（Chromium Pickle）：
  [u32 = 4][u32 = headerPickleSize][u32 = headerSize][u32 = jsonRawLen]
  [jsonRaw][空格填充到 4 字节对齐]
  [所有文件数据按 offset 顺序拼接；offset 相对 base = 8 + headerPickleSize]

注意（2026-12-17 修复）：
  - base 必须用 8 + 第 2 个 u32（headerPickleSize），旧代码用 16 + json_len 少算了 3 字节对齐填充，
    导致重写后每个文件整体错位；
  - asar 对相同内容的文件会复用同一个 offset，重写时要保留复用关系，否则包体会膨胀；
  - 目标路径参数在 Git Bash 下要用 MSYS_NO_PATHCONV=1，或在脚本里传 pc-dist/...（不带前导 /）。
"""
import json
import struct
import hashlib
import os
import sys


def align4(n):
    return (n + 3) & ~3


def read_asar(path):
    f = open(path, "rb")
    prefix = f.read(16)
    _a, header_pickle_size, _c, json_len = struct.unpack("<IIII", prefix)
    header = json.loads(f.read(json_len).decode("utf-8"))
    base = 8 + header_pickle_size
    return header, base, f


def walk(node, path=""):
    for name, meta in node.get("files", {}).items():
        cur = path + "/" + name
        if "files" in meta:
            yield from walk(meta, cur)
        else:
            yield cur, meta


def normalize_target(t):
    t = t.replace("\\", "/")
    if not t.startswith("/"):
        t = "/" + t
    return t


def patch(src, dst, target, new_bytes):
    target = normalize_target(target)
    header, base, f = read_asar(src)

    entries = []
    for path, meta in walk(header):
        if meta.get("unpacked"):
            continue          # 在 app.asar.unpacked 里，不含数据段
        entries.append((path, meta))
    entries.sort(key=lambda kv: int(kv[1]["offset"]))

    out = bytearray()
    old_to_new = {}
    hit = False
    for path, meta in entries:
        old_off = int(meta["offset"])
        size = int(meta["size"])
        if path == target:
            data = new_bytes
            meta["size"] = len(data)
            integ = meta.get("integrity")
            if integ:
                integ["hash"] = hashlib.sha256(data).hexdigest()
                bs = int(integ.get("blockSize") or 0)
                if "blocks" in integ:
                    blocks = []
                    if bs:
                        for i in range(0, len(data), bs):
                            blocks.append(hashlib.sha256(data[i:i + bs]).hexdigest())
                    integ["blocks"] = blocks
            meta["offset"] = str(len(out))
            out += data
            old_to_new[old_off] = meta["offset"]
            hit = True
            print("replaced %s -> %d bytes" % (path, len(data)))
            continue
        if old_off in old_to_new and int(meta.get("size", 0)) == size:
            # 与之前文件共用同一段数据（asar 去重），复用新 offset
            meta["offset"] = old_to_new[old_off]
            continue
        f.seek(base + old_off)
        data = f.read(size)
        meta["offset"] = str(len(out))
        old_to_new[old_off] = meta["offset"]
        out += data
    f.close()
    if not hit:
        raise SystemExit("target not found in asar: " + target)

    js = json.dumps(header, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
    raw_len = len(js)
    pad = (-raw_len) % 4
    js_padded = js + b" " * pad
    header_size = len(js_padded) + 4
    header_pickle_size = header_size + 4
    prefix = struct.pack("<IIII", 4, header_pickle_size, header_size, raw_len)

    with open(dst, "wb") as g:
        g.write(prefix)
        g.write(js_padded)
        g.write(out)
    print("written", dst, os.path.getsize(dst))


if __name__ == "__main__":
    src, dst, target, payload = sys.argv[1:5]
    patch(src, dst, target, open(payload, "rb").read())
