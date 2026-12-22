import { MapConfig } from "../config/MapConfig.js";

export class MapView {
    constructor(element, callbacks) {
        const isLegacyFn = typeof callbacks === "function";
        this.onEstablishmentSelected = isLegacyFn ? null : callbacks.onEstablishmentSelected;
        this.onVeterinarianSelected = isLegacyFn ? callbacks : callbacks.onVeterinarianSelected;
        this.onMapLocationSelected = isLegacyFn ? arguments[2] : callbacks.onMapLocationSelected;
        this.onViewportChanged = isLegacyFn ? null : callbacks.onViewportChanged;
        this.onViewModeChanged = isLegacyFn ? null : callbacks.onViewModeChanged;
        this.preferences = isLegacyFn ? null : callbacks.preferences;
        this.i18n = isLegacyFn ? null : callbacks.i18n;

        this.pickMode = false;
        this.is3D = this.preferences?.get("mapView") === "3d";
        this.theme = this.preferences?.getResolvedTheme() ?? "light";
        this.suppressMoveEvents = false;
        this.suppressMoveTimer = null;
        this.moveDebounceTimer = null;
        this.markers = [];
        this.lastRenderArgs = { establishments: [], veterinarians: [], selectedItem: null };
        this.userMarker = null;
        this.lastUserPinLocation = null;
        this.selectionMarker = null;

        const [defaultLat, defaultLng] = MapConfig.defaultCenter;
        this.map = new maplibregl.Map({
            container: element,
            style: MapConfig.vectorStyleUrl,
            center: [defaultLng, defaultLat],
            zoom: MapConfig.initialZoom,
            pitch: this.is3D ? MapConfig.defaultPitch : 0,
            bearing: this.is3D ? MapConfig.defaultBearing : 0,
            maxPitch: 68,
            antialias: true,
            attributionControl: false
        });

        this.map.addControl(new maplibregl.NavigationControl({ visualizePitch: true }), "bottom-right");
        this.map.addControl(new maplibregl.AttributionControl({ compact: true }), "bottom-right");

        this.map.on("style.load", () => this.applyBuscaVetThemeAnd3D());
        this.map.on("click", (event) => {
            if (this.pickMode) {
                this.setSelectionLocation({ lat: event.lngLat.lat, lng: event.lngLat.lng });
            }
        });

        this.map.on("moveend", () => {
            this.renderCurrentItems();
            if (this.suppressMoveEvents || this.pickMode) return;
            if (!this.onViewportChanged) return;
            window.clearTimeout(this.moveDebounceTimer);
            this.moveDebounceTimer = window.setTimeout(() => {
                this.onViewportChanged(this.getBounds());
            }, 550);
        });

        this.bind3DToggle();

        this.resizeObserver = new ResizeObserver(() => this.invalidateSize());
        this.resizeObserver.observe(element);
        window.addEventListener("resize", this.handleResize);
    }

    t(key, params) {
        return this.i18n ? this.i18n.t(key, params) : key;
    }

    shouldAnimate() {
        if (!this.preferences) return true;
        return this.preferences.shouldAnimateMap();
    }

    handleResize = () => this.invalidateSize();

    invalidateSize() {
        window.clearTimeout(this.resizeTimer);
        this.resizeTimer = window.setTimeout(() => {
            this.runWithoutMoveTrigger(() => this.map.resize(), 250);
        }, 220);
    }

    sync3DButtonsUI(enabled3D) {
        const button2D = document.querySelector("#mode-2d");
        const button3D = document.querySelector("#mode-3d");
        this.is3D = enabled3D;
        if (button2D && button3D) {
            button2D.classList.toggle("is-active", !enabled3D);
            button2D.setAttribute("aria-pressed", String(!enabled3D));
            button3D.classList.toggle("is-active", enabled3D);
            button3D.setAttribute("aria-pressed", String(enabled3D));
        }
        if (this.map.getLayer("buscavet-buildings-3d")) {
            this.map.setPaintProperty("buscavet-buildings-3d", "fill-extrusion-opacity", enabled3D
                ? ["interpolate", ["linear"], ["zoom"], 13.5, 0, 14.8, 0.88]
                : 0);
        }
    }

    setViewMode(mode, { fromUserToggle = false } = {}) {
        const enabled3D = mode === "3d";
        if (this.is3D === enabled3D) return;
        this.sync3DButtonsUI(enabled3D);
        const duration = this.shouldAnimate() ? 650 : 0;
        this.runWithoutMoveTrigger(() => {
            this.map.easeTo({
                pitch: enabled3D ? MapConfig.defaultPitch : 0,
                bearing: enabled3D ? MapConfig.defaultBearing : 0,
                duration
            });
        }, duration > 0 ? 750 : 120);
        if (fromUserToggle) {
            this.onViewModeChanged?.(enabled3D ? "3d" : "2d");
        }
    }

    bind3DToggle() {
        const button2D = document.querySelector("#mode-2d");
        const button3D = document.querySelector("#mode-3d");
        if (!button2D || !button3D) return;

        this.sync3DButtonsUI(this.is3D);

        button2D.addEventListener("click", () => this.setViewMode("2d", { fromUserToggle: true }));
        button3D.addEventListener("click", () => this.setViewMode("3d", { fromUserToggle: true }));

        this.map.on("pitchend", () => {
            if (this.suppressMoveEvents) return;
            const pitched = this.map.getPitch() >= 10;
            if (pitched !== this.is3D) {
                this.sync3DButtonsUI(pitched);
                this.onViewModeChanged?.(pitched ? "3d" : "2d");
            }
        });
    }

    setTheme(themeName) {
        const normalized = themeName === "dark" ? "dark" : "light";
        if (this.theme === normalized && this.map.isStyleLoaded()) {
            this.applyBuscaVetThemeAnd3D();
            return;
        }
        this.theme = normalized;
        if (this.map.isStyleLoaded()) {
            this.applyBuscaVetThemeAnd3D();
        }
    }

    applyBuscaVetThemeAnd3D() {
        const p = MapConfig.palettes[this.theme] ?? MapConfig.palette;
        const setPaint = (layerId, prop, value) => {
            if (this.map.getLayer(layerId)) {
                this.map.setPaintProperty(layerId, prop, value);
            }
        };

        setPaint("background", "background-color", p.background);
        setPaint("landuse_residential", "fill-color", p.residential);
        setPaint("park", "fill-color", p.park);
        setPaint("landcover_wood", "fill-color", p.wood);
        setPaint("water", "fill-color", p.water);
        setPaint("waterway", "line-color", p.waterway);
        setPaint("building", "fill-color", p.buildingFlat);
        setPaint("building", "fill-outline-color", p.roadCasing);

        ["highway_minor", "highway_path"].forEach((id) => setPaint(id, "line-color", p.roadMinor));
        ["highway_major_inner", "highway_motorway_inner", "highway_motorway_bridge_inner", "tunnel_motorway_inner"]
            .forEach((id) => setPaint(id, "line-color", p.roadInner));
        ["highway_major_casing", "highway_major_subtle"]
            .forEach((id) => setPaint(id, "line-color", p.roadCasing));
        ["highway_motorway_casing", "highway_motorway_subtle", "highway_motorway_bridge_casing", "tunnel_motorway_casing"]
            .forEach((id) => setPaint(id, "line-color", p.motorwayCasing));

        ["boundary_2", "boundary_3", "boundary_disputed"]
            .forEach((id) => setPaint(id, "line-color", p.boundary));

        const style = this.map.getStyle();
        let firstSymbolLayerId = null;
        for (const layer of style.layers ?? []) {
            if (layer.type === "symbol") {
                if (!firstSymbolLayerId) firstSymbolLayerId = layer.id;
                setPaint(layer.id, "text-color", p.labelText);
                setPaint(layer.id, "text-halo-color", p.labelHalo);
                setPaint(layer.id, "text-halo-width", 1.2);
            }
        }

        const extrusionColor = [
            "interpolate",
            ["linear"],
            ["coalesce", ["get", "render_height"], 10],
            0, p.buildingLow,
            18, p.buildingMid,
            45, p.buildingTall
        ];

        if (this.map.getSource("openmaptiles") && !this.map.getLayer("buscavet-buildings-3d")) {
            this.map.addLayer(
                {
                    id: "buscavet-buildings-3d",
                    type: "fill-extrusion",
                    source: "openmaptiles",
                    "source-layer": "building",
                    minzoom: 13.5,
                    paint: {
                        "fill-extrusion-color": extrusionColor,
                        "fill-extrusion-height": [
                            "interpolate",
                            ["linear"],
                            ["zoom"],
                            13.5, 0,
                            14.5, ["coalesce", ["get", "render_height"], 10]
                        ],
                        "fill-extrusion-base": [
                            "interpolate",
                            ["linear"],
                            ["zoom"],
                            13.5, 0,
                            14.5, ["coalesce", ["get", "render_min_height"], 0]
                        ],
                        "fill-extrusion-opacity": this.is3D
                            ? ["interpolate", ["linear"], ["zoom"], 13.5, 0, 14.8, 0.88]
                            : 0,
                        "fill-extrusion-vertical-gradient": true
                    }
                },
                firstSymbolLayerId ?? undefined
            );
        } else if (this.map.getLayer("buscavet-buildings-3d")) {
            this.map.setPaintProperty("buscavet-buildings-3d", "fill-extrusion-color", extrusionColor);
            this.map.setPaintProperty("buscavet-buildings-3d", "fill-extrusion-opacity", this.is3D
                ? ["interpolate", ["linear"], ["zoom"], 13.5, 0, 14.8, 0.88]
                : 0);
        }
    }

    refreshTranslations() {
        this.renderCurrentItems();
        if (this.userMarker && this.lastUserPinLocation) {
            const title = this.lastUserPinLocation.isFallback
                ? this.t("map.defaultRegionTitle")
                : this.t("map.userLocationTitle");
            this.userMarker.getElement().title = title;
            this.userMarker.getElement().setAttribute("aria-label", title);
        }
    }

    async locateUser() {
        if (!navigator.geolocation) {
            return {
                latitude: MapConfig.defaultCenter[0],
                longitude: MapConfig.defaultCenter[1],
                accuracy: null,
                isFallback: true,
                errorReason: "unsupported"
            };
        }

        return new Promise((resolve) => {
            let bestReading = null;
            let settled = false;
            let refineTimer = null;
            let watchId = null;
            let errorReason = null;

            const finish = () => {
                if (settled) return;
                settled = true;
                if (watchId !== null) navigator.geolocation.clearWatch(watchId);
                window.clearTimeout(refineTimer);
                window.clearTimeout(hardTimer);

                if (bestReading) {
                    resolve({
                        latitude: bestReading.latitude,
                        longitude: bestReading.longitude,
                        accuracy: Math.round(bestReading.accuracy),
                        isFallback: false,
                        errorReason: null
                    });
                } else {
                    resolve({
                        latitude: MapConfig.defaultCenter[0],
                        longitude: MapConfig.defaultCenter[1],
                        accuracy: null,
                        isFallback: true,
                        errorReason: errorReason ?? "unavailable"
                    });
                }
            };

            const hardTimer = window.setTimeout(finish, 12000);

            watchId = navigator.geolocation.watchPosition(
                ({ coords }) => {
                    const current = {
                        latitude: coords.latitude,
                        longitude: coords.longitude,
                        accuracy: Number.isFinite(coords.accuracy) ? coords.accuracy : 9999
                    };
                    if (!bestReading || current.accuracy < bestReading.accuracy) {
                        bestReading = current;
                    }
                    if (bestReading.accuracy <= 30) {
                        finish();
                        return;
                    }
                    if (!refineTimer) {
                        refineTimer = window.setTimeout(finish, 5000);
                    }
                },
                (err) => {
                    if (err?.code === 1) {
                        errorReason = "denied";
                        finish();
                    } else if (err?.code === 3 && bestReading) {
                        finish();
                    } else if (err?.code === 2) {
                        errorReason = "unavailable";
                        if (bestReading) finish();
                    }
                },
                {
                    enableHighAccuracy: true,
                    maximumAge: 0,
                    timeout: 12000
                }
            );
        });
    }

    createGreenPinElement(name, { isSelected = false, is24Hours = false } = {}) {
        const displayName = String(name || this.t("map.pinDefaultName"));
        const wrapper = document.createElement("div");
        wrapper.className = `vet-pin-wrapper${isSelected ? " is-selected" : ""}`;

        const card = document.createElement("button");
        card.type = "button";
        card.className = "vet-pin-card";
        card.setAttribute(
            "aria-label",
            is24Hours ? this.t("map.pinAria24h", { name: displayName }) : displayName
        );
        card.setAttribute("aria-pressed", String(isSelected));

        const dot = document.createElement("span");
        dot.className = "vet-pin-dot";
        dot.setAttribute("aria-hidden", "true");
        dot.textContent = "+";

        const label = document.createElement("span");
        label.className = "vet-pin-label";
        label.textContent = displayName;

        card.append(dot, label);

        if (is24Hours) {
            const badge24 = document.createElement("span");
            badge24.className = "vet-pin-24h";
            badge24.textContent = "24H";
            card.append(badge24);
        }

        wrapper.append(card);
        return wrapper;
    }

    createClusterElement(count) {
        const button = document.createElement("button");
        button.type = "button";
        button.className = "vet-cluster-pin";
        button.textContent = String(count);
        const label = this.t("map.clusterTitle", { count });
        button.title = label;
        button.setAttribute("aria-label", label);
        return button;
    }

    setItems(establishments = [], veterinarians = [], selectedItem = null) {
        this.lastRenderArgs = { establishments, veterinarians, selectedItem };
        this.renderCurrentItems();
    }

    setVeterinarians(veterinarians, selectedId = null) {
        const selectedItem = selectedId != null ? { type: "veterinarian", data: { id: selectedId } } : null;
        this.setItems(this.lastRenderArgs.establishments, veterinarians, selectedItem);
    }

    renderCurrentItems() {
        const { establishments, veterinarians, selectedItem } = this.lastRenderArgs;
        this.markers.forEach((marker) => marker.remove());
        this.markers = [];

        const combined = [
            ...establishments.map((est) => ({
                kind: "establishment",
                id: est.id,
                name: est.name
                    || (this.i18n ? this.i18n.translateEstablishmentType(est.type, est.typeLabel) : est.typeLabel)
                    || this.t("map.pinDefaultName"),
                latitude: est.latitude,
                longitude: est.longitude,
                open24Hours: Boolean(est.open24Hours),
                data: est
            })),
            ...veterinarians.map((vet) => ({
                kind: "veterinarian",
                id: vet.id,
                name: vet.nome,
                latitude: vet.latitude,
                longitude: vet.longitude,
                open24Hours: false,
                data: vet
            }))
        ];

        const zoom = this.map.getZoom();
        const shouldCluster = combined.length > 22 && zoom < 13.6;

        if (shouldCluster) {
            this.renderClustered(combined, selectedItem, zoom);
        } else {
            combined.forEach((item) => this.addSingleMarker(item, selectedItem));
        }
    }

    renderClustered(items, selectedItem, zoom) {
        const gridSize = zoom < 10 ? 0.12 : zoom < 12 ? 0.045 : 0.018;
        const buckets = new Map();

        items.forEach((item) => {
            const isSelected = selectedItem?.type === item.kind && selectedItem.data?.id === item.id;
            if (isSelected) {
                this.addSingleMarker(item, selectedItem);
                return;
            }
            const cellKey = `${Math.floor(item.latitude / gridSize)}:${Math.floor(item.longitude / gridSize)}`;
            const list = buckets.get(cellKey) ?? [];
            list.push(item);
            buckets.set(cellKey, list);
        });

        buckets.forEach((group) => {
            if (group.length === 1) {
                this.addSingleMarker(group[0], selectedItem);
                return;
            }
            const avgLat = group.reduce((sum, i) => sum + i.latitude, 0) / group.length;
            const avgLng = group.reduce((sum, i) => sum + i.longitude, 0) / group.length;
            const element = this.createClusterElement(group.length);
            element.addEventListener("click", (event) => {
                if (this.pickMode) return;
                event.stopPropagation();
                this.centerOn({ latitude: avgLat, longitude: avgLng }, Math.min(15.5, zoom + 2.2));
            });

            const marker = new maplibregl.Marker({ element, anchor: "center" })
                .setLngLat([avgLng, avgLat])
                .addTo(this.map);
            this.markers.push(marker);
        });
    }

    addSingleMarker(item, selectedItem) {
        const isSelected = selectedItem?.type === item.kind && selectedItem.data?.id === item.id;
        const element = this.createGreenPinElement(item.name, {
            isSelected,
            is24Hours: item.open24Hours
        });
        const button = element.querySelector("button");

        button.addEventListener("click", (event) => {
            if (this.pickMode) return;
            event.stopPropagation();
            if (item.kind === "establishment") {
                this.onEstablishmentSelected?.(item.data);
            } else {
                this.onVeterinarianSelected?.(item.id);
            }
        });

        const marker = new maplibregl.Marker({
            element,
            anchor: "bottom-left",
            offset: [-19, -4]
        })
            .setLngLat([item.longitude, item.latitude])
            .addTo(this.map);

        if (isSelected) {
            marker.getElement().style.zIndex = "10";
        }
        this.markers.push(marker);
    }

    setUserLocation(location, { onAdjusted, zoom = MapConfig.initialZoom } = {}) {
        this.lastUserPinLocation = location;
        this.centerOn(location, zoom);
        if (this.userMarker) this.userMarker.remove();

        const title = location.isFallback
            ? this.t("map.defaultRegionTitle")
            : this.t("map.userLocationTitle");
        const element = document.createElement("div");
        element.className = "user-location-wrapper";
        element.title = title;
        element.setAttribute("role", "img");
        element.setAttribute("aria-label", title);
        element.innerHTML = '<span class="user-location-pulse"></span><span class="user-location-pin"></span>';

        this.userMarker = new maplibregl.Marker({ element, anchor: "center", draggable: true })
            .setLngLat([location.longitude, location.latitude])
            .addTo(this.map);

        this.userMarker.on("dragend", () => {
            const position = this.userMarker.getLngLat();
            this.updateAccuracyCircle(null);
            onAdjusted?.({
                latitude: position.lat,
                longitude: position.lng,
                accuracy: 1,
                isFallback: false,
                isManualCalibration: true
            });
        });

        const showRing = !location.isFallback && !location.isManualCalibration
            && Number.isFinite(location.accuracy) && location.accuracy > 25 && location.accuracy <= 3000;
        this.updateAccuracyCircle(showRing ? location : null);
    }

    updateAccuracyCircle(location) {
        const apply = () => {
            const sourceId = "buscavet-user-accuracy-src";
            const layerId = "buscavet-user-accuracy-fill";
            const lineId = "buscavet-user-accuracy-line";
            const data = location
                ? this.createCircleGeoJson(location.longitude, location.latitude, location.accuracy)
                : { type: "FeatureCollection", features: [] };

            const existing = this.map.getSource(sourceId);
            if (existing) {
                existing.setData(data);
                return;
            }
            this.map.addSource(sourceId, { type: "geojson", data });
            this.map.addLayer({
                id: layerId,
                type: "fill",
                source: sourceId,
                paint: { "fill-color": "#2d7ff9", "fill-opacity": 0.1 }
            });
            this.map.addLayer({
                id: lineId,
                type: "line",
                source: sourceId,
                paint: { "line-color": "#2d7ff9", "line-opacity": 0.35, "line-width": 1.5 }
            });
        };

        if (this.map.isStyleLoaded()) apply();
        else this.map.once("style.load", apply);
    }

    createCircleGeoJson(lng, lat, radiusMeters, steps = 48) {
        const coords = [];
        const earthRadius = 6371008.8;
        const latRad = (lat * Math.PI) / 180;
        const deltaLat = (radiusMeters / earthRadius) * (180 / Math.PI);
        const deltaLng = deltaLat / Math.max(0.01, Math.cos(latRad));
        for (let i = 0; i <= steps; i++) {
            const angle = (i / steps) * 2 * Math.PI;
            coords.push([lng + deltaLng * Math.cos(angle), lat + deltaLat * Math.sin(angle)]);
        }
        return {
            type: "FeatureCollection",
            features: [{
                type: "Feature",
                geometry: { type: "Polygon", coordinates: [coords] },
                properties: {}
            }]
        };
    }

    getCenterCoordinates() {
        const center = this.map.getCenter();
        return { latitude: center.lat, longitude: center.lng };
    }

    getBounds() {
        const bounds = this.map.getBounds();
        return {
            south: bounds.getSouth(),
            west: bounds.getWest(),
            north: bounds.getNorth(),
            east: bounds.getEast()
        };
    }

    zoomForRadius(radiusKm) {
        return radiusKm <= 2 ? 14.6 : radiusKm <= 5 ? 13.4 : radiusKm <= 10 ? 12.4 : radiusKm <= 20 ? 11.4 : 10.8;
    }

    fitRadius(location, radiusKm) {
        this.centerOn(location, this.zoomForRadius(radiusKm));
    }

    centerOn(location, zoom = MapConfig.initialZoom) {
        const duration = this.shouldAnimate() ? 750 : 0;
        this.runWithoutMoveTrigger(() => {
            this.map.stop();
            this.map.flyTo({
                center: [location.longitude, location.latitude],
                zoom,
                pitch: this.is3D ? MapConfig.defaultPitch : 0,
                bearing: this.is3D ? MapConfig.defaultBearing : 0,
                essential: true,
                duration
            });
        }, duration > 0 ? 1150 : 120);
        this.invalidateSize();
    }

    runWithoutMoveTrigger(action, delayMs = 1150) {
        window.clearTimeout(this.moveDebounceTimer);
        window.clearTimeout(this.suppressMoveTimer);
        this.suppressMoveEvents = true;
        try {
            action();
        } finally {
            this.suppressMoveTimer = window.setTimeout(() => {
                this.suppressMoveEvents = false;
            }, delayMs);
        }
    }

    setPickMode(enabled) {
        this.pickMode = enabled;
        this.map.getCanvas().style.cursor = enabled ? "crosshair" : "";
    }

    setSelectionLocation(location, { notify = true } = {}) {
        const coordinates = { latitude: location.lat, longitude: location.lng };
        this.setPickMode(false);
        if (this.selectionMarker) this.selectionMarker.remove();

        const element = document.createElement("div");
        element.className = "selection-pin-wrapper";
        const badge = document.createElement("div");
        badge.className = "selection-pin-badge";
        badge.textContent = this.t("map.selectionBadge");
        const dot = document.createElement("div");
        dot.className = "selection-pin-dot";
        element.append(badge, dot);

        this.selectionMarker = new maplibregl.Marker({ element, draggable: true, anchor: "bottom" })
            .setLngLat([coordinates.longitude, coordinates.latitude])
            .addTo(this.map);

        this.selectionMarker.on("dragend", () => {
            const position = this.selectionMarker.getLngLat();
            this.onMapLocationSelected?.({ latitude: position.lat, longitude: position.lng });
        });

        this.centerOn(coordinates, 16);
        if (notify) {
            this.onMapLocationSelected?.(coordinates);
        }
    }

    clearSelectionLocation() {
        if (!this.selectionMarker) return;
        this.selectionMarker.remove();
        this.selectionMarker = null;
    }
}
