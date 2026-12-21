import express from 'express';
import fs from 'node:fs/promises';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);
const ROOT_DIR = path.resolve(__dirname);

const PORT = Number(
  process.env.APP_PORT ||
    (process.env.PORT && process.env.PORT !== process.env.NGINX_PORT ? process.env.PORT : '') ||
    process.env.DEFAULT_APP_PORT ||
    3000,
);
const HOST = '0.0.0.0';

interface FileEntry {
  path: string;
  name: string;
  category: 'config' | 'source' | 'test';
  bytes: number;
  lines: number;
}

const CONFIG_PATHS = [
  'repo.json',
  'Addension/build.gradle.kts',
  'build.gradle.kts',
  'settings.gradle.kts',
  'gradle.properties',
  'Addension/src/main/AndroidManifest.xml',
  '.github/workflows/build.yml',
  'README.md',
];

function isAllowedExtensionPath(relPath: string): boolean {
  if (!relPath || relPath.includes('\0') || path.isAbsolute(relPath)) return false;
  const normalized = path.posix.normalize(relPath.replace(/\\/g, '/'));
  if (normalized.startsWith('..') || normalized.includes('/../')) return false;
  if (CONFIG_PATHS.includes(normalized)) return true;
  return (
    (normalized.startsWith('Addension/src/main/') ||
      normalized.startsWith('Addension/src/test/')) &&
    (normalized.endsWith('.kt') || normalized.endsWith('.xml'))
  );
}

async function listKotlinDir(dirRel: string, category: 'source' | 'test'): Promise<FileEntry[]> {
  const absDir = path.resolve(ROOT_DIR, dirRel);
  try {
    const dirents = await fs.readdir(absDir, { withFileTypes: true });
    const entries: FileEntry[] = [];
    for (const d of dirents) {
      if (!d.isFile() || !d.name.endsWith('.kt')) continue;
      const rel = `${dirRel}/${d.name}`;
      const abs = path.resolve(ROOT_DIR, rel);
      const text = await fs.readFile(abs, 'utf8');
      entries.push({
        path: rel,
        name: d.name,
        category,
        bytes: Buffer.byteLength(text, 'utf8'),
        lines: text.split('\n').length,
      });
    }
    entries.sort((a, b) => a.name.localeCompare(b.name));
    return entries;
  } catch {
    return [];
  }
}

function parsePluginMetadata(gradleText: string) {
  const versionMatch = gradleText.match(/^\s*version\s*=\s*(\d+)/m);
  const statusMatch = gradleText.match(/^\s*status\s*=\s*(\d+)/m);
  const languageMatch = gradleText.match(/^\s*language\s*=\s*"([^"]+)"/m);
  const authorsMatch = gradleText.match(/authors\s*=\s*listOf\(([^)]*)\)/);
  const tvTypesMatch = gradleText.match(/tvTypes\s*=\s*listOf\(([^)]*)\)/);
  const descMatch = gradleText.match(/description\s*=\s*([\s\S]*?)\n\s*authors\s*=/);

  const parseStringList = (raw?: string) =>
    raw
      ? Array.from(raw.matchAll(/"([^"]+)"/g)).map((m) => m[1])
      : [];

  const description = descMatch
    ? Array.from(descMatch[1].matchAll(/"([^"]*)"/g))
        .map((m) => m[1])
        .join('')
    : '';

  const statusMap: Record<number, string> = {
    0: 'Down',
    1: 'Ok',
    2: 'Slow',
    3: 'Beta-only',
  };
  const statusCode = statusMatch ? Number(statusMatch[1]) : null;

  return {
    version: versionMatch ? Number(versionMatch[1]) : null,
    statusCode,
    statusLabel: statusCode !== null ? statusMap[statusCode] || `Status ${statusCode}` : 'Unknown',
    language: languageMatch ? languageMatch[1] : 'en',
    authors: parseStringList(authorsMatch?.[1]),
    tvTypes: parseStringList(tvTypesMatch?.[1]),
    description,
  };
}

async function startServer() {
  const app = express();

  app.get('/api/health', (_req, res) => {
    res.json({ ok: true });
  });

  app.get('/api/workspace', async (_req, res) => {
    try {
      const [repoRaw, pluginGradleRaw, sourceFiles, testFiles] = await Promise.all([
        fs.readFile(path.resolve(ROOT_DIR, 'repo.json'), 'utf8').catch(() => '{}'),
        fs.readFile(path.resolve(ROOT_DIR, 'Addension/build.gradle.kts'), 'utf8').catch(() => ''),
        listKotlinDir('Addension/src/main/kotlin/com/multistremio', 'source'),
        listKotlinDir('Addension/src/test/kotlin/com/multistremio', 'test'),
      ]);

      let repo: Record<string, unknown> = {};
      try {
        repo = JSON.parse(repoRaw) as Record<string, unknown>;
      } catch {
        repo = {};
      }

      const configFiles: FileEntry[] = [];
      for (const rel of CONFIG_PATHS) {
        try {
          const abs = path.resolve(ROOT_DIR, rel);
          const text = await fs.readFile(abs, 'utf8');
          configFiles.push({
            path: rel,
            name: path.posix.basename(rel),
            category: 'config',
            bytes: Buffer.byteLength(text, 'utf8'),
            lines: text.split('\n').length,
          });
        } catch {
          // Skip missing optional file
        }
      }

      res.json({
        ok: true,
        repo,
        plugin: parsePluginMetadata(pluginGradleRaw),
        files: [...configFiles, ...sourceFiles, ...testFiles],
      });
    } catch {
      res.status(500).json({ ok: false, error: 'Failed to read extension workspace' });
    }
  });

  app.get('/api/file', async (req, res) => {
    const relPath = typeof req.query.path === 'string' ? req.query.path.trim() : '';
    if (!isAllowedExtensionPath(relPath)) {
      res.status(400).json({ ok: false, error: 'Invalid or disallowed file path' });
      return;
    }

    const abs = path.resolve(ROOT_DIR, relPath);
    if (!abs.startsWith(ROOT_DIR + path.sep)) {
      res.status(403).json({ ok: false, error: 'Forbidden path' });
      return;
    }

    try {
      const stat = await fs.stat(abs);
      if (!stat.isFile() || stat.size > 512 * 1024) {
        res.status(404).json({ ok: false, error: 'File unavailable' });
        return;
      }
      const content = await fs.readFile(abs, 'utf8');
      res.json({
        ok: true,
        path: relPath,
        content,
        lines: content.split('\n').length,
      });
    } catch {
      res.status(404).json({ ok: false, error: 'File not found' });
    }
  });

  const servePreview = (_req: express.Request, res: express.Response) => {
    res.setHeader('Cache-Control', 'no-store');
    res.sendFile(path.join(ROOT_DIR, 'preview', 'index.html'));
  };
  app.get(['/', '/preview', '/preview/index.html'], servePreview);

  if (process.env.NODE_ENV === 'production') {
    const distDir = path.join(ROOT_DIR, 'dist');
    app.use(express.static(distDir));
    app.get('*', (_req, res) => {
      res.sendFile(path.join(distDir, 'index.html'));
    });
  } else {
    app.get('/@vite/client', (_req, res) => {
      res.setHeader('Content-Type', 'application/javascript; charset=utf-8');
      res.setHeader('Cache-Control', 'no-store');
      res.send(`
const sheetsMap = new Map();
if ("document" in globalThis) {
  document.querySelectorAll("style[data-vite-dev-id]").forEach((el) => {
    sheetsMap.set(el.getAttribute("data-vite-dev-id"), el);
  });
}
const cspNonce = "document" in globalThis ? document.querySelector("meta[property=csp-nonce]")?.nonce : void 0;
export function updateStyle(id, content) {
  let style = sheetsMap.get(id);
  if (!style) {
    style = document.createElement("style");
    style.setAttribute("type", "text/css");
    style.setAttribute("data-vite-dev-id", id);
    style.textContent = content;
    if (cspNonce) style.setAttribute("nonce", cspNonce);
    document.head.appendChild(style);
  } else {
    style.textContent = content;
  }
  sheetsMap.set(id, style);
}
export function removeStyle(id) {
  const style = sheetsMap.get(id);
  if (style && style.parentNode) {
    style.parentNode.removeChild(style);
    sheetsMap.delete(id);
  }
}
export function createHotContext() {
  return {
    data: {},
    accept() {},
    acceptExports() {},
    dispose() {},
    prune() {},
    invalidate() {},
    decline() {},
    on() {},
    off() {},
    send() {},
  };
}
export function injectQuery(url, queryToInject) {
  if (url[0] !== "." && url[0] !== "/") return url;
  const pathname = url.replace(/[?#].*$/, "");
  const { search, hash } = new URL(url, "http://vite.dev");
  return pathname + "?" + queryToInject + (search ? "&" + search.slice(1) : "") + (hash || "");
}
export class ErrorOverlay extends HTMLElement {}
`);
    });

    const { createServer } = await import('vite');
    const vite = await createServer({
      server: { middlewareMode: true, hmr: false, ws: false, allowedHosts: true },
      appType: 'spa',
    });
    app.use(vite.middlewares);
  }

  app.listen(PORT, HOST, () => {
    console.log(`Addension workspace server listening on http://${HOST}:${PORT}`);
  });
}

startServer();
