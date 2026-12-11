import { trapFocusInContainer } from "./FocusTrap.js";

export class LeftMenuDrawerView {
    constructor({ root, backdrop, openButton, i18n, onOpenSettings, onAction, onBeforeOpen, onVisibilityChange }) {
        this.root = root;
        this.backdrop = backdrop;
        this.openButton = openButton;
        this.i18n = i18n;
        this.onOpenSettings = onOpenSettings;
        this.onAction = onAction;
        this.onBeforeOpen = onBeforeOpen;
        this.onVisibilityChange = onVisibilityChange;
        this.closeButton = root.querySelector("#close-left-menu");
        this.message = root.querySelector("#left-menu-message");

        openButton.addEventListener("click", () => this.open());
        this.closeButton.addEventListener("click", () => this.close());
        backdrop.addEventListener("click", () => this.close());

        root.querySelectorAll("[data-menu-action]").forEach((button) => {
            button.addEventListener("click", () => {
                const action = button.getAttribute("data-menu-action");
                if (action === "settings") {
                    this.close({ restoreFocus: false });
                    this.onOpenSettings?.(this.openButton);
                    return;
                }
                if (this.onAction?.(action, button) === true) {
                    this.close({ restoreFocus: false });
                    return;
                }
                const key = `menu.placeholder.${action}`;
                const translated = this.i18n ? this.i18n.t(key) : "";
                this.message.textContent = translated && translated !== key
                    ? translated
                    : (this.i18n ? this.i18n.t("menu.placeholder.default") : "Disponível em breve.");
            });
        });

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

    open() {
        this.onBeforeOpen?.();
        this.message.textContent = "";
        this.root.classList.add("is-open");
        this.backdrop.classList.add("is-open");
        this.root.setAttribute("aria-hidden", "false");
        this.openButton.setAttribute("aria-expanded", "true");
        document.body.classList.add("left-drawer-open");
        this.onVisibilityChange?.();
        const firstAction = this.root.querySelector("[data-menu-action]") ?? this.closeButton;
        firstAction?.focus();
    }

    close({ restoreFocus = true } = {}) {
        if (!this.isOpen()) return;
        this.root.classList.remove("is-open");
        this.backdrop.classList.remove("is-open");
        this.root.setAttribute("aria-hidden", "true");
        this.openButton.setAttribute("aria-expanded", "false");
        document.body.classList.remove("left-drawer-open");
        this.onVisibilityChange?.();
        if (restoreFocus) {
            this.openButton?.focus();
        }
    }

    isOpen() {
        return this.root.classList.contains("is-open");
    }
}
