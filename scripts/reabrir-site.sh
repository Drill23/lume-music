#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
if [ ! -f docs/index.live.html ]; then
  echo "Erro: docs/index.live.html não encontrado." >&2
  exit 1
fi
cp docs/index.live.html docs/index.html
rm -f docs/index.live.html
git add docs/index.html docs/index.live.html
git commit -m "chore(site): reabrir site do Lume Music após manutenção"
git push origin main
echo "Site reaberto e enviado para publicação!"
