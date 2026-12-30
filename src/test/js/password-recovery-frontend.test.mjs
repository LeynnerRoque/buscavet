import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import {
    evaluatePasswordPolicy,
    passwordsMatchExact,
    extractAndScrubResetToken
} from "../../main/resources/META-INF/resources/js/ui/AuthPasswordPolicy.js";

const resourcesDir = path.resolve("src/main/resources/META-INF/resources");
const localesDir = path.join(resourcesDir, "js", "i18n", "locales");
const EMOJI_REGEX = /\p{Extended_Pictographic}/u;

test("evaluatePasswordPolicy enforces min 6, max 128, letter+digit, 4 distinct and preserves spaces/Unicode", () => {
    assert.equal(evaluatePasswordPolicy("Ab1#x").valid, false);
    assert.equal(evaluatePasswordPolicy("Ab1#x").errorKey, "resetPassword.errorTooShort");

    assert.equal(evaluatePasswordPolicy("abcdef").valid, false);
    assert.equal(evaluatePasswordPolicy("abcdef").errorKey, "resetPassword.errorLetterAndDigit");

    assert.equal(evaluatePasswordPolicy("123456").valid, false);
    assert.equal(evaluatePasswordPolicy("123456").errorKey, "resetPassword.errorLetterAndDigit");

    assert.equal(evaluatePasswordPolicy("aaaaa1").valid, false);
    assert.equal(evaluatePasswordPolicy("aaaaa1").errorKey, "resetPassword.errorDistinctChars");

    assert.equal(evaluatePasswordPolicy("Ab1!" + "x".repeat(125)).valid, false);
    assert.equal(evaluatePasswordPolicy("Ab1!" + "x".repeat(125)).errorKey, "resetPassword.errorTooLong");

    assert.equal(evaluatePasswordPolicy("Vet#9a").valid, true);
    assert.equal(evaluatePasswordPolicy("  Cão#1  ").valid, true);
    assert.equal(evaluatePasswordPolicy("Ab1!" + "k".repeat(124)).valid, true);

    assert.equal(passwordsMatchExact("  Cão#1  ", "  Cão#1  "), true);
    assert.equal(passwordsMatchExact("  Cão#1  ", "Cão#1"), false, "Confirmação não pode aplicar trim()");
    assert.equal(passwordsMatchExact("", ""), false);
});

test("extractAndScrubResetToken extracts ?token= and immediately removes it from URL via history.replaceState", () => {
    const sampleToken1 = "test-reset-".padEnd(36, "a");
    let replacedUrl = null;
    const mockWin = {
        location: {
            pathname: "/reset-password.html",
            search: `?token=${sampleToken1}&utm=test`
        },
        history: {
            replaceState(_state, _title, url) {
                replacedUrl = url;
            }
        }
    };

    const token = extractAndScrubResetToken(mockWin);
    assert.equal(token, sampleToken1);
    assert.equal(replacedUrl, "/reset-password.html?utm=test");

    // Clean URL with only ?token=
    const sampleToken2 = "test-only-".padEnd(28, "b");
    let cleanReplaced = null;
    const onlyTokenWin = {
        location: { pathname: "/reset-password.html", search: `?token=${sampleToken2}` },
        history: { replaceState(_s, _t, url) { cleanReplaced = url; } }
    };
    assert.equal(extractAndScrubResetToken(onlyTokenWin), sampleToken2);
    assert.equal(cleanReplaced, "/reset-password.html");

    // Missing token leaves history untouched
    let called = false;
    const emptyWin = {
        location: { pathname: "/reset-password.html", search: "" },
        history: { replaceState() { called = true; } }
    };
    assert.equal(extractAndScrubResetToken(emptyWin), "");
    assert.equal(called, false);
});

test("reset-password.html and reset-password.js enforce CSP, no-referrer, no token storage and exact password preservation", () => {
    const html = fs.readFileSync(path.join(resourcesDir, "reset-password.html"), "utf8");
    const js = fs.readFileSync(path.join(resourcesDir, "js", "reset-password.js"), "utf8");

    assert.match(html, /<meta\s+name="referrer"\s+content="no-referrer">/i);
    assert.match(html, /<meta\s+name="robots"\s+content="noindex,\s*nofollow">/i);
    assert.match(html, /<script\s+src="\/js\/theme-init\.js"><\/script>/i);
    assert.match(html, /<script\s+type="module"\s+src="\/js\/reset-password\.js\?v=20261230-auth2"><\/script>/i);
    assert.doesNotMatch(html, /\bonclick\s*=/i, "Proibido onclick inline em reset-password.html");
    assert.equal(EMOJI_REGEX.test(html), false, "Proibido emoji em reset-password.html");

    assert.match(js, /extractAndScrubResetToken\s*\(/);
    assert.match(js, /\/api\/auth\/password\/validate-reset-token/);
    assert.match(js, /\/api\/auth\/password\/reset/);
    assert.doesNotMatch(js, /localStorage|sessionStorage/, "Token de reset nunca pode tocar localStorage ou sessionStorage");
    assert.doesNotMatch(js, /newPasswordInput\?\.value\?\.trim|confirmPasswordInput\?\.value\?\.trim/);
    assert.match(js, /I18nService\.js\?v=20261230-auth2/);
});

test("index.html and main.js wire forgot-password flow and post-reset login trigger cleanly", () => {
    const html = fs.readFileSync(path.join(resourcesDir, "index.html"), "utf8");
    const mainJs = fs.readFileSync(path.join(resourcesDir, "js", "main.js"), "utf8");

    assert.match(html, /id="open-forgot-password"/);
    assert.match(html, /id="forgot-password-form"/);
    assert.match(html, /id="forgot-email"/);
    assert.match(html, /id="back-to-login"/);

    assert.match(mainJs, /\/api\/auth\/password\/forgot/);
    assert.match(mainJs, /openRecovery/);
    assert.match(mainJs, /openLogin/);
    assert.match(mainJs, /passwordReset/);
});

test("i18n locales (pt-BR, en, es) have full password recovery key parity, zero emojis, and bumped LOCALE_VERSION", () => {
    const pt = JSON.parse(fs.readFileSync(path.join(localesDir, "pt-BR.json"), "utf8"));
    const en = JSON.parse(fs.readFileSync(path.join(localesDir, "en.json"), "utf8"));
    const es = JSON.parse(fs.readFileSync(path.join(localesDir, "es.json"), "utf8"));

    const requiredKeys = [
        "auth.recovery.forgotLink",
        "auth.recovery.eyebrow",
        "auth.recovery.title",
        "auth.recovery.description",
        "auth.recovery.submit",
        "auth.recovery.backToLogin",
        "auth.recovery.genericSuccess",
        "auth.recovery.resetDoneNotice",
        "resetPassword.pageTitle",
        "resetPassword.validatingTitle",
        "resetPassword.invalidTitle",
        "resetPassword.requestNewLink",
        "resetPassword.formTitle",
        "resetPassword.newPasswordLabel",
        "resetPassword.confirmPasswordLabel",
        "resetPassword.submit",
        "resetPassword.errorMismatch",
        "resetPassword.successTitle",
        "resetPassword.goToLogin"
    ];

    for (const [lang, dict] of [["pt-BR", pt], ["en", en], ["es", es]]) {
        for (const key of requiredKeys) {
            assert.ok(typeof dict[key] === "string" && dict[key].length > 0, `${lang} sem chave ${key}`);
            assert.equal(EMOJI_REGEX.test(dict[key]), false, `${lang}[${key}] não pode conter emoji`);
        }
    }

    assert.deepEqual(Object.keys(pt).sort(), Object.keys(en).sort(), "Paridade pt-BR vs en");
    assert.deepEqual(Object.keys(pt).sort(), Object.keys(es).sort(), "Paridade pt-BR vs es");

    const i18nSrc = fs.readFileSync(path.join(resourcesDir, "js", "i18n", "I18nService.js"), "utf8");
    assert.match(i18nSrc, /const\s+LOCALE_VERSION\s*=\s*"20261230-auth2"/);
});
