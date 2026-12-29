import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";

import {
    buildBrazilIsoInstant,
    buildMonthGrid,
    buildWeekDates,
    formatDateKey,
    formatDeclineCountdown,
    formatWeekRangeTitle,
    getCalendarStatusMeta,
    getDayAvailabilityState,
    parseDateKey
} from "../../main/resources/META-INF/resources/js/ui/AppointmentCalendarHelpers.js";

const RESOURCES_ROOT = path.resolve("src/main/resources/META-INF/resources");

test("buildMonthGrid generates full Sunday-to-Saturday weeks covering every day of month", () => {
    const { cells, fromDateKey, toDateKey } = buildMonthGrid(2026, 11); // Dec 2026
    assert.equal(cells.length % 7, 0);
    assert.ok(cells.length >= 35 && cells.length <= 42);
    assert.equal(fromDateKey, cells[0].dateKey);
    assert.equal(toDateKey, cells[cells.length - 1].dateKey);
    const decDays = cells.filter((c) => c.inCurrentMonth);
    assert.equal(decDays.length, 31);
    assert.equal(decDays[0].dateKey, "2026-12-01");
    assert.equal(decDays[30].dateKey, "2026-12-31");
});

test("buildWeekDates returns 7 consecutive days starting Sunday and formats cross-year titles", () => {
    const wed = parseDateKey("2026-12-30");
    assert.ok(wed);
    const { days, fromDateKey, toDateKey } = buildWeekDates(wed);
    assert.equal(days.length, 7);
    assert.equal(fromDateKey, "2026-12-27");
    assert.equal(toDateKey, "2027-01-02");
    const title = formatWeekRangeTitle(days, "pt-BR");
    assert.ok(title.includes("2026") && title.includes("2027"), `Expected cross-year week title, got: ${title}`);
});

test("parseDateKey rejects invalid calendar dates", () => {
    assert.equal(parseDateKey("2026-02-30"), null);
    assert.equal(parseDateKey("not-a-date"), null);
    assert.equal(formatDateKey(parseDateKey("2026-12-28")), "2026-12-28");
});

test("buildBrazilIsoInstant converts BRT (-03:00) local time to UTC ISO instant", () => {
    assert.equal(buildBrazilIsoInstant("2026-12-28", "09:30"), "2026-12-28T12:30:00.000Z");
    assert.equal(buildBrazilIsoInstant("bad", "09:30"), null);
});

test("getDayAvailabilityState classifies available, partial, full, and closed days", () => {
    assert.equal(getDayAvailabilityState({ workingDay: false, availableSlots: 0, occupiedSlots: 0, blockedSlots: 0 }), "closed");
    assert.equal(getDayAvailabilityState({ workingDay: true, availableSlots: 6, occupiedSlots: 0, blockedSlots: 0 }), "available");
    assert.equal(getDayAvailabilityState({ workingDay: true, availableSlots: 4, occupiedSlots: 2, blockedSlots: 0 }), "partial");
    assert.equal(getDayAvailabilityState({ workingDay: true, availableSlots: 0, occupiedSlots: 5, blockedSlots: 1 }), "full");
});

test("formatDeclineCountdown formats remaining hours and minutes cleanly", () => {
    assert.equal(formatDeclineCountdown(0), "Prazo encerrado");
    assert.equal(formatDeclineCountdown(4 * 3600 + 15 * 60), "4h 15min");
    assert.equal(formatDeclineCountdown(8 * 3600), "8h");
    assert.equal(formatDeclineCountdown(25 * 60), "25 min");
});

test("getCalendarStatusMeta maps all appointment and block states", () => {
    ["AVAILABLE", "PENDING", "SCHEDULED", "CONFIRMED", "IN_PROGRESS", "COMPLETED", "DECLINED", "REJECTED", "CANCELLED", "EXPIRED", "BLOCKED"]
        .forEach((st) => {
            const meta = getCalendarStatusMeta(st);
            assert.ok(meta.cssClass.startsWith("cal-status-"), `Missing cssClass for ${st}`);
            assert.ok(meta.i18nKey.length > 0, `Missing i18nKey for ${st}`);
        });
});

test("i18n locale files maintain 100% key parity across pt-BR, en, and es with zero emojis", () => {
    const readLocale = (code) => JSON.parse(
        fs.readFileSync(path.join(RESOURCES_ROOT, "js", "i18n", "locales", `${code}.json`), "utf8")
    );
    const pt = readLocale("pt-BR");
    const en = readLocale("en");
    const es = readLocale("es");

    const ptKeys = Object.keys(pt).sort();
    assert.deepEqual(Object.keys(en).sort(), ptKeys, "en.json keys must match pt-BR.json");
    assert.deepEqual(Object.keys(es).sort(), ptKeys, "es.json keys must match pt-BR.json");

    const requiredNewKeys = [
        "care.status.CONFIRMED",
        "care.status.DECLINED",
        "tutor.urgentCareButton",
        "tutor.scheduleCareButton",
        "vetHome.tabCalendar",
        "wizard.submitScheduled",
        "calendar.vetTitle",
        "calendar.actionDecline",
        "calendar.definitivelyConfirmedBanner"
    ];
    const emojiRegex = /\p{Extended_Pictographic}/u;
    for (const key of requiredNewKeys) {
        for (const [name, dict] of [["pt-BR", pt], ["en", en], ["es", es]]) {
            assert.ok(typeof dict[key] === "string" && dict[key].trim().length > 0, `${name} missing ${key}`);
            assert.equal(emojiRegex.test(dict[key]), false, `${name}[${key}] must not contain emojis`);
        }
    }
});

test("calendar frontend source files contain zero emojis and zero inline onclick handlers", () => {
    const filesToCheck = [
        "js/ui/AppointmentCalendarHelpers.js",
        "js/ui/VetCalendarView.js",
        "js/ui/ServiceRequestWizardView.js",
        "js/ui/AppointmentDetailDrawerView.js",
        "js/ui/VeterinarianProfileView.js",
        "vet-home.html",
        "user-home.html"
    ];
    const emojiRegex = /\p{Extended_Pictographic}/u;
    const inlineEventRegex = /\son(?:click|change|submit|input)\s*=/i;

    for (const rel of filesToCheck) {
        const content = fs.readFileSync(path.join(RESOURCES_ROOT, rel), "utf8");
        assert.equal(emojiRegex.test(content), false, `${rel} must not contain emojis`);
        assert.equal(inlineEventRegex.test(content), false, `${rel} must not contain inline event handlers`);
    }
});
