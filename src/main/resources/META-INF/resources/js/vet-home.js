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

const TOKEN_KEY = "buscavet:auth-token";

function authHeaders() {
    const token = window.localStorage.getItem(TOKEN_KEY);
    return token ? { Authorization: `Bearer ${token}` } : {};
}

class VetHomeController {
    constructor() {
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
        container.innerHTML = SPECIALTIES.map((spec) => `
            <label class="specialty-option">
                <input type="checkbox" name="especialidades" value="${spec}">
                <span>${spec}</span>
            </label>
        `).join("");
    }

    renderScheduleRows() {
        this.scheduleGridEl.innerHTML = DAYS.map((day) => `
            <div class="schedule-day-row" data-day="${day.key}">
                <label class="schedule-day-check">
                    <input type="checkbox" class="day-enabled">
                    <span>${day.label}</span>
                </label>
                <div class="schedule-times">
                    <input type="time" class="day-start" value="08:00" aria-label="Início ${day.label}">
                    <span>às</span>
                    <input type="time" class="day-end" value="18:00" aria-label="Fim ${day.label}">
                </div>
            </div>
        `).join("");

        this.scheduleGridEl.querySelectorAll(".day-enabled").forEach((cb) => {
            cb.addEventListener("change", () => this.syncScheduleInputsState());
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
        this.insuranceTagsEl.innerHTML = this.insurances.map((name, idx) => `
            <span class="specialty insurance-chip">
                ${name}
                <button type="button" class="remove-chip-btn" data-index="${idx}" aria-label="Remover convênio ${name}">×</button>
            </span>
        `).join("");

        this.insuranceTagsEl.querySelectorAll(".remove-chip-btn").forEach((btn) => {
            btn.addEventListener("click", () => {
                const idx = Number(btn.dataset.index);
                this.insurances.splice(idx, 1);
                this.renderInsurances();
            });
        });
    }

    bindEvents() {
        document.querySelector("#logout-button").addEventListener("click", async () => {
            await fetch("/api/auth/logout", { method: "POST", credentials: "include" }).catch(() => {});
            window.localStorage.removeItem(TOKEN_KEY);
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
                headers: authHeaders(),
                credentials: "include"
            });
        } catch (err) {
            this.messageEl.textContent = "Não foi possível validar a sessão no momento. Tente atualizar a página.";
            return;
        }

        if (meRes.status === 401 || meRes.status === 403) {
            window.localStorage.removeItem(TOKEN_KEY);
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
            headers: authHeaders(),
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
            headers: { "Content-Type": "application/json", ...authHeaders() },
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
            headers: authHeaders(),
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
            headers: authHeaders(),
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
            this.requestsListEl.innerHTML = `<p class="map-caption">Nenhuma solicitação de atendimento recebida ainda.</p>`;
            return;
        }

        this.requestsListEl.innerHTML = this.requests.map((req) => `
            <article class="request-card">
                <div class="request-card-top">
                    <strong>${req.serviceType} • ${req.petName} (${req.petSpecies})</strong>
                    <span class="request-status">${req.status}</span>
                </div>
                <p class="map-caption">Tutor: ${req.tutorName}${req.insuranceName ? ` • Convênio: ${req.insuranceName}` : ""}</p>
                ${req.notes ? `<p>${req.notes}</p>` : ""}
                <div class="request-actions">
                    <button type="button" class="text-button" data-req-id="${req.id}" data-status="ACEITO">Aceitar</button>
                    <button type="button" class="text-button" data-req-id="${req.id}" data-status="CONCLUIDO">Concluir</button>
                    <button type="button" class="text-button" data-req-id="${req.id}" data-status="RECUSADO">Recusar</button>
                </div>
            </article>
        `).join("");

        this.requestsListEl.querySelectorAll("button[data-req-id]").forEach((btn) => {
            btn.addEventListener("click", async () => {
                const reqId = btn.dataset.reqId;
                const status = btn.dataset.status;
                const patchRes = await fetch(`/api/vet-portal/me/service-requests/${reqId}/status`, {
                    method: "PATCH",
                    headers: { "Content-Type": "application/json", ...authHeaders() },
                    credentials: "include",
                    body: JSON.stringify({ status })
                });
                if (patchRes.ok) {
                    await this.loadRequests();
                }
            });
        });
    }
}

new VetHomeController();