#!/bin/sh
# Fails if tracked files contain obvious committed credentials or the example env has filled-in secrets.
set -eu
cd "$(dirname "$0")/.."
bad=0
for key in AI_ANTHROPIC_API_KEY AI_HTTP_API_KEY DB_PASSWORD JWT_SECRET_BASE64 BOOTSTRAP_ADMIN_PASSWORD; do
  if grep -E "^$key=.+" .env.example >/dev/null 2>&1; then echo "FAIL: .env.example has a value for $key"; bad=1; fi
done
if git ls-files --error-unmatch .env >/dev/null 2>&1; then echo "FAIL: .env is tracked"; bad=1; fi
if git grep -nIE '(AKIA[0-9A-Z]{16}|-----BEGIN [A-Z ]*PRIVATE KEY-----|sk-[A-Za-z0-9_-]{32,})' -- . ':!scripts/check-no-secrets.sh' >/dev/null 2>&1; then
  echo "FAIL: key-like string found"; git grep -nIE '(AKIA[0-9A-Z]{16}|-----BEGIN [A-Z ]*PRIVATE KEY-----|sk-[A-Za-z0-9_-]{32,})' -- . ':!scripts/check-no-secrets.sh' | cut -c1-80; bad=1; fi
[ "$bad" = 0 ] && echo "OK: no committed credentials found"
exit "$bad"
