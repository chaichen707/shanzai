#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
免 git 提交：把本地文件直接上传/更新到 GitHub 仓库（Contents API）。

为什么用它：不需要 clone、不需要 git、不需要 bash 终端，
只要目标环境能跑 python3（标准库，无需 pip install）就能提交单个文件。

用法：
    TOKEN=ghp_xxx python3 upload-to-repo.py <本地文件> <仓库内路径> [提交说明]

示例：
    TOKEN=ghp_xxx python3 upload-to-repo.py result.md docs/result.md "添加结果"

token 要求：fine-grained token 授权 chaichen707/shanzai 的 Contents = Read and write；
           或 classic token 勾选 repo。
"""
import os
import sys
import json
import base64
import urllib.request
import urllib.error

REPO = "chaichen707/shanzai"
BRANCH = "main"


def api(method, path, token, body=None):
    req = urllib.request.Request(
        "https://api.github.com/repos/" + REPO + "/contents/" + path,
        data=None if body is None else json.dumps(body).encode("utf-8"),
        headers={
            "Authorization": "token " + token,
            "Accept": "application/vnd.github+json",
            "User-Agent": "shanzai-upload",
        },
        method=method,
    )
    try:
        with urllib.request.urlopen(req, timeout=60) as r:
            return r.status, json.load(r)
    except urllib.error.HTTPError as e:
        try:
            detail = json.loads(e.read().decode("utf-8") or "{}")
        except Exception:
            detail = {}
        return e.code, detail


def main():
    token = os.environ.get("TOKEN") or os.environ.get("GITHUB_TOKEN")
    if len(sys.argv) < 3:
        print("用法: TOKEN=ghp_xxx python3 upload-to-repo.py <本地文件> <仓库内路径> [提交说明]", file=sys.stderr)
        return 1
    if not token:
        print("错误: 缺少 TOKEN 环境变量", file=sys.stderr)
        return 1
    local = sys.argv[1]
    path = sys.argv[2]
    msg = sys.argv[3] if len(sys.argv) > 3 else ("更新 " + path)
    if not os.path.isfile(local):
        print("错误: 本地文件不存在: " + local, file=sys.stderr)
        return 1
    with open(local, "rb") as f:
        content = base64.b64encode(f.read()).decode("ascii")

    # 更新已有文件必须带 sha，先查一次
    sha = None
    status, data = api("GET", path, token)
    if status == 200:
        sha = data.get("sha")

    body = {"message": msg, "content": content, "branch": BRANCH}
    if sha:
        body["sha"] = sha
    status, data = api("PUT", path, token, body)
    if status in (200, 201):
        commit = data.get("commit", {}).get("html_url", "")
        print("已提交:", commit)
        return 0
    print("提交失败 HTTP", status, ":", data.get("message"), file=sys.stderr)
    return 1


if __name__ == "__main__":
    sys.exit(main())
