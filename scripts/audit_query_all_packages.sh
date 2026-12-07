#!/usr/bin/env bash
#
# Аудит QUERY_ALL_PACKAGES: кто просит видеть все установленные приложения.
#
# Важно: отозвать это разрешение НЕЛЬЗЯ.
#   * `pm revoke` отклоняется платформой — QUERY_ALL_PACKAGES имеет уровень защиты
#     normal («is not a changeable permission type»: отзывать можно только runtime).
#   * `appops set ... android:query_all_packages ignore` меняет режим AppOps, но
#     видимость пакетов не определяет — её даёт наличие разрешения в манифесте
#     (AppsFilterUtils.requestsQueryAllPackages() в AOSP).
#
# Что реально помогает: обновить приложение, отключить его или удалить.
# Скрипт умеет отключать приложения (pm disable-user) — это обратимо,
# вернуть их можно командой `adb shell pm enable <package>`.
#
# Использование:
#   bash scripts/audit_query_all_packages.sh            # только отчёт
#   bash scripts/audit_query_all_packages.sh --disable  # отключить найденные
#
set -uo pipefail

PERMISSION="android.permission.QUERY_ALL_PACKAGES"
OPSTR="android:query_all_packages"
MODE="${1:-}"

if ! command -v adb >/dev/null 2>&1; then
  echo "❌ adb не найден. Установите Android Platform Tools." >&2
  exit 1
fi

if ! adb get-state >/dev/null 2>&1; then
  echo "❌ Нет подключённых устройств. Включите USB-отладку и подтвердите доступ." >&2
  exit 1
fi

adb_shell() { adb shell "$@" 2>/dev/null | tr -d '\r'; }

list_requesting() {
  adb shell pm list packages 2>/dev/null | sed 's/^package://' | tr -d '\r' | while read -r pkg; do
    [ -z "$pkg" ] && continue
    if adb_shell dumpsys package "$pkg" | grep -q "$PERMISSION"; then
      echo "$pkg"
    fi
  done
}

echo "🔍 Приложения, запрашивающие QUERY_ALL_PACKAGES:"
echo ""
count=0
while read -r pkg; do
  [ -z "$pkg" ] && continue
  count=$((count + 1))
  state=$(adb_shell dumpsys package "$pkg" | grep -m1 "enabled=" | tr -d ' ')
  mode=$(adb_shell appops get "$pkg" "$OPSTR" | head -3 | tr '\n' ' ')
  printf '  • %s  [%s]\n' "$pkg" "${state:-unknown}"
  printf '    appops %s: %s\n' "$OPSTR" "${mode:-не определён}"
done < <(list_requesting)

echo ""
echo "Найдено: $count"
echo ""

if [ "$MODE" = "--disable" ]; then
  echo "⛔ Отключаю найденные приложения (обратимо: adb shell pm enable <package>)…"
  while read -r pkg; do
    [ -z "$pkg" ] && continue
    if adb_shell pm disable-user --user 0 "$pkg"; then
      echo "  ✓ отключено: $pkg"
    else
      echo "  ✗ не удалось: $pkg"
    fi
  done < <(list_requesting)
  echo ""
fi

echo "Напоминание: отозвать QUERY_ALL_PACKAGES нельзя — помогает только обновление,"
echo "отключение или удаление приложения."
