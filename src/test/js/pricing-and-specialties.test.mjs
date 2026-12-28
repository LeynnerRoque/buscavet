import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

import {
    validateSpecialtyInput,
    parsePositivePrice,
    computeFinancialSummary,
    formatBrl,
    MAX_SPECIALTIES,
    MAX_SPECIALTY_LENGTH
} from "../../main/resources/META-INF/resources/js/ui/CarePricingHelpers.js";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const localesDir = path.resolve(__dirname, "../../main/resources/META-INF/resources/js/i18n/locales");

test("Free-text specialties: add, edit, remove, duplicate blocking and limits", () => {
    const list = [];

    // Empty rejected
    assert.deepEqual(validateSpecialtyInput("   ", list), { ok: false, reason: "empty" });

    // Valid custom specialty trimmed & normalized
    const r1 = validateSpecialtyInput("  Cardiologia   Felina  ", list);
    assert.deepEqual(r1, { ok: true, value: "Cardiologia Felina" });
    list.push(r1.value);

    // Case-insensitive duplicate blocked
    assert.deepEqual(validateSpecialtyInput("cardiologia felina", list), { ok: false, reason: "duplicate" });

    // Multiple distinct specialties allowed
    const r2 = validateSpecialtyInput("Acupuntura Veterinária", list);
    assert.deepEqual(r2, { ok: true, value: "Acupuntura Veterinária" });
    list.push(r2.value);

    // Editing index 0 allows updating casing or text without self-duplicate conflict, but still blocks colliding with index 1
    assert.deepEqual(validateSpecialtyInput("Cardiologia Felina Avançada", list, 0), { ok: true, value: "Cardiologia Felina Avançada" });
    assert.deepEqual(validateSpecialtyInput("acupuntura veterinária", list, 0), { ok: false, reason: "duplicate" });

    // Max length enforced
    assert.deepEqual(validateSpecialtyInput("X".repeat(MAX_SPECIALTY_LENGTH + 1), list), { ok: false, reason: "too_long" });

    // Max count enforced
    const fullList = Array.from({ length: MAX_SPECIALTIES }, (_, i) => `Especialidade ${i + 1}`);
    assert.deepEqual(validateSpecialtyInput("Mais uma", fullList), { ok: false, reason: "max_items" });
});

test("Modality pricing parser accepts positive BRL values and rejects invalid values", () => {
    assert.equal(parsePositivePrice("150"), 150);
    assert.equal(parsePositivePrice("200.50"), 200.5);
    assert.equal(parsePositivePrice("199,99"), 199.99);
    assert.equal(parsePositivePrice("0"), null);
    assert.equal(parsePositivePrice("-10"), null);
    assert.equal(parsePositivePrice(""), null);
    assert.equal(parsePositivePrice("abc"), null);
    assert.equal(parsePositivePrice("1000000.00"), null);
    assert.match(formatBrl(260), /260,00/);
});

test("Financial summary computes approved, pending, rejected, and completion blocking accurately", () => {
    const withPending = computeFinancialSummary(150.0, [
        { amount: 80.0, status: "APPROVED" },
        { amount: 30.0, status: "PENDING" },
        { amount: 40.0, status: "REJECTED" }
    ]);
    assert.equal(withPending.originalPrice, 150);
    assert.equal(withPending.approvedTotal, 80);
    assert.equal(withPending.pendingTotal, 30);
    assert.equal(withPending.rejectedTotal, 40);
    assert.equal(withPending.currentApprovedTotal, 230);
    assert.equal(withPending.pendingCount, 1);
    assert.equal(withPending.canComplete, false);

    // After pending item is approved: 150 + 80 + 30 = 260 (rejected 40 excluded), completion unblocked
    const allDecided = computeFinancialSummary(150.0, [
        { amount: 80.0, status: "APPROVED" },
        { amount: 30.0, status: "APPROVED" },
        { amount: 40.0, status: "REJECTED" }
    ]);
    assert.equal(allDecided.currentApprovedTotal, 260);
    assert.equal(allDecided.pendingCount, 0);
    assert.equal(allDecided.canComplete, true);
});

test("i18n locale files (pt-BR, en, es) are valid JSON and have all new pricing/specialty keys in parity", () => {
    const pt = JSON.parse(fs.readFileSync(path.join(localesDir, "pt-BR.json"), "utf8"));
    const en = JSON.parse(fs.readFileSync(path.join(localesDir, "en.json"), "utf8"));
    const es = JSON.parse(fs.readFileSync(path.join(localesDir, "es.json"), "utf8"));

    const requiredPrefixes = ["pricing.", "vetHome.specialty", "vetHome.clinicPrice", "vetHome.homeVisitPrice", "vetHome.pricingHint"];
    const ptKeys = Object.keys(pt).filter((k) => requiredPrefixes.some((p) => k.startsWith(p)));
    assert.ok(ptKeys.length >= 30, `Expected >= 30 new keys, found ${ptKeys.length}`);

    for (const key of ptKeys) {
        assert.ok(typeof en[key] === "string" && en[key].length > 0, `Missing en.json key: ${key}`);
        assert.ok(typeof es[key] === "string" && es[key].length > 0, `Missing es.json key: ${key}`);
    }
});
