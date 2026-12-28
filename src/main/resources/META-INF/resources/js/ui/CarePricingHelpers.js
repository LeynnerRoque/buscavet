export const MAX_SPECIALTIES = 20;
export const MAX_SPECIALTY_LENGTH = 80;
export const MAX_MONETARY_VALUE = 999999.99;

const BRL_FORMATTER = new Intl.NumberFormat("pt-BR", {
    style: "currency",
    currency: "BRL"
});

export function formatBrl(value) {
    const num = Number(value);
    if (!Number.isFinite(num)) return BRL_FORMATTER.format(0);
    return BRL_FORMATTER.format(num);
}

export function roundMoney(value) {
    const num = Number(value);
    if (!Number.isFinite(num)) return 0;
    return Math.round(num * 100) / 100;
}

export function parsePositivePrice(raw) {
    if (raw === null || raw === undefined || String(raw).trim() === "") {
        return null;
    }
    const normalized = String(raw).trim().replace(",", ".");
    const num = Number(normalized);
    if (!Number.isFinite(num) || num <= 0 || num > MAX_MONETARY_VALUE) {
        return null;
    }
    return roundMoney(num);
}

/**
 * Validates free-text specialty input for add/edit operations.
 * Returns { ok: true, value } or { ok: false, reason: "empty"|"too_long"|"max_items"|"duplicate" }.
 */
export function validateSpecialtyInput(raw, existingList = [], editingIndex = -1) {
    const cleaned = String(raw ?? "")
        .replace(/[\u0000-\u001F\u007F]/g, "")
        .replace(/\s+/g, " ")
        .trim();

    if (!cleaned) {
        return { ok: false, reason: "empty" };
    }
    if (cleaned.length > MAX_SPECIALTY_LENGTH) {
        return { ok: false, reason: "too_long" };
    }
    const list = Array.isArray(existingList) ? existingList : [];
    if (editingIndex < 0 && list.length >= MAX_SPECIALTIES) {
        return { ok: false, reason: "max_items" };
    }
    const lower = cleaned.toLowerCase();
    const isDup = list.some((item, idx) => idx !== editingIndex && String(item).trim().toLowerCase() === lower);
    if (isDup) {
        return { ok: false, reason: "duplicate" };
    }
    return { ok: true, value: cleaned };
}

/**
 * Computes frontend preview totals matching backend financial closing rules.
 */
export function computeFinancialSummary(originalPrice, adjustments = []) {
    const base = roundMoney(originalPrice ?? 0);
    const items = Array.isArray(adjustments) ? adjustments : [];
    let approvedTotal = 0;
    let pendingTotal = 0;
    let rejectedTotal = 0;
    let pendingCount = 0;

    items.forEach((adj) => {
        const amt = roundMoney(adj?.amount ?? 0);
        const st = String(adj?.status || "").toUpperCase();
        if (st === "APPROVED") {
            approvedTotal = roundMoney(approvedTotal + amt);
        } else if (st === "PENDING") {
            pendingTotal = roundMoney(pendingTotal + amt);
            pendingCount += 1;
        } else if (st === "REJECTED") {
            rejectedTotal = roundMoney(rejectedTotal + amt);
        }
    });

    const currentApprovedTotal = roundMoney(base + approvedTotal);
    return {
        originalPrice: base,
        approvedTotal,
        pendingTotal,
        rejectedTotal,
        currentApprovedTotal,
        pendingCount,
        canComplete: pendingCount === 0
    };
}
