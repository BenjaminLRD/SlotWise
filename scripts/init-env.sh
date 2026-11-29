#!/usr/bin/env bash
# Creates ".env" from ".env.example" with a freshly generated database password. Never overwrites an existing file.
#
#   ./scripts/init-env.sh              # create .env if it does not exist
#   ./scripts/init-env.sh --force      # replace an existing .env (a database volume keeps its OLD password!)
#   ./scripts/init-env.sh --path ./prod.env
#
# The password is 32 random letters and digits from the operating system's random source. It is written only to the
# .env file (git-ignored) and is never printed.
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
target="$root/.env"
force=0
while [ $# -gt 0 ]; do
  case "$1" in
    --force) force=1 ;;
    --path) shift; target="${1:?--path needs a file name}" ;;
    *) echo "unknown argument: $1" >&2; exit 2 ;;
  esac
  shift
done
template="$root/.env.example"

[ -f "$template" ] || { echo "Template not found: $template" >&2; exit 1; }
if [ -e "$target" ] && [ "$force" -ne 1 ]; then
  echo "$target already exists: left unchanged. Use --force to replace it (a database volume created with the old password keeps the old password)."
  exit 0
fi

# 32 characters from an unambiguous alphabet; read plenty of random bytes, then filter and cut
password="$(LC_ALL=C tr -dc 'ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789' < /dev/urandom | head -c 32 || true)"
[ "${#password}" -eq 32 ] || { echo "could not generate a password from /dev/urandom" >&2; exit 1; }

umask 077
sed "s/^SLOTWISE_DB_PASSWORD=.*/SLOTWISE_DB_PASSWORD=${password}/" "$template" > "$target"
echo "Created $target with a generated database password (32 characters, not shown)."
echo "Next: docker compose -f docker-compose.prod.yml up -d --build"
