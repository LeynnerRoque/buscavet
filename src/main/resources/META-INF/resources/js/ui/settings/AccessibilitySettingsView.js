export class AccessibilitySettingsView {
    constructor({ container, preferences, i18n, onSaved }) {
        this.container = container;
        this.preferences = preferences;
        this.i18n = i18n;
        this.onSaved = onSaved;
        this.render();
    }

    render() {
        const currentSize = this.preferences.get("fontSize");
        const reducedMotion = this.preferences.get("reducedMotion");
        const systemReduced = this.preferences.isSystemReducedMotion();

        const section = document.createElement("section");
        section.className = "settings-section";
        section.setAttribute("aria-labelledby", "settings-accessibility-heading");

        const heading = document.createElement("h3");
        heading.id = "settings-accessibility-heading";
        heading.className = "settings-section-title";
        heading.textContent = this.i18n.t("accessibility.title");

        // Tamanho da fonte
        const fontFieldset = document.createElement("fieldset");
        fontFieldset.className = "settings-fieldset";

        const fontLegend = document.createElement("legend");
        fontLegend.className = "settings-field-label";
        fontLegend.textContent = this.i18n.t("accessibility.fontSize");

        const fontGroup = document.createElement("div");
        fontGroup.className = "settings-segmented";
        fontGroup.setAttribute("role", "radiogroup");
        fontGroup.setAttribute("aria-label", this.i18n.t("accessibility.fontSize"));

        const sizes = [
            { value: "small", labelKey: "accessibility.fontSmall" },
            { value: "normal", labelKey: "accessibility.fontNormal" },
            { value: "large", labelKey: "accessibility.fontLarge" }
        ];

        sizes.forEach((size) => {
            const btn = document.createElement("button");
            btn.type = "button";
            btn.className = `settings-segment-option${currentSize === size.value ? " is-active" : ""}`;
            btn.setAttribute("role", "radio");
            btn.setAttribute("aria-checked", String(currentSize === size.value));
            btn.dataset.value = size.value;
            btn.textContent = this.i18n.t(size.labelKey);
            btn.addEventListener("click", () => {
                this.preferences.update({ fontSize: size.value });
                this.onSaved?.();
            });
            fontGroup.append(btn);
        });

        fontFieldset.append(fontLegend, fontGroup);

        // Reduzir animações
        const toggleRow = document.createElement("div");
        toggleRow.className = "settings-toggle-row";

        const toggleText = document.createElement("div");
        toggleText.className = "settings-toggle-copy";

        const toggleLabel = document.createElement("span");
        toggleLabel.id = "reduced-motion-label";
        toggleLabel.className = "settings-field-label";
        toggleLabel.textContent = this.i18n.t("accessibility.reducedMotion");

        const toggleDesc = document.createElement("span");
        toggleDesc.id = "reduced-motion-desc";
        toggleDesc.className = "settings-hint";
        toggleDesc.textContent = systemReduced && !reducedMotion
            ? this.i18n.t("accessibility.systemReducedMotionActive")
            : this.i18n.t("accessibility.reducedMotionDesc");

        toggleText.append(toggleLabel, toggleDesc);

        const switchBtn = document.createElement("button");
        switchBtn.type = "button";
        switchBtn.className = `settings-switch${reducedMotion ? " is-checked" : ""}`;
        switchBtn.setAttribute("role", "switch");
        switchBtn.setAttribute("aria-checked", String(reducedMotion));
        switchBtn.setAttribute("aria-labelledby", "reduced-motion-label");
        switchBtn.setAttribute("aria-describedby", "reduced-motion-desc");
        const thumb = document.createElement("span");
        thumb.className = "settings-switch-thumb";
        thumb.setAttribute("aria-hidden", "true");
        switchBtn.appendChild(thumb);
        switchBtn.addEventListener("click", () => {
            this.preferences.update({ reducedMotion: !this.preferences.get("reducedMotion") });
            this.onSaved?.();
        });

        toggleRow.append(toggleText, switchBtn);
        section.append(heading, fontFieldset, toggleRow);
        this.container.replaceChildren(section);
    }
}
