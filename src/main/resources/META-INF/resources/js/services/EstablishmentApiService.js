import { MapConfig } from "../config/MapConfig.js";

export class EstablishmentApiService {
    async findNearby(location, filters = {}, { autoDiscover = true, signal } = {}) {
        const params = this.buildFilterParams(filters);
        params.set("lat", String(location.latitude));
        params.set("lng", String(location.longitude));
        params.set("radiusKm", String(filters.radiusKm ?? MapConfig.radiusKm));
        params.set("autoDiscover", String(autoDiscover));
        return this.requestWithSync(`${MapConfig.establishmentsApiBaseUrl}/nearby?${params}`, signal);
    }

    async findByBounds(bounds, referenceLocation, filters = {}, { autoDiscover = true, signal } = {}) {
        const params = this.buildFilterParams(filters);
        params.set("south", String(bounds.south));
        params.set("west", String(bounds.west));
        params.set("north", String(bounds.north));
        params.set("east", String(bounds.east));
        params.set("autoDiscover", String(autoDiscover));
        if (referenceLocation) {
            params.set("lat", String(referenceLocation.latitude));
            params.set("lng", String(referenceLocation.longitude));
        }
        return this.requestWithSync(`${MapConfig.establishmentsApiBaseUrl}/bounds?${params}`, signal);
    }

    async findById(id, referenceLocation = null) {
        const params = new URLSearchParams();
        if (referenceLocation) {
            params.set("lat", String(referenceLocation.latitude));
            params.set("lng", String(referenceLocation.longitude));
        }
        const suffix = params.toString() ? `?${params}` : "";
        const response = await fetch(
            `${MapConfig.establishmentsApiBaseUrl}/${encodeURIComponent(id)}${suffix}`,
            { headers: { Accept: "application/json" } }
        );
        if (!response.ok) {
            throw new Error(`Não foi possível carregar os detalhes do estabelecimento (${response.status}).`);
        }
        return response.json();
    }

    buildFilterParams(filters) {
        const params = new URLSearchParams();
        if (filters.hours && filters.hours !== "all") {
            params.set("hours", filters.hours);
        }
        if (Array.isArray(filters.types) && filters.types.length > 0) {
            params.set("types", filters.types.join(","));
        }
        if (filters.wildAnimals) params.set("wildAnimals", "true");
        if (filters.exoticAnimals) params.set("exoticAnimals", "true");
        if (filters.emergency) params.set("emergency", "true");
        if (filters.surgery) params.set("surgery", "true");
        if (filters.hospitalization) params.set("hospitalization", "true");
        return params;
    }

    async requestWithSync(url, signal) {
        const response = await fetch(url, { headers: { Accept: "application/json" }, signal });
        if (!response.ok) {
            const body = await response.json().catch(() => null);
            throw new Error(body?.message ?? "Não foi possível atualizar os estabelecimentos.");
        }
        const items = await response.json();
        const syncState = response.headers.get("X-BuscaVet-Sync") ?? "ready";
        return { items, syncState };
    }
}
