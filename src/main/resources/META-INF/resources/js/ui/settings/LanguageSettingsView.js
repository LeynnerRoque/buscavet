export class LanguageSettingsView {
    constructor({ container, preferences, i18n, onSaved }) {
        this.container = container;
        this.preferences = preferences;
        this.i18n = i18n;
        this.onSaved = onSaved;
        this.render();
    }

    render() {
        const currentLang = this.preferences.get("language");
        const locales = [
            { value: "pt-BR", labelKey: "language.ptBR" },
            { value: "en", labelKey: "language.en" },
            { value: "es", labelKey: "language.es" }
        ];

        const section = document.createElement("section");
        section.className = "settings-section";
        section.setAttribute("aria-labelledby", "settings-language-heading");

        const heading = document.createElement("h3");
        heading.id = "settings-language-heading";
        heading.className = "settings-section-title";
        heading.textContent = this.i18n.t("language.title");

        const label = document.createElement("label");
        label.className = "settings-field-label";
        label.htmlFor = "settings-language-select";
        label.textContent = this.i18n.t("language.select");

        const select = document.createElement("select");
        select.id = "settings-language-select";
        select.className = "settings-select";
        select.setAttribute("aria-describedby", "settings-language-hint");

        locales.forEach((loc) => {
            const option = document.createElement("option");
            option.value = loc.value;
            option.textContent = this.i18n.t(loc.labelKey);
            option.selected = loc.value === currentLang;
            select.append(option);
        });

        select.addEventListener("change", () => {
            this.preferences.update({ language: select.value });
            this.onSaved?.();
        });

        const hint = document.createElement("p");
        hint.id = "settings-language-hint";
        hint.className = "settings-hint";
        hint.textContent = this.i18n.t("language.hint");

        section.append(heading, label, select, hint);
        this.container.replaceChildren(section);
    }
}
