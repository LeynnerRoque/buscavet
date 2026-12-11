export class MapPreferencesView {
    constructor({ container, preferences, i18n, onSaved }) {
        this.container = container;
        this.preferences = preferences;
        this.i18n = i18n;
        this.onSaved = onSaved;
        this.render();
    }

    render() {
        const currentView = this.preferences.get("mapView");
        const currentMarkerSize = this.preferences.get("markerSize");
        const mapAnimations = this.preferences.get("mapAnimations");
        const rememberMapView = this.preferences.get("rememberMapView");

        const section = document.createElement("section");
        section.className = "settings-section";
        section.setAttribute("aria-labelledby", "settings-map-heading");

        const heading = document.createElement("h3");
        heading.id = "settings-map-heading";
        heading.className = "settings-section-title";
        heading.textContent = this.i18n.t("mapPrefs.title");

        // Visualização inicial 2D / 3D
        const viewFieldset = document.createElement("fieldset");
        viewFieldset.className = "settings-fieldset";

        const viewLegend = document.createElement("legend");
        viewLegend.className = "settings-field-label";
        viewLegend.textContent = this.i18n.t("mapPrefs.initialView");

        const viewGroup = document.createElement("div");
        viewGroup.className = "settings-segmented";
        viewGroup.setAttribute("role", "radiogroup");
        viewGroup.setAttribute("aria-label", this.i18n.t("mapPrefs.initialView"));

        [
            { value: "2d", labelKey: "mapPrefs.view2d" },
            { value: "3d", labelKey: "mapPrefs.view3d" }
        ].forEach((opt) => {
            const btn = document.createElement("button");
            btn.type = "button";
            btn.className = `settings-segment-option${currentView === opt.value ? " is-active" : ""}`;
            btn.setAttribute("role", "radio");
            btn.setAttribute("aria-checked", String(currentView === opt.value));
            btn.dataset.value = opt.value;
            btn.textContent = this.i18n.t(opt.labelKey);
            btn.addEventListener("click", () => {
                this.preferences.update({ mapView: opt.value });
                this.onSaved?.();
            });
            viewGroup.append(btn);
        });
        viewFieldset.append(viewLegend, viewGroup);

        // Tamanho dos marcadores
        const markerFieldset = document.createElement("fieldset");
        markerFieldset.className = "settings-fieldset";

        const markerLegend = document.createElement("legend");
        markerLegend.className = "settings-field-label";
        markerLegend.textContent = this.i18n.t("mapPrefs.markerSize");

        const markerGroup = document.createElement("div");
        markerGroup.className = "settings-segmented";
        markerGroup.setAttribute("role", "radiogroup");
        markerGroup.setAttribute("aria-label", this.i18n.t("mapPrefs.markerSize"));

        [
            { value: "compact", labelKey: "mapPrefs.markerCompact" },
            { value: "normal", labelKey: "mapPrefs.markerNormal" },
            { value: "large", labelKey: "mapPrefs.markerLarge" }
        ].forEach((opt) => {
            const btn = document.createElement("button");
            btn.type = "button";
            btn.className = `settings-segment-option${currentMarkerSize === opt.value ? " is-active" : ""}`;
            btn.setAttribute("role", "radio");
            btn.setAttribute("aria-checked", String(currentMarkerSize === opt.value));
            btn.dataset.value = opt.value;
            btn.textContent = this.i18n.t(opt.labelKey);
            btn.addEventListener("click", () => {
                this.preferences.update({ markerSize: opt.value });
                this.onSaved?.();
            });
            markerGroup.append(btn);
        });
        markerFieldset.append(markerLegend, markerGroup);

        // Animações do mapa
        const animRow = this.buildSwitchRow({
            id: "map-animations",
            label: this.i18n.t("mapPrefs.animations"),
            desc: this.i18n.t("mapPrefs.animationsDesc"),
            checked: mapAnimations,
            onToggle: () => {
                this.preferences.update({ mapAnimations: !this.preferences.get("mapAnimations") });
                this.onSaved?.();
            }
        });

        // Lembrar última visualização (2D/3D)
        const rememberRow = this.buildSwitchRow({
            id: "remember-map-view",
            label: this.i18n.t("mapPrefs.rememberView"),
            desc: this.i18n.t("mapPrefs.rememberViewDesc"),
            checked: rememberMapView,
            onToggle: () => {
                this.preferences.update({ rememberMapView: !this.preferences.get("rememberMapView") });
                this.onSaved?.();
            }
        });

        section.append(heading, viewFieldset, markerFieldset, animRow, rememberRow);
        this.container.replaceChildren(section);
    }

    buildSwitchRow({ id, label, desc, checked, onToggle }) {
        const row = document.createElement("div");
        row.className = "settings-toggle-row";

        const copy = document.createElement("div");
        copy.className = "settings-toggle-copy";

        const labelEl = document.createElement("span");
        labelEl.id = `${id}-label`;
        labelEl.className = "settings-field-label";
        labelEl.textContent = label;

        const descEl = document.createElement("span");
        descEl.id = `${id}-desc`;
        descEl.className = "settings-hint";
        descEl.textContent = desc;

        copy.append(labelEl, descEl);

        const btn = document.createElement("button");
        btn.type = "button";
        btn.className = `settings-switch${checked ? " is-checked" : ""}`;
        btn.setAttribute("role", "switch");
        btn.setAttribute("aria-checked", String(checked));
        btn.setAttribute("aria-labelledby", `${id}-label`);
        btn.setAttribute("aria-describedby", `${id}-desc`);
        const thumb = document.createElement("span");
        thumb.className = "settings-switch-thumb";
        thumb.setAttribute("aria-hidden", "true");
        btn.appendChild(thumb);
        btn.addEventListener("click", onToggle);

        row.append(copy, btn);
        return row;
    }
}
