import { trapFocusInContainer } from "./FocusTrap.js";

export const DEFAULT_FILTERS = Object.freeze({
    hours: "all",
    types: [],
    wildAnimals: false,
    exoticAnimals: false,
    emergency: false,
    surgery: false,
    hospitalization: false,
    radiusKm: 2
});

export class EstablishmentFilterView {
    constructor({ panel, backdrop, openButton, badge, onBeforeOpen, onApply }) {
        this.panel = panel;
        this.backdrop = backdrop;
        this.openButton = openButton;
        this.badge = badge;
        this.onBeforeOpen = onBeforeOpen;
        this.onApply = onApply;
        this.form = panel.querySelector("#filters-form");
        this.closeButton = panel.querySelector("#close-filters");

        openButton.addEventListener("click", () => this.toggle());
        this.closeButton.addEventListener("click", () => this.close());
        backdrop.addEventListener("click", () => this.close());
        panel.querySelector("#reset-filters").addEventListener("click", () => this.reset());

        this.form.addEventListener("submit", (event) => {
            event.preventDefault();
            const filters = this.readFilters();
            this.updateBadge(filters);
            this.onApply(filters);
            this.close();
        });

        document.addEventListener("keydown", (event) => {
            if (!this.isOpen()) return;
            if (event.key === "Escape") {
                event.preventDefault();
                this.close();
                return;
            }
            trapFocusInContainer(event, this.panel);
        });
    }

    isOpen() {
        return this.panel.classList.contains("is-open");
    }

    toggle() {
        if (this.isOpen()) this.close();
        else this.open();
    }

    open() {
        this.onBeforeOpen?.();
        this.panel.classList.add("is-open");
        this.backdrop.classList.add("is-open");
        this.panel.setAttribute("aria-hidden", "false");
        this.openButton.setAttribute("aria-expanded", "true");
        document.body.classList.add("drawer-open");
        this.closeButton?.focus();
    }

    close({ restoreFocus = true } = {}) {
        if (!this.isOpen()) return;
        this.panel.classList.remove("is-open");
        this.backdrop.classList.remove("is-open");
        this.panel.setAttribute("aria-hidden", "true");
        this.openButton.setAttribute("aria-expanded", "false");
        document.body.classList.remove("drawer-open");
        if (restoreFocus) {
            this.openButton?.focus();
        }
    }

    readFilters() {
        const data = new FormData(this.form);
        return {
            hours: String(data.get("hours") ?? "all"),
            types: data.getAll("types").map(String),
            wildAnimals: data.get("wildAnimals") === "on",
            exoticAnimals: data.get("exoticAnimals") === "on",
            emergency: data.get("emergency") === "on",
            surgery: data.get("surgery") === "on",
            hospitalization: data.get("hospitalization") === "on",
            radiusKm: Number(data.get("radiusKm") ?? DEFAULT_FILTERS.radiusKm)
        };
    }

    reset() {
        this.form.reset();
        const defaultHours = this.form.querySelector('input[name="hours"][value="all"]');
        const defaultRadius = this.form.querySelector('input[name="radiusKm"][value="2"]');
        if (defaultHours) defaultHours.checked = true;
        if (defaultRadius) defaultRadius.checked = true;
        const filters = { ...DEFAULT_FILTERS, types: [] };
        this.updateBadge(filters);
        this.onApply(filters);
        this.close();
    }

    updateBadge(filters) {
        if (!this.badge) return;
        let count = 0;
        if (filters.hours !== "all") count++;
        count += filters.types.length;
        if (filters.wildAnimals) count++;
        if (filters.exoticAnimals) count++;
        if (filters.emergency) count++;
        if (filters.surgery) count++;
        if (filters.hospitalization) count++;
        if (filters.radiusKm !== DEFAULT_FILTERS.radiusKm) count++;

        this.badge.textContent = count > 0 ? String(count) : "";
        this.badge.hidden = count === 0;
    }
}
