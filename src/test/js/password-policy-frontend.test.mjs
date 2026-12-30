import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import {
    REGISTER_MIN_PASSWORD_LENGTH,
    REGISTER_MAX_PASSWORD_LENGTH,
    syncPasswordFieldConstraints
} from "../../main/resources/META-INF/resources/js/ui/AuthPasswordPolicy.js";

const resourcesDir = path.resolve("src/main/resources/META-INF/resources");
const localesDir = path.join(resourcesDir, "js", "i18n", "locales");

function createMockPasswordInput() {
    const attrs = new Map([
        ["type", "password"],
        ["required", ""],
        ["minlength", "6"],
        ["maxlength", "128"]
    ]);
    return {
        required: true,
        autocomplete: "new-password",
        placeholder: "",
        dataset: { i18nPlaceholder: "auth.passwordPlaceholder" },
        getAttribute(name) {
            return attrs.has(name) ? attrs.get(name) : null;
        },
        setAttribute(name, value) {
            attrs.set(name, String(value));
            if (name === "required") this.required = true;
        },
        removeAttribute(name) {
            attrs.delete(name);
            if (name === "required") this.required = false;
        },
        checkHtml5Validity(value) {
            if (this.required && value.length === 0) return { valid: false, reason: "valueMissing" };
            const minAttr = this.getAttribute("minlength");
            if (minAttr !== null && value.length > 0 && value.length < Number(minAttr)) {
                return { valid: false, reason: "tooShort" };
            }
            const maxAttr = this.getAttribute("maxlength");
            if (maxAttr !== null && value.length > Number(maxAttr)) {
                return { valid: false, reason: "tooLong" };
            }
            return { valid: true, reason: "valid" };
        }
    };
}

test("index.html and main.js align registration minlength=6 and keep raw password untouched", () => {
    const html = fs.readFileSync(path.join(resourcesDir, "index.html"), "utf8");
    const inputMatch = html.match(/<input[^>]*id="auth-password"[^>]*>/);
    assert.ok(inputMatch, "Campo #auth-password deve existir em index.html");
    const inputTag = inputMatch[0];

    assert.match(inputTag, /\brequired\b/, "#auth-password deve manter required");
    assert.match(inputTag, /\bminlength="6"/, "#auth-password deve definir minlength=\"6\" para cadastro");
    assert.match(inputTag, /\bmaxlength="128"/, "#auth-password deve manter maxlength=\"128\"");
    assert.match(inputTag, /6 caracteres/, "Placeholder padrão em index.html deve refletir mínimo de 6 caracteres");
    assert.doesNotMatch(inputTag, /10 caracteres/, "Placeholder padrão não deve mais mencionar 10 caracteres");

    const mainJs = fs.readFileSync(path.join(resourcesDir, "js", "main.js"), "utf8");
    assert.match(mainJs, /syncPasswordFieldConstraints\s*\(/, "main.js deve sincronizar restrições via syncPasswordFieldConstraints");
    assert.match(mainJs, /const password = passwordInput\?\.value \|\| "";/, "main.js não deve executar trim() na senha");
    assert.doesNotMatch(mainJs, /passwordInput\?\.value\?\.trim/, "Proibido aplicar trim() à senha no frontend");
});

test("i18n locales (pt-BR, en, es) reflect minimum 6 chars for register and neutral login placeholder", () => {
    const pt = JSON.parse(fs.readFileSync(path.join(localesDir, "pt-BR.json"), "utf8"));
    const en = JSON.parse(fs.readFileSync(path.join(localesDir, "en.json"), "utf8"));
    const es = JSON.parse(fs.readFileSync(path.join(localesDir, "es.json"), "utf8"));

    assert.match(pt["auth.passwordPlaceholder"], /6 caracteres/);
    assert.match(en["auth.passwordPlaceholder"], /6 characters/);
    assert.match(es["auth.passwordPlaceholder"], /6 caracteres/);

    for (const [lang, dict] of [["pt-BR", pt], ["en", en], ["es", es]]) {
        assert.ok(
            typeof dict["auth.passwordLoginPlaceholder"] === "string" && dict["auth.passwordLoginPlaceholder"].length > 0,
            `${lang} deve possuir auth.passwordLoginPlaceholder`
        );
        assert.doesNotMatch(dict["auth.passwordPlaceholder"], /\b10\b/, `${lang} não deve mencionar 10 caracteres`);
    }

    assert.deepEqual(Object.keys(pt).sort(), Object.keys(en).sort(), "Paridade de chaves pt-BR vs en");
    assert.deepEqual(Object.keys(pt).sort(), Object.keys(es).sort(), "Paridade de chaves pt-BR vs es");
});

test("register -> login -> register toggle updates minlength without blocking legacy logins", () => {
    const pt = JSON.parse(fs.readFileSync(path.join(localesDir, "pt-BR.json"), "utf8"));
    const translate = (k) => pt[k] || k;
    const input = createMockPasswordInput();

    // 1. Abrir cadastro -> minlength="6", required=true
    syncPasswordFieldConstraints(input, { isLoginMode: false, translate });
    assert.equal(input.getAttribute("minlength"), String(REGISTER_MIN_PASSWORD_LENGTH));
    assert.equal(input.getAttribute("maxlength"), String(REGISTER_MAX_PASSWORD_LENGTH));
    assert.equal(input.required, true);
    assert.equal(input.autocomplete, "new-password");
    assert.equal(input.dataset.i18nPlaceholder, "auth.passwordPlaceholder");
    assert.match(input.placeholder, /6 caracteres/);
    assert.equal(input.checkHtml5Validity("ab12c").valid, false, "Cadastro deve bloquear 5 chars");
    assert.equal(input.checkHtml5Validity("vet123").valid, true, "Cadastro deve aceitar 6 chars");

    // 2. Alternar para login -> minlength removido, required=true, não bloqueia contas antigas
    syncPasswordFieldConstraints(input, { isLoginMode: true, translate });
    assert.equal(input.getAttribute("minlength"), null, "Login não deve impor minlength no navegador");
    assert.equal(input.required, true, "Login deve manter required");
    assert.equal(input.autocomplete, "current-password");
    assert.equal(input.dataset.i18nPlaceholder, "auth.passwordLoginPlaceholder");
    assert.equal(input.placeholder, pt["auth.passwordLoginPlaceholder"]);
    assert.equal(input.checkHtml5Validity("").valid, false, "Login deve rejeitar senha vazia");
    for (const legacyPwd of ["abcde", "vet123", "vet1234", "vet12345", "vet123456", "  vet 26  ", "CãoPét26"]) {
        assert.equal(input.checkHtml5Validity(legacyPwd).valid, true, `Login não pode bloquear "${legacyPwd}"`);
    }

    // 3. Alternar novamente para cadastro -> minlength="6" volta a ser aplicado
    syncPasswordFieldConstraints(input, { isLoginMode: false, translate });
    assert.equal(input.getAttribute("minlength"), "6", "Voltar para cadastro deve restaurar minlength=\"6\"");
    assert.equal(input.required, true);
    assert.equal(input.autocomplete, "new-password");
    assert.equal(input.dataset.i18nPlaceholder, "auth.passwordPlaceholder");
    assert.equal(input.checkHtml5Validity("ab12c").valid, false, "Cadastro restaurado deve voltar a bloquear 5 chars");
    assert.equal(input.checkHtml5Validity("vet123").valid, true, "Cadastro restaurado deve aceitar 6 chars");
});

test("I18nService bumps LOCALE_VERSION and main.js aligns its module cache-busting query", () => {
    const i18nServiceSrc = fs.readFileSync(path.join(resourcesDir, "js", "i18n", "I18nService.js"), "utf8");
    const versionMatch = i18nServiceSrc.match(/const\s+LOCALE_VERSION\s*=\s*"([^"]+)"/);
    assert.ok(versionMatch, "I18nService.js deve declarar LOCALE_VERSION");
    const version = versionMatch[1];

    assert.notEqual(version, "20261228-pricing1", "LOCALE_VERSION deve ter sido incrementado após atualização de traduções de senha");
    assert.match(version, /^20261230-auth\d+$/, "LOCALE_VERSION deve seguir a convenção YYYYMMDD-<escopo><n>");
    assert.match(i18nServiceSrc, /\?v=\$\{LOCALE_VERSION\}/, "Requisições de traduções devem incluir ?v=${LOCALE_VERSION}");
    assert.match(i18nServiceSrc, /cache:\s*"no-cache"/, "Requisições de traduções devem preservar cache: no-cache");

    const mainJsSrc = fs.readFileSync(path.join(resourcesDir, "js", "main.js"), "utf8");
    assert.match(
        mainJsSrc,
        new RegExp(`I18nService\\.js\\?v=${version.replace(/[.*+?^${}()|[\]\\]/g, "\\$&")}`),
        "main.js deve importar I18nService.js com o mesmo cache-busting atualizado"
    );
});
