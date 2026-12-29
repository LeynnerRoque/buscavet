import { EstablishmentApiService } from "./services/EstablishmentApiService.js";
import { VeterinarianApiService } from "./services/VeterinarianApiService.js";
import { TutorApiService } from "./services/TutorApiService.js";
import { CareApiService } from "./services/CareApiService.js";
import { GeocodingService } from "./services/GeocodingService.js";
import { UserPreferencesService } from "./services/UserPreferencesService.js";
import { I18nService } from "./i18n/I18nService.js?v=20261222-chat3";
import { VeterinarianStore } from "./state/VeterinarianStore.js";
import { MapView } from "./map/MapView.js";
import { VeterinarianProfileView } from "./ui/VeterinarianProfileView.js";
import { LeftMenuDrawerView } from "./ui/LeftMenuDrawerView.js";
import { SearchBarView } from "./ui/SearchBarView.js";
import { EstablishmentFilterView } from "./ui/EstablishmentFilterView.js";
import { SettingsDrawerView } from "./ui/settings/SettingsDrawerView.js";
import { PetManagerView } from "./ui/PetManagerView.js";
import { TutorProfileFormView } from "./ui/TutorProfileFormView.js";
import { ServiceRequestWizardView } from "./ui/ServiceRequestWizardView.js";
import { AppointmentDetailDrawerView } from "./ui/AppointmentDetailDrawerView.js";
import { FloatingChatBubbleView } from "./ui/FloatingChatBubbleView.js";
import { NotificationBellView } from "./ui/NotificationBellView.js";
import { createIcon } from "./ui/Icons.js";
import { createInlineRatingBadge, createReputationSummaryCard } from "./ui/StarRatingComponent.js";
import { formatBrl } from "./ui/CarePricingHelpers.js";
import { VetCalendarView } from "./ui/VetCalendarView.js";
import { formatDeclineCountdown } from "./ui/AppointmentCalendarHelpers.js";

const CALIBRATED_LOCATION_KEY = "buscavet:calibrated-location";

const preferences = new UserPreferencesService();
const i18n = new I18nService();
const tutorApi = new TutorApiService();
const careApi = new CareApiService();
const establishmentApi = new EstablishmentApiService();
const vetApi = new VeterinarianApiService();
const store = new VeterinarianStore();

const welcomeTitle = document.querySelector("#tutor-welcome-title");
const headerAvatarEl = document.querySelector("#tutor-header-avatar");
const sessionUserEl = document.querySelector("#tutor-session-user");
const metricPetsTotal = document.querySelector("#metric-pets-total");
const metricTutorCity = document.querySelector("#metric-tutor-city");
const metricMapResults = document.querySelector("#metric-map-results");
const petsCountBadge = document.querySelector("#pets-count-badge");
const activePetSelect = document.querySelector("#active-pet-select");
const resultsListEl = document.querySelector("#user-results-list");
const resultsCountEl = document.querySelector("#user-results-count");
const mapMessage = document.querySelector("#map-message");
const resultsCaption = document.querySelector("#results-caption");
const locateButton = document.querySelector("#locate-button");
const searchInput = document.querySelector("#location-search");
const clinicsFilterBtn = document.querySelector("#filter-profile-clinics");
const vetsFilterBtn = document.querySelector("#filter-profile-vets");
const heroTitlePrefix = document.querySelector("#hero-title-prefix");
const legendEntityLabel = document.querySelector("#legend-entity-label");
const switchToVetHomeLink = document.querySelector("#switch-to-vet-home");
const menuVetPortalItem = document.querySelector("#menu-vet-portal-item");
const vetSearchFiltersBar = document.querySelector("#vet-search-filters");
const vetSpecialtyFilter = document.querySelector("#vet-specialty-filter");
const vetModalityFilter = document.querySelector("#vet-modality-filter");
const tutorCareListEl = document.querySelector("#tutor-care-list");
const tutorReviewsSummaryEl = document.querySelector("#tutor-reviews-summary");
const careCountBadge = document.querySelector("#care-count-badge");
const menuCareBadge = document.querySelector("#menu-care-badge");

let currentUser = null;
let currentTutorProfile = null;
let activeProfileType = "CLINICS";
let activeCareBucket = "pending";
let allVeterinariansCache = [];
let activeAbortController = null;
let lastRenderedKey = null;
let lastUserLocation = null;
let navigationEpoch = 0;
let lastStatusContext = null;

let leftMenu;
let settingsDrawer;
let filterDrawer;
let petManager;
let tutorProfileForm;
let careWizard;
let careDetail;
let tutorCalendar;
let tutorCareViewMode = "list";
let floatingChat;
let notificationBell;
let currentTutorReputation = null;

function closeOtherDrawers(except = null) {
    if (except !== leftMenu) leftMenu?.close({ restoreFocus: false });
    if (except !== settingsDrawer) settingsDrawer?.close({ restoreFocus: false });
    if (except !== filterDrawer) filterDrawer?.close({ restoreFocus: false });
    if (except !== petManager) petManager?.closeDrawer({ restoreFocus: false });
    if (except !== careWizard) careWizard?.close({ restoreFocus: false });
    if (except !== careDetail) careDetail?.close({ restoreFocus: false });
    if (except !== notificationBell) notificationBell?.close({ restoreFocus: false });
}

function getVisibleItemsForMap(state = store.state) {
    if (activeProfileType === "VETS") {
        const sourceVets = state.veterinarians.length > 0 ? state.veterinarians : allVeterinariansCache;
        const specFilter = vetSpecialtyFilter?.value || "";
        const modFilter = vetModalityFilter?.value || "ALL";
        const filtered = sourceVets.filter((v) => {
            if (specFilter) {
                const specs = Array.isArray(v.especialidades)
                    ? v.especialidades.map((s) => (typeof s === "string" ? s : s?.nome || ""))
                    : [];
                if (!specs.some((s) => s.toLowerCase() === specFilter.toLowerCase())) return false;
            }
            if (modFilter === "HOME_VISIT" && !v.homeService) return false;
            return true;
        });
        return { establishments: [], veterinarians: filtered };
    }
    return { establishments: state.establishments, veterinarians: [] };
}

function syncProfileFilterButtonsUI() {
    const isVets = activeProfileType === "VETS";
    clinicsFilterBtn?.classList.toggle("is-active", !isVets);
    clinicsFilterBtn?.setAttribute("aria-pressed", String(!isVets));
    vetsFilterBtn?.classList.toggle("is-active", isVets);
    vetsFilterBtn?.setAttribute("aria-pressed", String(isVets));
    if (vetSearchFiltersBar) vetSearchFiltersBar.hidden = !isVets;
    if (heroTitlePrefix) {
        heroTitlePrefix.textContent = isVets ? i18n.t("tutor.vetsSwitch") : i18n.t("hero.titlePrefix");
    }
    if (legendEntityLabel) {
        legendEntityLabel.textContent = isVets ? i18n.t("tutor.vetsSwitch") : i18n.t("map.legendEstablishments");
    }
}

const map = new MapView(document.querySelector("#map"), {
    preferences,
    i18n,
    onEstablishmentSelected: (establishment) => selectEstablishment(establishment),
    onVeterinarianSelected: (id) => selectVeterinarian(id),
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

profile.setServiceRequestConfig({
    getTutorName: () => currentTutorProfile?.fullName || currentUser?.fullName || "Tutor BuscaVet",
    getPets: () => petManager?.getPets() ?? [],
    getSelectedPetId: () => activePetSelect?.value || "",
    onStartWizard: (vet, triggerEl, opts) => careWizard.open(vet, triggerEl, opts),
    onSubmit: (vetProfileId, payload) => tutorApi.createServiceRequest(vetProfileId, payload)
});

function renderResultsCaption(state) {
    const visible = getVisibleItemsForMap(state);
    const total = visible.establishments.length + visible.veterinarians.length;
    if (metricMapResults) {
        metricMapResults.textContent = i18n.formatNumber(total);
    }
    if (state.loading && total === 0) {
        resultsCaption.textContent = i18n.t("hero.searching");
        return;
    }
    const formatted = i18n.formatNumber(total);
    if (activeProfileType === "VETS") {
        resultsCaption.textContent = total === 1
            ? i18n.t("tutor.vetsFoundSingular", { count: formatted })
            : i18n.t("tutor.vetsFoundPlural", { count: formatted });
        return;
    }
    resultsCaption.textContent = total === 1
        ? i18n.t("hero.foundSingular", { count: formatted })
        : i18n.t("hero.foundPlural", { count: formatted });
}

function renderResultsList(state) {
    if (!resultsListEl) return;
    const visible = getVisibleItemsForMap(state);
    const items = activeProfileType === "VETS"
        ? visible.veterinarians.map((v) => ({ type: "veterinarian", data: v }))
        : visible.establishments.map((e) => ({ type: "establishment", data: e }));

    const sorted = [...items].sort((a, b) => {
        const da = Number.isFinite(a.data?.distanceKm) ? a.data.distanceKm : Number.POSITIVE_INFINITY;
        const db = Number.isFinite(b.data?.distanceKm) ? b.data.distanceKm : Number.POSITIVE_INFINITY;
        return da - db;
    });

    if (resultsCountEl) {
        resultsCountEl.textContent = i18n.t("tutor.resultsShownCount", {
            shown: i18n.formatNumber(Math.min(sorted.length, 18)),
            total: i18n.formatNumber(sorted.length)
        });
    }

    resultsListEl.replaceChildren();

    if (sorted.length === 0) {
        const empty = document.createElement("p");
        empty.className = "map-caption";
        empty.textContent = activeProfileType === "VETS"
            ? i18n.t("tutor.emptyVets")
            : i18n.t("map.statusEmpty");
        resultsListEl.append(empty);
        return;
    }

    sorted.slice(0, 18).forEach(({ type, data }) => {
        const card = document.createElement("button");
        card.type = "button";
        card.className = "user-result-card";
        if (store.state.selectedItem?.data?.id === data.id && store.state.selectedItem?.type === type) {
            card.classList.add("is-selected");
        }

        const top = document.createElement("div");
        top.className = "user-result-top";
        const nameWrap = document.createElement("div");
        nameWrap.className = "bv-name-with-rating";
        const nameEl = document.createElement("strong");
        nameEl.textContent = type === "establishment" ? (data.name || i18n.t("map.pinDefaultName")) : (data.nome || i18n.t("common.notInformed"));
        nameWrap.append(nameEl);
        if (type === "veterinarian" && data.isPortalProfile) {
            const ratingBadge = createInlineRatingBadge(data.averageRating, data.reviewCount, { i18n, size: 13 });
            if (ratingBadge) nameWrap.append(ratingBadge);
        }
        top.append(nameWrap);

        if (Number.isFinite(data.distanceKm)) {
            const distPill = document.createElement("span");
            distPill.className = "specialty";
            distPill.textContent = i18n.formatDistance(data.distanceKm);
            top.append(distPill);
        }

        const sub = document.createElement("p");
        sub.className = "map-caption";
        if (type === "establishment") {
            const typeLabel = i18n.translateEstablishmentType(data.type, data.typeLabel);
            const loc = [data.address, data.city].filter(Boolean).join(" · ");
            sub.textContent = loc ? `${typeLabel} · ${loc}` : typeLabel;
        } else {
            sub.textContent = [data.crmv, data.cidade].filter(Boolean).join(" · ");
        }

        const badges = document.createElement("div");
        badges.className = "user-result-badges";
        if (data.open24Hours) {
            const b = document.createElement("span");
            b.className = "profile-pill-24h";
            b.textContent = "24H";
            badges.append(b);
        }
        if (data.homeService) {
            const b = document.createElement("span");
            b.className = "specialty";
            b.textContent = i18n.t("tutor.homeService");
            badges.append(b);
        }
        if (data.isPortalProfile) {
            const b = document.createElement("span");
            b.className = "specialty";
            b.textContent = i18n.t("tutor.acceptsRequestBadge");
            badges.append(b);
        }

        card.append(top, sub);
        if (badges.childElementCount > 0) {
            card.append(badges);
        }

        card.addEventListener("click", () => {
            if (Number.isFinite(data.latitude) && Number.isFinite(data.longitude)) {
                map.centerOn({ latitude: data.latitude, longitude: data.longitude }, 15);
            }
            if (type === "establishment") {
                selectEstablishment(data);
            } else {
                selectVeterinarian(data.id);
            }
            document.querySelector("#map-section")?.scrollIntoView({ behavior: preferences.get("reducedMotion") ? "auto" : "smooth", block: "nearest" });
        });

        resultsListEl.append(card);
    });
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
            ? i18n.t("tutor.emptyVets")
            : i18n.t("map.statusEmpty");
        return;
    }
    mapMessage.textContent = isFallbackLocation
        ? i18n.t("map.statusFallback")
        : i18n.t("map.statusShowing");
}

async function fetchVeterinariansMerged(location, radiusKm, signal) {
    const merged = [];
    const seenCrmv = new Set();

    try {
        const portalProfiles = await tutorApi.findPublicVetProfiles(location, radiusKm, { signal });
        if (Array.isArray(portalProfiles)) {
            portalProfiles.forEach((p) => {
                merged.push({ ...p, isPortalProfile: true, id: `portal:${p.id}`, rawPortalId: p.id });
                if (p.crmv) seenCrmv.add(p.crmv.toLowerCase());
            });
        }
    } catch (error) {
        if (error?.name === "AbortError") throw error;
    }

    try {
        const legacyVets = location
            ? await vetApi.findNearby(location, radiusKm || 30)
            : [];
        if (Array.isArray(legacyVets)) {
            legacyVets.forEach((v) => {
                if (!v.crmv || !seenCrmv.has(v.crmv.toLowerCase())) {
                    merged.push({ ...v, isPortalProfile: false });
                }
            });
        }
    } catch (error) {
        if (error?.name === "AbortError") throw error;
    }

    allVeterinariansCache = merged;
    syncVetSpecialtyFilterOptions(merged);
    return merged;
}

function syncVetSpecialtyFilterOptions(vets) {
    if (!vetSpecialtyFilter) return;
    const currentVal = vetSpecialtyFilter.value || "";
    const existing = new Map();
    [...vetSpecialtyFilter.options].forEach((opt) => {
        if (opt.value) existing.set(opt.value.toLowerCase(), opt.value);
    });
    (Array.isArray(vets) ? vets : []).forEach((v) => {
        const specs = Array.isArray(v.especialidades) ? v.especialidades : [];
        specs.forEach((raw) => {
            const name = (typeof raw === "string" ? raw : raw?.nome || "").trim();
            if (!name) return;
            const key = name.toLowerCase();
            if (!existing.has(key)) {
                existing.set(key, name);
                const opt = document.createElement("option");
                opt.value = name;
                opt.textContent = name;
                vetSpecialtyFilter.append(opt);
            }
        });
    });
    if (currentVal && [...vetSpecialtyFilter.options].some((o) => o.value === currentVal)) {
        vetSpecialtyFilter.value = currentVal;
    }
}

function nextRequestSignal() {
    navigationEpoch += 1;
    if (activeAbortController) activeAbortController.abort();
    activeAbortController = new AbortController();
    return activeAbortController.signal;
}

async function loadNearby(location, { isFallback = false } = {}) {
    const signal = nextRequestSignal();
    const { filters } = store.state;
    store.setState({ loading: true, error: null, location });

    try {
        if (activeProfileType === "VETS") {
            const vets = await fetchVeterinariansMerged(location, filters.radiusKm, signal);
            if (signal.aborted) return false;
            store.setState({ veterinarians: vets, loading: false, syncState: "ready" });
            updateStatusMessage(vets.length, "ready", isFallback);
            return true;
        }

        const { items, syncState } = await establishmentApi.findNearby(location, filters, {
            autoDiscover: false,
            signal
        });
        if (signal.aborted) return false;
        store.setState({ establishments: items, loading: false, syncState });
        updateStatusMessage(items.length, syncState, isFallback);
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
            const vets = await fetchVeterinariansMerged(reference, null, signal);
            if (signal.aborted) return;
            store.setState({ veterinarians: vets, loading: false, syncState: "ready" });
            updateStatusMessage(vets.length, "ready");
            return;
        }

        const { items, syncState } = await establishmentApi.findByBounds(bounds, reference, filters, {
            autoDiscover: false,
            signal
        });
        if (signal.aborted) return;
        store.setState({ establishments: items, loading: false, syncState });
        updateStatusMessage(items.length, syncState);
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
        // Keep already loaded data
    }
}

async function selectVeterinarian(id) {
    const match = allVeterinariansCache.find((v) => String(v.id) === String(id));
    if (match?.isPortalProfile) {
        const rawId = match.rawPortalId ?? String(id).replace(/^portal:/, "");
        try {
            const fresh = await tutorApi.findPublicVetProfileById(rawId, store.state.location);
            store.setState({
                selectedItem: {
                    type: "veterinarian",
                    data: { ...fresh, isPortalProfile: true, id: fresh.id }
                }
            });
            return;
        } catch {
            store.setState({ selectedItem: { type: "veterinarian", data: { ...match, id: rawId } } });
            return;
        }
    }
    try {
        const veterinarian = await vetApi.findById(id);
        store.setState({ selectedItem: { type: "veterinarian", data: { ...veterinarian, isPortalProfile: false } } });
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
        map.setUserLocation(saved, { zoom: targetZoom });
        await loadNearby(saved);
        locateButton.disabled = false;
        return;
    }

    const location = await map.locateUser();
    lastUserLocation = location;
    map.setUserLocation(location, { zoom: targetZoom });
    await loadNearby(location, { isFallback: location.isFallback });
    locateButton.disabled = false;
}

function syncActivePetSelector(pets) {
    if (!activePetSelect) return;
    const previous = activePetSelect.value;
    activePetSelect.replaceChildren();

    const allOpt = document.createElement("option");
    allOpt.value = "";
    allOpt.textContent = pets.length > 0
        ? i18n.t("tutor.activePetAll")
        : i18n.t("tutor.activePetNoneYet");
    activePetSelect.append(allOpt);

    pets.forEach((pet) => {
        const opt = document.createElement("option");
        opt.value = String(pet.id);
        opt.textContent = `${pet.name} (${i18n.t(`pets.species.${pet.species}`)})`;
        activePetSelect.append(opt);
    });

    if (previous && pets.some((p) => String(p.id) === previous)) {
        activePetSelect.value = previous;
    }
}

function syncTutorHeader(profileData, petsCount) {
    const fullName = (profileData?.fullName || currentUser?.fullName || "").trim();
    const firstName = fullName.split(/\s+/)[0];
    if (welcomeTitle) {
        welcomeTitle.textContent = firstName
            ? i18n.t("tutor.welcomeNamed", { name: firstName })
            : i18n.t("tutor.welcomeDefault");
    }
    if (headerAvatarEl) {
        headerAvatarEl.replaceChildren();
        if (profileData?.photoUrl) {
            const img = document.createElement("img");
            img.src = profileData.photoUrl;
            img.alt = fullName || "Tutor";
            headerAvatarEl.append(img);
        } else {
            const initials = fullName
                .split(/\s+/)
                .filter(Boolean)
                .slice(0, 2)
                .map((part) => part[0])
                .join("")
                .toUpperCase() || "BV";
            headerAvatarEl.textContent = initials;
        }
    }
    if (sessionUserEl && currentUser) {
        sessionUserEl.textContent = `${profileData?.fullName || currentUser.fullName} (${currentUser.email})`;
    }
    if (metricTutorCity) {
        metricTutorCity.textContent = profileData?.city || "—";
    }
    if (metricPetsTotal) {
        metricPetsTotal.textContent = String(petsCount);
    }
    if (petsCountBadge) {
        petsCountBadge.textContent = String(petsCount);
    }
    syncTutorHeaderRating();
}

function syncTutorHeaderRating() {
    const slot = document.querySelector("#tutor-header-rating");
    if (!slot) return;
    slot.replaceChildren();
    const badge = createInlineRatingBadge(
        currentTutorReputation?.averageRating,
        currentTutorReputation?.reviewCount,
        { i18n, size: 14 }
    );
    if (badge) slot.append(badge);
}

function activateTab(tabName) {
    document.querySelectorAll(".vet-tab").forEach((btn) => {
        const active = btn.dataset.tab === tabName;
        btn.classList.toggle("is-active", active);
        btn.setAttribute("aria-selected", String(active));
    });
    const mapping = {
        search: "tab-search",
        care: "tab-care",
        pets: "tab-pets",
        profile: "tab-tutor-profile"
    };
    Object.entries(mapping).forEach(([key, panelId]) => {
        const panel = document.getElementById(panelId);
        if (!panel) return;
        const active = key === tabName;
        panel.hidden = !active;
        panel.classList.toggle("is-active", active);
    });
    if (tabName === "search") {
        window.setTimeout(() => map.invalidateSize(), 50);
    } else if (tabName === "care") {
        loadTutorCareRequests();
    }
}

async function loadTutorCareRequests() {
    if (!tutorCareListEl) return;
    try {
        const [paged, rep] = await Promise.all([
            careApi.listTutorRequests({ bucket: activeCareBucket, page: 0, size: 30 }),
            careApi.getMyTutorReviews().catch(() => null)
        ]);
        const counters = paged?.counters || {};
        ["pending", "upcoming", "in_progress", "history"].forEach((k) => {
            const el = document.querySelector(`#tutor-bucket-${k}`);
            if (el) el.textContent = String(counters[k] ?? 0);
        });
        const activeTotal = Number(counters.pending || 0) + Number(counters.upcoming || 0) + Number(counters.in_progress || 0);
        if (careCountBadge) careCountBadge.textContent = String(activeTotal);
        if (menuCareBadge) menuCareBadge.textContent = String(activeTotal);

        tutorCareListEl.replaceChildren();
        const items = Array.isArray(paged?.items) ? paged.items : [];
        floatingChat?.setConversations(items);
        if (items.length === 0) {
            const empty = document.createElement("p");
            empty.className = "map-caption";
            empty.textContent = i18n.t("care.emptyBucket");
            tutorCareListEl.append(empty);
        } else {
            items.forEach((req) => {
                const card = document.createElement("article");
                card.className = "request-card";

                const top = document.createElement("div");
                top.className = "request-card-top";
                const titleRow = document.createElement("div");
                titleRow.className = "bv-name-with-rating";
                const title = document.createElement("strong");
                title.textContent = req.vetName || i18n.t("care.vetLabel");
                titleRow.append(title);
                const vetRating = createInlineRatingBadge(req.vetAverageRating, req.vetReviewCount, { i18n, size: 13 });
                if (vetRating) titleRow.append(vetRating);
                const specTag = document.createElement("span");
                specTag.className = "map-caption";
                specTag.textContent = `· ${req.specialty || req.reason}`;
                titleRow.append(specTag);

                const st = document.createElement("span");
                st.className = `request-status status-${String(req.status).toLowerCase()}`;
                st.textContent = i18n.t(`care.status.${req.status}`);
                top.append(titleRow, st);

                const sub = document.createElement("p");
                sub.className = "map-caption";
                const modLabel = req.modality === "HOME_VISIT" ? i18n.t("care.modalityHome") : i18n.t("care.modalityClinic");
                const when = req.scheduledAt ? i18n.formatDateTime(req.scheduledAt) : i18n.formatDateTime(req.requestedAt);
                const dist = Number.isFinite(req.approxDistanceKm) ? ` · ${i18n.formatDistance(req.approxDistanceKm)}` : "";
                const displayTotal = req.finalPrice != null ? req.finalPrice : (req.currentApprovedTotal ?? req.originalPrice);
                const pricePart = displayTotal != null && Number(displayTotal) > 0 ? ` · ${formatBrl(displayTotal)}` : "";
                sub.textContent = `${req.petName} · ${modLabel} · ${when}${dist}${pricePart}`;

                card.append(top, sub);
                if (req.canDecline && req.declineRemainingSeconds > 0) {
                    const winNote = document.createElement("p");
                    winNote.className = "bv-cal-decline-hint";
                    winNote.append(
                        createIcon("clock", { size: 13 }),
                        document.createTextNode(i18n.t("calendar.declineWindowRemaining", {
                            remaining: formatDeclineCountdown(req.declineRemainingSeconds, i18n)
                        }))
                    );
                    card.append(winNote);
                }
                if (Number(req.pendingAdjustmentsCount || 0) > 0) {
                    const pendingNote = document.createElement("p");
                    pendingNote.className = "care-pending-adjustment-banner";
                    pendingNote.append(
                        createIcon("alert-circle", { size: 14 }),
                        document.createTextNode(i18n.t("pricing.tutorPendingBanner", { count: req.pendingAdjustmentsCount }))
                    );
                    card.append(pendingNote);
                }
                if (req.reason) {
                    const reasonP = document.createElement("p");
                    reasonP.textContent = req.reason;
                    card.append(reasonP);
                }

                const actions = document.createElement("div");
                actions.className = "request-actions";
                const openBtn = document.createElement("button");
                openBtn.type = "button";
                openBtn.className = "submit-button vet-icon-btn";
                openBtn.append(createIcon("clipboard", { size: 15 }), document.createTextNode(i18n.t("care.viewDetailsOnly")));
                openBtn.addEventListener("click", (e) => careDetail.open(req.id, e.currentTarget));
                actions.append(openBtn);

                if (req.canChat) {
                    const chatBtn = document.createElement("button");
                    chatBtn.type = "button";
                    chatBtn.className = "text-button vet-icon-btn";
                    const chatLabel = req.unreadMessages > 0
                        ? `${i18n.t("vetHome.openChat")} (${req.unreadMessages})`
                        : i18n.t("vetHome.openChat");
                    chatBtn.append(createIcon("message", { size: 15 }), document.createTextNode(chatLabel));
                    chatBtn.addEventListener("click", () => floatingChat.openForRequest(req.id, req));
                    actions.append(chatBtn);
                }

                if (req.status === "COMPLETED" && req.canReview && !req.viewerHasReviewed) {
                    const rateBtn = document.createElement("button");
                    rateBtn.type = "button";
                    rateBtn.className = "text-button vet-icon-btn";
                    rateBtn.append(createIcon("star", { size: 15 }), document.createTextNode(i18n.t("reviews.rateNow")));
                    rateBtn.addEventListener("click", (e) => careDetail.open(req.id, e.currentTarget));
                    actions.append(rateBtn);
                }

                card.append(actions);
                tutorCareListEl.append(card);
            });
        }

        if (rep) {
            currentTutorReputation = rep;
            syncTutorHeaderRating();
        }
        if (tutorReviewsSummaryEl && rep) {
            tutorReviewsSummaryEl.replaceChildren();
            const h3 = document.createElement("h3");
            h3.textContent = i18n.t("reviews.myReputationTitle");
            const repCard = createReputationSummaryCard(rep, { i18n, showDistribution: false });
            tutorReviewsSummaryEl.append(h3, repCard);
        }
    } catch {
        // Keep resilient
    }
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
    renderResultsList(state);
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
    renderResultsList(store.state);
    syncActivePetSelector(petManager?.getPets() ?? []);
    syncTutorHeader(currentTutorProfile, petManager?.getPets().length ?? 0);
    if (lastStatusContext && !store.state.error) {
        updateStatusMessage(
            lastStatusContext.itemsCount,
            lastStatusContext.syncState,
            lastStatusContext.isFallbackLocation
        );
    }
    profile.rerender();
    map.refreshTranslations();
    tutorCalendar?.render();
    floatingChat?.rerender();
});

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
        if (action === "go-search") {
            activateTab("search");
            return true;
        }
        if (action === "go-care") {
            activateTab("care");
            return true;
        }
        if (action === "go-pets") {
            activateTab("pets");
            return true;
        }
        if (action === "go-profile") {
            activateTab("profile");
            return true;
        }
        if (action === "vet-home") {
            window.location.assign("/vet-home.html");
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

petManager = new PetManagerView({
    listContainer: document.querySelector("#pets-list"),
    drawer: document.querySelector("#pet-drawer"),
    backdrop: document.querySelector("#pet-drawer-backdrop"),
    addButtons: [
        document.querySelector("#quick-add-pet-btn"),
        document.querySelector("#context-add-pet-btn"),
        document.querySelector("#pets-tab-add-btn")
    ],
    api: tutorApi,
    i18n,
    onBeforeOpenDrawer: () => closeOtherDrawers(petManager),
    onPetsChanged: (pets) => {
        syncActivePetSelector(pets);
        syncTutorHeader(currentTutorProfile, pets.length);
        profile.rerender();
        careWizard?.refreshPets();
    }
});

careWizard = new ServiceRequestWizardView({
    drawer: document.querySelector("#care-wizard-drawer"),
    backdrop: document.querySelector("#care-wizard-backdrop"),
    contentEl: document.querySelector("#care-wizard-content"),
    closeBtn: document.querySelector("#close-care-wizard"),
    api: careApi,
    i18n,
    getPets: () => petManager?.getPets() ?? [],
    getDefaultPetId: () => activePetSelect?.value || "",
    getUserLocation: () => store.state.location ?? lastUserLocation,
    onQuickAddPet: () => petManager.openDrawer(),
    onBeforeOpen: () => closeOtherDrawers(careWizard),
    onRequestCreated: async (created) => {
        activateTab("care");
        await loadTutorCareRequests();
        if (created?.request?.id) {
            careDetail.open(created.request.id);
        }
    }
});

floatingChat = new FloatingChatBubbleView({
    api: careApi,
    i18n,
    viewerRole: "TUTOR",
    onOpenDetail: (reqId) => {
        activateTab("care");
        careDetail.open(reqId);
    },
    onUnreadChanged: () => {},
    onMarkedRead: () => {
        notificationBell?.refresh();
    },
    onUnauthorized: () => {
        clearTutorSessionState();
        window.location.replace("/?authRequired=1&role=TUTOR");
    }
});

tutorCalendar = new VetCalendarView({
    container: document.querySelector("#tutor-calendar-container"),
    api: careApi,
    i18n,
    viewerRole: "TUTOR",
    showRefreshButton: false,
    onSelectAppointment: (reqId, triggerEl) => careDetail.open(reqId, triggerEl)
});

careDetail = new AppointmentDetailDrawerView({
    drawer: document.querySelector("#care-detail-drawer"),
    backdrop: document.querySelector("#care-detail-backdrop"),
    contentEl: document.querySelector("#care-detail-content"),
    closeBtn: document.querySelector("#close-care-detail"),
    api: careApi,
    i18n,
    preferences,
    viewerRole: "TUTOR",
    onBeforeOpen: () => closeOtherDrawers(careDetail),
    onLoaded: (req) => floatingChat.markContextualAvailable(req),
    onClosed: () => floatingChat.clearContextualAvailable(),
    onOpenChat: (req) => floatingChat.openForRequest(req.id, req),
    onUpdated: () => {
        loadTutorCareRequests();
        if (tutorCareViewMode === "calendar") tutorCalendar?.refresh();
        notificationBell?.refresh();
    }
});

notificationBell = new NotificationBellView({
    button: document.querySelector("#open-notifications"),
    badge: document.querySelector("#notifications-badge"),
    drawer: document.querySelector("#notifications-drawer"),
    backdrop: document.querySelector("#notifications-backdrop"),
    listEl: document.querySelector("#notifications-list"),
    markAllBtn: document.querySelector("#mark-all-notifications-btn"),
    closeBtn: document.querySelector("#close-notifications"),
    api: careApi,
    i18n,
    onBeforeOpen: () => closeOtherDrawers(notificationBell),
    onNotificationsUpdated: (items) => floatingChat.syncFromUnreadNotifications(items),
    onSelectNotification: (n) => {
        if (n.type === "CHAT_MESSAGE" && n.referenceRequestId) {
            activateTab("care");
            floatingChat.openForRequest(n.referenceRequestId);
            return;
        }
        activateTab("care");
        careDetail.open(n.referenceRequestId);
    }
});

tutorProfileForm = new TutorProfileFormView({
    form: document.querySelector("#tutor-profile-form"),
    api: tutorApi,
    i18n,
    onProfileUpdated: (updated) => {
        currentTutorProfile = updated;
        syncTutorHeader(updated, petManager.getPets().length);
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

document.querySelectorAll(".vet-tab").forEach((tabBtn) => {
    tabBtn.addEventListener("click", () => activateTab(tabBtn.dataset.tab));
});

function clearTutorSessionState() {
    currentUser = null;
    currentTutorProfile = null;
    currentTutorReputation = null;
    floatingChat?.resetSession();
    notificationBell?.resetSession();
    careDetail?.close({ restoreFocus: false });
    careWizard?.close({ restoreFocus: false });
    tutorCareListEl?.replaceChildren();
}

window.addEventListener("pageshow", (event) => {
    if (event.persisted) {
        clearTutorSessionState();
        window.location.reload();
    }
});

document.querySelector("#logout-button")?.addEventListener("click", async () => {
    clearTutorSessionState();
    await tutorApi.logout();
    window.location.assign("/");
});

activePetSelect?.addEventListener("change", () => profile.rerender());
clinicsFilterBtn?.addEventListener("click", () => switchProfileType("CLINICS"));
vetsFilterBtn?.addEventListener("click", () => switchProfileType("VETS"));
locateButton?.addEventListener("click", () => locateAndLoad({ returningToUser: true }));
vetSpecialtyFilter?.addEventListener("change", () => {
    lastRenderedKey = null;
    store.setState({ selectedItem: null });
});
vetModalityFilter?.addEventListener("change", () => {
    lastRenderedKey = null;
    store.setState({ selectedItem: null });
});
document.querySelectorAll(".care-subtab").forEach((btn) => {
    btn.addEventListener("click", () => {
        activeCareBucket = btn.dataset.careBucket || "pending";
        document.querySelectorAll(".care-subtab").forEach((b) => b.classList.toggle("is-active", b === btn));
        loadTutorCareRequests();
    });
});
function setTutorCareViewMode(mode) {
    tutorCareViewMode = mode === "calendar" ? "calendar" : "list";
    const listWrap = document.querySelector("#tutor-care-list-view");
    const calWrap = document.querySelector("#tutor-care-calendar-view");
    const listBtn = document.querySelector("#tutor-care-mode-list");
    const calBtn = document.querySelector("#tutor-care-mode-calendar");
    if (listWrap) listWrap.hidden = tutorCareViewMode !== "list";
    if (calWrap) calWrap.hidden = tutorCareViewMode !== "calendar";
    listBtn?.classList.toggle("is-active", tutorCareViewMode === "list");
    listBtn?.setAttribute("aria-pressed", String(tutorCareViewMode === "list"));
    calBtn?.classList.toggle("is-active", tutorCareViewMode === "calendar");
    calBtn?.setAttribute("aria-pressed", String(tutorCareViewMode === "calendar"));
    if (tutorCareViewMode === "calendar") {
        tutorCalendar?.refresh();
    }
}

document.querySelector("#tutor-care-mode-list")?.addEventListener("click", () => setTutorCareViewMode("list"));
document.querySelector("#tutor-care-mode-calendar")?.addEventListener("click", () => setTutorCareViewMode("calendar"));
document.querySelector("#refresh-tutor-care-btn")?.addEventListener("click", () => {
    loadTutorCareRequests();
    if (tutorCareViewMode === "calendar") tutorCalendar?.refresh();
});

async function bootstrap() {
    await i18n.init(preferences.get("language"));
    syncProfileFilterButtonsUI();

    try {
        currentUser = await tutorApi.getCurrentUser();
    } catch (error) {
        if (error.status === 401 || error.status === 403) {
            window.location.replace("/?authRequired=1&role=TUTOR");
            return;
        }
        mapMessage.textContent = i18n.t("tutor.sessionLoadError");
        return;
    }

    const roles = Array.isArray(currentUser.roles) ? currentUser.roles : [];
    if (!roles.includes("TUTOR")) {
        if (roles.includes("VETERINARIAN")) {
            window.location.replace("/vet-home.html");
            return;
        }
        window.location.replace("/?authRequired=1&role=TUTOR");
        return;
    }

    if (roles.includes("VETERINARIAN")) {
        if (switchToVetHomeLink) switchToVetHomeLink.hidden = false;
        if (menuVetPortalItem) menuVetPortalItem.hidden = false;
    }

    // Bind chat & notification components strictly to the verified authenticated Tutor accountId
    const authenticatedAccountId = currentUser.accountId ?? currentUser.id;
    floatingChat.setAuthenticatedAccount(authenticatedAccountId);
    notificationBell.setAuthenticatedAccount(authenticatedAccountId);

    try {
        const [tutorProfile, pets] = await Promise.all([
            tutorApi.getMyProfile(),
            tutorApi.listMyPets()
        ]);
        currentTutorProfile = tutorProfile;
        tutorProfileForm.fill(tutorProfile);
        petManager.setPets(pets);
        syncActivePetSelector(pets);
        syncTutorHeader(tutorProfile, pets.length);
    } catch (error) {
        mapMessage.textContent = error.message || i18n.t("tutor.profileLoadError");
    }

    locateAndLoad();
    loadTutorCareRequests();
    notificationBell.startPolling(25000);
}

bootstrap();
