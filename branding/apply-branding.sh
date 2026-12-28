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

# Prévia do seletor de ícone (Aparência): o "Original" é o ícone BR.
base64 --decode branding/app_icon_advanced.png.b64 > composeApp/src/commonMain/composeResources/drawable/app_icon_original.png

# Símbolo estático da abertura (fallback enquanto o Lottie carrega).
base64 --decode branding/launch_symbol_advanced.png.b64 > composeApp/src/commonMain/composeResources/drawable/launch_symbol.png

# Animação de abertura (Lottie): gradientes verde/amarelo/azul em todas as variantes.
python3 branding/recolor-splash.py composeApp/src/commonMain/composeResources/files/splash*.json

# Banner Leanback da Android TV: PNG 640x360 (320x180dp em xhdpi) com a
# logo Advanced BR + nome, sem esticar. Substitui o fallback XML do flavor
# tv (removido aqui p/ nao disputar o mesmo nome de recurso em outra
# densidade); o flavor mobile nao tem banner e nao e afetado.
mkdir -p androidApp/src/tv/res/drawable-xhdpi
base64 --decode branding/tv_banner_advanced.png.b64 > androidApp/src/tv/res/drawable-xhdpi/tv_banner.png
rm -f androidApp/src/tv/res/drawable/tv_banner.xml

echo "Identidade Nuvio Advanced aplicada."
