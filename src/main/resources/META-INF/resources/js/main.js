import { MapConfig } from "./config/MapConfig.js";
import { VeterinarianApiService } from "./services/VeterinarianApiService.js";
import { GeocodingService } from "./services/GeocodingService.js";
import { VeterinarianStore } from "./state/VeterinarianStore.js";
import { MapView } from "./map/MapView.js";
import { VeterinarianProfileView } from "./ui/VeterinarianProfileView.js";
import { VetDrawerMenuView } from "./ui/VetDrawerMenuView.js";
import { LeftMenuDrawerView } from "./ui/LeftMenuDrawerView.js";
import { SearchBarView } from "./ui/SearchBarView.js";

const api = new VeterinarianApiService();
const store = new VeterinarianStore();
const mapMessage = document.querySelector("#map-message");
let drawer;
const map = new MapView(
    document.querySelector("#map"),
    selectVeterinarian,
    (location) => drawer?.onMapLocationSelected(location)
);
const profile = new VeterinarianProfileView(
    document.querySelector("#profile-panel"),
    document.querySelector("#profile-content"),
    () => store.setState({ selectedVeterinarian: null }),
    () => map.invalidateSize()
);
const resultsCaption = document.querySelector("#results-caption");
const locateButton = document.querySelector("#locate-button");

store.subscribe((state) => {
    map.setVeterinarians(state.veterinarians);
    profile.render(state.selectedVeterinarian);
    resultsCaption.textContent = state.loading
        ? "Buscando profissionais próximos…"
        : `${state.veterinarians.length} ${state.veterinarians.length === 1 ? "profissional encontrado" : "profissionais encontrados"} na região`;
    if (state.error) mapMessage.textContent = state.error;
});

async function loadNearby(location) {
    store.setState({ loading: true, error: null, location });
    try {
        const veterinarians = await api.findNearby(location, MapConfig.radiusKm);
        store.setState({ veterinarians, loading: false });
        return true;
    } catch (error) {
        store.setState({ loading: false, error: error.message });
        return false;
    }
}

async function selectVeterinarian(id) {
    try {
        const veterinarian = await api.findById(id);
        store.setState({ selectedVeterinarian: veterinarian });
    } catch (error) {
        store.setState({ error: error.message });
    }
}

async function locateAndLoad() {
    locateButton.disabled = true;
    const location = await map.locateUser();
    map.setUserLocation(location);
    mapMessage.textContent = location.isFallback
        ? "Não foi possível acessar sua localização. Exibindo a região de Campinas."
        : "Mostrando profissionais próximos à sua localização.";
    await loadNearby(location);
    locateButton.disabled = false;
}

new LeftMenuDrawerView({
    root: document.querySelector("#left-menu-drawer"),
    backdrop: document.querySelector("#left-drawer-backdrop"),
    openButton: document.querySelector("#open-left-menu"),
    onVisibilityChange: () => map.invalidateSize()
});

drawer = new VetDrawerMenuView({
    root: document.querySelector("#vet-drawer"),
    backdrop: document.querySelector("#drawer-backdrop"),
    openButton: document.querySelector("#open-drawer"),
    api,
    map,
    onCreated: async (created) => {
        map.clearSelectionLocation();
        map.centerOn({ latitude: created.latitude, longitude: created.longitude });
        mapMessage.textContent = "Cadastro concluído. Atualizando os veterinários desta região…";
        const loaded = await loadNearby({ latitude: created.latitude, longitude: created.longitude });
        if (loaded) store.setState({ selectedVeterinarian: created });
        mapMessage.textContent = loaded
            ? "Cadastro concluído e marcador adicionado ao mapa."
            : "Cadastro salvo. Não foi possível atualizar os marcadores; tente novamente.";
    }
});

new SearchBarView({
    form: document.querySelector("#search-form"),
    input: document.querySelector("#location-search"),
    button: document.querySelector("#search-button"),
    status: mapMessage,
    geocodingService: new GeocodingService(),
    onLocationFound: async (location) => {
        map.centerOn(location);
        const loaded = await loadNearby(location);
        if (!loaded) throw new Error("Local encontrado, mas não foi possível carregar os veterinários.");
    }
});

locateButton.addEventListener("click", locateAndLoad);
locateAndLoad();