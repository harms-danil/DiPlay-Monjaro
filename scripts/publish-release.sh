#!/usr/bin/env bash
# Публикует релиз DiPlay для Geely Monjaro на GitHub через gh: APK, SHA256SUMS.txt и описание из CHANGELOG.md.
# Машины с DiPlay раз в час проверяют релизы этого репозитория и предлагают обновиться.
#
#   scripts/publish-release.sh               # опубликовать версию из gradle.properties
#   scripts/publish-release.sh --dry-run     # только проверить и показать, что будет сделано
#   scripts/publish-release.sh --prerelease  # тестовая сборка: машины её не предлагают
#
# Версия: diplayVersion.diplayBuild из gradle.properties (например, 1.0.14), тег v1.0.14.
# APK по умолчанию: единственный файл ~/monjaro_dev/DiPlay-<версия>-geely*.apk; другой файл — APK=/путь.
# Нужен gh, вошедший в аккаунт с правом записи в репозиторий (gh auth login).
set -euo pipefail

HERE="$(cd "$(dirname "$0")/.." && pwd)"
REPO="${REPO:-$(sed -nE 's/^diplayUpdateRepo=(.*)$/\1/p' "$HERE/gradle.properties")}"
dry=false; prerelease=false
for arg in "$@"; do
  case "$arg" in
    --dry-run) dry=true ;;
    --prerelease) prerelease=true ;;
    *) echo "Неизвестный параметр: $arg" >&2; exit 2 ;;
  esac
done

prop() { sed -nE "s/^$1=([^[:space:]]*).*/\1/p" "$HERE/gradle.properties"; }
MAJOR_MINOR="$(prop diplayVersion)"; BUILD="$(prop diplayBuild)"; BASE="$(prop diplayUpstreamBase)"
[[ "$MAJOR_MINOR" =~ ^([0-9]+)\.([0-9]+)$ ]] || { echo "В gradle.properties нет diplayVersion=MAJOR.MINOR" >&2; exit 1; }
MAJOR="${BASH_REMATCH[1]}"; MINOR="${BASH_REMATCH[2]}"
[[ "$BUILD" =~ ^[0-9]+$ ]] || { echo "В gradle.properties нет diplayBuild=N" >&2; exit 1; }
VERSION="$MAJOR_MINOR.$BUILD"
# Как в mobile/build.gradle.kts: MAJOR * 1 000 000 + MINOR * 10 000 + BUILD.
VERSION_CODE=$(( 10#$MAJOR * 1000000 + 10#$MINOR * 10000 + 10#$BUILD ))
TAG="v$VERSION"
ASSET="DiPlay-$VERSION-geely.apk"
PACKAGE="com.shihab.diplay"

if [[ -z "${APK:-}" ]]; then
  shopt -s nullglob
  found=("$HOME"/monjaro_dev/DiPlay-"$VERSION"-geely*.apk)
  shopt -u nullglob
  (( ${#found[@]} == 1 )) || {
    echo "Ожидался один файл ~/monjaro_dev/DiPlay-$VERSION-geely*.apk, найдено: ${#found[@]}. Укажите APK=/путь" >&2; exit 1; }
  APK="${found[0]}"
fi
[[ -f "$APK" ]] || { echo "Нет файла $APK" >&2; exit 1; }
command -v gh >/dev/null || { echo "Нужен gh (GitHub CLI)" >&2; exit 1; }

# Инструменты Android SDK: aapt2 читает пакет и версию, apksigner — ключ подписи.
# Без «|| true» ошибка sed или ls внутри $(…) остановила бы скрипт под set -e без сообщения.
SDK="${ANDROID_HOME:-}"
[[ -n "$SDK" ]] || SDK="$(sed -nE 's/^sdk\.dir=(.*)$/\1/p' "$HERE/local.properties" 2>/dev/null || true)"
[[ -n "$SDK" ]] || { echo "Не нашёл Android SDK: задайте ANDROID_HOME или sdk.dir в local.properties" >&2; exit 1; }
TOOLS="$({ ls -d "$SDK"/build-tools/* 2>/dev/null || true; } | sort -V | tail -1)"
[[ -x "$TOOLS/aapt2" && -x "$TOOLS/apksigner" ]] || { echo "Не нашёл aapt2 и apksigner в $SDK/build-tools" >&2; exit 1; }

# sed читает вывод целиком: с pipefail обрыв канала (head) остановил бы скрипт без сообщения.
badging="$("$TOOLS/aapt2" dump badging "$APK" | sed -n 1p)" \
  || { echo "aapt2 не смог прочитать $APK: это не APK или файл повреждён" >&2; exit 1; }
apk_package="$(sed -nE "s/.*package: name='([^']+)'.*/\1/p" <<<"$badging")"
apk_code="$(sed -nE "s/.*versionCode='([^']+)'.*/\1/p" <<<"$badging")"
apk_name="$(sed -nE "s/.*versionName='([^']+)'.*/\1/p" <<<"$badging")"
[[ "$apk_package" == "$PACKAGE" ]] || { echo "В APK пакет $apk_package, нужен $PACKAGE (соберите с DIPLAY_CAR_PACKAGE=1)" >&2; exit 1; }
[[ "$apk_code" == "$VERSION_CODE" && "$apk_name" == "$VERSION-geely" ]] \
  || { echo "В APK версия $apk_name ($apk_code), а в gradle.properties $VERSION-geely ($VERSION_CODE)" >&2; exit 1; }

# Без идентичности MFi iPhone не подключится, а машина уже обновится на такую сборку.
# В git этих файлов нет: в APK их кладёт сборка из DIPLAY_AUTH_ASSETS_DIR.
command -v unzip >/dev/null || { echo "Нужен unzip" >&2; exit 1; }
for mfi in identity.pk8 certificate.p7b; do
  size="$( { unzip -p "$APK" "assets/offline-mfi/$mfi" 2>/dev/null || true; } | wc -c | tr -d ' ')"
  [[ "$size" -gt 0 ]] || {
    echo "В APK нет assets/offline-mfi/$mfi или он пустой: соберите с DIPLAY_AUTH_ASSETS_DIR" >&2; exit 1; }
done

# Машины ставят обновление поверх, только если ключ тот же. Копия ключа лежит рядом с репозиторием.
KEYSTORE="${KEYSTORE:-$HERE/../DiPlay-Monjaro-signing/debug.keystore}"
[[ -f "$KEYSTORE" ]] || { echo "Нет $KEYSTORE: без него ключ подписи не сверить. Укажите KEYSTORE=/путь" >&2; exit 1; }
apk_signer="$("$TOOLS/apksigner" verify --print-certs "$APK" 2>/dev/null \
  | sed -nE 's/^Signer #1 certificate SHA-256 digest: ([0-9a-f]+)$/\1/p')" \
  || { echo "apksigner не принял подпись $APK" >&2; exit 1; }
[[ -n "$apk_signer" ]] || { echo "APK не подписан или подпись не читается" >&2; exit 1; }
key_certificate="$(keytool -exportcert -alias androiddebugkey -keystore "$KEYSTORE" -storepass android 2>/dev/null | base64)" \
  || { echo "keytool не прочитал ключ androiddebugkey из $KEYSTORE" >&2; exit 1; }
key_signer="$(base64 -d <<<"$key_certificate" | shasum -a 256 | cut -d' ' -f1)"
[[ "$apk_signer" == "$key_signer" ]] \
  || { echo "APK подписан другим ключом, чем $KEYSTORE: машины не смогут обновиться" >&2; exit 1; }

COMMIT="$(git -C "$HERE" rev-parse HEAD)"
# Сборка той же версии с другого коммита прошла бы все проверки выше.
apk_commit="$("$TOOLS/aapt2" dump xmltree --file AndroidManifest.xml "$APK" \
  | { grep -A2 'com.shilapi.xcertplay.BUILD_COMMIT' || true; } | sed -nE 's/.*android:value[^=]*="([^"]*)".*/\1/p' | sed -n 1p)" \
  || { echo "aapt2 не прочитал манифест $APK" >&2; exit 1; }
[[ "$apk_commit" == "$COMMIT" ]] || {
  echo "APK собран с коммита ${apk_commit:-(не указан)}, а релиз на ${COMMIT}. Соберите APK заново после коммита" >&2; exit 1; }
git -C "$HERE" fetch -q origin main 2>/dev/null || true
git -C "$HERE" merge-base --is-ancestor "$COMMIT" origin/main 2>/dev/null \
  || { echo "Коммит ${COMMIT:0:7} ещё не на GitHub. Сначала: git push" >&2; exit 1; }
[[ -z "$(git -C "$HERE" status --porcelain --untracked-files=no)" ]] \
  || echo "Внимание: в рабочей копии есть незакоммиченные изменения; релиз будет на коммите ${COMMIT:0:7}" >&2

SHA256="$(shasum -a 256 "$APK" | cut -d' ' -f1)"
# Раздел CHANGELOG.md от «# DiPlay <версия>» до следующего «# DiPlay».
CHANGES="$(awk -v v="$VERSION" '$0 ~ "^# DiPlay " v "( |$)" {on=1; next} on && /^# DiPlay / {exit} on' "$HERE/CHANGELOG.md" \
  | sed -e '/./,$!d')"
[[ -n "$CHANGES" ]] || { echo "В CHANGELOG.md нет раздела «# DiPlay $VERSION — дата»" >&2; exit 1; }

# Описание обрезает та версия DiPlay, что уже стоит на машине, поэтому лимит берётся из последнего релиза.
LAST_TAG="$(gh release view -R "$REPO" --json tagName --jq .tagName 2>/dev/null || true)"
if [[ -n "$LAST_TAG" ]]; then
  git -C "$HERE" fetch -q origin "refs/tags/$LAST_TAG:refs/tags/$LAST_TAG" 2>/dev/null || true
  notes_limit="$({ git -C "$HERE" show "$LAST_TAG:common/src/main/java/com/shilapi/xcertplay/update/UpdateCatalog.kt" 2>/dev/null || true; } \
    | sed -nE 's/.*MAXIMUM_NOTES = ([0-9_]+).*/\1/p' | tr -d _)"
  notes_length="$(printf '%s' "$CHANGES" | LC_ALL=en_US.UTF-8 wc -m | tr -d ' ')"
  [[ -z "$notes_limit" || "$notes_length" -le "$notes_limit" ]] \
    || echo "Внимание: в описании $notes_length символов, а DiPlay ${LAST_TAG#v} покажет первые $notes_limit" >&2
fi

# DiPlay показывает водителю текст до строки «---»; ниже — подробности для установки.
NOTES="$CHANGES

---
**Установка.** DiPlay на машине сам найдёт это обновление (Настройки → О программе → «Проверить обновления»).
Вручную: скачайте \`$ASSET\` и выполните \`adb install -r $ASSET\`.

- Магнитола: Geely Monjaro KX11 (ECARX, Android 9)
- Пакет: \`$PACKAGE\`, версия $VERSION ($VERSION_CODE)
- Основано на DiPlay ${BASE:-?}
- Как и в релизах оригинала, APK содержит экспериментальную идентичность аксессуара из открытой прошивки Carlinkit
- SHA-256: \`$SHA256\`"

echo "Репозиторий: $REPO"
echo "Релиз:       $TAG на коммите ${COMMIT:0:7}$($prerelease && echo " (тестовый)")"
echo "Файл:        $APK → $ASSET ($(du -h "$APK" | cut -f1 | tr -d ' '), sha256 ${SHA256:0:12}…)"
echo "Подпись:     ${apk_signer:0:16}…"
echo "MFi:         assets/offline-mfi/identity.pk8 и certificate.p7b на месте"

existing="$(gh release view "$TAG" -R "$REPO" --json isDraft --jq '.isDraft' 2>/dev/null || true)"
if [[ "$existing" == false ]]; then
  echo "Релиз $TAG уже опубликован. Увеличьте diplayBuild в gradle.properties и соберите APK заново." >&2; exit 1
fi
if $dry; then echo; echo "$NOTES"; exit 0; fi

tmp="$(mktemp -d)"
trap 'rm -r "$tmp"' EXIT
cp "$APK" "$tmp/$ASSET"
printf '%s  %s\n' "$SHA256" "$ASSET" > "$tmp/SHA256SUMS.txt"
printf '%s\n' "$NOTES" > "$tmp/notes.md"

# Черновик не виден машинам, пока файлы не загружены и не проверены.
if [[ "$existing" == true ]]; then
  echo "Черновик $TAG остался от прерванного запуска — загружаю файлы заново."
  gh release upload "$TAG" -R "$REPO" --clobber "$tmp/$ASSET" "$tmp/SHA256SUMS.txt"
  gh release edit "$TAG" -R "$REPO" --target "$COMMIT" --title "DiPlay $VERSION" --notes-file "$tmp/notes.md" \
    --prerelease="$prerelease"
else
  gh release create "$TAG" -R "$REPO" --draft --target "$COMMIT" --title "DiPlay $VERSION" \
    --notes-file "$tmp/notes.md" $($prerelease && echo --prerelease) "$tmp/$ASSET" "$tmp/SHA256SUMS.txt"
fi

# Скачиваем файлы обратно и сверяем с тем, что отправили.
mkdir "$tmp/check"
gh release download "$TAG" -R "$REPO" -D "$tmp/check" -p "$ASSET" -p SHA256SUMS.txt
[[ "$(shasum -a 256 "$tmp/check/$ASSET" | cut -d' ' -f1)" == "$SHA256" ]] \
  || { echo "Загруженный APK не совпадает с исходным. Релиз оставлен черновиком." >&2; exit 1; }
cmp -s "$tmp/check/SHA256SUMS.txt" "$tmp/SHA256SUMS.txt" \
  || { echo "Загруженный SHA256SUMS.txt не совпадает. Релиз оставлен черновиком." >&2; exit 1; }

gh release edit "$TAG" -R "$REPO" --draft=false >/dev/null
echo "Релиз $TAG опубликован: $(gh release view "$TAG" -R "$REPO" --json url --jq .url)"
