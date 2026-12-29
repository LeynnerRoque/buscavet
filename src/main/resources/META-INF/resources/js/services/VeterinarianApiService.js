import { MapConfig } from "../config/MapConfig.js";

export class VeterinarianApiService {
    async findNearby(location, radiusKm = MapConfig.radiusKm) {
        const parameters = new URLSearchParams({
            lat: String(location.latitude),
            lng: String(location.longitude),
            radiusKm: String(radiusKm)
        });
        return this.request(`${MapConfig.apiBaseUrl}?${parameters}`);
    }

    async findById(id) {
        return this.request(`${MapConfig.apiBaseUrl}/${encodeURIComponent(id)}`);
    }

    async createVeterinarian(payload) {
        const response = await fetch(MapConfig.apiBaseUrl, {
            method: "POST",
            credentials: "include",
            headers: {
                Accept: "application/json",
                "Content-Type": "application/json"
            },
            body: JSON.stringify(payload)
        });
        if (!response.ok) {
            const body = await response.json().catch(() => null);
            throw new Error(body?.message ?? `Não foi possível cadastrar o veterinário (${response.status}).`);
        }
        return response.json();
    }

    async listSpecialties() {
        return this.request("/api/specialties");
    }

    async request(url) {
        const response = await fetch(url, { headers: { Accept: "application/json" } });
        if (!response.ok) {
            throw new Error(`Não foi possível carregar os veterinários (${response.status}).`);
        }
        return response.json();
    }
}
