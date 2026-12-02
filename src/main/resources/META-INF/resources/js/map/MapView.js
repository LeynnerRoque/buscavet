import { MapConfig } from "../config/MapConfig.js";

export class MapView {
    constructor(element, onVeterinarianSelected, onMapLocationSelected) {
        this.onVeterinarianSelected = onVeterinarianSelected;
        this.onMapLocationSelected = onMapLocationSelected;
        this.pickMode = false;
        this.selectionMarker = null;
        this.map = L.map(element, { scrollWheelZoom: false })
            .setView(MapConfig.defaultCenter, MapConfig.initialZoom);
        this.markerLayer = L.layerGroup().addTo(this.map);
        this.userMarker = null;
        L.tileLayer(MapConfig.tilesUrl, {
            attribution: MapConfig.tileAttribution,
            maxZoom: 19
        }).addTo(this.map);
        this.resizeObserver = new ResizeObserver(() => this.invalidateSize());
        this.resizeObserver.observe(element);
        window.addEventListener("resize", this.handleResize);
        this.map.on("click", (event) => {
            if (this.pickMode) this.setSelectionLocation(event.latlng);
        });
    }

    handleResize = () => this.invalidateSize();

    invalidateSize() {
        window.setTimeout(() => this.map.invalidateSize({ pan: false }), 220);
    }

    async locateUser() {
        if (!navigator.geolocation) {
            return { latitude: MapConfig.defaultCenter[0], longitude: MapConfig.defaultCenter[1], isFallback: true };
        }
        return new Promise((resolve) => {
            navigator.geolocation.getCurrentPosition(
                ({ coords }) => resolve({
                    latitude: coords.latitude,
                    longitude: coords.longitude,
                    isFallback: false
                }),
                () => resolve({
                    latitude: MapConfig.defaultCenter[0],
                    longitude: MapConfig.defaultCenter[1],
                    isFallback: true
                }),
                { enableHighAccuracy: false, timeout: 8000, maximumAge: 300000 }
            );
        });
    }

    createVetMarkerIcon(name) {
        const safeName = String(name ?? "Veterinário")
            .replace(/&/g, "&amp;")
            .replace(/</g, "&lt;")
            .replace(/>/g, "&gt;")
            .replace(/"/g, "&quot;");

        return L.divIcon({
            className: "vet-pin-wrapper",
            html: `
                <div class="vet-pin-card">
                    <span class="vet-pin-dot" aria-hidden="true"></span>
                    <span class="vet-pin-label">${safeName}</span>
                </div>
            `,
            iconSize: null,
            iconAnchor: [13, 13]
        });
    }

    setVeterinarians(veterinarians) {
        this.markerLayer.clearLayers();
        veterinarians.forEach((veterinarian) => {
            const marker = L.marker([veterinarian.latitude, veterinarian.longitude], {
                icon: this.createVetMarkerIcon(veterinarian.nome)
            });
            marker.on("click", (event) => {
                if (this.pickMode) {
                    L.DomEvent.stopPropagation(event);
                    this.setSelectionLocation(event.latlng);
                } else {
                    this.onVeterinarianSelected(veterinarian.id);
                }
            });
            marker.addTo(this.markerLayer);
        });
    }

    setUserLocation(location) {
        const point = [location.latitude, location.longitude];
        this.map.setView(point, 13);
        if (this.userMarker) this.map.removeLayer(this.userMarker);
        this.userMarker = L.circleMarker(point, {
            radius: 8,
            color: "#ffffff",
            weight: 3,
            fillColor: "#4388df",
            fillOpacity: 1
        }).bindTooltip("Sua localização");
        this.userMarker.addTo(this.markerLayer);
        this.invalidateSize();
    }

    getCenterCoordinates() {
        const center = this.map.getCenter();
        return { latitude: center.lat, longitude: center.lng };
    }

    centerOn(location, zoom = 13) {
        this.map.setView([location.latitude, location.longitude], zoom);
        this.invalidateSize();
    }

    setPickMode(enabled) {
        this.pickMode = enabled;
        this.map.getContainer().style.cursor = enabled ? "crosshair" : "";
    }

    setSelectionLocation(location) {
        const coordinates = { latitude: location.lat, longitude: location.lng };
        this.setPickMode(false);
        if (this.selectionMarker) this.map.removeLayer(this.selectionMarker);
        this.selectionMarker = L.marker([coordinates.latitude, coordinates.longitude], { draggable: true })
            .addTo(this.map)
            .bindTooltip("Local do consultório", { permanent: true, direction: "top" });
        this.selectionMarker.on("dragend", () => {
            const position = this.selectionMarker.getLatLng();
            this.onMapLocationSelected({ latitude: position.lat, longitude: position.lng });
        });
        this.centerOn(coordinates);
        this.onMapLocationSelected(coordinates);
    }

    clearSelectionLocation() {
        if (!this.selectionMarker) return;
        this.map.removeLayer(this.selectionMarker);
        this.selectionMarker = null;
    }
}