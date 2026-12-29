import { createIcon } from "./Icons.js";
import {
    addDays,
    addMonths,
    buildBrazilIsoInstant,
    buildMonthGrid,
    buildWeekDates,
    formatDateKey,
    formatDeclineCountdown,
    formatIsoDateKeyInTz,
    formatIsoTimeInTz,
    formatLongDayTitle,
    formatMonthYearTitle,
    formatWeekRangeTitle,
    getCalendarStatusMeta,
    getWeekdayLabels,
    parseDateKey
} from "./AppointmentCalendarHelpers.js";

/**
 * Shared Google-Calendar-inspired agenda component tailored to BuscaVet's visual identity.
 * Supports Month, Week, and Day views, status color legend (zero emojis),
 * manual schedule blocks (veterinarian mode), and click-to-open appointment details.
 */
export class VetCalendarView {
    constructor({ container, api, i18n, viewerRole = "VETERINARIAN", showRefreshButton = true, onSelectAppointment, onBlocksChanged }) {
        this.container = container;
        this.api = api;
        this.i18n = i18n;
        this.viewerRole = viewerRole; // "VETERINARIAN" | "TUTOR"
        this.showRefreshButton = showRefreshButton;
        this.onSelectAppointment = onSelectAppointment;
        this.onBlocksChanged = onBlocksChanged;

        this.viewMode = "month"; // "month" | "week" | "day"
        this.anchorDate = new Date();
        this.selectedDateKey = formatDateKey(this.anchorDate);
        this.loading = false;
        this.error = "";
        this.feedback = "";
        this.feedbackSuccess = false;
        this.appointments = [];
        this.blocks = [];
        this.blockFormOpen = false;
        this.blockDraft = {
            date: formatDateKey(this.anchorDate),
            startTime: "12:00",
            endTime: "13:00",
            reason: ""
        };
        this.blockSubmitting = false;
    }

    t(key, params) {
        return this.i18n ? this.i18n.t(key, params) : key;
    }

    getLocale() {
        return this.i18n?.getLanguage?.() || "pt-BR";
    }

    computeVisibleRange() {
        if (this.viewMode === "month") {
            const { fromDateKey, toDateKey } = buildMonthGrid(
                this.anchorDate.getFullYear(),
                this.anchorDate.getMonth()
            );
            return { fromDateKey, toDateKey };
        }
        if (this.viewMode === "week") {
            const { fromDateKey, toDateKey } = buildWeekDates(this.anchorDate);
            return { fromDateKey, toDateKey };
        }
        const dayKey = formatDateKey(this.anchorDate);
        return { fromDateKey: dayKey, toDateKey: dayKey };
    }

    async refresh() {
        if (!this.container) return;
        this.loading = true;
        this.error = "";
        this.render();
        const { fromDateKey, toDateKey } = this.computeVisibleRange();
        try {
            const data = this.viewerRole === "VETERINARIAN"
                ? await this.api.getVetCalendar(fromDateKey, toDateKey)
                : await this.api.getTutorCalendar(fromDateKey, toDateKey);
            this.appointments = Array.isArray(data?.appointments) ? data.appointments : [];
            this.blocks = Array.isArray(data?.blocks) ? data.blocks : [];
        } catch (err) {
            this.error = err.message || this.t("care.loadError");
        } finally {
            this.loading = false;
            this.render();
        }
    }

    navigate(delta) {
        if (this.viewMode === "month") {
            this.anchorDate = addMonths(this.anchorDate, delta);
        } else if (this.viewMode === "week") {
            this.anchorDate = addDays(this.anchorDate, delta * 7);
        } else {
            this.anchorDate = addDays(this.anchorDate, delta);
            this.selectedDateKey = formatDateKey(this.anchorDate);
        }
        this.refresh();
    }

    goToday() {
        this.anchorDate = new Date();
        this.selectedDateKey = formatDateKey(this.anchorDate);
        this.refresh();
    }

    setViewMode(mode) {
        if (!["month", "week", "day"].includes(mode) || this.viewMode === mode) return;
        this.viewMode = mode;
        const selected = parseDateKey(this.selectedDateKey);
        if (selected) {
            this.anchorDate = selected;
        }
        this.refresh();
    }

    getItemsByDateKey() {
        const map = new Map();
        const push = (dateKey, item) => {
            if (!dateKey) return;
            if (!map.has(dateKey)) map.set(dateKey, []);
            map.get(dateKey).push(item);
        };

        this.appointments.forEach((req) => {
            const refIso = req.scheduledAt || req.requestedAt;
            const dk = formatIsoDateKeyInTz(refIso);
            push(dk, {
                kind: "appointment",
                sortKey: refIso || "",
                timeLabel: formatIsoTimeInTz(refIso),
                data: req
            });
        });

        this.blocks.forEach((blk) => {
            const dk = formatIsoDateKeyInTz(blk.startAt);
            push(dk, {
                kind: "block",
                sortKey: blk.startAt || "",
                timeLabel: `${formatIsoTimeInTz(blk.startAt)}–${formatIsoTimeInTz(blk.endAt)}`,
                data: blk
            });
        });

        map.forEach((list) => list.sort((a, b) => String(a.sortKey).localeCompare(String(b.sortKey))));
        return map;
    }

    render() {
        if (!this.container) return;
        this.container.replaceChildren();

        const shell = document.createElement("div");
        shell.className = "bv-calendar-shell";

        shell.append(this.buildToolbar(), this.buildLegend());

        if (this.viewerRole === "VETERINARIAN" && this.blockFormOpen) {
            shell.append(this.buildBlockForm());
        }

        if (this.feedback) {
            const fb = document.createElement("p");
            fb.className = `drawer-message${this.feedbackSuccess ? " is-success" : ""}`;
            fb.setAttribute("role", "status");
            fb.setAttribute("aria-live", "polite");
            fb.textContent = this.feedback;
            shell.append(fb);
        }

        if (this.error) {
            const errP = document.createElement("p");
            errP.className = "drawer-message";
            errP.setAttribute("role", "alert");
            errP.textContent = this.error;
            shell.append(errP);
        }

        const itemsByDate = this.getItemsByDateKey();

        if (this.loading && this.appointments.length === 0 && this.blocks.length === 0) {
            const loadingBox = document.createElement("p");
            loadingBox.className = "map-caption bv-calendar-loading";
            loadingBox.textContent = this.t("calendar.loading");
            shell.append(loadingBox);
        } else if (this.viewMode === "month") {
            shell.append(this.buildMonthView(itemsByDate));
            shell.append(this.buildSelectedDayPanel(itemsByDate));
        } else if (this.viewMode === "week") {
            shell.append(this.buildWeekView(itemsByDate));
        } else {
            shell.append(this.buildDayView(itemsByDate));
        }

        this.container.append(shell);
    }

    buildToolbar() {
        const bar = document.createElement("div");
        bar.className = "bv-calendar-toolbar";

        const navGroup = document.createElement("div");
        navGroup.className = "bv-calendar-nav-group";

        const prevBtn = document.createElement("button");
        prevBtn.type = "button";
        prevBtn.className = "icon-button bv-cal-nav-btn";
        prevBtn.setAttribute("aria-label", this.t("calendar.prevPeriod"));
        prevBtn.append(createIcon("chevron-left", { size: 16 }));
        prevBtn.addEventListener("click", () => this.navigate(-1));

        const todayBtn = document.createElement("button");
        todayBtn.type = "button";
        todayBtn.className = "text-button bv-cal-today-btn";
        todayBtn.textContent = this.t("calendar.today");
        todayBtn.addEventListener("click", () => this.goToday());

        const nextBtn = document.createElement("button");
        nextBtn.type = "button";
        nextBtn.className = "icon-button bv-cal-nav-btn";
        nextBtn.setAttribute("aria-label", this.t("calendar.nextPeriod"));
        nextBtn.append(createIcon("chevron-right", { size: 16 }));
        nextBtn.addEventListener("click", () => this.navigate(1));

        const title = document.createElement("h3");
        title.className = "bv-calendar-period-title";
        if (this.viewMode === "day") {
            title.textContent = formatLongDayTitle(this.anchorDate, this.getLocale());
        } else if (this.viewMode === "week") {
            const { days } = buildWeekDates(this.anchorDate);
            title.textContent = formatWeekRangeTitle(days, this.getLocale());
        } else {
            title.textContent = formatMonthYearTitle(this.anchorDate, this.getLocale());
        }

        navGroup.append(prevBtn, todayBtn, nextBtn, title);

        const rightGroup = document.createElement("div");
        rightGroup.className = "bv-calendar-controls";

        const modeSwitch = document.createElement("div");
        modeSwitch.className = "bv-cal-view-switch";
        modeSwitch.setAttribute("role", "group");
        modeSwitch.setAttribute("aria-label", this.t("calendar.viewModeAria"));

        [
            ["month", "calendar.viewMonth"],
            ["week", "calendar.viewWeek"],
            ["day", "calendar.viewDay"]
        ].forEach(([mode, key]) => {
            const btn = document.createElement("button");
            btn.type = "button";
            btn.className = `bv-cal-mode-btn${this.viewMode === mode ? " is-active" : ""}`;
            btn.setAttribute("aria-pressed", String(this.viewMode === mode));
            btn.textContent = this.t(key);
            btn.addEventListener("click", () => this.setViewMode(mode));
            modeSwitch.append(btn);
        });
        rightGroup.append(modeSwitch);

        if (this.viewerRole === "VETERINARIAN") {
            const addBlockBtn = document.createElement("button");
            addBlockBtn.type = "button";
            addBlockBtn.className = "text-button vet-icon-btn";
            addBlockBtn.append(
                createIcon("lock", { size: 15 }),
                document.createTextNode(this.t("calendar.addBlockButton"))
            );
            addBlockBtn.addEventListener("click", () => {
                this.blockFormOpen = !this.blockFormOpen;
                this.blockDraft.date = this.selectedDateKey || formatDateKey(this.anchorDate);
                this.feedback = "";
                this.render();
            });
            rightGroup.append(addBlockBtn);
        }

        if (this.showRefreshButton) {
            const refreshBtn = document.createElement("button");
            refreshBtn.type = "button";
            refreshBtn.className = "text-button vet-icon-btn";
            refreshBtn.append(createIcon("refresh", { size: 15 }), document.createTextNode(this.t("care.refreshButton")));
            refreshBtn.addEventListener("click", () => this.refresh());
            rightGroup.append(refreshBtn);
        }

        bar.append(navGroup, rightGroup);
        return bar;
    }

    buildLegend() {
        const legend = document.createElement("div");
        legend.className = "bv-calendar-legend";
        legend.setAttribute("aria-label", this.t("calendar.legendAria"));

        const statuses = this.viewerRole === "VETERINARIAN"
            ? ["PENDING", "SCHEDULED", "CONFIRMED", "IN_PROGRESS", "COMPLETED", "DECLINED", "CANCELLED", "BLOCKED"]
            : ["PENDING", "SCHEDULED", "CONFIRMED", "IN_PROGRESS", "COMPLETED", "DECLINED", "CANCELLED"];

        statuses.forEach((st) => {
            const meta = getCalendarStatusMeta(st);
            const item = document.createElement("span");
            item.className = "bv-cal-legend-item";
            const dot = document.createElement("span");
            dot.className = `bv-cal-dot ${meta.cssClass}`;
            dot.setAttribute("aria-hidden", "true");
            const txt = document.createElement("span");
            txt.textContent = this.t(meta.i18nKey);
            item.append(dot, txt);
            legend.append(item);
        });
        return legend;
    }

    buildBlockForm() {
        const form = document.createElement("form");
        form.className = "vet-form bv-cal-block-form";

        const head = document.createElement("div");
        head.className = "section-row";
        const h4 = document.createElement("h4");
        h4.textContent = this.t("calendar.blockFormTitle");
        const closeBtn = document.createElement("button");
        closeBtn.type = "button";
        closeBtn.className = "text-button";
        closeBtn.textContent = this.t("common.cancel");
        closeBtn.addEventListener("click", () => {
            this.blockFormOpen = false;
            this.render();
        });
        head.append(h4, closeBtn);

        const grid = document.createElement("div");
        grid.className = "bv-cal-block-grid";

        const dateLabel = document.createElement("label");
        dateLabel.textContent = this.t("calendar.blockDateLabel");
        const dateInput = document.createElement("input");
        dateInput.type = "date";
        dateInput.required = true;
        dateInput.value = this.blockDraft.date;
        dateInput.addEventListener("change", () => { this.blockDraft.date = dateInput.value; });
        dateLabel.append(dateInput);

        const startLabel = document.createElement("label");
        startLabel.textContent = this.t("calendar.blockStartLabel");
        const startInput = document.createElement("input");
        startInput.type = "time";
        startInput.required = true;
        startInput.value = this.blockDraft.startTime;
        startInput.addEventListener("change", () => { this.blockDraft.startTime = startInput.value; });
        startLabel.append(startInput);

        const endLabel = document.createElement("label");
        endLabel.textContent = this.t("calendar.blockEndLabel");
        const endInput = document.createElement("input");
        endInput.type = "time";
        endInput.required = true;
        endInput.value = this.blockDraft.endTime;
        endInput.addEventListener("change", () => { this.blockDraft.endTime = endInput.value; });
        endLabel.append(endInput);

        const reasonLabel = document.createElement("label");
        reasonLabel.textContent = this.t("calendar.blockReasonLabel");
        const reasonInput = document.createElement("input");
        reasonInput.type = "text";
        reasonInput.maxLength = 240;
        reasonInput.placeholder = this.t("calendar.blockReasonPlaceholder");
        reasonInput.value = this.blockDraft.reason;
        reasonInput.addEventListener("input", () => { this.blockDraft.reason = reasonInput.value; });
        reasonLabel.append(reasonInput);

        grid.append(dateLabel, startLabel, endLabel, reasonLabel);

        const actions = document.createElement("div");
        actions.className = "care-actions-row";
        const saveBtn = document.createElement("button");
        saveBtn.type = "submit";
        saveBtn.className = "submit-button vet-icon-btn";
        saveBtn.disabled = this.blockSubmitting;
        saveBtn.append(createIcon("lock", { size: 14 }), document.createTextNode(this.t("calendar.saveBlockButton")));
        actions.append(saveBtn);

        form.append(head, grid, actions);
        form.addEventListener("submit", async (e) => {
            e.preventDefault();
            const startIso = buildBrazilIsoInstant(this.blockDraft.date, this.blockDraft.startTime);
            const endIso = buildBrazilIsoInstant(this.blockDraft.date, this.blockDraft.endTime);
            if (!startIso || !endIso || new Date(endIso) <= new Date(startIso)) {
                this.feedbackSuccess = false;
                this.feedback = this.t("calendar.blockInvalidRange");
                this.render();
                return;
            }
            this.blockSubmitting = true;
            this.feedback = "";
            this.render();
            try {
                await this.api.createScheduleBlock({
                    startAt: startIso,
                    endAt: endIso,
                    reason: this.blockDraft.reason.trim()
                });
                this.blockFormOpen = false;
                this.blockDraft.reason = "";
                this.feedbackSuccess = true;
                this.feedback = this.t("calendar.blockCreatedSuccess");
                this.onBlocksChanged?.();
                await this.refresh();
            } catch (err) {
                this.feedbackSuccess = false;
                this.feedback = err.message || this.t("care.actionError");
            } finally {
                this.blockSubmitting = false;
                this.render();
            }
        });
        return form;
    }

    buildMonthView(itemsByDate) {
        const wrap = document.createElement("div");
        wrap.className = "bv-cal-month-wrap";

        const weekdaysRow = document.createElement("div");
        weekdaysRow.className = "bv-cal-weekdays";
        getWeekdayLabels(this.getLocale()).forEach((label) => {
            const cell = document.createElement("span");
            cell.className = "bv-cal-weekday";
            cell.textContent = label;
            weekdaysRow.append(cell);
        });
        wrap.append(weekdaysRow);

        const grid = document.createElement("div");
        grid.className = "bv-cal-month-grid";
        const todayKey = formatDateKey(new Date());
        const { cells } = buildMonthGrid(this.anchorDate.getFullYear(), this.anchorDate.getMonth());

        cells.forEach((cell) => {
            const dayItems = itemsByDate.get(cell.dateKey) || [];
            const dayEl = document.createElement("div");
            dayEl.className = `bv-cal-day-cell${cell.inCurrentMonth ? "" : " is-outside"}${cell.dateKey === todayKey ? " is-today" : ""}${cell.dateKey === this.selectedDateKey ? " is-selected" : ""}`;
            dayEl.setAttribute("role", "button");
            dayEl.tabIndex = 0;
            dayEl.setAttribute("aria-label", `${cell.dateKey} (${dayItems.length})`);

            const head = document.createElement("div");
            head.className = "bv-cal-day-head";
            const num = document.createElement("span");
            num.className = "bv-cal-day-num";
            num.textContent = String(cell.dayOfMonth);
            head.append(num);
            if (dayItems.length > 0) {
                const count = document.createElement("span");
                count.className = "bv-cal-day-count";
                count.textContent = String(dayItems.length);
                head.append(count);
            }
            dayEl.append(head);

            const eventsStack = document.createElement("div");
            eventsStack.className = "bv-cal-cell-events";
            dayItems.slice(0, 3).forEach((item) => {
                eventsStack.append(this.buildEventChip(item));
            });
            if (dayItems.length > 3) {
                const more = document.createElement("span");
                more.className = "bv-cal-more-pill";
                more.textContent = this.t("calendar.moreEvents", { count: dayItems.length - 3 });
                eventsStack.append(more);
            }
            dayEl.append(eventsStack);

            const selectDay = () => {
                this.selectedDateKey = cell.dateKey;
                this.render();
            };
            dayEl.addEventListener("click", (e) => {
                if (e.target.closest(".bv-cal-event-chip")) return;
                selectDay();
            });
            dayEl.addEventListener("keydown", (e) => {
                if (e.key === "Enter" || e.key === " ") {
                    e.preventDefault();
                    selectDay();
                }
            });

            grid.append(dayEl);
        });

        wrap.append(grid);
        return wrap;
    }

    buildEventChip(item) {
        const chip = document.createElement("button");
        chip.type = "button";
        if (item.kind === "block") {
            const meta = getCalendarStatusMeta("BLOCKED");
            chip.className = `bv-cal-event-chip ${meta.cssClass}`;
            chip.textContent = `${item.timeLabel} · ${item.data.reason || this.t("calendar.legendBlocked")}`;
            chip.addEventListener("click", (e) => {
                e.stopPropagation();
                this.selectedDateKey = formatIsoDateKeyInTz(item.data.startAt);
                this.render();
            });
            return chip;
        }
        const req = item.data;
        const meta = getCalendarStatusMeta(req.status);
        chip.className = `bv-cal-event-chip ${meta.cssClass}`;
        const label = this.viewerRole === "VETERINARIAN"
            ? `${item.timeLabel} ${req.petName || req.tutorName || ""}`
            : `${item.timeLabel} ${req.vetName || req.petName || ""}`;
        chip.textContent = label.trim();
        chip.title = `${label} — ${this.t(`care.status.${req.status}`)}`;
        chip.addEventListener("click", (e) => {
            e.stopPropagation();
            this.onSelectAppointment?.(req.id, chip);
        });
        return chip;
    }

    buildWeekView(itemsByDate) {
        const wrap = document.createElement("div");
        wrap.className = "bv-cal-week-grid";
        const todayKey = formatDateKey(new Date());
        const { days } = buildWeekDates(this.anchorDate);
        const weekdayLabels = getWeekdayLabels(this.getLocale());

        days.forEach((day, idx) => {
            const col = document.createElement("section");
            col.className = `bv-cal-week-col${day.dateKey === todayKey ? " is-today" : ""}`;

            const colHead = document.createElement("button");
            colHead.type = "button";
            colHead.className = "bv-cal-week-head";
            const wd = document.createElement("span");
            wd.className = "bv-cal-weekday";
            wd.textContent = weekdayLabels[idx];
            const num = document.createElement("strong");
            num.className = "bv-cal-day-num";
            num.textContent = String(day.dayOfMonth);
            colHead.append(wd, num);
            colHead.addEventListener("click", () => {
                this.anchorDate = day.date;
                this.selectedDateKey = day.dateKey;
                this.setViewMode("day");
            });

            const list = document.createElement("div");
            list.className = "bv-cal-week-items";
            const dayItems = itemsByDate.get(day.dateKey) || [];
            if (dayItems.length === 0) {
                const empty = document.createElement("p");
                empty.className = "bv-cal-col-empty";
                empty.textContent = this.t("calendar.noEventsShort");
                list.append(empty);
            } else {
                dayItems.forEach((item) => list.append(this.buildEventCard(item, { compact: true })));
            }

            col.append(colHead, list);
            wrap.append(col);
        });
        return wrap;
    }

    buildDayView(itemsByDate) {
        const dayKey = formatDateKey(this.anchorDate);
        return this.buildAgendaListForDate(dayKey, itemsByDate.get(dayKey) || []);
    }

    buildSelectedDayPanel(itemsByDate) {
        const panel = document.createElement("section");
        panel.className = "bv-cal-selected-day-panel";
        const parsed = parseDateKey(this.selectedDateKey) || this.anchorDate;

        const head = document.createElement("div");
        head.className = "section-row";
        const title = document.createElement("h4");
        title.textContent = formatLongDayTitle(parsed, this.getLocale());
        const openDayBtn = document.createElement("button");
        openDayBtn.type = "button";
        openDayBtn.className = "text-button";
        openDayBtn.textContent = this.t("calendar.openDayView");
        openDayBtn.addEventListener("click", () => {
            this.anchorDate = parsed;
            this.setViewMode("day");
        });
        head.append(title, openDayBtn);
        panel.append(head);

        panel.append(this.buildAgendaListForDate(this.selectedDateKey, itemsByDate.get(this.selectedDateKey) || []));
        return panel;
    }

    buildAgendaListForDate(dateKey, dayItems) {
        const list = document.createElement("div");
        list.className = "bv-cal-day-list";

        if (dayItems.length === 0) {
            const empty = document.createElement("p");
            empty.className = "map-caption";
            empty.textContent = this.t("calendar.noEventsForDay");
            list.append(empty);
            return list;
        }

        dayItems.forEach((item) => list.append(this.buildEventCard(item, { compact: false })));
        return list;
    }

    buildEventCard(item, { compact = false } = {}) {
        if (item.kind === "block") {
            const blk = item.data;
            const card = document.createElement("article");
            card.className = "bv-cal-agenda-card cal-status-blocked";

            const top = document.createElement("div");
            top.className = "request-card-top";
            const title = document.createElement("strong");
            title.className = "vet-icon-btn";
            title.append(createIcon("lock", { size: 14 }), document.createTextNode(item.timeLabel));
            const pill = document.createElement("span");
            pill.className = "request-status status-blocked";
            pill.textContent = this.t("calendar.legendBlocked");
            top.append(title, pill);

            const reason = document.createElement("p");
            reason.className = "map-caption";
            reason.textContent = blk.reason || this.t("calendar.manualBlockDefault");

            card.append(top, reason);

            if (this.viewerRole === "VETERINARIAN") {
                const removeBtn = document.createElement("button");
                removeBtn.type = "button";
                removeBtn.className = "text-button vet-icon-btn";
                removeBtn.append(createIcon("trash", { size: 13 }), document.createTextNode(this.t("calendar.removeBlockButton")));
                removeBtn.addEventListener("click", async () => {
                    removeBtn.disabled = true;
                    try {
                        await this.api.deleteScheduleBlock(blk.id);
                        this.feedbackSuccess = true;
                        this.feedback = this.t("calendar.blockRemovedSuccess");
                        this.onBlocksChanged?.();
                        await this.refresh();
                    } catch (err) {
                        this.feedbackSuccess = false;
                        this.feedback = err.message || this.t("care.actionError");
                        this.render();
                    }
                });
                card.append(removeBtn);
            }
            return card;
        }

        const req = item.data;
        const meta = getCalendarStatusMeta(req.status);
        const card = document.createElement("article");
        card.className = `bv-cal-agenda-card ${meta.cssClass}`;

        const top = document.createElement("div");
        top.className = "request-card-top";
        const timeTitle = document.createElement("strong");
        timeTitle.textContent = `${item.timeLabel} · ${this.viewerRole === "VETERINARIAN" ? (req.petName || "Pet") : (req.vetName || this.t("care.vetLabel"))}`;
        const statusPill = document.createElement("span");
        statusPill.className = `request-status status-${String(req.status).toLowerCase()}`;
        statusPill.textContent = this.t(`care.status.${req.status}`);
        top.append(timeTitle, statusPill);

        const sub = document.createElement("p");
        sub.className = "map-caption";
        const modLabel = req.modality === "HOME_VISIT" ? this.t("care.modalityHome") : this.t("care.modalityClinic");
        const counterpart = this.viewerRole === "VETERINARIAN" ? req.tutorName : req.petName;
        sub.textContent = [counterpart, req.specialty, modLabel].filter(Boolean).join(" · ");

        card.append(top, sub);

        if (req.canDecline && req.declineRemainingSeconds > 0) {
            const windowHint = document.createElement("p");
            windowHint.className = "bv-cal-decline-hint";
            windowHint.append(
                createIcon("clock", { size: 13 }),
                document.createTextNode(this.t("calendar.declineWindowRemaining", {
                    remaining: formatDeclineCountdown(req.declineRemainingSeconds, this.i18n)
                }))
            );
            card.append(windowHint);
        }

        if (!compact) {
            const openBtn = document.createElement("button");
            openBtn.type = "button";
            openBtn.className = "text-button vet-icon-btn";
            openBtn.append(createIcon("clipboard", { size: 14 }), document.createTextNode(this.t("care.viewDetailsOnly")));
            openBtn.addEventListener("click", (e) => this.onSelectAppointment?.(req.id, e.currentTarget));
            card.append(openBtn);
        } else {
            card.tabIndex = 0;
            card.setAttribute("role", "button");
            card.addEventListener("click", () => this.onSelectAppointment?.(req.id, card));
            card.addEventListener("keydown", (e) => {
                if (e.key === "Enter" || e.key === " ") {
                    e.preventDefault();
                    this.onSelectAppointment?.(req.id, card);
                }
            });
        }
        return card;
    }
}
