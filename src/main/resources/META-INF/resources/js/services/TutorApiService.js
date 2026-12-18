const TOKEN_KEY = "buscavet:auth-token";

export class TutorApiService {
    async getCurrentUser() {
        return this.request("/api/auth/me");
    }

    async logout() {
        await fetch("/api/auth/logout", {
            method: "POST",
            credentials: "include"
        }).catch(() => {});
        window.localStorage.removeItem(TOKEN_KEY);
    }

    async getMyProfile() {
        return this.request("/api/tutor/me");
    }

    async updateMyProfile(payload) {
        return this.request("/api/tutor/me", {
            method: "PUT",
            body: JSON.stringify(payload)
        });
    }

    async listMyPets() {
        return this.request("/api/tutor/me/pets");
    }

    async getMyPet(petId) {
        return this.request(`/api/tutor/me/pets/${encodeURIComponent(petId)}`);
    }

    async createMyPet(payload) {
        return this.request("/api/tutor/me/pets", {
            method: "POST",
            body: JSON.stringify(payload)
        });
    }

    async updateMyPet(petId, payload) {
        return this.request(`/api/tutor/me/pets/${encodeURIComponent(petId)}`, {
            method: "PUT",
            body: JSON.stringify(payload)
        });
    }

    async deleteMyPet(petId) {
        const response = await fetch(`/api/tutor/me/pets/${encodeURIComponent(petId)}`, {
            method: "DELETE",
            credentials: "include",
            headers: {
                Accept: "application/json"
            }
        });
        if (!response.ok) {
            throw await this.parseError(response);
        }
        return true;
    }

    async findPublicVetProfiles(location, radiusKm = null, { signal } = {}) {
        const params = new URLSearchParams();
        if (location && Number.isFinite(location.latitude) && Number.isFinite(location.longitude)) {
            params.set("lat", String(location.latitude));
            params.set("lng", String(location.longitude));
        }
        if (radiusKm != null && Number.isFinite(radiusKm)) {
            params.set("radiusKm", String(radiusKm));
        }
        const qs = params.toString();
        return this.request(`/api/vet-portal/public/profiles${qs ? `?${qs}` : ""}`, { signal });
    }

    async findPublicVetProfileById(id, location) {
        const params = new URLSearchParams();
        if (location && Number.isFinite(location.latitude) && Number.isFinite(location.longitude)) {
            params.set("lat", String(location.latitude));
            params.set("lng", String(location.longitude));
        }
        const qs = params.toString();
        return this.request(`/api/vet-portal/public/profiles/${encodeURIComponent(id)}${qs ? `?${qs}` : ""}`);
    }

    async createServiceRequest(vetProfileId, payload) {
        return this.request(`/api/vet-portal/public/profiles/${encodeURIComponent(vetProfileId)}/service-requests`, {
            method: "POST",
            body: JSON.stringify(payload)
        });
    }

    async enableRole(role, { privacyNoticeAccepted = true, marketingConsent = null } = {}) {
        return this.request("/api/auth/roles", {
            method: "POST",
            body: JSON.stringify({ role, privacyNoticeAccepted, marketingConsent })
        });
    }

    async request(url, options = {}) {
        const { headers = {}, ...rest } = options;
        const response = await fetch(url, {
            credentials: "include",
            headers: {
                Accept: "application/json",
                ...(rest.body ? { "Content-Type": "application/json" } : {}),
                ...headers
            },
            ...rest
        });

        if (!response.ok) {
            throw await this.parseError(response);
        }
        if (response.status === 204) {
            return null;
        }
        return response.json();
    }

    async parseError(response) {
        const body = await response.json().catch(() => null);
        const error = new Error(body?.message ?? `Erro na requisição (HTTP ${response.status}).`);
        error.status = response.status;
        return error;
    }
}
