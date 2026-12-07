#!/usr/bin/env bash
#
# Массовый отзыв разрешения QUERY_ALL_PACKAGES через ADB.
# Root не требуется — достаточно включённой USB-отладки.
#
# Использование:
#   bash scripts/revoke_query_all_packages.sh
#   bash scripts/revoke_query_all_packages.sh com.example.bank
#
set -uo pipefail

PERMISSION="android.permission.QUERY_ALL_PACKAGES"

if ! command -v adb >/dev/null 2>&1; then
  echo "❌ adb не найден. Установите Android Platform Tools." >&2
  exit 1
fi

if ! adb get-state >/dev/null 2>&1; then
  echo "❌ Нет подключённых устройств. Включите USB-отладку и подтвердите доступ." >&2
  exit 1
fi

revoke_for() {
  local pkg="$1"
  if adb shell dumpsys package "$pkg" 2>/dev/null | grep -q "$PERMISSION"; then
    if adb shell pm revoke "$pkg" "$PERMISSION" >/dev/null 2>&1; then
      echo "✓ отозвано: $pkg"
    else
      echo "✗ не удалось: $pkg"
    fi
  fi
}

if [ "$#" -gt 0 ]; then
  for pkg in "$@"; do revoke_for "$pkg"; done
else
  echo "🔍 Сканирование установленных приложений…"
  adb shell pm list packages | sed 's/^package://' | tr -d '\r' | while read -r pkg; do
    [ -z "$pkg" ] && continue
    revoke_for "$pkg"
  done
fi

echo ""
echo "Готово. Проверить остаточные запросы:"
echo "  adb shell dumpsys package permissions | grep -A5 $PERMISSION"
