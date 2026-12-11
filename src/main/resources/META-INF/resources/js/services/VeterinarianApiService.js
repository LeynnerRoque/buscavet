import { MapConfig } from "../config/MapConfig.js";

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
        const csrfToken = readCookie("BUSCAVET_CSRF");
        const headers = {
            Accept: "application/json",
            "Content-Type": "application/json"
        };
        if (csrfToken) {
            headers["X-CSRF-Token"] = csrfToken;
        }
        const response = await fetch(MapConfig.apiBaseUrl, {
            method: "POST",
            credentials: "include",
            headers,
            body: JSON.stringify(payload)
        });
        if (!response.ok) {
            const body = await response.json().catch(() => null);
            if (response.status === 401) {
                throw new Error("Faça login no Portal do Veterinário para cadastrar um profissional no mapa.");
            }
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
