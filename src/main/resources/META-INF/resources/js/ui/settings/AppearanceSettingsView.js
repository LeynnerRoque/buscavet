import { createIcon } from "../Icons.js";

export class AppearanceSettingsView {
    constructor({ container, preferences, i18n, onSaved }) {
        this.container = container;
        this.preferences = preferences;
        this.i18n = i18n;
        this.onSaved = onSaved;
        this.render();
    }

    render() {
        const currentTheme = this.preferences.get("theme");
        const options = [
            { value: "light", labelKey: "appearance.light", icon: "sun" },
            { value: "dark", labelKey: "appearance.dark", icon: "moon" },
            { value: "system", labelKey: "appearance.system", icon: "monitor" }
        ];

        const section = document.createElement("section");
        section.className = "settings-section";
        section.setAttribute("aria-labelledby", "settings-appearance-heading");

        const heading = document.createElement("h3");
        heading.id = "settings-appearance-heading";
        heading.className = "settings-section-title";
        heading.textContent = this.i18n.t("appearance.title");

        const fieldset = document.createElement("fieldset");
        fieldset.className = "settings-fieldset";

        const legend = document.createElement("legend");
        legend.className = "settings-field-label";
        legend.textContent = this.i18n.t("appearance.theme");

        const group = document.createElement("div");
        group.className = "settings-segmented";
        group.setAttribute("role", "radiogroup");
        group.setAttribute("aria-label", this.i18n.t("appearance.theme"));

        options.forEach((opt) => {
            const btn = document.createElement("button");
            btn.type = "button";
            btn.className = `settings-segment-option${currentTheme === opt.value ? " is-active" : ""}`;
            btn.setAttribute("role", "radio");
            btn.setAttribute("aria-checked", String(currentTheme === opt.value));
            btn.dataset.value = opt.value;

            const iconSpan = document.createElement("span");
            iconSpan.className = "settings-segment-icon";
            iconSpan.setAttribute("aria-hidden", "true");
            iconSpan.append(createIcon(opt.icon, { size: 15 }));

            const labelSpan = document.createElement("span");
            labelSpan.textContent = this.i18n.t(opt.labelKey);

            btn.append(iconSpan, labelSpan);
            btn.addEventListener("click", () => {
                this.preferences.update({ theme: opt.value });
                this.onSaved?.();
            });
            group.append(btn);
        });

        fieldset.append(legend, group);
        section.append(heading, fieldset);

        if (currentTheme === "system") {
            const hint = document.createElement("p");
            hint.className = "settings-hint";
            hint.textContent = this.i18n.t("appearance.systemHint");
            section.append(hint);
        }

        this.container.replaceChildren(section);
    }
}
