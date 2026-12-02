export class SearchBarView {
    constructor({ form, input, button, status, geocodingService, onLocationFound }) {
        this.form = form;
        this.input = input;
        this.button = button;
        this.status = status;
        this.geocodingService = geocodingService;
        this.onLocationFound = onLocationFound;
        form.addEventListener("submit", (event) => this.search(event));
    }

    async search(event) {
        event.preventDefault();
        const query = this.input.value.trim();
        if (!query) {
            this.status.textContent = "Informe uma cidade, bairro ou CEP.";
            return;
        }
        this.button.disabled = true;
        this.status.textContent = "Buscando local…";
        try {
            const location = await this.geocodingService.search(query);
            await this.onLocationFound(location);
            this.status.textContent = `Mapa centralizado em ${location.displayName}.`;
        } catch (error) {
            this.status.textContent = error.message;
        } finally {
            this.button.disabled = false;
        }
    }
}
