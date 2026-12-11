import { MapView } from "./map/MapView.js";

const SPECIALTIES = [
    "Clínica Geral",
    "Cirurgia",
    "Emergência",
    "Animais Silvestres",
    "Animais Exóticos",
    "Internação",
    "Dermatologia",
    "Ortopedia",
    "Odontologia"
];

const DAYS = [
    { key: "MONDAY", label: "Segunda-feira" },
    { key: "TUESDAY", label: "Terça-feira" },
    { key: "WEDNESDAY", label: "Quarta-feira" },
    { key: "THURSDAY", label: "Quinta-feira" },
    { key: "FRIDAY", label: "Sexta-feira" },
    { key: "SATURDAY", label: "Sábado" },
    { key: "SUNDAY", label: "Domingo" }
];

const CSRF_COOKIE_NAME = "BUSCAVET_CSRF";
const LEGACY_TOKEN_KEY = "buscavet:auth-token";

function readCookie(name) {
    const prefix = `${name}=`;
    const parts = document.cookie ? document.cookie.split(";") : [];
    for (const part of parts) {
        const trimmed = part.trim();
        if (trimmed.startsWith(prefix)) {
            return decodeURIComponent(trimmed.slice(prefix.length));
        }
    }
    return "";
}

function csrfHeaders() {
    const csrf = readCookie(CSRF_COOKIE_NAME);
    return csrf ? { "X-CSRF-Token": csrf } : {};
}

class VetHomeController {
    constructor() {
        // Remove qualquer token legado que eventualmente tenha ficado em localStorage
        try {
            window.localStorage.removeItem(LEGACY_TOKEN_KEY);
        } catch {
            // Ignore storage errors
        }

        this.insurances = [];
        this.existingProfile = null;
        this.requests = [];
        this.pickMode = false;

        this.form = document.querySelector("#vet-profile-form");
        this.messageEl = document.querySelector("#vet-home-message");
        this.deleteBtn = document.querySelector("#delete-profile-btn");
        this.insuranceBox = document.querySelector("#insurance-box");
        this.insuranceInput = document.querySelector("#insurance-input");
        this.insuranceTagsEl = document.querySelector("#insurance-tags");
        this.scheduleGridEl = document.querySelector("#weekly-schedule-grid");
        this.requestsListEl = document.querySelector("#requests-list");

        this.map = new MapView(document.querySelector("#vet-home-map"), {
            onMapLocationSelected: (coords) => this.applyCoordinates(coords.latitude, coords.longitude)
        });

        this.renderSpecialties();
        this.renderScheduleRows();
        this.bindEvents();
        this.bootstrap();
    }

    renderSpecialties() {
        const container = document.querySelector("#specialty-options");
        const nodes = SPECIALTIES.map((spec) => {
            const label = document.createElement("label");
            label.className = "specialty-option";
            const input = document.createElement("input");
            input.type = "checkbox";
            input.name = "especialidades";
            input.value = spec;
            const span = document.createElement("span");
            span.textContent = spec;
            label.append(input, span);
            return label;
        });
        container.replaceChildren(...nodes);
    }

    renderScheduleRows() {
        const rows = DAYS.map((day) => {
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
            const startInput = document.createElement("input");
            startInput.type = "time";
            startInput.className = "day-start";
            startInput.value = "08:00";
            startInput.setAttribute("aria-label", `Início ${day.label}`);

            const sep = document.createElement("span");
            sep.textContent = "às";

            const endInput = document.createElement("input");
            endInput.type = "time";
            endInput.className = "day-end";
            endInput.value = "18:00";
            endInput.setAttribute("aria-label", `Fim ${day.label}`);

            times.append(startInput, sep, endInput);
            row.append(checkLabel, times);
            return row;
        });

        this.scheduleGridEl.replaceChildren(...rows);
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
        const chips = this.insurances.map((name, idx) => {
            const chip = document.createElement("span");
            chip.className = "specialty insurance-chip";
            chip.append(document.createTextNode(`${name} `));

            const btn = document.createElement("button");
            btn.type = "button";
            btn.className = "remove-chip-btn";
            btn.setAttribute("aria-label", `Remover convênio ${name}`);
            btn.textContent = "×";
            btn.addEventListener("click", () => {
                this.insurances.splice(idx, 1);
                this.renderInsurances();
            });

            chip.append(btn);
            return chip;
        });
        this.insuranceTagsEl.replaceChildren(...chips);
    }

    bindEvents() {
        document.querySelector("#logout-button").addEventListener("click", async () => {
            await fetch("/api/auth/logout", {
                method: "POST",
                headers: csrfHeaders(),
                credentials: "include"
            }).catch(() => { });
            window.location.href = "/";
        });

        document.querySelectorAll(".vet-tab").forEach((tabBtn) => {
            tabBtn.addEventListener("click", () => {
                const target = tabBtn.dataset.tab;
                document.querySelectorAll(".vet-tab").forEach((b) => b.classList.toggle("is-active", b === tabBtn));
                document.querySelectorAll(".vet-panel").forEach((panel) => {
                    const active = panel.id === `tab-${target}`;
                    panel.hidden = !active;
                    panel.classList.toggle("is-active", active);
                });
                if (target === "profile") {
                    this.map.invalidateSize();
                } else if (target === "requests") {
                    this.loadRequests();
                }
            });
        });

        this.form.querySelectorAll('input[name="acceptsInsurance"]').forEach((radio) => {
            radio.addEventListener("change", () => {
                const accepts = this.form.querySelector('input[name="acceptsInsurance"]:checked')?.value === "true";
                this.insuranceBox.hidden = !accepts;
            });
        });

        document.querySelector("#add-insurance-btn").addEventListener("click", () => {
            const value = this.insuranceInput.value.trim();
            if (!value || this.insurances.length >= 20) return;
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

        document.querySelector("#use-map-center").addEventListener("click", () => {
            const center = this.map.getCenterCoordinates();
            this.applyCoordinates(center.latitude, center.longitude);
        });

        document.querySelector("#pick-map-location").addEventListener("click", (event) => {
            this.pickMode = !this.pickMode;
            event.currentTarget.classList.toggle("is-active", this.pickMode);
            this.map.setPickMode(this.pickMode);
        });

        this.form.addEventListener("submit", (e) => this.handleSaveProfile(e));
        this.deleteBtn.addEventListener("click", () => this.handleDeleteProfile());
        document.querySelector("#refresh-requests-btn").addEventListener("click", () => this.loadRequests());
    }

    applyCoordinates(lat, lng) {
        this.pickMode = false;
        document.querySelector("#pick-map-location").classList.remove("is-active");
        const numLat = Number(lat);
        const numLng = Number(lng);
        if (!Number.isFinite(numLat) || !Number.isFinite(numLng)) return;
        document.querySelector("#vet-latitude").value = numLat.toFixed(6);
        document.querySelector("#vet-longitude").value = numLng.toFixed(6);
        this.map.setSelectionLocation({ lat: numLat, lng: numLng });
    }

    async bootstrap() {
        let meRes;
        try {
            meRes = await fetch("/api/auth/me", {
                credentials: "include"
            });
        } catch {
            this.messageEl.textContent = "Não foi possível validar a sessão no momento. Tente atualizar a página.";
            return;
        }

        if (meRes.status === 401 || meRes.status === 403) {
            window.location.href = "/?authRequired=1";
            return;
        }

        if (!meRes.ok) {
            this.messageEl.textContent = "Erro ao carregar os dados da sessão. Tente novamente.";
            return;
        }

        const user = await meRes.json();
        document.querySelector("#vet-session-user").textContent = `${user.fullName} (${user.email})`;
        if (!document.querySelector("#vet-email").value) {
            document.querySelector("#vet-email").value = user.email;
        }
        if (!document.querySelector("#vet-name").value) {
            document.querySelector("#vet-name").value = user.fullName;
        }

        const profileRes = await fetch("/api/vet-portal/me/profile", {
            credentials: "include"
        });
        if (profileRes.ok) {
            const profile = await profileRes.json();
            this.existingProfile = profile;
            this.fillFormWithProfile(profile);
            this.deleteBtn.hidden = false;
            await this.loadRequests();
        } else {
            const center = this.map.getCenterCoordinates();
            this.applyCoordinates(center.latitude, center.longitude);
        }
    }

    fillFormWithProfile(profile) {
        document.querySelector("#vet-name").value = profile.nome || "";
        document.querySelector("#vet-crmv").value = profile.crmv || "";
        document.querySelector("#vet-email").value = profile.email || "";
        document.querySelector("#vet-phone").value = profile.telefone || "";
        document.querySelector("#vet-city").value = profile.cidade || "";

        const specs = new Set(profile.especialidades || []);
        this.form.querySelectorAll('input[name="especialidades"]').forEach((cb) => {
            cb.checked = specs.has(cb.value);
        });

        this.form.querySelector(`input[name="acceptsInsurance"][value="${Boolean(profile.acceptsInsurance)}"]`).checked = true;
        this.insuranceBox.hidden = !profile.acceptsInsurance;
        this.insurances = [...(profile.insurances || [])];
        this.renderInsurances();

        this.form.querySelector(`input[name="homeService"][value="${Boolean(profile.homeService)}"]`).checked = true;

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
        const especialidades = [...this.form.querySelectorAll('input[name="especialidades"]:checked')].map((el) => el.value);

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
            especialidades,
            acceptsInsurance,
            insurances: acceptsInsurance ? this.insurances : [],
            homeService,
            open24Hours,
            weeklySchedule,
            latitude: Number(document.querySelector("#vet-latitude").value),
            longitude: Number(document.querySelector("#vet-longitude").value)
        };
    }

    async handleSaveProfile(event) {
        event.preventDefault();
        this.messageEl.classList.remove("is-success");
        this.messageEl.textContent = "Salvando perfil...";

        const payload = this.collectFormPayload();
        const res = await fetch("/api/vet-portal/me/profile", {
            method: "PUT",
            headers: { "Content-Type": "application/json", ...csrfHeaders() },
            credentials: "include",
            body: JSON.stringify(payload)
        });

        if (!res.ok) {
            const err = await res.json().catch(() => ({}));
            this.messageEl.textContent = err.message || "Não foi possível salvar o perfil.";
            return;
        }

        const saved = await res.json();
        this.existingProfile = saved;
        this.deleteBtn.hidden = false;
        this.messageEl.classList.add("is-success");
        this.messageEl.textContent = "Perfil salvo com sucesso e disponível no mapa!";
    }

    async handleDeleteProfile() {
        if (!window.confirm("Deseja realmente excluir seu perfil veterinário do BuscaVet?")) {
            return;
        }
        const res = await fetch("/api/vet-portal/me/profile", {
            method: "DELETE",
            headers: csrfHeaders(),
            credentials: "include"
        });
        if (res.ok) {
            this.existingProfile = null;
            this.deleteBtn.hidden = true;
            this.insurances = [];
            this.renderInsurances();
            this.map.clearSelectionLocation();
            this.messageEl.classList.add("is-success");
            this.messageEl.textContent = "Perfil removido.";
        }
    }

    async loadRequests() {
        const res = await fetch("/api/vet-portal/me/service-requests", {
            credentials: "include"
        });
        if (!res.ok) return;
        this.requests = await res.json();
        this.renderRequestsAndMetrics();
    }

    renderRequestsAndMetrics() {
        const total = this.requests.length;
        const pending = this.requests.filter((r) => r.status === "PENDENTE").length;
        const acceptedOrDone = this.requests.filter((r) => r.status === "ACEITO" || r.status === "CONCLUIDO").length;
        const completed = this.requests.filter((r) => r.status === "CONCLUIDO").length;
        const estimatedEarnings = completed * 180;
        const conversion = total > 0 ? Math.round((acceptedOrDone / total) * 100) : 0;

        document.querySelector("#metric-requests-total").textContent = String(total);
        document.querySelector("#metric-requests-pending").textContent = String(pending);
        document.querySelector("#metric-requests-accepted").textContent = String(acceptedOrDone);
        document.querySelector("#metric-earnings-estimate").textContent = `R$ ${estimatedEarnings.toFixed(2).replace(".", ",")}`;
        document.querySelector("#requests-badge").textContent = String(pending);
        document.querySelector("#manager-conversion").textContent = `${conversion}%`;
        document.querySelector("#manager-completed").textContent = String(completed);
        document.querySelector("#manager-earnings").textContent = `R$ ${estimatedEarnings.toFixed(2).replace(".", ",")}`;

        if (total === 0) {
            const empty = document.createElement("p");
            empty.className = "map-caption";
            empty.textContent = "Nenhuma solicitação de atendimento recebida ainda.";
            this.requestsListEl.replaceChildren(empty);
            return;
        }

        // Construção 100% segura via DOM APIs / textContent (elimina Stored XSS — BV-SEC-003)
        const cards = this.requests.map((req) => {
            const article = document.createElement("article");
            article.className = "request-card";

            const top = document.createElement("div");
            top.className = "request-card-top";
            const strong = document.createElement("strong");
            strong.textContent = `${req.serviceType || ""} • ${req.petName || ""} (${req.petSpecies || ""})`;
            const statusSpan = document.createElement("span");
            statusSpan.className = "request-status";
            statusSpan.textContent = req.status || "";
            top.append(strong, statusSpan);

            const tutorP = document.createElement("p");
            tutorP.className = "map-caption";
            tutorP.textContent = `Tutor: ${req.tutorName || ""}${req.insuranceName ? ` • Convênio: ${req.insuranceName}` : ""}`;

            article.append(top, tutorP);

            if (req.notes) {
                const notesP = document.createElement("p");
                notesP.textContent = req.notes;
                article.append(notesP);
            }

            const actions = document.createElement("div");
            actions.className = "request-actions";
            const actionSpecs = [
                { status: "ACEITO", label: "Aceitar" },
                { status: "CONCLUIDO", label: "Concluir" },
                { status: "RECUSADO", label: "Recusar" }
            ];
            actionSpecs.forEach(({ status, label }) => {
                const btn = document.createElement("button");
                btn.type = "button";
                btn.className = "text-button";
                btn.textContent = label;
                btn.addEventListener("click", async () => {
                    const patchRes = await fetch(`/api/vet-portal/me/service-requests/${encodeURIComponent(req.id)}/status`, {
                        method: "PATCH",
                        headers: { "Content-Type": "application/json", ...csrfHeaders() },
                        credentials: "include",
                        body: JSON.stringify({ status })
                    });
                    if (patchRes.ok) {
                        await this.loadRequests();
                    }
                });
                actions.append(btn);
            });

            article.append(actions);
            return article;
        });

        this.requestsListEl.replaceChildren(...cards);
    }
}

new VetHomeController();
