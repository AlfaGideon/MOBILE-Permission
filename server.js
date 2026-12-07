/**
 * MOBILE Permission — сервер ПК-версии (веб-панель + раздача APK).
 *
 * Отдаёт:
 *   GET /                — панель управления
 *   GET /api/releases    — список релизов GitHub Releases (с APK)
 *   GET /api/apk         — метаданные последнего APK
 *   GET /download/apk    — проксирование APK-файла из релизов (файл идёт через этот сервер)
 *
 * Внешние сети: github.com / api.github.com
 */
const http = require("http");
const fs = require("fs");
const path = require("path");
const https = require("https");
const { URL } = require("url");

// Некоторые окружения (CI, песочницы, корпоративные сети) подменяют TLS
// собственным корпоративным CA. Подхватываем его автоматически, чтобы
// запросы к api.github.com проходили без ручной настройки.
(function loadExtraCAs() {
  const candidates = [
    process.env.NODE_EXTRA_CA_CERTS,
    "/usr/local/share/ca-certificates/e2b-ca.crt",
    "/usr/local/share/ca-certificates/corp-ca.crt",
  ].filter(Boolean);
  for (const file of candidates) {
    try {
      if (!fs.existsSync(file)) continue;
      const pem = fs.readFileSync(file, "utf8");
      const original = https.globalAgent.options.ca;
      https.globalAgent.options.ca = original
        ? (Array.isArray(original) ? original : [original]).concat(pem)
        : pem;
      console.log("[tls] дополнительный CA:", file);
    } catch (e) {
      /* игнорируем */
    }
  }
})();

const PORT = process.env.PORT || 8080;
const HOST = process.env.HOST || "0.0.0.0";
const REPO = process.env.GITHUB_REPO || "AlfaGideon/MOBILE-Permission";
const WEB_DIR = path.join(__dirname, "web");
const DOCS_DIR = path.join(__dirname, "docs");
const DIST_DIR = path.join(__dirname, "dist");
const APK_DIR = path.join(__dirname, "apk");
const CACHE_DIR = path.join(__dirname, ".cache");
const APP_VERSION = "1.0.1";
const APK_BRANCH = process.env.APK_BRANCH || "apk-dist";

const MIME = {
  ".html": "text/html; charset=utf-8",
  ".css": "text/css; charset=utf-8",
  ".js": "application/javascript; charset=utf-8",
  ".json": "application/json; charset=utf-8",
  ".svg": "image/svg+xml",
  ".png": "image/png",
  ".ico": "image/x-icon",
  ".md": "text/plain; charset=utf-8",
  ".apk": "application/vnd.android.package-archive",
};

let releasesCache = { at: 0, data: null };
let apkCache = { at: 0, file: null, name: null };

/**
 * Ищет APK для раздачи. Порядок источников:
 *   1) папка apk/ в репозитории — APK хранится в репозитории (основной путь);
 *   2) локальная папка dist/ — если сборка выполнялась на этой же машине;
 *   3) релиз GitHub Releases — канал OTA;
 *   4) ветка apk-dist через GitHub API — запасной канал, работает даже там,
 *      где CDN релизов недоступен.
 */
async function resolveApk() {
  if (apkCache.file && Date.now() - apkCache.at < 60000 && fs.existsSync(apkCache.file)) {
    return { file: apkCache.file, name: apkCache.name, size: fs.statSync(apkCache.file).size, source: "cache" };
  }

  // 1) в ветке main может лежать более новая сборка — подтягиваем её
  try {
    const remote = await fetchNewestFromBranch("main");
    if (remote) {
      apkCache = { at: Date.now(), file: remote.file, name: remote.name };
      return { file: remote.file, name: remote.name, size: fs.statSync(remote.file).size, source: "main" };
    }
  } catch (e) {
    /* игнорируем */
  }

  // 2) APK, хранящийся в репозитории рядом с панелью
  try {
    if (fs.existsSync(APK_DIR)) {
      const files = fs.readdirSync(APK_DIR).filter((f) => f.endsWith(".apk"));
      if (files.length) {
        // Сначала самый новый по имени (v1.10.0 > v1.9.0), затем любой
        files.sort((a, b) => versionOf(b) - versionOf(a) || a.localeCompare(b));
        const file = path.join(APK_DIR, files[0]);
        apkCache = { at: Date.now(), file, name: path.basename(file) };
        return { file, name: path.basename(file), size: fs.statSync(file).size, source: "repo" };
      }
    }
  } catch (e) {
    /* игнорируем */
  }

  // 3) локальная сборка
  try {
    if (fs.existsSync(DIST_DIR)) {
      const local = fs.readdirSync(DIST_DIR).filter((f) => f.endsWith(".apk"));
      if (local.length) {
        const file = path.join(DIST_DIR, local.find((f) => f.includes("release")) || local[0]);
        apkCache = { at: Date.now(), file, name: path.basename(file) };
        return { file, name: path.basename(file), size: fs.statSync(file).size, source: "local" };
      }
    }
  } catch (e) {
    /* игнорируем */
  }

  // 4) релиз GitHub
  try {
    const data = await getReleases();
    if (data.latest && data.latest.apkUrl) {
      const name = data.latest.apkName || "MOBILE-Permission.apk";
      const file = await downloadToCache(data.latest.apkUrl, name);
      if (file) {
        apkCache = { at: Date.now(), file, name };
        return { file, name, size: fs.statSync(file).size, source: "release" };
      }
    }
  } catch (e) {
    console.warn("[apk] релиз недоступен:", e.message);
  }

  // 5) ветка apk-dist через GitHub API
  try {
    const file = await fetchFromBranch(APK_BRANCH);
    if (file) {
      const name = path.basename(file);
      apkCache = { at: Date.now(), file, name };
      return { file, name, size: fs.statSync(file).size, source: "branch" };
    }
  } catch (e) {
    console.warn("[apk] ветка недоступна:", e.message);
  }

  return null;
}

/** Извлекает числовую версию из имени файла вида MOBILE-Permission-v1.2.3.apk. */
function versionOf(name) {
  const m = String(name).match(/(\d+)\.(\d+)\.(\d+)/);
  if (!m) return 0;
  return Number(m[1]) * 1000000 + Number(m[2]) * 1000 + Number(m[3]);
}

/** SHA-256 файла — для проверки целостности скачанного APK. */
function sha256File(file) {
  try {
    return require("crypto").createHash("sha256").update(fs.readFileSync(file)).digest("hex");
  } catch (e) {
    return "";
  }
}

/** Скачивает файл и кладёт в локальный кеш. */
async function downloadToCache(url, name) {
  try {
    const stream = await httpsStream(url);
    fs.mkdirSync(CACHE_DIR, { recursive: true });
    const file = path.join(CACHE_DIR, name);
    await new Promise((resolve, reject) => {
      const out = fs.createWriteStream(file);
      stream.pipe(out);
      out.on("finish", resolve);
      out.on("error", reject);
    });
    return file;
  } catch (e) {
    console.warn("[apk] не удалось скачать:", e.message);
    return null;
  }
}

/** Достаёт APK из ветки через GitHub API (trees + blobs). */
async function fetchFromBranch(branch) {
  const tree = JSON.parse(
    (await fetchJson(`https://api.github.com/repos/${REPO}/git/trees/${encodeURIComponent(branch)}?recursive=1`)).toString("utf8")
  );
  const apks = (tree.tree || []).filter((t) => t.type === "blob" && /\.apk$/i.test(t.path || ""));
  if (!apks.length) return null;
  // Приоритет: release-сборка, затем debug
  const entry =
    apks.find((t) => /release/i.test(t.path)) ||
    apks.find((t) => /debug/i.test(t.path)) ||
    apks[0];

  const blob = JSON.parse(
    (await fetchJson(`https://api.github.com/repos/${REPO}/git/blobs/${entry.sha}`)).toString("utf8")
  );
  if (!blob.content || blob.encoding !== "base64") return null;

  fs.mkdirSync(CACHE_DIR, { recursive: true });
  const file = path.join(CACHE_DIR, path.basename(entry.path));
  fs.writeFileSync(file, Buffer.from(blob.content, "base64"));
  return file;
}

/**
 * Находит самый новый версионированный APK в ветке и скачивает его, только
 * если он новее уже имеющегося локального файла — чтобы не качать зря.
 */
async function fetchNewestFromBranch(branch) {
  const tree = JSON.parse(
    (await fetchJson(`https://api.github.com/repos/${REPO}/git/trees/${encodeURIComponent(branch)}?recursive=1`)).toString("utf8")
  );
  const apks = (tree.tree || []).filter(
    (t) => t.type === "blob" && /-v\d+\.\d+\.\d+\.apk$/.test(t.path || "")
  );
  if (!apks.length) return null;

  apks.sort((a, b) => versionOf(path.basename(b.path)) - versionOf(path.basename(a.path)));
  const best = apks[0];
  const name = path.basename(best.path);

  // Если локальная папка apk/ уже содержит такую же или более новую версию — не качаем
  try {
    if (fs.existsSync(APK_DIR)) {
      const local = fs.readdirSync(APK_DIR).filter((f) => f.endsWith(".apk"));
      const newestLocal = local.sort((a, b) => versionOf(b) - versionOf(a))[0];
      if (newestLocal && versionOf(newestLocal) >= versionOf(name)) return null;
    }
  } catch (e) {
    /* игнорируем */
  }

  fs.mkdirSync(CACHE_DIR, { recursive: true });
  const cached = path.join(CACHE_DIR, name);
  if (!fs.existsSync(cached)) {
    const blob = JSON.parse(
      (await fetchJson(`https://api.github.com/repos/${REPO}/git/blobs/${best.sha}`)).toString("utf8")
    );
    if (!blob.content || blob.encoding !== "base64") return null;
    fs.writeFileSync(cached, Buffer.from(blob.content, "base64"));
  }

  return { file: cached, name };
}

function fetchJson(url) {
  return new Promise((resolve, reject) => {
    const req = httpsGet(url, { Accept: "application/vnd.github+json", "User-Agent": "MOBILE-Permission-Desktop" }, resolve, reject);
    req.setTimeout(20000, () => req.destroy(new Error("timeout")));
    req.on("error", reject);
  });
}

/** Возвращает поток ответа с провайда (с поддержкой редиректов). */
function httpsStream(url, depth = 0) {
  return new Promise((resolve, reject) => {
    if (depth > 5) return reject(new Error("слишком много редиректов"));
    const req = https.get(
      url,
      { headers: { "User-Agent": "MOBILE-Permission-Desktop", Accept: "application/octet-stream" } },
      (r) => {
        if (r.statusCode >= 300 && r.statusCode < 400 && r.headers.location) {
          r.resume();
          resolve(httpsStream(r.headers.location, depth + 1));
          return;
        }
        if (r.statusCode !== 200) {
          r.resume();
          reject(new Error("HTTP " + r.statusCode));
          return;
        }
        resolve(r);
      }
    );
    req.setTimeout(60000, () => req.destroy(new Error("timeout")));
    req.on("error", reject);
  });
}

function httpsGet(url, headers, onData, onError) {
  const req = https.get(url, { headers }, (res) => {
    if (res.statusCode >= 300 && res.statusCode < 400 && res.headers.location) {
      res.resume();
      const next = httpsGet(res.headers.location, headers, onData, onError);
      next.on("error", onError);
      return;
    }
    if (res.statusCode !== 200) {
      res.resume();
      return onError(new Error("HTTP " + res.statusCode));
    }
    const chunks = [];
    res.on("data", (c) => chunks.push(c));
    res.on("end", () => onData(Buffer.concat(chunks)));
    res.on("error", onError);
  });
  req.on("error", onError);
  return req;
}

async function getReleases() {
  if (releasesCache.data && Date.now() - releasesCache.at < 60000) {
    return releasesCache.data;
  }
  const url = `https://api.github.com/repos/${REPO}/releases?per_page=10`;
  const raw = await fetchJson(url);
  const list = JSON.parse(raw.toString("utf8"));
  if (!Array.isArray(list)) throw new Error("unexpected releases payload");
  const releases = list.map((r) => ({
    tag_name: r.tag_name,
    name: r.name,
    body: (r.body || "").slice(0, 600),
    published_at: r.published_at,
    html_url: r.html_url,
    prerelease: !!r.prerelease,
    apkUrl: (r.assets || []).find((a) => /\.apk$/i.test(a.name || ""))?.browser_download_url || null,
    apkName: (r.assets || []).find((a) => /\.apk$/i.test(a.name || ""))?.name || null,
    apkSize: (r.assets || []).find((a) => /\.apk$/i.test(a.name || ""))?.size || 0,
  }));
  const data = { releases, latest: releases.find((r) => !r.prerelease) || releases[0] || null };
  releasesCache = { at: Date.now(), data };
  return data;
}

function versionParts(v) {
  return String(v || "").replace(/^v/, "").split(".").map((x) => parseInt(x, 10) || 0);
}

function isNewer(latest, current) {
  const l = versionParts(latest), c = versionParts(current);
  for (let i = 0; i < Math.max(l.length, c.length); i++) {
    const lv = l[i] || 0, cv = c[i] || 0;
    if (lv > cv) return true;
    if (lv < cv) return false;
  }
  return false;
}

function sendJson(res, code, obj) {
  const body = JSON.stringify(obj);
  res.writeHead(code, {
    "Content-Type": "application/json; charset=utf-8",
    "Cache-Control": "no-store",
    "Access-Control-Allow-Origin": "*",
  });
  res.end(body);
}

function serveStatic(res, filePath, fallback404) {
  fs.readFile(filePath, (err, buf) => {
    if (err) {
      if (fallback404) {
        res.writeHead(404, { "Content-Type": "text/plain; charset=utf-8" });
        res.end("404");
      } else {
        res.writeHead(500, { "Content-Type": "text/plain; charset=utf-8" });
        res.end("500");
      }
      return;
    }
    const ext = path.extname(filePath).toLowerCase();
    res.writeHead(200, {
      "Content-Type": MIME[ext] || "application/octet-stream",
      "Cache-Control": ext === ".html" ? "no-store" : "public, max-age=300",
    });
    res.end(buf);
  });
}

const server = http.createServer(async (req, res) => {
  const parsed = new URL(req.url, `http://${req.headers.host || "localhost"}`);
  const pathname = decodeURIComponent(parsed.pathname);

  try {
    if (pathname === "/api/releases") {
      const data = await getReleases();
      const latest = data.latest;
      sendJson(res, 200, {
        currentVersion: APP_VERSION,
        latest: latest,
        releases: data.releases,
        hasUpdate: !!latest && isNewer(latest.tag_name, APP_VERSION),
        buildCommit: process.env.GIT_COMMIT || "",
      });
      return;
    }

    if (pathname === "/api/apk") {
      const apk = await resolveApk();
      if (!apk) {
        sendJson(res, 404, {
          error: "APK ещё не собран. Запустите GitHub Actions workflow «Сборка Android APK».",
        });
        return;
      }
      sendJson(res, 200, {
        url: "/download/apk",
        filename: apk.name,
        size: apk.size,
        sha256: sha256File(apk.file),
        source: apk.source,
      });
      return;
    }

    if (pathname === "/download/apk") {
      const apk = await resolveApk();
      if (!apk) {
        res.writeHead(404, { "Content-Type": "text/plain; charset=utf-8" });
        res.end("APK ещё не собран");
        return;
      }
      const stat = fs.statSync(apk.file);
      res.writeHead(200, {
        "Content-Type": "application/vnd.android.package-archive",
        "Content-Disposition": `attachment; filename="${apk.name}"`,
        "Content-Length": stat.size,
        "Cache-Control": "no-store",
      });
      fs.createReadStream(apk.file).pipe(res);
      return;
    }

    if (pathname === "/api/health") {
      sendJson(res, 200, { ok: true, version: APP_VERSION, repo: REPO });
      return;
    }

    if (pathname.startsWith("/docs/")) {
      const rel = pathname.replace("/docs/", "");
      const safe = path.normalize(rel).replace(/^(\.\.[/\\])+/, "");
      serveStatic(res, path.join(DOCS_DIR, safe), true);
      return;
    }

    const rel = pathname === "/" ? "index.html" : pathname.replace(/^\//, "");
    const safe = path.normalize(rel).replace(/^(\.\.[/\\])+/, "");
    const filePath = path.join(WEB_DIR, safe);
    if (!filePath.startsWith(WEB_DIR)) {
      res.writeHead(403); res.end("403"); return;
    }
    if (!fs.existsSync(filePath)) {
      serveStatic(res, path.join(WEB_DIR, "index.html"), false);
      return;
    }
    serveStatic(res, filePath, false);
  } catch (e) {
    console.error("[error]", e.message);
    sendJson(res, 500, { error: e.message });
  }
});

server.listen(PORT, HOST, () => {
  console.log(`MOBILE Permission PC-панель: http://${HOST}:${PORT}`);
  console.log(`Репозиторий: ${REPO}`);
});
