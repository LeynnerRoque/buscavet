export const BRAZIL_TIMEZONE = "America/Sao_Paulo";

export const CALENDAR_STATUS_STYLES = Object.freeze({
    AVAILABLE: { cssClass: "cal-status-available", i18nKey: "calendar.legendFree" },
    PENDING: { cssClass: "cal-status-pending", i18nKey: "care.status.PENDING" },
    ACCEPTED: { cssClass: "cal-status-scheduled", i18nKey: "care.status.ACCEPTED" },
    SCHEDULED: { cssClass: "cal-status-scheduled", i18nKey: "calendar.legendInDeclineWindow" },
    CONFIRMED: { cssClass: "cal-status-confirmed", i18nKey: "care.status.CONFIRMED" },
    IN_PROGRESS: { cssClass: "cal-status-in-progress", i18nKey: "care.status.IN_PROGRESS" },
    COMPLETED: { cssClass: "cal-status-completed", i18nKey: "care.status.COMPLETED" },
    DECLINED: { cssClass: "cal-status-declined", i18nKey: "care.status.DECLINED" },
    REJECTED: { cssClass: "cal-status-rejected", i18nKey: "care.status.REJECTED" },
    CANCELLED: { cssClass: "cal-status-cancelled", i18nKey: "care.status.CANCELLED" },
    EXPIRED: { cssClass: "cal-status-expired", i18nKey: "care.status.EXPIRED" },
    NO_SHOW: { cssClass: "cal-status-cancelled", i18nKey: "care.status.NO_SHOW" },
    BLOCKED: { cssClass: "cal-status-blocked", i18nKey: "calendar.legendBlocked" }
});

export function pad2(n) {
    return String(n).padStart(2, "0");
}

export function formatDateKey(date) {
    const d = date instanceof Date ? date : new Date(date);
    return `${d.getFullYear()}-${pad2(d.getMonth() + 1)}-${pad2(d.getDate())}`;
}

export function parseDateKey(dateKey) {
    const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(String(dateKey || "").trim());
    if (!match) return null;
    const year = Number(match[1]);
    const month = Number(match[2]) - 1;
    const day = Number(match[3]);
    const date = new Date(year, month, day, 12, 0, 0, 0);
    if (date.getFullYear() !== year || date.getMonth() !== month || date.getDate() !== day) {
        return null;
    }
    return date;
}

export function addDays(date, deltaDays) {
    const next = new Date(date.getFullYear(), date.getMonth(), date.getDate(), 12, 0, 0, 0);
    next.setDate(next.getDate() + deltaDays);
    return next;
}

export function addMonths(date, deltaMonths) {
    const next = new Date(date.getFullYear(), date.getMonth() + deltaMonths, 1, 12, 0, 0, 0);
    return next;
}

export function startOfMonth(date) {
    return new Date(date.getFullYear(), date.getMonth(), 1, 12, 0, 0, 0);
}

export function endOfMonth(date) {
    return new Date(date.getFullYear(), date.getMonth() + 1, 0, 12, 0, 0, 0);
}

export function startOfWeekSunday(date) {
    const d = new Date(date.getFullYear(), date.getMonth(), date.getDate(), 12, 0, 0, 0);
    d.setDate(d.getDate() - d.getDay());
    return d;
}

export function endOfWeekSaturday(date) {
    return addDays(startOfWeekSunday(date), 6);
}

/**
 * Builds a 35 or 42 cell calendar month grid (Sunday through Saturday) covering the full month.
 */
export function buildMonthGrid(year, monthIndex) {
    const first = new Date(year, monthIndex, 1, 12, 0, 0, 0);
    const last = new Date(year, monthIndex + 1, 0, 12, 0, 0, 0);
    const gridStart = startOfWeekSunday(first);
    const gridEnd = endOfWeekSaturday(last);

    const cells = [];
    for (let cursor = gridStart; cursor <= gridEnd; cursor = addDays(cursor, 1)) {
        cells.push({
            date: new Date(cursor.getTime()),
            dateKey: formatDateKey(cursor),
            dayOfMonth: cursor.getDate(),
            inCurrentMonth: cursor.getMonth() === monthIndex
        });
    }
    return {
        cells,
        fromDateKey: cells[0].dateKey,
        toDateKey: cells[cells.length - 1].dateKey
    };
}

export function buildWeekDates(anchorDate) {
    const start = startOfWeekSunday(anchorDate);
    const days = [];
    for (let i = 0; i < 7; i++) {
        const d = addDays(start, i);
        days.push({
            date: d,
            dateKey: formatDateKey(d),
            dayOfMonth: d.getDate()
        });
    }
    return {
        days,
        fromDateKey: days[0].dateKey,
        toDateKey: days[6].dateKey
    };
}

export function formatIsoDateKeyInTz(iso, timeZone = BRAZIL_TIMEZONE) {
    if (!iso) return "";
    try {
        const parts = new Intl.DateTimeFormat("en-CA", {
            timeZone,
            year: "numeric",
            month: "2-digit",
            day: "2-digit"
        }).formatToParts(new Date(iso));
        const y = parts.find((p) => p.type === "year")?.value;
        const m = parts.find((p) => p.type === "month")?.value;
        const d = parts.find((p) => p.type === "day")?.value;
        return y && m && d ? `${y}-${m}-${d}` : "";
    } catch {
        return formatDateKey(new Date(iso));
    }
}

export function formatIsoTimeInTz(iso, timeZone = BRAZIL_TIMEZONE) {
    if (!iso) return "";
    try {
        return new Intl.DateTimeFormat("pt-BR", {
            timeZone,
            hour: "2-digit",
            minute: "2-digit",
            hour12: false
        }).format(new Date(iso));
    } catch {
        const d = new Date(iso);
        return `${pad2(d.getHours())}:${pad2(d.getMinutes())}`;
    }
}

/**
 * Converts a YYYY-MM-DD and HH:MM in America/Sao_Paulo (-03:00) to an ISO-8601 instant string.
 */
export function buildBrazilIsoInstant(dateKey, timeHHMM) {
    const cleanDate = String(dateKey || "").trim();
    const cleanTime = String(timeHHMM || "").trim();
    if (!/^\d{4}-\d{2}-\d{2}$/.test(cleanDate) || !/^\d{2}:\d{2}$/.test(cleanTime)) {
        return null;
    }
    const isoWithOffset = `${cleanDate}T${cleanTime}:00-03:00`;
    const parsed = new Date(isoWithOffset);
    if (Number.isNaN(parsed.getTime())) return null;
    return parsed.toISOString();
}

export function getCalendarStatusMeta(status) {
    const key = String(status || "AVAILABLE").toUpperCase();
    return CALENDAR_STATUS_STYLES[key] || CALENDAR_STATUS_STYLES.AVAILABLE;
}

export function getDayAvailabilityState(daySummary) {
    if (!daySummary) return "unknown";
    if (!daySummary.workingDay) return "closed";
    if (daySummary.availableSlots > 0) {
        return (daySummary.occupiedSlots > 0 || daySummary.blockedSlots > 0) ? "partial" : "available";
    }
    if (daySummary.occupiedSlots > 0 || daySummary.blockedSlots > 0) return "full";
    return "closed";
}

export function formatDeclineCountdown(remainingSeconds, i18n = null) {
    const secs = Math.max(0, Math.floor(Number(remainingSeconds) || 0));
    if (secs <= 0) {
        return i18n ? i18n.t("calendar.declineWindowExpired") : "Prazo encerrado";
    }
    const hours = Math.floor(secs / 3600);
    const minutes = Math.floor((secs % 3600) / 60);
    if (hours > 0 && minutes > 0) {
        return i18n
            ? i18n.t("calendar.declineRemainingHm", { hours, minutes })
            : `${hours}h ${minutes}min`;
    }
    if (hours > 0) {
        return i18n
            ? i18n.t("calendar.declineRemainingH", { hours })
            : `${hours}h`;
    }
    const mins = Math.max(1, minutes);
    return i18n
        ? i18n.t("calendar.declineRemainingM", { minutes: mins })
        : `${mins} min`;
}

export function getWeekdayLabels(locale = "pt-BR") {
    // 2026-12-27 is Sunday
    const labels = [];
    for (let i = 0; i < 7; i++) {
        const d = new Date(2026, 11, 27 + i, 12, 0, 0);
        try {
            const raw = new Intl.DateTimeFormat(locale, { weekday: "short" }).format(d);
            labels.push(raw.replace(/\.$/, ""));
        } catch {
            labels.push(["Dom", "Seg", "Ter", "Qua", "Qui", "Sex", "Sáb"][i]);
        }
    }
    return labels;
}

export function formatMonthYearTitle(date, locale = "pt-BR") {
    try {
        const raw = new Intl.DateTimeFormat(locale, { month: "long", year: "numeric" }).format(date);
        return raw.charAt(0).toUpperCase() + raw.slice(1);
    } catch {
        return `${pad2(date.getMonth() + 1)}/${date.getFullYear()}`;
    }
}

export function formatWeekRangeTitle(days, locale = "pt-BR") {
    if (!Array.isArray(days) || days.length < 2) return "";
    const first = days[0].date;
    const last = days[days.length - 1].date;
    if (first.getFullYear() === last.getFullYear() && first.getMonth() === last.getMonth()) {
        return `${first.getDate()} – ${last.getDate()} · ${formatMonthYearTitle(first, locale)}`;
    }
    try {
        const shortMonth = (d) => new Intl.DateTimeFormat(locale, { month: "short" }).format(d).replace(/\.$/, "");
        if (first.getFullYear() === last.getFullYear()) {
            return `${first.getDate()} ${shortMonth(first)} – ${last.getDate()} ${shortMonth(last)} ${last.getFullYear()}`;
        }
        return `${first.getDate()} ${shortMonth(first)} ${first.getFullYear()} – ${last.getDate()} ${shortMonth(last)} ${last.getFullYear()}`;
    } catch {
        return `${formatDateKey(first)} – ${formatDateKey(last)}`;
    }
}

export function formatLongDayTitle(date, locale = "pt-BR") {
    try {
        const raw = new Intl.DateTimeFormat(locale, {
            weekday: "long",
            day: "2-digit",
            month: "long",
            year: "numeric"
        }).format(date);
        return raw.charAt(0).toUpperCase() + raw.slice(1);
    } catch {
        return formatDateKey(date);
    }
}
