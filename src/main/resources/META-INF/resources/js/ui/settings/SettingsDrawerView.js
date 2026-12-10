import { trapFocusInContainer } from "../FocusTrap.js";
import { AppearanceSettingsView } from "./AppearanceSettingsView.js";
import { AccessibilitySettingsView } from "./AccessibilitySettingsView.js";
import { LanguageSettingsView } from "./LanguageSettingsView.js";
import { MapPreferencesView } from "./MapPreferencesView.js";

export class SettingsDrawerView {
    constructor({ root, backdrop, preferences, i18n, onBeforeOpen, onVisibilityChange }) {
        this.root = root;
        this.backdrop = backdrop;
        this.preferences = preferences;
        this.i18n = i18n;
        this.onBeforeOpen = onBeforeOpen;
        this.onVisibilityChange = onVisibilityChange;
        this.previouslyFocused = null;
        this.statusTimer = null;

        this.closeButton = root.querySelector("#close-settings");
        this.resetButton = root.querySelector("#reset-settings");
        this.statusMessage = root.querySelector("#settings-status");

        const onSaved = () => this.showStatus(this.i18n.t("settings.saved"));

        this.sections = [
            new AppearanceSettingsView({
                container: root.querySelector("#settings-appearance"),
                preferences,
                i18n,
                onSaved
            }),
            new AccessibilitySettingsView({
                container: root.querySelector("#settings-accessibility"),
                preferences,
                i18n,
                onSaved
            }),
            new LanguageSettingsView({
                container: root.querySelector("#settings-language"),
                preferences,
                i18n,
                onSaved
            }),
            new MapPreferencesView({
                container: root.querySelector("#settings-map-prefs"),
                preferences,
                i18n,
                onSaved
            })
        ];

        this.closeButton.addEventListener("click", () => this.close());
        this.backdrop.addEventListener("click", () => this.close());
        this.resetButton.addEventListener("click", () => {
            this.preferences.reset();
            this.showStatus(this.i18n.t("settings.restored"));
        });

        this.preferences.subscribe(() => this.renderSections());
        this.i18n.subscribe(() => this.renderSections());

        document.addEventListener("keydown", (event) => {
            if (!this.isOpen()) return;
            if (event.key === "Escape") {
                event.preventDefault();
                this.close();
                return;
            }
            trapFocusInContainer(event, this.root);
        });
    }

    renderSections() {
        const activeId = document.activeElement?.id;
        this.sections.forEach((section) => section.render());
        if (activeId && this.isOpen()) {
            const restored = this.root.querySelector(`#${CSS.escape(activeId)}`);
            if (restored) restored.focus();
        }
    }

    showStatus(text) {
        if (!this.statusMessage) return;
        this.statusMessage.textContent = text;
        window.clearTimeout(this.statusTimer);
        this.statusTimer = window.setTimeout(() => {
            if (this.statusMessage) this.statusMessage.textContent = "";
        }, 3000);
    }

    open(triggerElement = null) {
        this.onBeforeOpen?.();
        this.previouslyFocused = triggerElement ?? document.activeElement;
        this.renderSections();
        this.root.classList.add("is-open");
        this.backdrop.classList.add("is-open");
        this.root.setAttribute("aria-hidden", "false");
        document.body.classList.add("drawer-open");
        this.onVisibilityChange?.();
        this.closeButton.focus();
    }

    close({ restoreFocus = true } = {}) {
        if (!this.isOpen()) return;
        this.root.classList.remove("is-open");
        this.backdrop.classList.remove("is-open");
        this.root.setAttribute("aria-hidden", "true");
        document.body.classList.remove("drawer-open");
        this.onVisibilityChange?.();
        if (restoreFocus && this.previouslyFocused && typeof this.previouslyFocused.focus === "function") {
            this.previouslyFocused.focus();
        }
        this.previouslyFocused = null;
    }

    isOpen() {
        return this.root.classList.contains("is-open");
    }
}
