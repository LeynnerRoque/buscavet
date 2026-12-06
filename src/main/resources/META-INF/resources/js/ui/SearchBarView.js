export class SearchBarView {
    constructor({ form, input, button, status, geocodingService, i18n, onLocationFound }) {
        this.form = form;
        this.input = input;
        this.button = button;
        this.status = status;
        this.geocodingService = geocodingService;
        this.i18n = i18n;
        this.onLocationFound = onLocationFound;
        form.addEventListener("submit", (event) => this.search(event));
    }

    t(key, params) {
        return this.i18n ? this.i18n.t(key, params) : key;
    }

    async search(event) {
        event.preventDefault();
        const query = this.input.value.trim();
        if (!query) {
            this.status.textContent = this.t("search.empty");
            return;
        }
        this.button.disabled = true;
        this.status.textContent = this.t("search.loading");
        try {
            const location = await this.geocodingService.search(query);
            await this.onLocationFound(location);
            this.status.textContent = this.t("search.centered", { name: location.displayName });
        } catch (error) {
            this.status.textContent = error.message;
        } finally {
            this.button.disabled = false;
        }
    }
}
