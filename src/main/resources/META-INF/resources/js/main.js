import { EstablishmentApiService } from "./services/EstablishmentApiService.js";
import { GeocodingService } from "./services/GeocodingService.js";
import { UserPreferencesService } from "./services/UserPreferencesService.js";
import { I18nService } from "./i18n/I18nService.js?v=20261230-auth2";
import { VeterinarianStore } from "./state/VeterinarianStore.js";
import { MapView } from "./map/MapView.js";
import { VeterinarianProfileView } from "./ui/VeterinarianProfileView.js";
import { LeftMenuDrawerView } from "./ui/LeftMenuDrawerView.js";
import { SearchBarView } from "./ui/SearchBarView.js";
import { EstablishmentFilterView } from "./ui/EstablishmentFilterView.js";
import { SettingsDrawerView } from "./ui/settings/SettingsDrawerView.js";
import { trapFocusInContainer } from "./ui/FocusTrap.js";
import { syncPasswordFieldConstraints } from "./ui/AuthPasswordPolicy.js";

const CALIBRATED_LOCATION_KEY = "buscavet:calibrated-location";
const TOKEN_KEY = "buscavet:auth-token";

const preferences = new UserPreferencesService();
const i18n = new I18nService();

const establishmentApi = new EstablishmentApiService();
const store = new VeterinarianStore();

const mapMessage = document.querySelector("#map-message");
const resultsCaption = document.querySelector("#results-caption");
const locateButton = document.querySelector("#locate-button");
const searchInput = document.querySelector("#location-search");

let leftMenu;
let settingsDrawer;
let filterDrawer;
let activeAbortController = null;
let pendingSyncTimer = null;
let lastRenderedKey = null;
let lastUserLocation = null;
let navigationEpoch = 0;
let lastStatusContext = null;

// Home Pública opera exclusivamente em modo CLINICS (estabelecimentos veterinários)
function getVisibleItemsForMap(state = store.state) {
    return {
        establishments: state.establishments,
        veterinarians: []
    };
}

function closeOtherDrawers(except = null) {
    if (except !== leftMenu) leftMenu?.close({ restoreFocus: false });
    if (except !== settingsDrawer) settingsDrawer?.close({ restoreFocus: false });
    if (except !== filterDrawer) filterDrawer?.close({ restoreFocus: false });
}

const map = new MapView(document.querySelector("#map"), {
    preferences,
    i18n,
    onEstablishmentSelected: (establishment) => selectEstablishment(establishment),
    onViewportChanged: (bounds) => loadByViewport(bounds),
    onViewModeChanged: (mode) => {
        if (preferences.get("rememberMapView")) {
            preferences.update({ mapView: mode });
        }
    }
});

const profile = new VeterinarianProfileView(
    document.querySelector("#profile-panel"),
    document.querySelector("#profile-content"),
    () => store.setState({ selectedItem: null }),
    () => map.invalidateSize(),
    i18n
);

function renderResultsCaption(state) {
    const visible = getVisibleItemsForMap(state);
    const total = visible.establishments.length + visible.veterinarians.length;
    if (state.loading && total === 0) {
        resultsCaption.textContent = i18n.t("hero.searching");
        return;
    }
    const formatted = i18n.formatNumber(total);
    resultsCaption.textContent = total === 1
        ? i18n.t("hero.foundSingular", { count: formatted })
        : i18n.t("hero.foundPlural", { count: formatted });
}

function updateStatusMessage(itemsCount, syncState, isFallbackLocation = false) {
    lastStatusContext = { itemsCount, syncState, isFallbackLocation };
    if (syncState === "pending") {
        mapMessage.textContent = i18n.t("map.statusUpdating");
        return;
    }
    if (syncState === "error") {
        mapMessage.textContent = i18n.t("map.statusError");
        return;
    }
    if (itemsCount === 0) {
        mapMessage.textContent = i18n.t("map.statusEmpty");
        return;
    }
    mapMessage.textContent = isFallbackLocation
        ? i18n.t("map.statusFallback")
        : i18n.t("map.statusShowing");
}

store.subscribe((state) => {
    const visible = getVisibleItemsForMap(state);
    const renderKey = `CLINICS|${visible.establishments.length}:${visible.establishments.map((e) => e.id).join(",")}|${state.selectedItem?.type ?? ""}:${state.selectedItem?.data?.id ?? ""}`;
    if (renderKey !== lastRenderedKey) {
        map.setItems(visible.establishments, [], state.selectedItem);
        lastRenderedKey = renderKey;
    }

    profile.render(state.selectedItem);
    renderResultsCaption(state);

    if (state.error) {
        mapMessage.textContent = state.error;
    }
});

preferences.subscribe((prefs, meta) => {
    if (meta.changedKeys.includes("theme")) {
        map.setTheme(meta.resolvedTheme);
    }
    if (meta.changedKeys.includes("mapView")) {
        map.setViewMode(prefs.mapView, { fromUserToggle: false });
    }
    if (meta.changedKeys.includes("language")) {
        i18n.setLanguage(prefs.language);
    }
});

i18n.subscribe(() => {
    renderResultsCaption(store.state);
    if (lastStatusContext && !store.state.error) {
        updateStatusMessage(
            lastStatusContext.itemsCount,
            lastStatusContext.syncState,
            lastStatusContext.isFallbackLocation
        );
    }
    profile.rerender();
    map.refreshTranslations();
});

function nextRequestSignal() {
    navigationEpoch += 1;
    if (activeAbortController) activeAbortController.abort();
    window.clearTimeout(pendingSyncTimer);
    activeAbortController = new AbortController();
    return activeAbortController.signal;
}

function scheduleSyncRefresh(refreshFn, attempt = 1) {
    const delays = [1800, 2500, 3500, 4500, 6000];
    if (attempt > delays.length) return;
    window.clearTimeout(pendingSyncTimer);
    pendingSyncTimer = window.setTimeout(async () => {
        const stillPending = await refreshFn();
        if (stillPending && attempt < delays.length) {
            scheduleSyncRefresh(refreshFn, attempt + 1);
        }
    }, delays[attempt - 1]);
}

async function loadNearby(location, { isFallback = false } = {}) {
    const signal = nextRequestSignal();
    const { filters } = store.state;
    store.setState({ loading: true, error: null, location });

    try {
        const { items, syncState } = await establishmentApi.findNearby(location, filters, {
            autoDiscover: true,
            signal
        });
        if (signal.aborted) return false;
        store.setState({ establishments: items, loading: false, syncState });
        updateStatusMessage(items.length, syncState, isFallback);

        if (syncState === "pending") {
            scheduleSyncRefresh(async () => {
                if (signal.aborted) return false;
                try {
                    const refreshed = await establishmentApi.findNearby(location, store.state.filters, {
                        autoDiscover: false,
                        signal
                    });
                    if (!signal.aborted) {
                        store.setState({ establishments: refreshed.items, syncState: refreshed.syncState });
                        updateStatusMessage(
                            refreshed.items.length,
                            refreshed.syncState,
                            isFallback
                        );
                    }
                    return refreshed.syncState === "pending";
                } catch {
                    return false;
                }
            });
        }
        return true;
    } catch (error) {
        if (error.name === "AbortError") return false;
        store.setState({
            loading: false,
            syncState: "error",
            error: i18n.t("map.statusFetchError")
        });
        return false;
    }
}

async function loadByViewport(bounds) {
    const signal = nextRequestSignal();
    const { filters, location } = store.state;
    const reference = location ?? {
        latitude: (bounds.south + bounds.north) / 2,
        longitude: (bounds.west + bounds.east) / 2
    };
    store.setState({ loading: true, error: null });

    try {
        const { items, syncState } = await establishmentApi.findByBounds(bounds, reference, filters, {
            autoDiscover: true,
            signal
        });
        if (signal.aborted) return;
        store.setState({ establishments: items, loading: false, syncState });
        updateStatusMessage(items.length, syncState);

        if (syncState === "pending") {
            scheduleSyncRefresh(async () => {
                if (signal.aborted) return false;
                try {
                    const refreshed = await establishmentApi.findByBounds(bounds, reference, store.state.filters, {
                        autoDiscover: false,
                        signal
                    });
                    if (!signal.aborted) {
                        store.setState({ establishments: refreshed.items, syncState: refreshed.syncState });
                        updateStatusMessage(
                            refreshed.items.length,
                            refreshed.syncState
                        );
                    }
                    return refreshed.syncState === "pending";
                } catch {
                    return false;
                }
            });
        }
    } catch (error) {
        if (error.name === "AbortError") return;
        store.setState({
            loading: false,
            syncState: "error",
            error: i18n.t("map.statusViewportError")
        });
    }
}

async function selectEstablishment(establishment) {
    store.setState({ selectedItem: { type: "establishment", data: establishment } });
    try {
        const fresh = await establishmentApi.findById(establishment.id, store.state.location);
        store.setState({
            selectedItem: {
                type: "establishment",
                data: { ...fresh, distanceKm: fresh.distanceKm ?? establishment.distanceKm }
            }
        });
    } catch {
        // Keeps already-loaded establishment data visible
    }
}

function readCalibratedLocation() {
    try {
        const raw = window.localStorage.getItem(CALIBRATED_LOCATION_KEY);
        if (!raw) return null;
        const parsed = JSON.parse(raw);
        if (Number.isFinite(parsed?.latitude) && Number.isFinite(parsed?.longitude)) {
            return {
                latitude: parsed.latitude,
                longitude: parsed.longitude,
                accuracy: 1,
                isFallback: false,
                isManualCalibration: true
            };
        }
    } catch {
        // Ignore invalid storage
    }
    return null;
}

function saveCalibratedLocation(location) {
    try {
        window.localStorage.setItem(CALIBRATED_LOCATION_KEY, JSON.stringify({
            latitude: location.latitude,
            longitude: location.longitude
        }));
    } catch {
        // Ignore storage errors
    }
}

async function onUserPinAdjusted(adjustedLocation) {
    lastUserLocation = adjustedLocation;
    saveCalibratedLocation(adjustedLocation);
    await loadNearby(adjustedLocation);
}

function movedSignificantly(a, b) {
    if (!a || !b) return true;
    const dLat = Math.abs(a.latitude - b.latitude);
    const dLng = Math.abs(a.longitude - b.longitude);
    return dLat > 0.00045 || dLng > 0.00045;
}

async function locateAndLoad({ returningToUser = false } = {}) {
    locateButton.disabled = true;

    if (returningToUser) {
        if (searchInput) searchInput.value = "";
        store.setState({ selectedItem: null });
    }

    const targetZoom = map.zoomForRadius(store.state.filters.radiusKm);
    const saved = readCalibratedLocation();

    if (saved) {
        lastUserLocation = saved;
        map.setUserLocation(saved, { onAdjusted: onUserPinAdjusted, zoom: targetZoom });
        await loadNearby(saved);
        locateButton.disabled = false;
        return;
    }

    if (returningToUser && lastUserLocation) {
        const currentKnown = lastUserLocation;
        map.setUserLocation(currentKnown, { onAdjusted: onUserPinAdjusted, zoom: targetZoom });
        await loadNearby(currentKnown, { isFallback: currentKnown.isFallback });
        const requestEpoch = navigationEpoch;
        locateButton.disabled = false;

        map.locateUser().then(async (fresh) => {
            if (!fresh || fresh.isFallback) return;
            const changed = currentKnown.isFallback || movedSignificantly(currentKnown, fresh);
            lastUserLocation = fresh;
            if (changed && requestEpoch === navigationEpoch) {
                map.setUserLocation(fresh, { onAdjusted: onUserPinAdjusted, zoom: map.zoomForRadius(store.state.filters.radiusKm) });
                await loadNearby(fresh, { isFallback: false });
            }
        });
        return;
    }

    const startupEpoch = navigationEpoch;
    const location = await map.locateUser();
    lastUserLocation = location;
    if (!returningToUser && startupEpoch !== navigationEpoch) {
        locateButton.disabled = false;
        return;
    }
    map.setUserLocation(location, { onAdjusted: onUserPinAdjusted, zoom: targetZoom });
    await loadNearby(location, { isFallback: location.isFallback });
    locateButton.disabled = false;
}

function initAuthModal() {
    const modal = document.querySelector("#vet-auth-modal");
    const backdrop = document.querySelector("#auth-modal-backdrop");
    const openBtn = document.querySelector("#open-auth-modal");
    const openLoginBtn = document.querySelector("#open-login-modal");
    const closeBtn = document.querySelector("#close-auth-modal");
    const toggleModeBtn = document.querySelector("#toggle-auth-mode");
    const eyebrowEl = document.querySelector("#auth-modal-eyebrow");
    const titleEl = document.querySelector("#auth-modal-title");
    const roleHintEl = document.querySelector("#auth-role-hint");
    const legalNoteEl = document.querySelector("#auth-legal-note");
    const switchPrefixEl = document.querySelector("#auth-switch-prefix");
    const openEmailBtn = document.querySelector("#open-email-auth-form");
    const rolePickerEl = modal?.querySelector(".auth-role-picker");
    const switchRowEl = modal?.querySelector(".auth-switch-row");
    const providersEl = modal?.querySelector(".auth-providers");
    const emailForm = document.querySelector("#email-auth-form");
    const forgotRowEl = document.querySelector("#auth-forgot-row");
    const openForgotBtn = document.querySelector("#open-forgot-password");
    const forgotForm = document.querySelector("#forgot-password-form");
    const forgotEmailInput = document.querySelector("#forgot-email");
    const submitForgotBtn = document.querySelector("#submit-forgot-password");
    const backToLoginBtn = document.querySelector("#back-to-login");
    const nameGroup = document.querySelector("#email-name-group");
    const tutorExtraFields = document.querySelector("#tutor-extra-fields");
    const privacyCheckbox = document.querySelector("#auth-privacy-accept");
    const marketingCheckbox = document.querySelector("#auth-marketing-consent");
    const passwordInput = document.querySelector("#auth-password");
    const submitEmailBtn = document.querySelector("#submit-email-auth");
    const msgEl = document.querySelector("#auth-modal-message");
    const roleButtons = modal ? [...modal.querySelectorAll("[data-auth-role]")] : [];

    let isLoginMode = false;
    let isRecoveryMode = false;
    let selectedRole = "TUTOR";
    let lastTrigger = openBtn;

    const setModalMessage = (text, { isSuccess = false } = {}) => {
        if (!msgEl) return;
        msgEl.textContent = text || "";
        msgEl.classList.toggle("is-success", Boolean(isSuccess && text));
    };

    // Purge any legacy client-stored token (session now relies strictly on HttpOnly cookie)
    try {
        window.localStorage.removeItem(TOKEN_KEY);
    } catch {
        // Ignore storage restrictions
    }

    const resolveDestinationForUser = (user, preferredRole = selectedRole) => {
        const roles = Array.isArray(user?.roles) ? user.roles : [];
        const hasTutor = roles.includes("TUTOR");
        const hasVet = roles.includes("VETERINARIAN");
        if (hasTutor && hasVet) {
            return preferredRole === "VETERINARIAN" ? "/vet-home.html" : "/user-home.html";
        }
        if (hasTutor) return "/user-home.html";
        return "/vet-home.html";
    };

    const syncLabels = () => {
        const isTutor = selectedRole === "TUTOR";
        roleButtons.forEach((btn) => {
            const active = btn.dataset.authRole === selectedRole;
            btn.classList.toggle("is-active", active);
            btn.setAttribute("aria-checked", String(active));
        });

        if (rolePickerEl) rolePickerEl.hidden = isRecoveryMode;
        if (switchRowEl) switchRowEl.hidden = isRecoveryMode;
        if (providersEl) providersEl.hidden = isRecoveryMode;
        if (forgotForm) forgotForm.hidden = !isRecoveryMode;
        if (isRecoveryMode && emailForm) {
            emailForm.hidden = true;
        }
        if (forgotRowEl) {
            forgotRowEl.hidden = !isLoginMode || isRecoveryMode;
        }

        if (eyebrowEl) {
            eyebrowEl.textContent = isRecoveryMode
                ? i18n.t("auth.recovery.eyebrow")
                : i18n.t(isTutor ? "auth.eyebrowTutor" : "auth.eyebrowVet");
        }
        if (titleEl) {
            if (isRecoveryMode) {
                titleEl.textContent = i18n.t("auth.recovery.title");
            } else {
                const key = isLoginMode
                    ? (isTutor ? "auth.loginTitleTutor" : "auth.loginTitleVet")
                    : (isTutor ? "auth.registerTitleTutor" : "auth.registerTitleVet");
                titleEl.textContent = i18n.t(key);
            }
        }
        if (roleHintEl) {
            roleHintEl.textContent = i18n.t(isTutor ? "auth.roleHintTutor" : "auth.roleHintVet");
        }
        if (legalNoteEl) {
            legalNoteEl.textContent = i18n.t(isTutor ? "auth.legalTutor" : "auth.legalVet");
        }
        if (switchPrefixEl) {
            switchPrefixEl.textContent = i18n.t(isLoginMode ? "auth.noAccount" : "auth.haveAccount");
        }
        if (toggleModeBtn) {
            toggleModeBtn.textContent = i18n.t(isLoginMode ? "auth.signUp" : "auth.signIn");
        }
        if (nameGroup) nameGroup.hidden = isLoginMode;
        if (tutorExtraFields) tutorExtraFields.hidden = isLoginMode || !isTutor;
        syncPasswordFieldConstraints(passwordInput, {
            isLoginMode,
            translate: (key) => i18n.t(key)
        });
        if (submitEmailBtn) {
            const ctaKey = isLoginMode
                ? (isTutor ? "auth.submitLoginTutor" : "auth.submitLoginVet")
                : (isTutor ? "auth.submitRegisterTutor" : "auth.submitRegisterVet");
            submitEmailBtn.textContent = i18n.t(ctaKey);
        }

        const providerPrefix = i18n.t(isLoginMode ? "auth.providerLoginPrefix" : "auth.providerContinuePrefix");
        const googleLabel = modal?.querySelector('[data-provider-label="google"]');
        const msLabel = modal?.querySelector('[data-provider-label="microsoft"]');
        const emailLabel = modal?.querySelector('[data-provider-label="email"]');
        if (googleLabel) googleLabel.textContent = `${providerPrefix} Google`;
        if (msLabel) msLabel.textContent = `${providerPrefix} Microsoft`;
        if (emailLabel) emailLabel.textContent = `${providerPrefix} ${i18n.t("auth.providerEmailWord")}`;
    };

    const openModal = async ({ role = "TUTOR", trigger = openBtn, loginMode = false, recoveryMode = false, showEmailForm = false, initialMessage = "", initialMessageSuccess = false } = {}) => {
        isRecoveryMode = Boolean(recoveryMode);
        isLoginMode = isRecoveryMode ? true : Boolean(loginMode);
        selectedRole = role === "VETERINARIAN" ? "VETERINARIAN" : "TUTOR";
        lastTrigger = trigger || openBtn;
        let mismatchNotice = initialMessage || "";
        let noticeSuccess = Boolean(initialMessageSuccess);
        if (!isRecoveryMode) {
            try {
                const me = await fetch("/api/auth/me", {
                    credentials: "include"
                });
                if (me.ok) {
                    const user = await me.json();
                    const roles = Array.isArray(user?.roles) ? user.roles : [];
                    if (roles.includes(selectedRole)) {
                        window.location.assign(resolveDestinationForUser(user, selectedRole));
                        return;
                    }
                    mismatchNotice = selectedRole === "VETERINARIAN"
                        ? "Você está conectado em uma conta apenas de Tutor. Para acessar o Portal do Veterinário, entre com uma conta de Veterinário."
                        : "Você está conectado em uma conta apenas de Veterinário. Para acessar a Área do Tutor, entre com uma conta de Tutor.";
                    noticeSuccess = false;
                }
            } catch {
                // Opens modal if unauthenticated
            }
        }
        setModalMessage(mismatchNotice, { isSuccess: noticeSuccess });
        if (emailForm) {
            emailForm.hidden = isRecoveryMode || !showEmailForm;
        }
        syncLabels();
        modal.hidden = false;
        backdrop.hidden = false;
        document.body.classList.add("drawer-open");
        if (isRecoveryMode && forgotEmailInput) {
            forgotEmailInput.focus();
        } else if (showEmailForm) {
            document.querySelector("#auth-email")?.focus();
        } else {
            closeBtn?.focus();
        }
    };

    const closeModal = () => {
        if (modal.hidden) return;
        isRecoveryMode = false;
        modal.hidden = true;
        backdrop.hidden = true;
        document.body.classList.remove("drawer-open");
        lastTrigger?.focus();
    };

    openBtn?.addEventListener("click", () => openModal({ role: "TUTOR", trigger: openBtn, loginMode: false }));
    openLoginBtn?.addEventListener("click", () => openModal({ role: "TUTOR", trigger: openLoginBtn, loginMode: true }));
    closeBtn?.addEventListener("click", closeModal);
    backdrop?.addEventListener("click", closeModal);

    document.addEventListener("keydown", (event) => {
        if (!modal || modal.hidden) return;
        if (event.key === "Escape") {
            event.preventDefault();
            closeModal();
            return;
        }
        trapFocusInContainer(event, modal);
    });

    roleButtons.forEach((btn) => {
        btn.addEventListener("click", () => {
            selectedRole = btn.dataset.authRole === "VETERINARIAN" ? "VETERINARIAN" : "TUTOR";
            setModalMessage("");
            syncLabels();
        });
    });

    toggleModeBtn?.addEventListener("click", () => {
        isRecoveryMode = false;
        isLoginMode = !isLoginMode;
        setModalMessage("");
        syncLabels();
    });

    openForgotBtn?.addEventListener("click", () => {
        isRecoveryMode = true;
        setModalMessage("");
        const currentEmail = document.querySelector("#auth-email")?.value?.trim() || "";
        if (forgotEmailInput && currentEmail && !forgotEmailInput.value) {
            forgotEmailInput.value = currentEmail;
        }
        syncLabels();
        forgotEmailInput?.focus();
    });

    backToLoginBtn?.addEventListener("click", () => {
        isRecoveryMode = false;
        isLoginMode = true;
        setModalMessage("");
        if (emailForm) emailForm.hidden = false;
        syncLabels();
        document.querySelector("#auth-email")?.focus();
    });

    forgotForm?.addEventListener("submit", async (e) => {
        e.preventDefault();
        setModalMessage("");

        const email = forgotEmailInput?.value?.trim() || "";
        if (!email) {
            setModalMessage(i18n.t("auth.recovery.invalidEmail"));
            forgotEmailInput?.focus();
            return;
        }

        const originalLabel = submitForgotBtn?.textContent || i18n.t("auth.recovery.submit");
        if (submitForgotBtn) {
            submitForgotBtn.disabled = true;
            submitForgotBtn.textContent = i18n.t("auth.recovery.submitting");
        }

        try {
            const res = await fetch("/api/auth/password/forgot", {
                method: "POST",
                headers: {
                    "Content-Type": "application/json",
                    "X-BuscaVet-Client": "web"
                },
                credentials: "include",
                body: JSON.stringify({ email })
            });

            const rawText = await res.text();
            let data = {};
            if (rawText) {
                try {
                    data = JSON.parse(rawText);
                } catch {
                    data = { message: rawText };
                }
            }

            if (res.status === 429) {
                setModalMessage(data.message || i18n.t("auth.recovery.rateLimited"));
                return;
            }
            if (!res.ok) {
                setModalMessage(data.message || i18n.t("auth.recovery.invalidEmail"));
                return;
            }

            setModalMessage(i18n.t("auth.recovery.genericSuccess"), { isSuccess: true });
        } catch {
            setModalMessage(i18n.t("auth.connectionError"));
        } finally {
            if (submitForgotBtn) {
                submitForgotBtn.disabled = false;
                submitForgotBtn.textContent = originalLabel;
            }
        }
    });

    openEmailBtn?.addEventListener("click", () => {
        emailForm.hidden = !emailForm.hidden;
        if (!emailForm.hidden) {
            const targetInput = isLoginMode
                ? document.querySelector("#auth-email")
                : document.querySelector("#auth-fullname");
            targetInput?.focus();
        }
    });

    modal?.querySelectorAll(".auth-provider-btn[data-provider]").forEach((btn) => {
        btn.addEventListener("click", () => {
            const provider = btn.dataset.provider;
            document.cookie = `BUSCAVET_OIDC_ROLE=${encodeURIComponent(selectedRole)}; Path=/; Max-Age=600; SameSite=Lax`;
            window.location.assign(`/api/auth/oidc/${provider}/start?role=${encodeURIComponent(selectedRole)}`);
        });
    });

    emailForm?.addEventListener("submit", async (e) => {
        e.preventDefault();
        setModalMessage("");

        const email = document.querySelector("#auth-email")?.value?.trim() || "";
        const password = passwordInput?.value || "";
        const fullName = document.querySelector("#auth-fullname")?.value?.trim() || "";
        const phone = document.querySelector("#auth-phone")?.value?.trim() || "";
        const city = document.querySelector("#auth-city")?.value?.trim() || "";
        const privacyNoticeAccepted = Boolean(privacyCheckbox?.checked);
        const marketingConsent = Boolean(marketingCheckbox?.checked);

        if (!isLoginMode && selectedRole === "TUTOR" && !privacyNoticeAccepted) {
            msgEl.textContent = i18n.t("auth.privacyRequiredError");
            privacyCheckbox?.focus();
            return;
        }

        if (submitEmailBtn) submitEmailBtn.disabled = true;

        try {
            const endpoint = isLoginMode ? "/api/auth/login" : "/api/auth/register";
            const body = isLoginMode
                ? { email, password, role: selectedRole }
                : {
                    fullName,
                    email,
                    password,
                    role: selectedRole,
                    ...(selectedRole === "TUTOR" ? { phone, city, privacyNoticeAccepted, marketingConsent } : {})
                };

            const res = await fetch(endpoint, {
                method: "POST",
                headers: {
                    "Content-Type": "application/json",
                    "X-BuscaVet-Client": "web"
                },
                credentials: "include",
                body: JSON.stringify(body)
            });

            const rawText = await res.text();
            let data = {};
            if (rawText) {
                try {
                    data = JSON.parse(rawText);
                } catch {
                    data = { message: rawText };
                }
            }

            if (!res.ok) {
                msgEl.textContent = data.message || data.error || i18n.t("auth.genericError");
                return;
            }

            const returnedRoles = Array.isArray(data.user?.roles) ? data.user.roles : [];
            if (!returnedRoles.includes(selectedRole)) {
                await fetch("/api/auth/logout", { method: "POST", credentials: "include" }).catch(() => {});
                window.localStorage.removeItem(TOKEN_KEY);
                msgEl.textContent = selectedRole === "VETERINARIAN"
                    ? "Esta conta está cadastrada apenas como Tutor e não tem acesso ao Portal do Veterinário. Selecione 'Sou Tutor' para entrar."
                    : "Esta conta está cadastrada apenas como Veterinário e não tem acesso à Área do Tutor. Selecione 'Sou Veterinário' para entrar.";
                return;
            }

            window.localStorage.removeItem(TOKEN_KEY);
            window.location.assign(selectedRole === "VETERINARIAN" ? "/vet-home.html" : "/user-home.html");
        } catch {
            msgEl.textContent = i18n.t("auth.connectionError");
        } finally {
            if (submitEmailBtn) submitEmailBtn.disabled = false;
        }
    });

    i18n.subscribe(() => syncLabels());
    syncLabels();

    // Atualiza botão do cabeçalho caso o usuário já esteja autenticado
    fetch("/api/auth/me", { credentials: "include" })
        .then((res) => (res.ok ? res.json() : null))
        .then((user) => {
            if (!user || !openBtn) return;
            if (openLoginBtn) openLoginBtn.hidden = true;
            const labelSpan = openBtn.querySelector("span:last-child");
            if (!labelSpan) return;
            const roles = Array.isArray(user.roles) ? user.roles : [];
            labelSpan.textContent = roles.includes("TUTOR") && !roles.includes("VETERINARIAN")
                ? i18n.t("menu.tutorHome")
                : "Vet Home";
        })
        .catch(() => {});

    const handleUrlAuthTriggers = () => {
        const params = new URLSearchParams(window.location.search);
        if (params.get("openRecovery") === "1") {
            openModal({ role: "TUTOR", loginMode: true, recoveryMode: true });
        } else if (params.get("openLogin") === "1") {
            const requestedRole = params.get("role") === "VETERINARIAN" ? "VETERINARIAN" : "TUTOR";
            const isResetDone = params.get("passwordReset") === "1";
            const initialMessage = isResetDone ? i18n.t("auth.recovery.resetDoneNotice") : "";
            openModal({
                role: requestedRole,
                loginMode: true,
                showEmailForm: true,
                initialMessage,
                initialMessageSuccess: isResetDone
            });
        } else if (params.get("authRequired") === "1" || params.get("authError")) {
            const requestedRole = params.get("role") === "VETERINARIAN" ? "VETERINARIAN" : "TUTOR";
            let initialMessage = "";
            if (params.get("authError") === "role_mismatch") {
                initialMessage = requestedRole === "VETERINARIAN"
                    ? "Esta conta está cadastrada apenas como Tutor e não tem acesso ao Portal do Veterinário. Selecione 'Sou Tutor' para entrar."
                    : "Esta conta está cadastrada apenas como Veterinário e não tem acesso à Área do Tutor. Selecione 'Sou Veterinário' para entrar.";
            } else if (params.get("authError") === "oidc_account_conflict") {
                initialMessage = i18n.t("auth.oidcConflictError");
            } else if (params.get("authError")) {
                initialMessage = i18n.t("auth.oidcGenericError");
            }
            openModal({ role: requestedRole, loginMode: params.get("authError") === "role_mismatch", initialMessage });
        }
    };

    return { openModal, handleUrlAuthTriggers };
}

settingsDrawer = new SettingsDrawerView({
    root: document.querySelector("#settings-drawer"),
    backdrop: document.querySelector("#settings-backdrop"),
    preferences,
    i18n,
    onBeforeOpen: () => closeOtherDrawers(settingsDrawer),
    onVisibilityChange: () => map.invalidateSize()
});

let authModalController;

leftMenu = new LeftMenuDrawerView({
    root: document.querySelector("#left-menu-drawer"),
    backdrop: document.querySelector("#left-drawer-backdrop"),
    openButton: document.querySelector("#open-left-menu"),
    i18n,
    onBeforeOpen: () => closeOtherDrawers(leftMenu),
    onOpenSettings: (trigger) => settingsDrawer.open(trigger),
    onAction: (action) => {
        if (action === "tutor") {
            authModalController?.openModal({ role: "TUTOR", trigger: document.querySelector("#open-left-menu") });
            return true;
        }
        if (action === "profile") {
            authModalController?.openModal({ role: "VETERINARIAN", trigger: document.querySelector("#open-left-menu") });
            return true;
        }
        if (action === "scroll-map") {
            leftMenu?.close({ restoreFocus: false });
            document.querySelector("#map-section")?.scrollIntoView({
                behavior: preferences.get("reducedMotion") ? "auto" : "smooth"
            });
            return true;
        }
        if (action === "scroll-about") {
            leftMenu?.close({ restoreFocus: false });
            document.querySelector("#about-section")?.scrollIntoView({
                behavior: preferences.get("reducedMotion") ? "auto" : "smooth"
            });
            return true;
        }
        return false;
    },
    onVisibilityChange: () => map.invalidateSize()
});

filterDrawer = new EstablishmentFilterView({
    panel: document.querySelector("#filter-panel"),
    backdrop: document.querySelector("#filter-backdrop"),
    openButton: document.querySelector("#open-filters"),
    badge: document.querySelector("#filter-count-badge"),
    onBeforeOpen: () => closeOtherDrawers(filterDrawer),
    onApply: (filters) => {
        const radiusChanged = filters.radiusKm !== store.state.filters.radiusKm;
        store.setState({ filters });
        const anchor = store.state.location ?? map.getCenterCoordinates();
        if (radiusChanged) {
            map.fitRadius(anchor, filters.radiusKm);
        }
        loadNearby(anchor);
    }
});

new SearchBarView({
    form: document.querySelector("#search-form"),
    input: document.querySelector("#location-search"),
    button: document.querySelector("#search-button"),
    status: mapMessage,
    geocodingService: new GeocodingService(i18n),
    i18n,
    onLocationFound: async (location) => {
        map.fitRadius(location, store.state.filters.radiusKm);
        const loaded = await loadNearby(location);
        if (!loaded) throw new Error(i18n.t("search.loadFailed"));
    }
});

authModalController = initAuthModal();
locateButton.addEventListener("click", () => locateAndLoad({ returningToUser: true }));

// CTAs da Home Pública (Área para tutores, Área para veterinários e Rodapé)
document.querySelectorAll("[data-open-auth-role]").forEach((btn) => {
    btn.addEventListener("click", () => {
        const role = btn.dataset.openAuthRole === "VETERINARIAN" ? "VETERINARIAN" : "TUTOR";
        const loginMode = btn.dataset.openAuthMode === "login";
        authModalController?.openModal({ role, loginMode, trigger: btn });
    });
});

// Ano dinâmico no rodapé
const footerYearEl = document.querySelector("#footer-current-year");
if (footerYearEl) {
    footerYearEl.textContent = String(new Date().getFullYear());
}

(async () => {
    await i18n.init(preferences.get("language"));
    authModalController?.handleUrlAuthTriggers();
    locateAndLoad();
})();
