/* MOBILE Permission — веб-панель (ПК-версия) */

const state = {
  release: null,
  downloading: false,
};

const $ = (id) => document.getElementById(id);

function setBadge(text, kind) {
  const badge = $("otaBadge");
  badge.textContent = text;
  badge.className = "badge badge-" + kind;
}

function formatBytes(bytes) {
  if (!bytes) return "—";
  const units = ["Б", "КБ", "МБ", "ГБ"];
  let i = 0, n = bytes;
  while (n >= 1024 && i < units.length - 1) { n /= 1024; i++; }
  return n.toFixed(i === 0 ? 0 : 1) + " " + units[i];
}

function renderReleases(releases) {
  const box = $("releasesList");
  if (!releases || releases.length === 0) {
    box.innerHTML = '<p class="sub">Релизов пока нет. Соберите APK через GitHub Actions — релиз появится здесь автоматически.</p>';
    return;
  }
  box.innerHTML = releases.map((r) => `
    <div class="release-item">
      <div>
        <div class="tag">${escapeHtml(r.tag_name || r.name)}</div>
        <div class="date">${escapeHtml(r.published_at ? new Date(r.published_at).toLocaleString("ru-RU") : "")}</div>
      </div>
      <div style="display:flex;gap:10px;align-items:center">
        ${r.apkUrl ? `<a class="btn btn-primary" href="${r.apkUrl}" download>Скачать APK</a>` : '<span class="sub">APK не приложен</span>'}
        <a class="btn btn-ghost" href="${r.html_url}" target="_blank" rel="noopener">Релиз</a>
      </div>
    </div>
  `).join("");
}

function escapeHtml(str) {
  return String(str == null ? "" : str).replace(/[&<>"']/g, (c) => ({
    "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;",
  }[c]));
}

async function loadReleases() {
  try {
    const res = await fetch("/api/releases");
    const data = await res.json();
    if (data.error) throw new Error(data.error);
    state.release = data.latest;
    renderReleases(data.releases);

    const cur = data.currentVersion || "1.0.0";
    $("appVersion").textContent = cur;
    if (data.buildCommit) $("buildInfo").textContent = "Сборка: " + data.buildCommit.slice(0, 7);

    // Прямая ссылка на APK в репозитории
    try {
      const info = await (await fetch("/api/apk")).json();
      if (info.filename) {
        const link = $("repoLink");
        link.href = "https://github.com/AlfaGideon/MOBILE-Permission/raw/main/apk/" + info.filename;
        link.textContent = "apk/" + info.filename;
      }
    } catch (e) {
      /* ссылка необязательна */
    }

    if (!data.latest) {
      setBadge("OTA: релизов нет", "neutral");
    } else if (data.hasUpdate) {
      setBadge("OTA: доступно " + data.latest.tag_name, "new");
    } else {
      setBadge("OTA: актуальная версия", "ok");
    }
  } catch (e) {
    setBadge("OTA: сервер недоступен", "err");
    $("releasesList").innerHTML = `<p class="sub">Не удалось получить список релизов: ${escapeHtml(e.message)}</p>`;
  }
}

async function downloadApk() {
  if (state.downloading) return;
  const btn = $("downloadBtn");
  const label = btn.querySelector(".btn-label");
  state.downloading = true;
  btn.disabled = true;
  label.textContent = "Подготовка…";
  $("progressWrap").hidden = false;

  try {
    const info = await (await fetch("/api/apk")).json();
    if (info.error || !info.url) {
      throw new Error(info.error || "APK недоступен");
    }
    label.textContent = "Загрузка…";
    const res = await fetch("/download/apk");
    if (!res.ok) throw new Error("HTTP " + res.status);
    const total = Number(res.headers.get("Content-Length") || 0);
    const reader = res.body.getReader();
    const chunks = [];
    let received = 0;
    for (;;) {
      const { done, value } = await reader.read();
      if (done) break;
      chunks.push(value);
      received += value.length;
      const pct = total ? Math.round((received / total) * 100) : 0;
      $("progressFill").style.width = pct + "%";
      $("progressText").textContent = pct + "% · " + formatBytes(received);
    }
    const blob = new Blob(chunks, { type: "application/vnd.android.package-archive" });
    const a = document.createElement("a");
    a.href = URL.createObjectURL(blob);
    a.download = info.filename || "MOBILE-Permission.apk";
    document.body.appendChild(a);
    a.click();
    a.remove();
    URL.revokeObjectURL(a.href);
    $("downloadHint").textContent = "Готово — файл " + (info.filename || "APK") + " сохранён. Установите его на телефон.";
    label.textContent = "Скачать APK";
  } catch (e) {
    $("downloadHint").textContent = "Не удалось скачать APK: " + e.message +
      ". Сборка выполняется в GitHub Actions — проверьте статус сборки.";
    label.textContent = "Скачать APK";
  } finally {
    state.downloading = false;
    btn.disabled = false;
  }
}

async function checkUpdate() {
  setBadge("OTA: проверка…", "neutral");
  await loadReleases();
}

const ADB_SCRIPT = `#!/usr/bin/env bash
# Массовый отзыв QUERY_ALL_PACKAGES через ADB (без root, с включённой USB-отладкой)
# Использование: bash revoke_query_all_packages.sh

PKGS=$(adb shell pm list packages | sed 's/^package://' | tr -d '\\r')
for p in $PKGS; do
  if adb shell dumpsys package "$p" 2>/dev/null | grep -q "android.permission.QUERY_ALL_PACKAGES"; then
    adb shell pm revoke "$p" android.permission.QUERY_ALL_PACKAGES && echo "✓ отозвано: $p"
  fi
done
echo "Готово. Проверить результат: adb shell pm list permissions -g -d | head"`;

async function init() {
  $("adbScript").textContent = ADB_SCRIPT;
  $("copyAdbBtn").addEventListener("click", async () => {
    try {
      await navigator.clipboard.writeText(ADB_SCRIPT);
      $("copyAdbBtn").textContent = "Скопировано ✓";
      setTimeout(() => ($("copyAdbBtn").textContent = "Скопировать скрипт"), 1800);
    } catch (e) {
      $("copyAdbBtn").textContent = "Выделите текст вручную";
    }
  });
  $("downloadBtn").addEventListener("click", downloadApk);
  $("checkUpdateBtn").addEventListener("click", checkUpdate);
  await loadReleases();
  setInterval(loadReleases, 60000);
}

document.addEventListener("DOMContentLoaded", init);
