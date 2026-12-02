const PLACEHOLDER_MESSAGES = {
    settings: "Configurações estarão disponíveis em breve.",
    profile: "Criação de perfil estará disponível em breve.",
    help: "A central de ajuda estará disponível em breve.",
    ai: "O assistente de IA estará disponível em breve."
};

export class LeftMenuDrawerView {
    constructor({ root, backdrop, openButton, onVisibilityChange }) {
        this.root = root;
        this.backdrop = backdrop;
        this.openButton = openButton;
        this.onVisibilityChange = onVisibilityChange;
        this.message = root.querySelector("#left-menu-message");

        openButton.addEventListener("click", () => this.open());
        root.querySelector("#close-left-menu").addEventListener("click", () => this.close());
        backdrop.addEventListener("click", () => this.close());

        root.querySelectorAll("[data-menu-action]").forEach((button) => {
            button.addEventListener("click", () => {
                const action = button.getAttribute("data-menu-action");
                this.message.textContent = PLACEHOLDER_MESSAGES[action] ?? "Disponível em breve.";
            });
        });

        document.addEventListener("keydown", (event) => {
            if (event.key === "Escape" && this.isOpen()) this.close();
        });
    }

    open() {
        this.message.textContent = "";
        this.root.classList.add("is-open");
        this.backdrop.classList.add("is-open");
        this.root.setAttribute("aria-hidden", "false");
        this.openButton.setAttribute("aria-expanded", "true");
        document.body.classList.add("left-drawer-open");
        this.onVisibilityChange?.();
    }

    close() {
        this.root.classList.remove("is-open");
        this.backdrop.classList.remove("is-open");
        this.root.setAttribute("aria-hidden", "true");
        this.openButton.setAttribute("aria-expanded", "false");
        document.body.classList.remove("left-drawer-open");
        this.onVisibilityChange?.();
    }

    isOpen() {
        return this.root.classList.contains("is-open");
    }
}