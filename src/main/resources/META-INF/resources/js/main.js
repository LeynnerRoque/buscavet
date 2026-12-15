import { VeterinarianApiService } from "./services/VeterinarianApiService.js";
import { EstablishmentApiService } from "./services/EstablishmentApiService.js";
import { GeocodingService } from "./services/GeocodingService.js";
import { UserPreferencesService } from "./services/UserPreferencesService.js";
import { I18nService } from "./i18n/I18nService.js";
import { VeterinarianStore } from "./state/VeterinarianStore.js";
import { MapView } from "./map/MapView.js";
import { VeterinarianProfileView } from "./ui/VeterinarianProfileView.js";
import { VetDrawerMenuView } from "./ui/VetDrawerMenuView.js";
import { LeftMenuDrawerView } from "./ui/LeftMenuDrawerView.js";
import { SearchBarView } from "./ui/SearchBarView.js";
import { EstablishmentFilterView } from "./ui/EstablishmentFilterView.js";
import { SettingsDrawerView } from "./ui/settings/SettingsDrawerView.js";

const CALIBRATED_LOCATION_KEY = "buscavet:calibrated-location";
const TOKEN_KEY = "buscavet:auth-token";

const preferences = new UserPreferencesService();
const i18n = new I18nService();

const vetApi = new VeterinarianApiService();
const establishmentApi = new EstablishmentApiService();
const store = new VeterinarianStore();

const mapMessage = document.querySelector("#map-message");
const resultsCaption = document.querySelector("#results-caption");
const locateButton = document.querySelector("#locate-button");
const searchInput = document.querySelector("#location-search");
const clinicsFilterBtn = document.querySelector("#filter-profile-clinics");
const vetsFilterBtn = document.querySelector("#filter-profile-vets");
const heroTitlePrefix = document.querySelector("#hero-title-prefix");
const legendEntityLabel = document.querySelector("#legend-entity-label");

let leftMenu;
let settingsDrawer;
let filterDrawer;
let vetDrawer;
let activeAbortController = null;
let pendingSyncTimer = null;
let lastRenderedKey = null;
let lastUserLocation = null;
let navigationEpoch = 0;
let lastStatusContext = null;

// "CLINICS" habilitado por padrão; "VETS" quando alternado para veterinários
let activeProfileType = "CLINICS";
let allVeterinariansCache = [];

function getVisibleItemsForMap(state = store.state) {
    if (activeProfileType === "VETS") {
        const sourceVets = state.veterinarians.length > 0 ? state.veterinarians : allVeterinariansCache;
        return {
            establishments: [],
            veterinarians: sourceVets
        };
    }
    return {
        establishments: state.establishments,
        veterinarians: []
    };
}

function syncProfileFilterButtonsUI() {
    const isVets = activeProfileType === "VETS";

    if (clinicsFilterBtn) {
        clinicsFilterBtn.classList.toggle("is-active", !isVets);
        clinicsFilterBtn.setAttribute("aria-pressed", String(!isVets));
    }
    if (vetsFilterBtn) {
        vetsFilterBtn.classList.toggle("is-active", isVets);
        vetsFilterBtn.setAttribute("aria-pressed", String(isVets));
    }
    if (heroTitlePrefix) {
        heroTitlePrefix.textContent = isVets ? "Veterinários" : "Clínicas veterinárias";
    }
    if (legendEntityLabel) {
        legendEntityLabel.textContent = isVets ? "Veterinários" : "Estabelecimentos";
    }
}

async function fetchVeterinariansFromApi(signal) {
    try {
        const list = typeof vetApi.findAll === "function"
            ? await vetApi.findAll({ signal })
            : typeof vetApi.list === "function"
                ? await vetApi.list({ signal })
                : [];
        if (Array.isArray(list)) {
            allVeterinariansCache = list;
            return list;
        }
    } catch (error) {
        if (error?.name === "AbortError") throw error;
    }
    return allVeterinariansCache;
}

function closeOtherDrawers(except = null) {
    if (except !== leftMenu) leftMenu?.close({ restoreFocus: false });
    if (except !== settingsDrawer) settingsDrawer?.close({ restoreFocus: false });
    if (except !== filterDrawer) filterDrawer?.close({ restoreFocus: false });
    if (except !== vetDrawer) vetDrawer?.close({ restoreFocus: false });
}

const map = new MapView(document.querySelector("#map"), {
    preferences,
    i18n,
    onEstablishmentSelected: (establishment) => selectEstablishment(establishment),
    onVeterinarianSelected: (id) => selectVeterinarian(id),
    onMapLocationSelected: (location) => vetDrawer?.onMapLocationSelected(location),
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
        mapMessage.textContent = activeProfileType === "VETS"
            ? "Nenhum veterinário encontrado nesta região."
            : i18n.t("map.statusEmpty");
        return;
    }
    mapMessage.textContent = isFallbackLocation
        ? i18n.t("map.statusFallback")
        : i18n.t("map.statusShowing");
}

store.subscribe((state) => {
    const visible = getVisibleItemsForMap(state);
    const renderKey = `${activeProfileType}|${visible.establishments.length}:${visible.establishments.map((e) => e.id).join(",")}|${visible.veterinarians.map((v) => v.id).join(",")}|${state.selectedItem?.type ?? ""}:${state.selectedItem?.data?.id ?? ""}`;
    if (renderKey !== lastRenderedKey) {
        map.setItems(visible.establishments, visible.veterinarians, state.selectedItem);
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
    syncProfileFilterButtonsUI();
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
        if (activeProfileType === "VETS") {
            const vets = await fetchVeterinariansFromApi(signal);
            if (signal.aborted) return false;
            store.setState({ veterinarians: vets, loading: false, syncState: "ready" });
            updateStatusMessage(vets.length, "ready", isFallback);
            return true;
        }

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
        if (activeProfileType === "VETS") {
            const vets = await fetchVeterinariansFromApi(signal);
            if (signal.aborted) return;
            store.setState({ veterinarians: vets, loading: false, syncState: "ready" });
            updateStatusMessage(vets.length, "ready");
            return;
        }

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

async function switchProfileType(nextType) {
    if (activeProfileType === nextType) return;
    activeProfileType = nextType;
    store.setState({ selectedItem: null, error: null });
    syncProfileFilterButtonsUI();
    lastRenderedKey = null;

    const anchor = store.state.location ?? lastUserLocation ?? map.getCenterCoordinates();
    await loadNearby(anchor, { isFallback: Boolean(anchor?.isFallback) });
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

async function selectVeterinarian(id) {
    try {
        const veterinarian = await vetApi.findById(id);
        store.setState({ selectedItem: { type: "veterinarian", data: veterinarian } });
    } catch (error) {
        store.setState({ error: error.message });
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
    const closeBtn = document.querySelector("#close-auth-modal");
    const toggleModeBtn = document.querySelector("#toggle-auth-mode");
    const titleEl = document.querySelector("#auth-modal-title");
    const switchPrefixEl = document.querySelector("#auth-switch-prefix");
    const openEmailBtn = document.querySelector("#open-email-auth-form");
    const emailForm = document.querySelector("#email-auth-form");
    const nameGroup = document.querySelector("#email-name-group");
    const submitEmailBtn = document.querySelector("#submit-email-auth");
    const msgEl = document.querySelector("#auth-modal-message");

    let isLoginMode = false;

    const getAuthHeaders = () => {
        const token = window.localStorage.getItem(TOKEN_KEY);
        return token ? { Authorization: `Bearer ${token}` } : {};
    };

    const syncLabels = () => {
        titleEl.textContent = isLoginMode
            ? "Entre na sua conta profissional BuscaVet"
            : "Crie sua conta profissional no BuscaVet";
        switchPrefixEl.textContent = isLoginMode ? "Ainda não tem uma conta?" : "Já tem uma conta?";
        toggleModeBtn.textContent = isLoginMode ? "Cadastre-se" : "Entrar";
        nameGroup.hidden = isLoginMode;
        submitEmailBtn.textContent = isLoginMode ? "Entrar e ir para Vet Home" : "Criar conta e ir para Vet Home";

        const verb = isLoginMode ? "Entrar com" : "Continuar com";
        modal.querySelector('[data-provider-label="google"]').textContent = `${verb} Google`;
        modal.querySelector('[data-provider-label="microsoft"]').textContent = `${verb} Microsoft`;
        modal.querySelector('[data-provider-label="email"]').textContent = `${verb} e-mail`;
    };

    const openModal = async () => {
        try {
            const me = await fetch("/api/auth/me", {
                headers: getAuthHeaders(),
                credentials: "include"
            });
            if (me.ok) {
                window.location.assign("/vet-home.html");
                return;
            }
        } catch {
            // Opens modal if unauthenticated
        }
        msgEl.textContent = "";
        modal.hidden = false;
        backdrop.hidden = false;
        document.body.classList.add("drawer-open");
    };

    const closeModal = () => {
        modal.hidden = true;
        backdrop.hidden = true;
        document.body.classList.remove("drawer-open");
    };

    openBtn?.addEventListener("click", openModal);
    closeBtn?.addEventListener("click", closeModal);
    backdrop?.addEventListener("click", closeModal);

    toggleModeBtn?.addEventListener("click", () => {
        isLoginMode = !isLoginMode;
        msgEl.textContent = "";
        syncLabels();
    });

    openEmailBtn?.addEventListener("click", () => {
        emailForm.hidden = !emailForm.hidden;
        if (!emailForm.hidden) {
            document.querySelector("#auth-email")?.focus();
        }
    });

    modal?.querySelectorAll(".auth-provider-btn[data-provider]").forEach((btn) => {
        btn.addEventListener("click", () => {
            const provider = btn.dataset.provider;
            window.location.assign(`/api/auth/oidc/${provider}/start`);
        });
    });

    emailForm?.addEventListener("submit", async (e) => {
        e.preventDefault();
        msgEl.textContent = "";
        if (submitEmailBtn) submitEmailBtn.disabled = true;

        try {
            const email = document.querySelector("#auth-email")?.value?.trim() || "";
            const password = document.querySelector("#auth-password")?.value || "";
            const fullName = document.querySelector("#auth-fullname")?.value?.trim() || "";

            const endpoint = isLoginMode ? "/api/auth/login" : "/api/auth/register";
            const body = isLoginMode ? { email, password } : { fullName, email, password };

            const res = await fetch(endpoint, {
                method: "POST",
                headers: { "Content-Type": "application/json" },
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
                msgEl.textContent = data.message || data.error || `Falha na autenticação (HTTP ${res.status}).`;
                return;
            }

            if (data.token) {
                window.localStorage.setItem(TOKEN_KEY, data.token);
            }
            window.location.assign("/vet-home.html");
        } catch {
            msgEl.textContent = "Erro de conexão ao autenticar. Tente novamente.";
        } finally {
            if (submitEmailBtn) submitEmailBtn.disabled = false;
        }
    });

    syncLabels();

    const params = new URLSearchParams(window.location.search);
    if (params.get("authRequired") === "1" || params.get("authError")) {
        if (params.get("authError")) {
            msgEl.textContent = "Não foi possível concluir o login social. Tente novamente ou use e-mail e senha.";
        }
        openModal();
    }
}

settingsDrawer = new SettingsDrawerView({
    root: document.querySelector("#settings-drawer"),
    backdrop: document.querySelector("#settings-backdrop"),
    preferences,
    i18n,
    onBeforeOpen: () => closeOtherDrawers(settingsDrawer),
    onVisibilityChange: () => map.invalidateSize()
});

leftMenu = new LeftMenuDrawerView({
    root: document.querySelector("#left-menu-drawer"),
    backdrop: document.querySelector("#left-drawer-backdrop"),
    openButton: document.querySelector("#open-left-menu"),
    i18n,
    onBeforeOpen: () => closeOtherDrawers(leftMenu),
    onOpenSettings: (trigger) => settingsDrawer.open(trigger),
    onAction: (action) => {
        if (action === "profile") {
            document.querySelector("#open-auth-modal")?.click();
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

vetDrawer = new VetDrawerMenuView({
    root: document.querySelector("#vet-drawer"),
    backdrop: document.querySelector("#drawer-backdrop"),
    openButton: document.querySelector("#open-drawer"),
    api: vetApi,
    map,
    i18n,
    onBeforeOpen: () => closeOtherDrawers(vetDrawer),
    onCreated: async (created) => {
        map.clearSelectionLocation();
        map.centerOn({ latitude: created.latitude, longitude: created.longitude }, 15);
        const existingVets = store.state.veterinarians.filter((v) => v.id !== created.id);
        allVeterinariansCache = [...existingVets, created];
        store.setState({
            veterinarians: allVeterinariansCache,
            selectedItem: { type: "veterinarian", data: created }
        });
        mapMessage.textContent = i18n.t("map.vetCreated");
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

clinicsFilterBtn?.addEventListener("click", () => switchProfileType("CLINICS"));
vetsFilterBtn?.addEventListener("click", () => switchProfileType("VETS"));

syncProfileFilterButtonsUI();
initAuthModal();
locateButton.addEventListener("click", () => locateAndLoad({ returningToUser: true }));

(async () => {
    await i18n.init(preferences.get("language"));
    locateAndLoad();
})();
