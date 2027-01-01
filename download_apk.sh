#!/data/data/com.termux/files/usr/bin/bash
set -e

echo "=== Waiting for GitHub Actions to build FocusPlay YT & Music v4.2 ==="
sleep 4
RUN_ID=$(gh run list --limit 1 --json databaseId --jq '.[0].databaseId')
echo "Watching Build Run ID: $RUN_ID"
gh run watch "$RUN_ID" --exit-status

OUT_DIR="/sdcard/Download/FocusPlay_YT_Music_v4.2_APK"
rm -rf "$OUT_DIR"
mkdir -p "$OUT_DIR"
gh run download "$RUN_ID" -n FocusPlayYT-APK -D "$OUT_DIR"
mv "$OUT_DIR/app-debug.apk" "$OUT_DIR/FocusPlay_YT_Music_v4.2.apk" 2>/dev/null || true

echo ""
echo "✅ Downloaded successfully to: $OUT_DIR/FocusPlay_YT_Music_v4.2.apk"
ls -lh "$OUT_DIR"
