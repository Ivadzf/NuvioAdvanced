#!/usr/bin/env bash
# Aplica a identidade do Nuvio Advanced (ícone, splash e wordmark) a partir
# dos assets em base64 guardados em branding/. Idempotente; rode da raiz do repo.
set -euo pipefail

cd "$(dirname "$0")/.."

# Ícone do launcher (padrão/original) em todas as densidades.
for dir in composeApp/src/androidMain/res/mipmap-*dpi; do
  for name in ic_launcher ic_launcher_round ic_launcher_foreground; do
    base64 --decode branding/ic_launcher_advanced.webp.b64 > "${dir}/${name}.webp"
  done
done

# Splash: todas as variantes viram o símbolo BR.
for file in composeApp/src/androidMain/res/drawable-nodpi/ic_splash_logo*.webp; do
  base64 --decode branding/ic_splash_logo_advanced.webp.b64 > "${file}"
done

# Wordmark interno (abertura, login, perfis, configurações): todas as variantes.
for file in composeApp/src/commonMain/composeResources/drawable/app_logo_wordmark*.png; do
  base64 --decode branding/app_logo_wordmark_advanced.png.b64 > "${file}"
done

echo "Identidade Nuvio Advanced aplicada."
