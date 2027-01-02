#!/usr/bin/env bash
# =============================================================================
# 闪载仓库推送访问一键配置（情况 A：独立沙箱 / 新会话）
#
# 用途：让一个没有本仓库凭据的会话，快速获得对 chaichen707/shanzai 的推送权限。
#
# 用法（三选一）：
#   1) TOKEN=ghp_xxx bash setup-repo-access.sh
#   2) bash setup-repo-access.sh ghp_xxx
#   3) bash setup-repo-access.sh          # 交互式粘贴 token（不回显）
#
# 可选环境变量：
#   GIT_USER_NAME   默认 chaichen707
#   GIT_USER_EMAIL  默认 chaichen707@users.noreply.github.com
#   CLONE_DIR       默认 $HOME/shanzai
#
# token 要求：
#   - fine-grained token：仅授权仓库 chaichen707/shanzai 的 Contents 权限 = Read and write
#   - 或 classic token：勾选 repo 作用域
#
# 安全：token 只写入本会话的 ~/.git-credentials（0600），绝不提交进仓库。
# =============================================================================
set -euo pipefail

REPO="https://github.com/chaichen707/shanzai.git"
API_REPO="https://api.github.com/repos/chaichen707/shanzai"
USER_NAME="${GIT_USER_NAME:-chaichen707}"
USER_EMAIL="${GIT_USER_EMAIL:-chaichen707@users.noreply.github.com}"
CLONE_DIR="${CLONE_DIR:-$HOME/shanzai}"
TOKEN="${1:-${GITHUB_TOKEN:-}}"

echo "==> 1/5 获取 token"
if [ -z "$TOKEN" ]; then
  printf '粘贴 token（输入不回显）: '
  read -rs TOKEN
  echo
fi
if [ -z "$TOKEN" ]; then
  echo "错误：未提供 token（可用 TOKEN=xxx 或作为第一个参数传入）" >&2
  exit 1
fi

echo "==> 2/5 配置 git 身份"
git config --global user.name  "$USER_NAME"
git config --global user.email "$USER_EMAIL"

echo "==> 3/5 写入凭据（仅本会话 ~/.git-credentials）"
git config --global credential.helper store
umask 077
printf 'https://%s:%s@github.com\n' "$USER_NAME" "$TOKEN" > "$HOME/.git-credentials"
chmod 600 "$HOME/.git-credentials"

echo "==> 4/5 校验 token 权限"
# 读权限：能 ls-remote 即 token 有效且仓库可访问
if ! git ls-remote "$REPO" HEAD >/dev/null 2>&1; then
  echo "错误：token 无效，或无权访问仓库" >&2
  exit 1
fi
# 写权限：尽力读取 GitHub API 的 permissions.push（依赖 curl + python3，缺失则跳过严格校验）
PUSH=""
if command -v curl >/dev/null 2>&1 && command -v python3 >/dev/null 2>&1; then
  PUSH=$(curl -s -H "Authorization: token $TOKEN" "$API_REPO" \
    | python3 -c "import sys,json; print(json.load(sys.stdin).get('permissions',{}).get('push',False))" 2>/dev/null || true)
fi
if [ "$PUSH" = "False" ]; then
  echo "错误：token 只有读权限，无法推送。请改用带 Contents: Read and write 的 token" >&2
  exit 1
fi
if [ "$PUSH" = "True" ]; then
  echo "    推送权限：已确认"
else
  echo "    警告：未能确认写权限（curl/python3 缺失），推送时若 403 请检查 token 权限"
fi

echo "==> 5/5 获取仓库"
if [ -d "$CLONE_DIR/.git" ]; then
  echo "    已存在仓库，拉取最新..."
  git -C "$CLONE_DIR" pull --rebase
else
  git clone "$REPO" "$CLONE_DIR"
fi

echo ""
echo "完成。仓库位于: $CLONE_DIR"
echo "推送前务必先同步，避免覆盖他人："
echo "    git -C $CLONE_DIR pull --rebase && git -C $CLONE_DIR push origin main"
