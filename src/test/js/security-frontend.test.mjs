import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";

const resourcesDir = path.resolve("src/main/resources/META-INF/resources");
const jsDir = path.join(resourcesDir, "js");

function collectJsFiles(dir) {
    const entries = fs.readdirSync(dir, { withFileTypes: true });
    const files = [];
    for (const entry of entries) {
        const full = path.join(dir, entry.name);
        if (entry.isDirectory()) {
            files.push(...collectJsFiles(full));
        } else if (entry.isFile() && entry.name.endsWith(".js")) {
            files.push(full);
        }
    }
    return files;
}

test("BV-AUD-008: frontend never persists session token in localStorage or reads it for Bearer headers", () => {
    const jsFiles = collectJsFiles(jsDir);
    assert.ok(jsFiles.length > 10, "Esperados módulos JS do frontend");

    for (const file of jsFiles) {
        const content = fs.readFileSync(file, "utf8");
        assert.doesNotMatch(
            content,
            /localStorage\.setItem\s*\(\s*(TOKEN_KEY|["']buscavet:auth-token["'])/,
            `Proibido salvar token em localStorage em ${path.relative(resourcesDir, file)}`
        );
        assert.doesNotMatch(
            content,
            /localStorage\.getItem\s*\(\s*(TOKEN_KEY|["']buscavet:auth-token["'])/,
            `Proibido ler token do localStorage em ${path.relative(resourcesDir, file)}`
        );
    }

    const mainJs = fs.readFileSync(path.join(jsDir, "main.js"), "utf8");
    assert.match(mainJs, /"X-BuscaVet-Client":\s*"web"/, "main.js deve sinalizar cliente web para omitir token no corpo JSON");
});

test("BV-AUD-009: HTML pages contain zero inline <script> blocks and load external /js/theme-init.js", () => {
    const htmlPages = ["index.html", "user-home.html", "vet-home.html", "reset-password.html"];
    const themeInitPath = path.join(jsDir, "theme-init.js");
    assert.ok(fs.existsSync(themeInitPath), "Arquivo /js/theme-init.js deve existir");

    for (const page of htmlPages) {
        const html = fs.readFileSync(path.join(resourcesDir, page), "utf8");
        assert.match(html, /<script\s+src="\/js\/theme-init\.js"><\/script>/, `${page} deve carregar /js/theme-init.js`);

        // Every <script ...> tag must have a src="..." attribute (no inline scripts)
        const scriptTags = [...html.matchAll(/<script\b([^>]*)>/gi)];
        assert.ok(scriptTags.length >= 2, `${page} deve conter tags script externas`);
        for (const match of scriptTags) {
            assert.match(match[1], /\bsrc=["'][^"']+["']/, `Script inline encontrado em ${page}: ${match[0]}`);
            if (/\bsrc=["']https:\/\//.test(match[1])) {
                assert.match(match[1], /\bintegrity=["']sha384-[A-Za-z0-9+/=]+["']/, `Script CDN sem SRI em ${page}: ${match[0]}`);
                assert.match(match[1], /\bcrossorigin=["']anonymous["']/, `Script CDN sem crossorigin em ${page}: ${match[0]}`);
            }
        }

        // BV-AUD-013: Every external stylesheet <link rel="stylesheet" href="https://..."> must include SRI + crossorigin
        const linkTags = [...html.matchAll(/<link\b([^>]*)>/gi)];
        for (const match of linkTags) {
            if (/\brel=["']stylesheet["']/.test(match[1]) && /\bhref=["']https:\/\//.test(match[1])) {
                assert.match(match[1], /\bintegrity=["']sha384-[A-Za-z0-9+/=]+["']/, `CSS CDN sem SRI em ${page}: ${match[0]}`);
                assert.match(match[1], /\bcrossorigin=["']anonymous["']/, `CSS CDN sem crossorigin em ${page}: ${match[0]}`);
            }
        }
    }
});

test("BV-AUD-010: Dockerfile is hermetic without remote git clone", () => {
    const dockerfile = fs.readFileSync(path.resolve("Dockerfile"), "utf8");
    assert.doesNotMatch(dockerfile, /git\s+clone/i, "Dockerfile não pode executar git clone remoto");
    assert.match(dockerfile, /HEALTHCHECK/i, "Dockerfile deve definir HEALTHCHECK");
});
