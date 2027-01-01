#!/data/data/com.termux/files/usr/bin/bash
set -e

echo "=== FocusPlay YT & Music v4.2 - Direct YouTube + YouTube Music (AdBlock + Screen-Off Play) ==="

if ! command -v git >/dev/null 2>&1; then
    pkg install -y git
fi
if ! command -v gh >/dev/null 2>&1; then
    pkg install -y gh
fi

BRAND=$(getprop ro.product.brand 2>/dev/null | tr '[:upper:]' '[:lower:]' | tr -d '\r\n' | xargs)
MODEL=$(getprop ro.product.model 2>/dev/null | tr '[:upper:]' '[:lower:]' | tr -d '\r\n' | xargs)
DEVICE=$(getprop ro.product.device 2>/dev/null | tr '[:upper:]' '[:lower:]' | tr -d '\r\n' | xargs)

if [ -n "$MODEL" ]; then
    RAW_KEY="${BRAND}|${MODEL}|${DEVICE}"
    LOCK_HASH=$(printf "%s" "$RAW_KEY" | sha256sum | awk '{print $1}')
    echo "🔒 Locking APK strictly to this device: ${BRAND} / ${MODEL} / ${DEVICE}"
    echo "🔑 Hardware Lock SHA-256: ${LOCK_HASH}"
    sed -i "s|__DEVICE_LOCK_HASH__|${LOCK_HASH}|g" app/src/main/java/com/cineplay/focusyt/DeviceGuard.kt
    sed -i "s|__DEVICE_LABEL__|${MODEL}|g" app/src/main/java/com/cineplay/focusyt/DeviceGuard.kt
else
    echo "⚠️ Could not read device model via getprop; keeping fallback device guard."
fi

if [ ! -d ".git" ]; then
    git init
    git branch -M main
fi

if [ -z "$(git config user.name)" ]; then
    git config user.name "FocusPlay Dev"
fi
if [ -z "$(git config user.email)" ]; then
    git config user.email "focusplay@users.noreply.github.com"
fi

git add -A
git commit -m "FocusPlay YT & Music v4.2 - Direct YouTube + YouTube Music with Ad Blocker & Screen-Off Play" || echo "No new changes to commit"

if ! gh auth status >/dev/null 2>&1; then
    gh auth login
fi

if git remote get-url origin >/dev/null 2>&1; then
    git push -u origin main
else
    gh repo create FocusPlayYT --public --source=. --remote=origin --push
fi

echo ""
echo "✅ FocusPlay YT & Music v4.2 pushed to GitHub!"
echo "👉 Now run: bash download_apk.sh"
