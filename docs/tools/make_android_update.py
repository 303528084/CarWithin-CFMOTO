#!/usr/bin/env python3
"""生成 Android 应用内更新清单（update.json）。

用法：
    python android/tools/make_android_update.py \
        --apk build/outputs/apk/release/app-release.apk \
        --version 1.2.0 --build 6 \
        --notes "修复…" \
        --out /tmp/update.json

发布到 Release 时，把 APK 与 update.json **同时上传到同一个 tag**（本分支用
`android-vX.Y.Z`）。App 的检查更新读 `releases` 列表里的 update.json，再按清单里的
apkName/sha256 校对本轮附件；没有清单的发布不会出现在应用内更新里。
"""

import argparse
import hashlib
import json
import os


def sha256(path: str) -> str:
    digest = hashlib.sha256()
    with open(path, "rb") as handle:
        for chunk in iter(lambda: handle.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def main() -> None:
    parser = argparse.ArgumentParser(description="生成 Android 更新清单")
    parser.add_argument("--apk", required=True, help="已签名的 APK 路径")
    parser.add_argument("--version", required=True, help="versionName，例如 1.2.0")
    parser.add_argument("--build", required=True, type=int, help="versionCode，必须全局递增")
    parser.add_argument("--min-sdk", type=int, default=26)
    parser.add_argument("--notes", default="", help="更新说明（纯文本）")
    parser.add_argument("--out", required=True, help="输出 update.json 路径")
    args = parser.parse_args()

    if not os.path.isfile(args.apk):
        raise SystemExit(f"APK 不存在：{args.apk}")
    if args.build <= 0:
        raise SystemExit("versionCode 必须为正整数")

    manifest = {
        "versionName": args.version,
        "versionCode": args.build,
        "minSdk": args.min_sdk,
        "apkName": os.path.basename(args.apk),
        "size": os.path.getsize(args.apk),
        "sha256": sha256(args.apk),
        "notes": args.notes,
    }
    with open(args.out, "w", encoding="utf-8") as handle:
        json.dump(manifest, handle, ensure_ascii=False, indent=2)
        handle.write("\n")
    print(json.dumps(manifest, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
