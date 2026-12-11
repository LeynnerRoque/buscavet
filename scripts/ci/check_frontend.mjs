#!/usr/bin/env node
/**
 * Validação automatizada de Frontend (CI + Local):
 * - Sintaxe real via `node --check` em todos os arquivos JS (ES Modules + scripts clássicos)
 * - Verificação do grafo de imports/exports ES Modules
 * - Validação JSON e paridade de chaves i18n (pt-BR, en, es)
 * - Verificação de ausência de <script> inline (CSP) e presença de SRI SHA-384 em MapLibre CDN
 * - Detecção de sinks inseguros (innerHTML dinâmico em vet-home.js, eval, document.write, token em localStorage)
 */
import fs from "node:fs";
import path from "node:path";
import os from "node:os";
import { execFileSync } from "node:child_process";

const root = path.resolve("src/main/resources/META-INF/resources");
const walk = (d) =>
  fs.readdirSync(d, { withFileTypes: true }).flatMap((e) =>
    e.isDirectory() ? walk(path.join(d, e.name)) : [path.join(d, e.name)]
  );

const files = walk(root);
const jsFiles = files.filter((f) => f.endsWith(".js"));
const jsonFiles = files.filter((f) => f.endsWith(".json"));
const htmlFiles = files.filter((f) => f.endsWith(".html"));

const errors = [];
const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), "buscavet-fe-check-"));

try {
  const localeKeys = {};
  for (const f of jsonFiles) {
    try {
      const parsed = JSON.parse(fs.readFileSync(f, "utf8"));
      if (f.includes("locales")) {
        localeKeys[path.basename(f)] = Object.keys(parsed).sort();
      }
    } catch (e) {
      errors.push(`JSON syntax error in ${path.relative(root, f)}: ${e.message}`);
    }
  }
  const baseKeys = localeKeys["pt-BR.json"] || [];
  for (const [loc, keys] of Object.entries(localeKeys)) {
    const missing = baseKeys.filter((k) => !keys.includes(k));
    if (missing.length) {
      errors.push(`Missing i18n keys in ${loc}: ${missing.join(", ")}`);
    }
  }

  for (const f of jsFiles) {
    const rel = path.relative(root, f);
    const code = fs.readFileSync(f, "utf8");
    const isClassic = rel.endsWith("theme-init.js");
    const tmpFile = path.join(tmpDir, rel.replace(/[\\/]/g, "_") + (isClassic ? ".cjs" : ".mjs"));
    fs.writeFileSync(tmpFile, code, "utf8");
    try {
      execFileSync(process.execPath, ["--check", tmpFile], { stdio: "pipe" });
    } catch (e) {
      errors.push(`JS syntax error in ${rel}: ${e.stderr?.toString() || e.message}`);
    }

    if (/\beval\s*\(|new\s+Function\s*\(|document\.write\s*\(/.test(code)) {
      errors.push(`Unsafe dynamic execution sink in ${rel}`);
    }
    if (rel.endsWith("vet-home.js") && code.includes(".innerHTML")) {
      errors.push(`Disallowed innerHTML usage in ${rel}`);
    }
    if (/localStorage\.setItem\([^)]*(?:auth-token|jwt|session)/i.test(code)) {
      errors.push(`Auth token stored in localStorage in ${rel}`);
    }

    const importRe = /import\s+(?:\{([^}]+)\}\s+from\s+)?["'](\.[^"']+)["']/g;
    let m;
    while ((m = importRe.exec(code)) !== null) {
      const names = m[1]
        ? m[1].split(",").map((s) => s.trim().split(/\s+as\s+/)[0].trim()).filter(Boolean)
        : [];
      const target = path.resolve(path.dirname(f), m[2]);
      if (!fs.existsSync(target)) {
        errors.push(`Missing import ${m[2]} in ${rel}`);
      } else if (names.length) {
        const targetCode = fs.readFileSync(target, "utf8");
        for (const n of names) {
          const expRe = new RegExp(
            `export\\s+(?:class|function|async\\s+function|const|let|var)\\s+${n}\\b|export\\s*\\{[^}]*\\b${n}\\b`
          );
          if (!expRe.test(targetCode)) {
            errors.push(`Missing named export '${n}' in ${path.relative(root, target)} (imported by ${rel})`);
          }
        }
      }
    }
  }

  for (const f of htmlFiles) {
    const rel = path.relative(root, f);
    const html = fs.readFileSync(f, "utf8");
    if (/<script(?:\s[^>]*)?>(?!\s*<\/script>)/i.test(html)) {
      errors.push(`Inline <script> found in ${rel}`);
    }
    const cdnMatches = html.match(/https:\/\/unpkg\.com\/maplibre-gl@5\.3\.0\/[^\s"']+/g) || [];
    const sriMatches = html.match(/integrity="sha384-[A-Za-z0-9+/=]+"/g) || [];
    if (cdnMatches.length > 0 && sriMatches.length < cdnMatches.length) {
      errors.push(`Incomplete SRI hashes in ${rel} (${sriMatches.length}/${cdnMatches.length})`);
    }
  }
} finally {
  fs.rmSync(tmpDir, { recursive: true, force: true });
}

console.log(
  JSON.stringify(
    {
      jsFilesChecked: jsFiles.length,
      jsonFilesChecked: jsonFiles.length,
      htmlFilesChecked: htmlFiles.length,
      errors
    },
    null,
    2
  )
);

if (errors.length > 0) {
  process.exit(1);
}
