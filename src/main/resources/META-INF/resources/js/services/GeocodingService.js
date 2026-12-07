export class GeocodingService {
    constructor(i18n = null) {
        this.i18n = i18n;
    }

    t(key, fallback) {
        return this.i18n ? this.i18n.t(key) : fallback;
    }

    async search(query) {
        const parameters = new URLSearchParams({ q: query });
        const response = await fetch(`/api/geocoding/search?${parameters}`, {
            headers: { Accept: "application/json" }
        });
        if (!response.ok) {
            const body = await response.json().catch(() => null);
            if (response.status === 404) {
                throw new Error(this.t("search.notFound", "Não encontramos esse local. Tente informar cidade, bairro ou CEP."));
            }
            throw new Error(body?.message ?? this.t("search.unavailable", "O serviço de busca de endereços está indisponível. Tente novamente."));
        }
        const result = await response.json();
        const latitude = Number(result.latitude);
        const longitude = Number(result.longitude);
        if (!Number.isFinite(latitude) || !Number.isFinite(longitude)) {
            throw new Error(this.t("search.invalidCoords", "A API retornou coordenadas inválidas para este local."));
        }
        return { latitude, longitude, displayName: result.displayName };
    }
}
