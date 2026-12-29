import { MapView } from "./map/MapView.js";
import { UserPreferencesService } from "./services/UserPreferencesService.js";
import { I18nService } from "./i18n/I18nService.js?v=20261222-chat3";
import { CareApiService } from "./services/CareApiService.js";
import { LeftMenuDrawerView } from "./ui/LeftMenuDrawerView.js";
import { SettingsDrawerView } from "./ui/settings/SettingsDrawerView.js";
import { AppointmentDetailDrawerView } from "./ui/AppointmentDetailDrawerView.js";
import { FloatingChatBubbleView } from "./ui/FloatingChatBubbleView.js";
import { NotificationBellView } from "./ui/NotificationBellView.js";
import { createIcon } from "./ui/Icons.js";
import { compressAvatarFile } from "./ui/ImageResizer.js";
import { createStarDisplay, createInlineRatingBadge, createReputationSummaryCard } from "./ui/StarRatingComponent.js";
import { validateSpecialtyInput, parsePositivePrice, formatBrl } from "./ui/CarePricingHelpers.js";
import { VetCalendarView } from "./ui/VetCalendarView.js";
import { formatDeclineCountdown } from "./ui/AppointmentCalendarHelpers.js";

const DAYS = [
    { key: "MONDAY", label: "Segunda-feira" },
    { key: "TUESDAY", label: "Terça-feira" },
    { key: "WEDNESDAY", label: "Quarta-feira" },
    { key: "THURSDAY", label: "Quinta-feira" },
    { key: "FRIDAY", label: "Sexta-feira" },
    { key: "SATURDAY", label: "Sábado" },
    { key: "SUNDAY", label: "Domingo" }
];

const TOKEN_KEY = "buscavet:auth-token";
const MAX_PHOTO_BYTES = 10 * 1024 * 1024;
const ALLOWED_MIME_TYPES = new Set(["image/png", "image/jpeg", "image/webp"]);
const BRL_FORMATTER = new Intl.NumberFormat("pt-BR", { style: "currency", currency: "BRL" });

function initialsFromName(name) {
    return (name || "")
        .trim()
        .split(/\s+/)
        .filter(Boolean)
        .slice(0, 2)
        .map((part) => part[0])
        .join("")
        .toUpperCase() || "BV";
}

function createAvatarNode(photoUrl, name, fallbackIcon = null) {
    const box = document.createElement("div");
    box.className = "vet-card-avatar";
    if (photoUrl) {
        const img = document.createElement("img");
        img.src = photoUrl;
        img.alt = name || "";
        img.loading = "lazy";
        box.append(img);
    } else if (fallbackIcon) {
        box.append(createIcon(fallbackIcon, { size: 18 }));
    } else {
        box.textContent = initialsFromName(name);
    }
    return box;
}

class VetHomeController {
    constructor() {
        this.preferences = new UserPreferencesService();
        this.i18n = new I18nService();
        this.careApi = new CareApiService();

        this.specialties = [];
        this.editingSpecialtyIndex = -1;
        this.insurances = [];
        this.existingProfile = null;
        this.currentUser = null;
        this.requests = [];
        this.requestCounters = {};
        this.estimatedEarnings = 0;
        this.activeBucket = "pending";
        this.activeModality = "ALL";
        this.activePeriod = "all";
        this.activeSpecialty = "ALL";
        this.activeStatus = "ALL";
        this.currentPage = 0;
        this.totalPages = 0;
        this.pageSize = 15;
        this.pickMode = false;
        this.photoDataUrl = null;

        this.form = document.querySelector("#vet-profile-form");
        this.messageEl = document.querySelector("#vet-home-message");
        this.requestsFeedbackEl = document.querySelector("#vet-requests-feedback");
        this.deleteBtn = document.querySelector("#delete-profile-btn");
        this.specialtyInput = document.querySelector("#specialty-input");
        this.addSpecialtyBtn = document.querySelector("#add-specialty-btn");
        this.cancelSpecialtyEditBtn = document.querySelector("#cancel-specialty-edit-btn");
        this.specialtyFeedbackEl = document.querySelector("#specialty-feedback");
        this.specialtyTagsEl = document.querySelector("#specialty-tags");
        this.clinicPriceInput = document.querySelector("#vet-clinic-price");
        this.homeVisitPriceWrap = document.querySelector("#vet-home-visit-price-wrap");
        this.homeVisitPriceInput = document.querySelector("#vet-home-visit-price");
        this.insuranceBox = document.querySelector("#insurance-box");
        this.insuranceInput = document.querySelector("#insurance-input");
        this.insuranceTagsEl = document.querySelector("#insurance-tags");
        this.scheduleGridEl = document.querySelector("#weekly-schedule-grid");
        this.requestsListEl = document.querySelector("#requests-list");
        this.paginationBarEl = document.querySelector("#vet-requests-pagination");
        this.pageInfoEl = document.querySelector("#vet-page-info");
        this.pagePrevBtn = document.querySelector("#vet-page-prev");
        this.pageNextBtn = document.querySelector("#vet-page-next");

        this.headerAvatarEl = document.querySelector("#vet-header-avatar");
        this.photoInput = document.querySelector("#vet-photo-file");
        this.photoTriggerBtn = document.querySelector("#vet-photo-trigger");
        this.photoRemoveBtn = document.querySelector("#vet-photo-remove");
        this.photoPreviewImg = document.querySelector("#vet-photo-preview");
        this.photoPlaceholder = document.querySelector("#vet-photo-placeholder");

        this.map = new MapView(document.querySelector("#vet-home-map"), {
            preferences: this.preferences,
            i18n: this.i18n,
            onMapLocationSelected: (coords) => this.applyCoordinates(coords.latitude, coords.longitude)
        });

        this.settingsDrawer = new SettingsDrawerView({
            root: document.querySelector("#settings-drawer"),
            backdrop: document.querySelector("#settings-backdrop"),
            preferences: this.preferences,
            i18n: this.i18n,
            onBeforeOpen: () => this.closeOtherDrawers(this.settingsDrawer),
            onVisibilityChange: () => this.map.invalidateSize()
        });

        this.floatingChat = new FloatingChatBubbleView({
            api: this.careApi,
            i18n: this.i18n,
            viewerRole: "VETERINARIAN",
            onOpenDetail: (reqId) => {
                this.activateTab("requests");
                this.careDetail.open(reqId);
            },
            onUnreadChanged: (items) => {
                const unread = (Array.isArray(items) ? items : []).reduce((sum, r) => sum + Number(r.unreadMessages || 0), 0);
                this.syncBadge(document.querySelector("#conversations-badge"), unread);
                this.syncBadge(document.querySelector("#menu-conversations-badge"), unread);
            },
            onMarkedRead: () => {
                this.notificationBell?.refresh();
            },
            onUnauthorized: () => {
                this.clearSessionState();
                window.location.replace("/?authRequired=1&role=VETERINARIAN");
            }
        });

        this.calendarView = new VetCalendarView({
            container: document.querySelector("#vet-calendar-container"),
            api: this.careApi,
            i18n: this.i18n,
            viewerRole: "VETERINARIAN",
            onSelectAppointment: (reqId, triggerEl) => this.careDetail.open(reqId, triggerEl),
            onBlocksChanged: () => this.loadRequests()
        });

        this.careDetail = new AppointmentDetailDrawerView({
            drawer: document.querySelector("#care-detail-drawer"),
            backdrop: document.querySelector("#care-detail-backdrop"),
            contentEl: document.querySelector("#care-detail-content"),
            closeBtn: document.querySelector("#close-care-detail"),
            api: this.careApi,
            i18n: this.i18n,
            preferences: this.preferences,
            viewerRole: "VETERINARIAN",
            onBeforeOpen: () => this.closeOtherDrawers(this.careDetail),
            onLoaded: (req) => this.floatingChat.markContextualAvailable(req),
            onClosed: () => this.floatingChat.clearContextualAvailable(),
            onOpenChat: (req) => this.floatingChat.openForRequest(req.id, req),
            onUpdated: () => {
                this.loadRequests();
                this.calendarView?.refresh();
                this.loadConversations();
                this.loadReviews();
                this.notificationBell?.refresh();
            }
        });

        this.notificationBell = new NotificationBellView({
            button: document.querySelector("#open-notifications"),
            badge: document.querySelector("#notifications-badge"),
            drawer: document.querySelector("#notifications-drawer"),
            backdrop: document.querySelector("#notifications-backdrop"),
            listEl: document.querySelector("#notifications-list"),
            markAllBtn: document.querySelector("#mark-all-notifications-btn"),
            closeBtn: document.querySelector("#close-notifications"),
            api: this.careApi,
            i18n: this.i18n,
            onBeforeOpen: () => this.closeOtherDrawers(this.notificationBell),
            onNotificationsUpdated: (items) => this.floatingChat.syncFromUnreadNotifications(items),
            onSelectNotification: (n) => {
                if (n.type === "CHAT_MESSAGE" && n.referenceRequestId) {
                    this.floatingChat.openForRequest(n.referenceRequestId);
                    return;
                }
                this.activateTab("requests");
                this.careDetail.open(n.referenceRequestId);
            }
        });

        this.leftMenu = new LeftMenuDrawerView({
            root: document.querySelector("#left-menu-drawer"),
            backdrop: document.querySelector("#left-drawer-backdrop"),
            openButton: document.querySelector("#open-left-menu"),
            i18n: this.i18n,
            onBeforeOpen: () => this.closeOtherDrawers(this.leftMenu),
            onOpenSettings: (trigger) => this.settingsDrawer.open(trigger),
            onAction: (action) => {
                const tabMap = {
                    "go-profile": "profile",
                    "go-requests": "requests",
                    "go-calendar": "calendar",
                    "go-conversations": "conversations",
                    "go-reviews": "reviews",
                    "go-manager": "manager"
                };
                if (tabMap[action]) {
                    this.activateTab(tabMap[action]);
                    return true;
                }
                if (action === "go-map") {
                    window.location.assign("/");
                    return true;
                }
                if (action === "user-home") {
                    window.location.assign("/user-home.html");
                    return true;
                }
                return false;
            },
            onVisibilityChange: () => this.map.invalidateSize()
        });

        this.preferences.subscribe((prefs, meta) => {
            if (meta.changedKeys.includes("theme")) {
                this.map.setTheme(meta.resolvedTheme);
            }
            if (meta.changedKeys.includes("language")) {
                this.i18n.setLanguage(prefs.language).then(() => {
                    this.renderSpecialties();
                    this.renderRequestsAndMetrics();
                    this.calendarView?.render();
                    this.loadConversations();
                    this.loadReviews();
                    this.floatingChat?.rerender();
                });
            }
        });

        this.renderSpecialties();
        this.populateSpecialtyFilter();
        this.renderScheduleRows();
        this.syncModalityPricingInputs();
        this.bindEvents();
        this.bootstrap();
    }

    t(key, params) {
        return this.i18n ? this.i18n.t(key, params) : key;
    }

    formatCurrency(value) {
        return BRL_FORMATTER.format(Number.isFinite(Number(value)) ? Number(value) : 0);
    }

    formatSpecies(rawSpecies) {
        if (!rawSpecies) return "";
        const key = `pets.species.${String(rawSpecies).toUpperCase()}`;
        const translated = this.t(key);
        return translated !== key ? translated : rawSpecies;
    }

    closeOtherDrawers(except = null) {
        if (except !== this.leftMenu) this.leftMenu?.close({ restoreFocus: false });
        if (except !== this.settingsDrawer) this.settingsDrawer?.close({ restoreFocus: false });
        if (except !== this.careDetail) this.careDetail?.close({ restoreFocus: false });
        if (except !== this.notificationBell) this.notificationBell?.close({ restoreFocus: false });
    }

    activateTab(target) {
        document.querySelectorAll(".vet-tab").forEach((b) => {
            const active = b.dataset.tab === target;
            b.classList.toggle("is-active", active);
            b.setAttribute("aria-selected", String(active));
        });
        document.querySelectorAll(".vet-panel").forEach((panel) => {
            const active = panel.id === `tab-${target}`;
            panel.hidden = !active;
            panel.classList.toggle("is-active", active);
        });
        if (target === "profile") {
            window.setTimeout(() => this.map.invalidateSize(), 50);
        } else if (target === "requests") {
            this.loadRequests();
        } else if (target === "calendar") {
            this.calendarView?.refresh();
        } else if (target === "conversations") {
            this.loadConversations();
        } else if (target === "reviews") {
            this.loadReviews();
        }
    }

    setBucket(bucket) {
        this.activeBucket = bucket || "pending";
        this.currentPage = 0;
        document.querySelectorAll("[data-vet-bucket]").forEach((btn) => {
            const active = btn.dataset.vetBucket === this.activeBucket;
            btn.classList.toggle("is-active", active);
            btn.setAttribute("aria-selected", String(active));
        });
    }

    renderSpecialties() {
        if (!this.specialtyTagsEl) return;
        this.specialtyTagsEl.replaceChildren();
        if (this.specialties.length === 0) {
            const emptyHint = document.createElement("p");
            emptyHint.className = "settings-hint";
            emptyHint.textContent = this.t("vetHome.specialtiesEmpty");
            this.specialtyTagsEl.append(emptyHint);
            return;
        }
        this.specialties.forEach((spec, idx) => {
            const chip = document.createElement("span");
            chip.className = `specialty insurance-chip specialty-editable-chip${this.editingSpecialtyIndex === idx ? " is-editing" : ""}`;
            const textSpan = document.createElement("span");
            textSpan.textContent = spec;
            chip.append(textSpan);

            const editBtn = document.createElement("button");
            editBtn.type = "button";
            editBtn.className = "remove-chip-btn";
            editBtn.setAttribute("aria-label", this.t("vetHome.editSpecialtyAria", { name: spec }));
            editBtn.title = this.t("common.edit");
            editBtn.append(createIcon("edit", { size: 12 }));
            editBtn.addEventListener("click", () => this.startEditSpecialty(idx));

            const removeBtn = document.createElement("button");
            removeBtn.type = "button";
            removeBtn.className = "remove-chip-btn";
            removeBtn.setAttribute("aria-label", this.t("vetHome.removeSpecialtyAria", { name: spec }));
            removeBtn.title = this.t("common.remove");
            removeBtn.append(createIcon("x", { size: 12 }));
            removeBtn.addEventListener("click", () => {
                if (this.editingSpecialtyIndex === idx) {
                    this.cancelEditSpecialty();
                } else if (this.editingSpecialtyIndex > idx) {
                    this.editingSpecialtyIndex -= 1;
                }
                this.specialties.splice(idx, 1);
                if (this.specialtyFeedbackEl) this.specialtyFeedbackEl.textContent = "";
                this.renderSpecialties();
                this.populateSpecialtyFilter();
            });

            chip.append(editBtn, removeBtn);
            this.specialtyTagsEl.append(chip);
        });
    }

    startEditSpecialty(index) {
        if (index < 0 || index >= this.specialties.length) return;
        this.editingSpecialtyIndex = index;
        if (this.specialtyInput) {
            this.specialtyInput.value = this.specialties[index];
            this.specialtyInput.focus();
        }
        if (this.addSpecialtyBtn) {
            this.addSpecialtyBtn.textContent = this.t("vetHome.saveSpecialtyEdit");
        }
        if (this.cancelSpecialtyEditBtn) {
            this.cancelSpecialtyEditBtn.hidden = false;
        }
        if (this.specialtyFeedbackEl) this.specialtyFeedbackEl.textContent = "";
        this.renderSpecialties();
    }

    cancelEditSpecialty() {
        this.editingSpecialtyIndex = -1;
        if (this.specialtyInput) this.specialtyInput.value = "";
        if (this.addSpecialtyBtn) {
            this.addSpecialtyBtn.textContent = this.t("vetHome.addSpecialty");
        }
        if (this.cancelSpecialtyEditBtn) {
            this.cancelSpecialtyEditBtn.hidden = true;
        }
        if (this.specialtyFeedbackEl) this.specialtyFeedbackEl.textContent = "";
        this.renderSpecialties();
    }

    handleAddOrSaveSpecialty() {
        if (!this.specialtyInput) return;
        const result = validateSpecialtyInput(this.specialtyInput.value, this.specialties, this.editingSpecialtyIndex);
        if (!result.ok) {
            if (this.specialtyFeedbackEl) {
                const msgMap = {
                    empty: this.t("vetHome.specialtyErrorEmpty"),
                    too_long: this.t("vetHome.specialtyErrorLength"),
                    max_items: this.t("vetHome.specialtyErrorMax"),
                    duplicate: this.t("vetHome.specialtyErrorDuplicate")
                };
                this.specialtyFeedbackEl.classList.remove("is-success");
                this.specialtyFeedbackEl.textContent = msgMap[result.reason] || this.t("vetHome.specialtyErrorEmpty");
            }
            this.specialtyInput.focus();
            return;
        }

        if (this.editingSpecialtyIndex >= 0) {
            this.specialties[this.editingSpecialtyIndex] = result.value;
            this.cancelEditSpecialty();
        } else {
            this.specialties.push(result.value);
            this.specialtyInput.value = "";
            if (this.specialtyFeedbackEl) this.specialtyFeedbackEl.textContent = "";
            this.renderSpecialties();
        }
        this.populateSpecialtyFilter();
        this.specialtyInput.focus();
    }

    syncModalityPricingInputs() {
        const homeEnabled = this.form?.querySelector('input[name="homeService"]:checked')?.value === "true";
        if (this.homeVisitPriceWrap) {
            this.homeVisitPriceWrap.hidden = !homeEnabled;
        }
        if (this.homeVisitPriceInput) {
            this.homeVisitPriceInput.required = homeEnabled;
            if (!homeEnabled) {
                this.homeVisitPriceInput.value = "";
            }
        }
    }

    populateSpecialtyFilter() {
        const select = document.querySelector("#vet-req-specialty-filter");
        if (!select) return;
        const previous = select.value || "ALL";
        const firstOption = select.querySelector('option[value="ALL"]');
        select.replaceChildren();
        if (firstOption) select.append(firstOption);

        const seen = new Map();
        const addOption = (raw) => {
            const clean = String(raw || "").trim();
            if (!clean) return;
            const key = clean.toLowerCase();
            if (!seen.has(key)) seen.set(key, clean);
        };
        this.specialties.forEach(addOption);
        (this.existingProfile?.especialidades || []).forEach(addOption);
        (this.requests || []).forEach((r) => addOption(r.specialty));

        [...seen.values()].sort((a, b) => a.localeCompare(b)).forEach((spec) => {
            const opt = document.createElement("option");
            opt.value = spec;
            opt.textContent = spec;
            select.append(opt);
        });
        if ([...select.options].some((o) => o.value === previous)) {
            select.value = previous;
        }
    }

    renderScheduleRows() {
        this.scheduleGridEl.replaceChildren();
        DAYS.forEach((day) => {
            const row = document.createElement("div");
            row.className = "schedule-day-row";
            row.dataset.day = day.key;

            const checkLabel = document.createElement("label");
            checkLabel.className = "schedule-day-check";
            const cb = document.createElement("input");
            cb.type = "checkbox";
            cb.className = "day-enabled";
            cb.addEventListener("change", () => this.syncScheduleInputsState());
            const daySpan = document.createElement("span");
            daySpan.textContent = day.label;
            checkLabel.append(cb, daySpan);

            const times = document.createElement("div");
            times.className = "schedule-times";
            const start = document.createElement("input");
            start.type = "time";
            start.className = "day-start";
            start.value = "08:00";
            start.setAttribute("aria-label", `Início ${day.label}`);
            const sep = document.createElement("span");
            sep.textContent = "às";
            const end = document.createElement("input");
            end.type = "time";
            end.className = "day-end";
            end.value = "18:00";
            end.setAttribute("aria-label", `Fim ${day.label}`);
            times.append(start, sep, end);

            row.append(checkLabel, times);
            this.scheduleGridEl.append(row);
        });
        this.syncScheduleInputsState();
    }

    syncScheduleInputsState() {
        const is24h = this.form.querySelector('input[name="scheduleMode"]:checked')?.value === "24h";
        this.scheduleGridEl.classList.toggle("is-disabled", is24h);
        this.scheduleGridEl.querySelectorAll(".schedule-day-row").forEach((row) => {
            const checked = !is24h && row.querySelector(".day-enabled")?.checked;
            row.querySelectorAll('input[type="time"]').forEach((timeInput) => {
                timeInput.disabled = !checked;
            });
        });
    }

    renderInsurances() {
        this.insuranceTagsEl.replaceChildren();
        this.insurances.forEach((name, idx) => {
            const chip = document.createElement("span");
            chip.className = "specialty insurance-chip";
            chip.append(document.createTextNode(name));

            const btn = document.createElement("button");
            btn.type = "button";
            btn.className = "remove-chip-btn";
            btn.setAttribute("aria-label", `Remover convênio ${name}`);
            btn.append(createIcon("x", { size: 12 }));
            btn.addEventListener("click", () => {
                this.insurances.splice(idx, 1);
                this.renderInsurances();
            });
            chip.append(btn);
            this.insuranceTagsEl.append(chip);
        });
    }

    async handlePhotoSelected() {
        const file = this.photoInput?.files?.[0];
        if (!file) return;
        this.messageEl.classList.remove("is-success");
        if (!ALLOWED_MIME_TYPES.has(file.type)) {
            this.messageEl.textContent = this.t("pets.photoInvalidType");
            this.photoInput.value = "";
            return;
        }
        if (file.size > MAX_PHOTO_BYTES) {
            this.messageEl.textContent = this.t("pets.photoTooLarge");
            this.photoInput.value = "";
            return;
        }
        try {
            this.photoDataUrl = await compressAvatarFile(file);
            this.messageEl.textContent = "";
            this.syncPhotoPreview();
        } catch {
            this.messageEl.textContent = this.t("pets.photoInvalidType");
        }
    }

    syncPhotoPreview() {
        const hasPhoto = Boolean(this.photoDataUrl);
        if (this.photoPreviewImg) {
            if (hasPhoto) {
                this.photoPreviewImg.src = this.photoDataUrl;
                this.photoPreviewImg.hidden = false;
            } else {
                this.photoPreviewImg.removeAttribute("src");
                this.photoPreviewImg.hidden = true;
            }
        }
        if (this.photoPlaceholder) {
            this.photoPlaceholder.hidden = hasPhoto;
        }
        if (this.photoRemoveBtn) {
            this.photoRemoveBtn.hidden = !hasPhoto;
        }
        this.syncHeaderAvatar();
    }

    syncHeaderAvatar() {
        if (!this.headerAvatarEl) return;
        this.headerAvatarEl.replaceChildren();
        const displayName = (document.querySelector("#vet-name")?.value || this.currentUser?.fullName || "").trim();
        if (this.photoDataUrl) {
            const img = document.createElement("img");
            img.src = this.photoDataUrl;
            img.alt = displayName || "Veterinário";
            this.headerAvatarEl.append(img);
        } else {
            this.headerAvatarEl.textContent = initialsFromName(displayName);
        }
        const greetingEl = document.querySelector("#vet-welcome-greeting");
        if (greetingEl && displayName) {
            const parts = displayName.split(/\s+/).filter(Boolean);
            const isTitle = /^(dr\.?|dra\.?|prof\.?|profa\.?|mv\.?)$/i.test(parts[0] || "");
            const greetingName = isTitle && parts.length > 1 ? `${parts[0]} ${parts[1]}` : parts[0];
            greetingEl.textContent = this.t("vetHome.greetingNamed", { name: greetingName });
        }
    }

    clearSessionState() {
        this.currentUser = null;
        this.existingProfile = null;
        this.requests = [];
        this.requestCounters = {};
        this.floatingChat?.resetSession();
        this.notificationBell?.resetSession();
        this.careDetail?.close({ restoreFocus: false });
        this.requestsListEl?.replaceChildren();
        document.querySelector("#vet-conversations-list")?.replaceChildren();
    }

    bindEvents() {
        window.addEventListener("pageshow", (event) => {
            if (event.persisted) {
                this.clearSessionState();
                window.location.reload();
            }
        });

        document.querySelector("#logout-button")?.addEventListener("click", async () => {
            this.clearSessionState();
            await fetch("/api/auth/logout", { method: "POST", credentials: "include" }).catch(() => { });
            window.localStorage.removeItem(TOKEN_KEY);
            window.location.href = "/";
        });

        document.querySelectorAll(".vet-tab").forEach((tabBtn) => {
            tabBtn.addEventListener("click", () => this.activateTab(tabBtn.dataset.tab));
        });

        // Indicadores clicáveis (navegação operacional direta)
        document.querySelectorAll("[data-kpi-target]").forEach((card) => {
            card.addEventListener("click", () => {
                const target = card.dataset.kpiTarget || "";
                if (target === "manager") {
                    this.activateTab("manager");
                    return;
                }
                const [, bucket] = target.split(":");
                if (bucket && bucket !== "all") {
                    this.setBucket(bucket);
                } else {
                    const preferred = Number(this.requestCounters.pending || 0) > 0 ? "pending" : "upcoming";
                    this.setBucket(preferred);
                }
                this.activateTab("requests");
            });
        });

        this.photoTriggerBtn?.addEventListener("click", () => this.photoInput?.click());
        this.photoInput?.addEventListener("change", () => this.handlePhotoSelected());
        this.photoRemoveBtn?.addEventListener("click", () => {
            this.photoDataUrl = null;
            if (this.photoInput) this.photoInput.value = "";
            this.syncPhotoPreview();
        });

        this.addSpecialtyBtn?.addEventListener("click", () => this.handleAddOrSaveSpecialty());
        this.cancelSpecialtyEditBtn?.addEventListener("click", () => this.cancelEditSpecialty());
        this.specialtyInput?.addEventListener("keydown", (event) => {
            if (event.key === "Enter") {
                event.preventDefault();
                this.handleAddOrSaveSpecialty();
            } else if (event.key === "Escape" && this.editingSpecialtyIndex >= 0) {
                event.preventDefault();
                this.cancelEditSpecialty();
            }
        });

        this.form.querySelectorAll('input[name="homeService"]').forEach((radio) => {
            radio.addEventListener("change", () => this.syncModalityPricingInputs());
        });

        this.form.querySelectorAll('input[name="acceptsInsurance"]').forEach((radio) => {
            radio.addEventListener("change", () => {
                const accepts = this.form.querySelector('input[name="acceptsInsurance"]:checked')?.value === "true";
                this.insuranceBox.hidden = !accepts;
            });
        });

        document.querySelector("#add-insurance-btn")?.addEventListener("click", () => {
            const value = this.insuranceInput.value.trim();
            if (!value) return;
            if (!this.insurances.includes(value)) {
                this.insurances.push(value);
                this.renderInsurances();
            }
            this.insuranceInput.value = "";
            this.insuranceInput.focus();
        });

        this.form.querySelectorAll('input[name="scheduleMode"]').forEach((radio) => {
            radio.addEventListener("change", () => this.syncScheduleInputsState());
        });

        document.querySelector("#use-map-center")?.addEventListener("click", () => {
            const center = this.map.getCenterCoordinates();
            this.applyCoordinates(center.latitude, center.longitude);
        });

        document.querySelector("#pick-map-location")?.addEventListener("click", (event) => {
            this.pickMode = !this.pickMode;
            event.currentTarget.classList.toggle("is-active", this.pickMode);
            this.map.setPickMode(this.pickMode);
        });

        this.form.addEventListener("submit", (e) => this.handleSaveProfile(e));
        this.deleteBtn?.addEventListener("click", () => this.handleDeleteProfile());

        // Filtros da Central de Chamados
        document.querySelector("#refresh-requests-btn")?.addEventListener("click", () => this.loadRequests());
        document.querySelector("#refresh-conversations-btn")?.addEventListener("click", () => this.loadConversations());

        const toggleAdvancedBtn = document.querySelector("#toggle-advanced-filters");
        const advancedPanel = document.querySelector("#vet-advanced-filters");
        toggleAdvancedBtn?.addEventListener("click", () => {
            if (!advancedPanel) return;
            const willOpen = advancedPanel.hidden;
            advancedPanel.hidden = !willOpen;
            toggleAdvancedBtn.setAttribute("aria-expanded", String(willOpen));
        });

        document.querySelector("#vet-req-period-filter")?.addEventListener("change", (e) => {
            this.activePeriod = e.target.value || "all";
            this.currentPage = 0;
            this.loadRequests();
        });
        document.querySelector("#vet-req-modality-filter")?.addEventListener("change", (e) => {
            this.activeModality = e.target.value || "ALL";
            this.currentPage = 0;
            this.loadRequests();
        });
        document.querySelector("#vet-req-specialty-filter")?.addEventListener("change", (e) => {
            this.activeSpecialty = e.target.value || "ALL";
            this.currentPage = 0;
            this.loadRequests();
        });
        document.querySelector("#vet-req-status-filter")?.addEventListener("change", (e) => {
            this.activeStatus = e.target.value || "ALL";
            this.currentPage = 0;
            this.loadRequests();
        });
        document.querySelector("#clear-vet-filters-btn")?.addEventListener("click", () => {
            this.activePeriod = "all";
            this.activeModality = "ALL";
            this.activeSpecialty = "ALL";
            this.activeStatus = "ALL";
            this.currentPage = 0;
            const setVal = (sel, val) => {
                const el = document.querySelector(sel);
                if (el) el.value = val;
            };
            setVal("#vet-req-period-filter", "all");
            setVal("#vet-req-modality-filter", "ALL");
            setVal("#vet-req-specialty-filter", "ALL");
            setVal("#vet-req-status-filter", "ALL");
            this.loadRequests();
        });

        document.querySelectorAll("[data-vet-bucket]").forEach((btn) => {
            btn.addEventListener("click", () => {
                this.setBucket(btn.dataset.vetBucket || "pending");
                this.loadRequests();
            });
        });

        this.pagePrevBtn?.addEventListener("click", () => {
            if (this.currentPage > 0) {
                this.currentPage -= 1;
                this.loadRequests();
            }
        });
        this.pageNextBtn?.addEventListener("click", () => {
            if (this.currentPage + 1 < this.totalPages) {
                this.currentPage += 1;
                this.loadRequests();
            }
        });
    }

    applyCoordinates(lat, lng) {
        this.pickMode = false;
        document.querySelector("#pick-map-location")?.classList.remove("is-active");
        const numLat = Number(lat);
        const numLng = Number(lng);
        if (!Number.isFinite(numLat) || !Number.isFinite(numLng)) return;
        document.querySelector("#vet-latitude").value = numLat.toFixed(6);
        document.querySelector("#vet-longitude").value = numLng.toFixed(6);
        this.map.setSelectionLocation({ lat: numLat, lng: numLng }, { notify: false });
    }

    async bootstrap() {
        await this.i18n.init(this.preferences.get("language"));
        this.renderSpecialties();

        let meRes;
        try {
            meRes = await fetch("/api/auth/me", { credentials: "include" });
        } catch {
            this.messageEl.textContent = this.t("vetHome.sessionUnavailable");
            return;
        }

        if (meRes.status === 401 || meRes.status === 403) {
            window.localStorage.removeItem(TOKEN_KEY);
            window.location.href = "/?authRequired=1&role=VETERINARIAN";
            return;
        }

        if (!meRes.ok) {
            this.messageEl.textContent = this.t("vetHome.sessionLoadError");
            return;
        }

        const user = await meRes.json();
        this.currentUser = user;
        const roles = Array.isArray(user.roles) ? user.roles : ["VETERINARIAN"];
        if (!roles.includes("VETERINARIAN")) {
            window.location.replace("/user-home.html");
            return;
        }

        document.querySelector("#vet-session-user").textContent = `${user.fullName} (${user.email})`;
        const authenticatedAccountId = user.accountId ?? user.id;
        this.floatingChat.setAuthenticatedAccount(authenticatedAccountId);
        this.notificationBell.setAuthenticatedAccount(authenticatedAccountId);
        if (roles.includes("TUTOR")) {
            const topbarLink = document.querySelector("#switch-to-user-home");
            const menuTutorItem = document.querySelector("#menu-tutor-home-item");
            if (topbarLink) topbarLink.hidden = false;
            if (menuTutorItem) menuTutorItem.hidden = false;
        }

        if (!document.querySelector("#vet-email").value) {
            document.querySelector("#vet-email").value = user.email;
        }
        if (!document.querySelector("#vet-name").value) {
            document.querySelector("#vet-name").value = user.fullName;
        }
        if (user.photoUrl) {
            this.photoDataUrl = user.photoUrl;
        }

        const profileRes = await fetch("/api/vet-portal/me/profile", { credentials: "include" });
        if (profileRes.ok) {
            const profile = await profileRes.json();
            this.existingProfile = profile;
            this.fillFormWithProfile(profile);
            this.deleteBtn.hidden = false;
            await Promise.all([this.loadRequests(), this.loadConversations(), this.loadReviews()]);
        } else {
            this.syncPhotoPreview();
            const center = this.map.getCenterCoordinates();
            this.applyCoordinates(center.latitude, center.longitude);
            this.activateTab("profile");
        }
        this.notificationBell.startPolling(25000);
    }

    fillFormWithProfile(profile) {
        document.querySelector("#vet-name").value = profile.nome || "";
        document.querySelector("#vet-crmv").value = profile.crmv || "";
        document.querySelector("#vet-email").value = profile.email || "";
        document.querySelector("#vet-phone").value = profile.telefone || "";
        document.querySelector("#vet-city").value = profile.cidade || "";

        this.photoDataUrl = profile.photoUrl || this.currentUser?.photoUrl || null;
        this.syncPhotoPreview();

        this.specialties = Array.isArray(profile.especialidades) ? [...profile.especialidades] : [];
        this.editingSpecialtyIndex = -1;
        this.renderSpecialties();
        this.populateSpecialtyFilter();

        this.form.querySelector(`input[name="acceptsInsurance"][value="${Boolean(profile.acceptsInsurance)}"]`).checked = true;
        this.insuranceBox.hidden = !profile.acceptsInsurance;
        this.insurances = [...(profile.insurances || [])];
        this.renderInsurances();

        this.form.querySelector(`input[name="homeService"][value="${Boolean(profile.homeService)}"]`).checked = true;
        if (this.clinicPriceInput) {
            this.clinicPriceInput.value = profile.clinicPrice != null ? Number(profile.clinicPrice).toFixed(2) : "";
        }
        if (this.homeVisitPriceInput) {
            this.homeVisitPriceInput.value = profile.homeVisitPrice != null ? Number(profile.homeVisitPrice).toFixed(2) : "";
        }
        this.syncModalityPricingInputs();

        const scheduleMode = profile.open24Hours ? "24h" : "custom";
        this.form.querySelector(`input[name="scheduleMode"][value="${scheduleMode}"]`).checked = true;

        const byDay = new Map((profile.weeklySchedule || []).map((item) => [item.dayOfWeek, item]));
        this.scheduleGridEl.querySelectorAll(".schedule-day-row").forEach((row) => {
            const dayKey = row.dataset.day;
            const entry = byDay.get(dayKey);
            const cb = row.querySelector(".day-enabled");
            const startInput = row.querySelector(".day-start");
            const endInput = row.querySelector(".day-end");
            cb.checked = Boolean(entry?.enabled);
            if (entry?.startTime) startInput.value = entry.startTime;
            if (entry?.endTime) endInput.value = entry.endTime;
        });
        this.syncScheduleInputsState();

        this.applyCoordinates(profile.latitude, profile.longitude);
    }

    collectFormPayload() {
        const acceptsInsurance = this.form.querySelector('input[name="acceptsInsurance"]:checked')?.value === "true";
        const homeService = this.form.querySelector('input[name="homeService"]:checked')?.value === "true";
        const open24Hours = this.form.querySelector('input[name="scheduleMode"]:checked')?.value === "24h";
        const especialidades = [...this.specialties];
        const clinicPrice = parsePositivePrice(this.clinicPriceInput?.value);
        const homeVisitPrice = homeService ? parsePositivePrice(this.homeVisitPriceInput?.value) : null;

        const weeklySchedule = open24Hours ? [] : [...this.scheduleGridEl.querySelectorAll(".schedule-day-row")].map((row) => ({
            dayOfWeek: row.dataset.day,
            enabled: row.querySelector(".day-enabled").checked,
            startTime: row.querySelector(".day-start").value,
            endTime: row.querySelector(".day-end").value
        }));

        return {
            nome: document.querySelector("#vet-name").value.trim(),
            crmv: document.querySelector("#vet-crmv").value.trim(),
            email: document.querySelector("#vet-email").value.trim(),
            telefone: document.querySelector("#vet-phone").value.trim(),
            cidade: document.querySelector("#vet-city").value.trim(),
            photoUrl: this.photoDataUrl || null,
            especialidades,
            acceptsInsurance,
            insurances: acceptsInsurance ? this.insurances : [],
            homeService,
            clinicPrice,
            homeVisitPrice,
            open24Hours,
            weeklySchedule,
            latitude: Number(document.querySelector("#vet-latitude").value),
            longitude: Number(document.querySelector("#vet-longitude").value)
        };
    }

    async handleSaveProfile(event) {
        event.preventDefault();
        this.messageEl.classList.remove("is-success");

        // Flush pending specialty text if the user typed one and forgot to click Add
        if (this.specialtyInput && this.specialtyInput.value.trim()) {
            this.handleAddOrSaveSpecialty();
            if (this.specialtyFeedbackEl?.textContent) {
                return;
            }
        }

        const payload = this.collectFormPayload();
        if (payload.clinicPrice === null) {
            this.messageEl.textContent = this.t("vetHome.clinicPriceRequired");
            this.clinicPriceInput?.focus();
            return;
        }
        if (payload.homeService && payload.homeVisitPrice === null) {
            this.messageEl.textContent = this.t("vetHome.homeVisitPriceRequired");
            this.homeVisitPriceInput?.focus();
            return;
        }

        this.messageEl.textContent = this.t("vetHome.savingProfile");

        const res = await fetch("/api/vet-portal/me/profile", {
            method: "PUT",
            headers: { "Content-Type": "application/json" },
            credentials: "include",
            body: JSON.stringify(payload)
        });

        if (!res.ok) {
            const err = await res.json().catch(() => ({}));
            this.messageEl.textContent = err.message || this.t("vetHome.saveProfileError");
            return;
        }

        const saved = await res.json();
        this.existingProfile = saved;
        this.specialties = Array.isArray(saved.especialidades) ? [...saved.especialidades] : [];
        this.renderSpecialties();
        this.populateSpecialtyFilter();
        this.photoDataUrl = saved.photoUrl || null;
        this.syncPhotoPreview();
        this.deleteBtn.hidden = false;
        this.messageEl.classList.add("is-success");
        this.messageEl.textContent = this.t("vetHome.saveProfileSuccess");
    }

    async handleDeleteProfile() {
        if (!window.confirm(this.t("vetHome.deleteProfileConfirm"))) {
            return;
        }
        const res = await fetch("/api/vet-portal/me/profile", {
            method: "DELETE",
            credentials: "include"
        });
        if (res.ok) {
            this.existingProfile = null;
            this.deleteBtn.hidden = true;
            this.insurances = [];
            this.renderInsurances();
            this.map.clearSelectionLocation();
            this.messageEl.classList.add("is-success");
            this.messageEl.textContent = this.t("vetHome.deleteProfileSuccess");
        }
    }

    renderEmptyState(container, iconName, text) {
        container.replaceChildren();
        const box = document.createElement("div");
        box.className = "vet-empty-state";
        box.append(createIcon(iconName, { size: 28 }));
        const p = document.createElement("p");
        p.className = "map-caption";
        p.textContent = text;
        box.append(p);
        container.append(box);
    }

    async loadRequests() {
        if (!this.existingProfile) return;
        if (this.requestsFeedbackEl) this.requestsFeedbackEl.textContent = "";
        this.requestsListEl.replaceChildren();
        const loadingP = document.createElement("p");
        loadingP.className = "map-caption";
        loadingP.textContent = this.t("care.loadingDetail");
        this.requestsListEl.append(loadingP);

        try {
            const paged = await this.careApi.listVetRequests({
                bucket: this.activeBucket,
                modality: this.activeModality === "ALL" ? "" : this.activeModality,
                period: this.activePeriod,
                specialty: this.activeSpecialty === "ALL" ? "" : this.activeSpecialty,
                status: this.activeStatus === "ALL" ? "" : this.activeStatus,
                page: this.currentPage,
                size: this.pageSize
            });
            this.requests = Array.isArray(paged?.items) ? paged.items : [];
            this.requestCounters = paged?.counters || {};
            this.estimatedEarnings = Number(paged?.estimatedEarnings || 0);
            this.totalPages = Number(paged?.totalPages || 0);
            this.renderRequestsAndMetrics();
        } catch (err) {
            if (this.requestsFeedbackEl) {
                this.requestsFeedbackEl.textContent = err.message || this.t("care.loadError");
            }
            this.renderEmptyState(this.requestsListEl, "inbox", this.t("care.loadError"));
        }
    }

    syncBadge(el, count) {
        if (!el) return;
        el.textContent = count > 99 ? "99+" : String(count);
        el.hidden = count <= 0;
    }

    renderRequestsAndMetrics() {
        const total = Number(this.requestCounters.all ?? 0);
        const pending = Number(this.requestCounters.pending ?? 0);
        const upcoming = Number(this.requestCounters.upcoming ?? 0);
        const inProgress = Number(this.requestCounters.in_progress ?? 0);
        const history = Number(this.requestCounters.history ?? 0);
        const completed = Number(this.requestCounters.completed ?? 0);

        const acceptedOrDone = upcoming + inProgress + completed;
        const conversion = total > 0 ? Math.round((acceptedOrDone / total) * 100) : 0;
        const formattedEarnings = this.formatCurrency(this.estimatedEarnings);

        document.querySelector("#metric-requests-total").textContent = String(total);
        document.querySelector("#metric-requests-pending").textContent = String(pending);
        document.querySelector("#metric-requests-accepted").textContent = String(upcoming);
        document.querySelector("#metric-earnings-estimate").textContent = formattedEarnings;

        document.querySelector("#kpi-pending-card")?.classList.toggle("has-pending", pending > 0);
        this.syncBadge(document.querySelector("#requests-badge"), pending);
        this.syncBadge(document.querySelector("#menu-requests-badge"), pending);

        [["pending", pending], ["upcoming", upcoming], ["in_progress", inProgress], ["history", history]].forEach(([k, val]) => {
            const el = document.querySelector(`#vet-bucket-${k}`);
            if (el) el.textContent = String(val);
        });

        document.querySelector("#manager-conversion").textContent = `${conversion}%`;
        document.querySelector("#manager-completed").textContent = String(completed);
        document.querySelector("#manager-earnings").textContent = formattedEarnings;

        if (this.paginationBarEl) {
            if (this.totalPages > 1) {
                this.paginationBarEl.hidden = false;
                if (this.pageInfoEl) {
                    this.pageInfoEl.textContent = `${this.currentPage + 1} / ${this.totalPages}`;
                }
                if (this.pagePrevBtn) this.pagePrevBtn.disabled = this.currentPage <= 0;
                if (this.pageNextBtn) this.pageNextBtn.disabled = this.currentPage + 1 >= this.totalPages;
            } else {
                this.paginationBarEl.hidden = true;
            }
        }

        if (this.requests.length === 0) {
            this.renderEmptyState(this.requestsListEl, "clipboard", this.t("care.emptyBucket"));
            return;
        }

        this.requestsListEl.replaceChildren();
        this.requests.forEach((req) => {
            this.requestsListEl.append(this.buildRequestCard(req));
        });
    }

    buildRequestCard(req) {
        const card = document.createElement("article");
        card.className = "vet-request-card";

        // 1. Cabeçalho: Identificação do chamado, tutor e status
        const header = document.createElement("div");
        header.className = "vet-card-header";

        const identity = document.createElement("div");
        identity.className = "vet-card-identity";
        identity.append(createAvatarNode(req.tutorPhotoUrl, req.tutorName));

        const idText = document.createElement("div");
        idText.className = "vet-card-id-text";
        const idRow = document.createElement("div");
        idRow.className = "vet-card-id-row bv-name-with-rating";
        const numSpan = document.createElement("span");
        numSpan.className = "vet-card-number";
        numSpan.textContent = `#${req.id}`;
        const tutorStrong = document.createElement("strong");
        tutorStrong.textContent = req.tutorName || "Tutor";
        idRow.append(numSpan, tutorStrong);
        const tutorRating = createInlineRatingBadge(req.tutorAverageRating, req.tutorReviewCount, { i18n: this.i18n, size: 13 });
        if (tutorRating) idRow.append(tutorRating);
        idText.append(idRow);

        const timeMeta = document.createElement("span");
        timeMeta.className = "settings-hint";
        timeMeta.textContent = req.scheduledAt
            ? this.i18n.formatDateTime(req.scheduledAt)
            : `${this.t("care.urgencyImmediate")} · ${this.i18n.formatDateTime(req.requestedAt)}`;
        idText.append(timeMeta);

        identity.append(idText);

        const statusBadge = document.createElement("span");
        statusBadge.className = `request-status status-${String(req.status).toLowerCase()}`;
        statusBadge.textContent = this.t(`care.status.${req.status}`);

        header.append(identity, statusBadge);

        // 2. Corpo: Bloco do Pet + Detalhes do Atendimento
        const bodyGrid = document.createElement("div");
        bodyGrid.className = "vet-card-body-grid";

        const petBlock = document.createElement("div");
        petBlock.className = "vet-card-pet-block";
        petBlock.append(createAvatarNode(req.petPhotoUrl, req.petName, "paw"));
        const petMeta = document.createElement("div");
        petMeta.className = "vet-card-pet-meta";
        const petName = document.createElement("strong");
        petName.textContent = req.petName || this.t("care.petLabel");
        const petSub = document.createElement("span");
        petSub.className = "settings-hint";
        petSub.textContent = this.formatSpecies(req.petSpecies) || this.t("care.petLabel");
        petMeta.append(petName, petSub);
        petBlock.append(petMeta);

        const details = document.createElement("div");
        details.className = "vet-card-details";

        const chips = document.createElement("div");
        chips.className = "vet-card-meta-chips";

        const makeChip = (iconName, text) => {
            const chip = document.createElement("span");
            chip.className = "vet-meta-chip";
            chip.append(createIcon(iconName, { size: 13 }), document.createTextNode(text));
            return chip;
        };

        if (req.specialty) {
            chips.append(makeChip("stethoscope", req.specialty));
        }
        const isHome = req.modality === "HOME_VISIT";
        chips.append(makeChip(isHome ? "home" : "building", isHome ? this.t("care.modalityHome") : this.t("care.modalityClinic")));

        const addrLabel = req.addressRevealed
            ? (req.serviceAddress || req.serviceRegion || "")
            : (req.serviceRegion || "");
        const distPart = Number.isFinite(req.approxDistanceKm) ? this.i18n.formatDistance(req.approxDistanceKm) : "";
        const locSummary = [distPart, addrLabel].filter(Boolean).join(" · ");
        if (locSummary) {
            chips.append(makeChip("map-pin", locSummary));
        }
        const displayPrice = req.finalPrice != null ? req.finalPrice : (req.currentApprovedTotal ?? req.originalPrice);
        if (displayPrice != null && Number(displayPrice) > 0) {
            chips.append(makeChip("wallet", formatBrl(displayPrice)));
        }
        if (Number(req.pendingAdjustmentsCount || 0) > 0) {
            const pendingChip = makeChip("alert-circle", this.t("pricing.pendingBadgeCount", { count: req.pendingAdjustmentsCount }));
            pendingChip.classList.add("is-warning");
            chips.append(pendingChip);
        }
        if (req.canDecline && req.declineRemainingSeconds > 0) {
            const winChip = makeChip("clock", this.t("calendar.declineWindowRemaining", {
                remaining: formatDeclineCountdown(req.declineRemainingSeconds, this.i18n)
            }));
            winChip.classList.add("is-warning");
            chips.append(winChip);
        }

        details.append(chips);
        if (req.reason) {
            const reasonP = document.createElement("p");
            reasonP.className = "vet-card-reason";
            reasonP.textContent = req.reason;
            details.append(reasonP);
        }

        bodyGrid.append(petBlock, details);

        // 3. Rodapé: Ações contextuais conforme status
        const footer = document.createElement("div");
        footer.className = "vet-card-footer";

        const actions = document.createElement("div");
        actions.className = "vet-card-actions";

        const detailBtn = document.createElement("button");
        detailBtn.type = "button";
        detailBtn.className = "submit-button vet-icon-btn";
        detailBtn.append(
            createIcon("clipboard", { size: 15 }),
            document.createTextNode(this.t("care.viewDetailsOnly"))
        );
        detailBtn.addEventListener("click", (e) => this.careDetail.open(req.id, e.currentTarget));
        actions.append(detailBtn);

        if (req.canChat) {
            const chatBtn = document.createElement("button");
            chatBtn.type = "button";
            chatBtn.className = "text-button vet-icon-btn";
            const chatLabel = req.unreadMessages > 0
                ? `${this.t("vetHome.openChat")} (${req.unreadMessages})`
                : this.t("vetHome.openChat");
            chatBtn.append(createIcon("message", { size: 15 }), document.createTextNode(chatLabel));
            chatBtn.addEventListener("click", () => this.floatingChat.openForRequest(req.id, req));
            actions.append(chatBtn);
        }

        if (req.status === "PENDING") {
            const acceptBtn = document.createElement("button");
            acceptBtn.type = "button";
            acceptBtn.className = "text-button vet-icon-btn";
            acceptBtn.append(createIcon("check", { size: 15 }), document.createTextNode(this.t("care.actionAccept")));
            acceptBtn.addEventListener("click", async () => {
                acceptBtn.disabled = true;
                try {
                    await this.careApi.acceptRequest(req.id, {});
                    await Promise.all([this.loadRequests(), this.loadConversations()]);
                } catch (err) {
                    if (this.requestsFeedbackEl) this.requestsFeedbackEl.textContent = err.message;
                } finally {
                    acceptBtn.disabled = false;
                }
            });

            const rejectBtn = document.createElement("button");
            rejectBtn.type = "button";
            rejectBtn.className = "danger-button vet-icon-btn";
            rejectBtn.append(createIcon("x", { size: 15 }), document.createTextNode(this.t("care.actionReject")));
            rejectBtn.addEventListener("click", async () => {
                const promptKey = req.urgency === "SCHEDULED" ? "calendar.rejectScheduledReasonPrompt" : "care.rejectReasonPrompt";
                const reason = window.prompt(this.t(promptKey));
                if (reason === null) return;
                if (req.urgency === "SCHEDULED" && reason.trim().length < 3) {
                    if (this.requestsFeedbackEl) this.requestsFeedbackEl.textContent = this.t("calendar.reasonRequiredError");
                    return;
                }
                rejectBtn.disabled = true;
                try {
                    await this.careApi.rejectRequest(req.id, reason.trim());
                    await Promise.all([this.loadRequests(), this.calendarView?.refresh()]);
                } catch (err) {
                    if (this.requestsFeedbackEl) this.requestsFeedbackEl.textContent = err.message;
                } finally {
                    rejectBtn.disabled = false;
                }
            });

            actions.append(acceptBtn, rejectBtn);
        }

        if (req.status === "COMPLETED" && req.canReview && !req.viewerHasReviewed) {
            const rateBtn = document.createElement("button");
            rateBtn.type = "button";
            rateBtn.className = "text-button vet-icon-btn";
            rateBtn.append(createIcon("star", { size: 15 }), document.createTextNode(this.t("reviews.rateTutorButton")));
            rateBtn.addEventListener("click", (e) => this.careDetail.open(req.id, e.currentTarget));
            actions.append(rateBtn);
        }

        footer.append(actions);
        card.append(header, bodyGrid, footer);
        return card;
    }

    async loadConversations() {
        const listEl = document.querySelector("#vet-conversations-list");
        if (!listEl || !this.existingProfile) return;
        try {
            const paged = await this.careApi.listVetRequests({ bucket: "conversations", page: 0, size: 30 });
            const items = Array.isArray(paged?.items) ? [...paged.items] : [];
            items.sort((a, b) => {
                const unreadDiff = (b.unreadMessages || 0) - (a.unreadMessages || 0);
                if (unreadDiff !== 0) return unreadDiff;
                const tsA = a.lastMessageAt ? new Date(a.lastMessageAt).getTime() : 0;
                const tsB = b.lastMessageAt ? new Date(b.lastMessageAt).getTime() : 0;
                return tsB - tsA;
            });

            const unreadTotal = items.reduce((sum, r) => sum + Number(r.unreadMessages || 0), 0);
            this.syncBadge(document.querySelector("#conversations-badge"), unreadTotal);
            this.syncBadge(document.querySelector("#menu-conversations-badge"), unreadTotal);
            this.floatingChat.setConversations(items);

            if (items.length === 0) {
                this.renderEmptyState(listEl, "message", this.t("vetHome.conversationsEmpty"));
                return;
            }

            listEl.replaceChildren();
            items.forEach((req) => {
                const card = document.createElement("article");
                card.className = `vet-conversation-card${req.unreadMessages > 0 ? " has-unread" : ""}`;

                const main = document.createElement("div");
                main.className = "vet-conversation-main";
                main.append(createAvatarNode(req.tutorPhotoUrl, req.tutorName));

                const textCol = document.createElement("div");
                textCol.className = "vet-conversation-text";

                const headRow = document.createElement("div");
                headRow.className = "vet-card-id-row bv-name-with-rating";
                const title = document.createElement("strong");
                title.textContent = req.tutorName || "Tutor";
                headRow.append(title);
                const tutorRating = createInlineRatingBadge(req.tutorAverageRating, req.tutorReviewCount, { i18n: this.i18n, size: 13 });
                if (tutorRating) headRow.append(tutorRating);
                const meta = document.createElement("span");
                meta.className = "vet-card-number";
                meta.textContent = `${req.petName} · #${req.id}`;
                headRow.append(meta);

                const preview = document.createElement("p");
                preview.className = "vet-conversation-preview";
                preview.textContent = req.lastMessagePreview || this.t("chat.noMessagesShort");

                textCol.append(headRow, preview);
                if (req.lastMessageAt) {
                    const timeEl = document.createElement("span");
                    timeEl.className = "settings-hint";
                    timeEl.textContent = this.i18n.formatDateTime(req.lastMessageAt);
                    textCol.append(timeEl);
                }
                main.append(textCol);

                const side = document.createElement("div");
                side.className = "vet-conversation-side";

                const statusBadge = document.createElement("span");
                statusBadge.className = `request-status status-${String(req.status).toLowerCase()}`;
                statusBadge.textContent = this.t(`care.status.${req.status}`);
                side.append(statusBadge);

                if (req.unreadMessages > 0) {
                    const unreadBadge = document.createElement("span");
                    unreadBadge.className = "filter-count-badge";
                    unreadBadge.textContent = `${req.unreadMessages} ${this.t("chat.unreadLabel")}`;
                    side.append(unreadBadge);
                }

                const openBtn = document.createElement("button");
                openBtn.type = "button";
                openBtn.className = "submit-button vet-icon-btn";
                openBtn.append(createIcon("message", { size: 15 }), document.createTextNode(this.t("vetHome.openChat")));
                openBtn.addEventListener("click", () => this.floatingChat.openForRequest(req.id, req));
                side.append(openBtn);

                card.append(main, side);
                listEl.append(card);
            });
        } catch {
            this.renderEmptyState(listEl, "message", this.t("care.loadError"));
        }
    }

    async loadReviews() {
        const container = document.querySelector("#vet-reviews-container");
        if (!container) return;
        try {
            const rep = await this.careApi.getMyVetReviews();
            const headerRatingSlot = document.querySelector("#vet-header-rating");
            if (headerRatingSlot) {
                headerRatingSlot.replaceChildren();
                const badge = createInlineRatingBadge(rep?.averageRating, rep?.reviewCount, { i18n: this.i18n, size: 14 });
                if (badge) headerRatingSlot.append(badge);
            }
            container.replaceChildren();

            container.append(createReputationSummaryCard(rep, { i18n: this.i18n, showDistribution: true }));

            if (!Array.isArray(rep.reviews) || rep.reviews.length === 0) {
                const emptyBox = document.createElement("div");
                emptyBox.className = "vet-empty-state";
                emptyBox.append(createIcon("star", { size: 26 }));
                const emptyP = document.createElement("p");
                emptyP.className = "map-caption";
                emptyP.textContent = this.t("reviews.noReviewsYet");
                emptyBox.append(emptyP);
                container.append(emptyBox);
                return;
            }

            const list = document.createElement("div");
            list.className = "requests-list";
            rep.reviews.forEach((rev) => {
                const card = document.createElement("article");
                card.className = "vet-review-card";

                const top = document.createElement("div");
                top.className = "request-card-top";
                const who = document.createElement("strong");
                who.textContent = rev.reviewerName;
                const stars = createStarDisplay(rev.overallRating, {
                    i18n: this.i18n,
                    size: 16,
                    showLabel: true
                });
                top.append(who, stars);

                const meta = document.createElement("div");
                meta.className = "vet-review-meta";
                const parts = [];
                if (rev.petName) parts.push(`${this.t("care.petLabel")}: ${rev.petName}`);
                if (rev.requestId) parts.push(`#${rev.requestId}`);
                if (rev.createdAt) parts.push(this.i18n.formatDateTime(rev.createdAt));
                meta.textContent = parts.join(" · ");

                card.append(top, meta);
                if (rev.comment) {
                    const p = document.createElement("p");
                    p.className = "vet-card-reason";
                    p.textContent = rev.comment;
                    card.append(p);
                }
                list.append(card);
            });
            container.append(list);
        } catch {
            this.renderEmptyState(container, "star", this.t("care.loadError"));
        }
    }
}

new VetHomeController();
