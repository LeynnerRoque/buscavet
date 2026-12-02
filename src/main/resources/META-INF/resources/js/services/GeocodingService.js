export class GeocodingService {
    async search(query) {
        const parameters = new URLSearchParams({ q: query });
        const response = await fetch(`/api/geocoding/search?${parameters}`, {
            headers: { Accept: "application/json" }
        });
        if (!response.ok) {
            const body = await response.json().catch(() => null);
            if (response.status === 404) {
                throw new Error("Não encontramos esse local. Tente informar cidade, bairro ou CEP.");
            }
            throw new Error(body?.message ?? "O serviço de busca de endereços está indisponível. Tente novamente.");
        }
        const result = await response.json();
        const latitude = Number(result.latitude);
        const longitude = Number(result.longitude);
        if (!Number.isFinite(latitude) || !Number.isFinite(longitude)) {
            throw new Error("A API retornou coordenadas inválidas para este local.");
        }
        return { latitude, longitude, displayName: result.displayName };
    }
}
