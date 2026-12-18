const FOCUSABLE_SELECTOR = [
    "a[href]",
    "button:not([disabled])",
    "input:not([disabled]):not([type='hidden'])",
    "select:not([disabled])",
    "textarea:not([disabled])",
    "[tabindex]:not([tabindex='-1'])"
].join(", ");

export function getFocusableElements(container) {
    if (!container) return [];
    return Array.from(container.querySelectorAll(FOCUSABLE_SELECTOR)).filter((el) => {
        if (el.hasAttribute("hidden")) return false;
        const style = window.getComputedStyle(el);
        return style.display !== "none" && style.visibility !== "hidden";
    });
}

export function trapFocusInContainer(event, container) {
    if (event.key !== "Tab") return;
    const focusables = getFocusableElements(container);
    if (focusables.length === 0) return;

    const first = focusables[0];
    const last = focusables[focusables.length - 1];
    const active = document.activeElement;

    if (event.shiftKey) {
        if (active === first || !container.contains(active)) {
            event.preventDefault();
            last.focus();
        }
    } else if (active === last || !container.contains(active)) {
        event.preventDefault();
        first.focus();
    }
}

export class FocusTrap {
    constructor(container, { onEscape } = {}) {
        this.container = container;
        this.onEscape = onEscape;
        this.previousFocus = null;
        this.active = false;
        this.handleKeydown = (event) => {
            if (!this.active) return;
            if (event.key === "Escape") {
                event.preventDefault();
                this.onEscape?.();
                return;
            }
            trapFocusInContainer(event, this.container);
        };
    }

    activate(triggerElement = null) {
        this.previousFocus = triggerElement || document.activeElement;
        if (!this.active) {
            this.active = true;
            document.addEventListener("keydown", this.handleKeydown);
        }
        const focusables = getFocusableElements(this.container);
        if (focusables.length > 0) {
            focusables[0].focus();
        } else {
            this.container?.focus?.();
        }
    }

    deactivate({ restoreFocus = true } = {}) {
        if (this.active) {
            this.active = false;
            document.removeEventListener("keydown", this.handleKeydown);
        }
        if (restoreFocus && this.previousFocus && typeof this.previousFocus.focus === "function") {
            this.previousFocus.focus();
        }
        this.previousFocus = null;
    }
}
