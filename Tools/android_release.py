#!/usr/bin/env python3
"""给 Android 包建 GitHub Release 并上传 APK。

为什么需要这个脚本
------------------
仓库的 GitHub 连接器只有**读**接口（list_releases / get_latest_release /
get_release_by_tag），没有 create_release；本机也没装 `gh`。所以发版只能走
REST API，凭据取本机 git 已缓存的那个（`git credential fill`），不落盘。

踩过的两个坑（改代码前务必读完）
--------------------------------
1. **上传接口收裸二进制，不收 multipart。** 用 `multipart/form-data` 发，
   GitHub 不会解析边界头，而是把整段 body（含边界）原样存成文件内容。
   实测 13302812 字节的包传上去变成 13303042，差值 230 正好等于包裹头长度，
   文件自然装不上。正确姿势：`Content-Type: application/vnd.android.package-archive`
   + body 直接就是文件字节。
2. **201 不代表传对了。** 上面那种坏包也返回 201。必须回头比对
   `size` 和 `digest`（GitHub 会给 `sha256:...`），不一致就删掉重来。

用法
----
    export GITHUB_TOKEN=<pat>            # 或者不设，脚本自己去 git credential 取
    python Tools/android_release.py \
        --tag android-v1.1.0 \
        --name "CarWithin Android 1.1.0" \
        --body-file release-body.md \
        --apk android/app/build/outputs/apk/debug/app-debug.apk

    # 只看会做什么，不动远端
    python Tools/android_release.py --tag ... --apk ... --dry-run

行为
----
- tag 已有 release → 复用（不重复建）；没有 → 新建（draft=false、prerelease=false）。
- 已存在同名资产 → 先删再传，避免 type=already_exists。
- 传完校验 size + sha256，不一致直接退出码 2，不留坏包在线上。
"""

import argparse
import hashlib
import json
import os
import subprocess
import sys
import urllib.error
import urllib.request

DEFAULT_REPO = "303528084/CarWithin-CFMOTO-Android"  # 只推自己的仓库，不碰上游
API = "https://api.github.com"
UPLOADS = "https://uploads.github.com"


def token_from_git():
    """从本机 git 凭据里取 GitHub PAT。只用于构造请求头，不打印。"""
    try:
        out = subprocess.run(
            ["git", "credential", "fill"],
            input="protocol=https\nhost=github.com\n\n",
            capture_output=True,
            text=True,
            check=True,
        ).stdout
    except Exception:
        return None
    for line in out.splitlines():
        if line.startswith("password="):
            return line[len("password="):].strip()
    return None


class Api:
    def __init__(self, token, owner, repo):
        self.token = token
        self.owner = owner
        self.repo = repo

    def call(self, url, data=None, method=None, headers=None):
        h = {
            "Authorization": "Bearer " + self.token,
            "Accept": "application/vnd.github+json",
        }
        if headers:
            h.update(headers)
        req = urllib.request.Request(url, data=data, headers=h, method=method)
        try:
            with urllib.request.urlopen(req, timeout=300) as r:
                payload = r.read()
                return r.status, (json.loads(payload) if payload else None)
        except urllib.error.HTTPError as e:
            return e.code, e.read().decode("utf-8", "replace")


def main():
    ap = argparse.ArgumentParser(description="建 GitHub Release 并上传 APK")
    ap.add_argument("--tag", required=True, help="如 android-v1.1.0")
    ap.add_argument("--name", help="Release 标题，默认取 tag")
    ap.add_argument("--body-file", help="Release 正文（markdown 文件，UTF-8）")
    ap.add_argument("--apk", required=True, help="APK 路径")
    ap.add_argument("--repo", default=DEFAULT_REPO, help="owner/repo，默认自己的仓库")
    ap.add_argument("--dry-run", action="store_true", help="只打印，不动远端")
    args = ap.parse_args()

    owner, _, repo = args.repo.partition("/")
    if not owner or not repo:
        sys.exit("--repo 要写成 owner/repo")

    if not os.path.isfile(args.apk):
        sys.exit("APK 不存在：" + args.apk)
    with open(args.apk, "rb") as f:
        blob = f.read()
    local_size = len(blob)
    local_sha = hashlib.sha256(blob).hexdigest()
    asset_name = os.path.basename(args.apk)

    body = ""
    if args.body_file:
        with open(args.body_file, "r", encoding="utf-8") as f:
            body = f.read()

    print("repo   : %s/%s" % (owner, repo))
    print("tag    : %s" % args.tag)
    print("apk    : %s" % args.apk)
    print("size   : %d" % local_size)
    print("sha256 : %s" % local_sha)
    if args.dry_run:
        print("\n[dry-run] 不发请求。")
        return

    token = os.environ.get("GITHUB_TOKEN") or token_from_git()
    if not token:
        sys.exit("没有可用凭据：设 GITHUB_TOKEN，或先在本机对 github.com 认证过 git。")
    api = Api(token, owner, repo)

    # 1. 已有的就复用，没有才建
    status, rel = api.call("%s/repos/%s/%s/releases/tags/%s" % (API, owner, repo, args.tag))
    if status == 200:
        print("\n复用已有 release：%s" % rel["html_url"])
    elif status == 404:
        payload = json.dumps({
            "tag_name": args.tag,
            "name": args.name or args.tag,
            "body": body,
            "draft": False,
            "prerelease": False,
        }).encode("utf-8")
        status, rel = api.call(
            "%s/repos/%s/%s/releases" % (API, owner, repo),
            data=payload,
            method="POST",
            headers={"Content-Type": "application/json; charset=utf-8"},
        )
        if status != 201:
            sys.exit("建 release 失败 %s：%s" % (status, rel))
        print("\n已建 release：%s" % rel["html_url"])
    else:
        sys.exit("查 release 失败 %s：%s" % (status, rel))

    rel_id = rel["id"]

    # 2. 同名资产先删，避免 422 already_exists
    status, assets = api.call("%s/repos/%s/%s/releases/%s/assets" % (API, owner, repo, rel_id))
    if status != 200:
        sys.exit("列资产失败 %s：%s" % (status, assets))
    for a in assets:
        if a["name"] != asset_name:
            continue
        s, _ = api.call("%s/repos/%s/%s/releases/assets/%s" % (API, owner, repo, a["id"]), method="DELETE")
        print("删旧资产 %s (id=%s) → %s" % (a["name"], a["id"], s))

    # 3. 裸二进制上传（不要 multipart，见文件头注释）
    status, resp = api.call(
        "%s/repos/%s/%s/releases/%s/assets?name=%s" % (UPLOADS, owner, repo, rel_id, asset_name),
        data=blob,
        method="POST",
        headers={"Content-Type": "application/vnd.android.package-archive"},
    )
    if status != 201:
        sys.exit("上传失败 %s：%s" % (status, resp))

    # 4. 校验：201 不算数，size 和 digest 对上才算
    remote_size = resp.get("size")
    remote_digest = resp.get("digest") or ""
    ok = remote_size == local_size and remote_digest == "sha256:" + local_sha
    print("\n远端 size   : %s（本地 %d）" % (remote_size, local_size))
    print("远端 digest : %s" % remote_digest)
    print("本地 digest : sha256:%s" % local_sha)
    if not ok:
        print("\n校验不一致，正在删掉坏资产…")
        api.call("%s/repos/%s/%s/releases/assets/%s" % (API, owner, repo, resp["id"]), method="DELETE")
        sys.exit("上传校验失败，已回滚。请检查是否又用回了 multipart。")

    print("\nOK  %s" % rel["html_url"])
    print("下载 %s" % resp["browser_download_url"])


if __name__ == "__main__":
    main()
