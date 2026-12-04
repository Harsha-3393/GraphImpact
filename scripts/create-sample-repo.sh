#!/usr/bin/env bash
# Creates the GraphImpact sample Git repository (ShopApp) with a reproducible 12-commit history.
# Usage: scripts/create-sample-repo.sh [target-dir]   (default: ./sample-repo/shopapp)
set -euo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
STEPS="$HERE/sample-repo/steps"
TARGET="${1:-$HERE/sample-repo/shopapp}"

if [ -e "$TARGET" ]; then
  echo "Target $TARGET already exists. Remove it first (rm -rf \"$TARGET\") or choose another directory." >&2
  exit 1
fi
mkdir -p "$TARGET"
cd "$TARGET"
git init -q -b main 2>/dev/null || { git init -q && git checkout -q -b main; }
git config user.name "ShopApp Developer"
git config user.email "dev@shopapp.example"
git config commit.gpgsign false

n=0
for step in "$STEPS"/*/; do
  n=$((n + 1))
  if [ -f "$step/DELETE" ]; then
    while IFS= read -r f; do
      [ -n "$f" ] && git rm -q "$f"
    done < "$step/DELETE"
  fi
  if [ -d "$step/files" ]; then
    cp -R "$step/files/." .
  fi
  git add -A
  # deterministic timestamps: one commit per day starting 2026-01-05
  DATE="2026-01-$(printf '%02d' $((4 + n)))T10:00:00+05:30"
  GIT_AUTHOR_DATE="$DATE" GIT_COMMITTER_DATE="$DATE" git commit -q -F "$step/MESSAGE"
done
echo "Created sample repository with $n commits at: $TARGET"
git --no-pager log --oneline | cat
