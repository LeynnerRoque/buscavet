export class VetDrawerMenuView {
    constructor({ root, backdrop, openButton, api, map, onCreated }) {
        this.root = root;
        this.backdrop = backdrop;
        this.openButton = openButton;
        this.api = api;
        this.map = map;
        this.onCreated = onCreated;
        this.form = root.querySelector("#vet-form");
        this.message = root.querySelector("#drawer-message");
        this.options = root.querySelector("#specialty-options");
        this.latitude = root.querySelector("#vet-latitude");
        this.longitude = root.querySelector("#vet-longitude");
        this.submitButton = root.querySelector("#submit-vet");
        this.pickButton = root.querySelector("#pick-map-location");
        this.specialtiesLoaded = false;
        this.waitingForLocation = false;

        openButton.addEventListener("click", () => this.open());
        root.querySelector("#close-drawer").addEventListener("click", () => this.close());
        backdrop.addEventListener("click", () => this.close());
        root.querySelector("#use-map-center").addEventListener("click", () => {
            this.updateCoordinates(map.getCenterCoordinates());
            this.setMessage("Coordenadas atualizadas pelo centro do mapa.", false);
        });
        this.pickButton.addEventListener("click", () => {
            this.waitingForLocation = true;
            map.setPickMode(true);
            this.pickButton.classList.add("is-active");
            this.setMessage("Clique no mapa para marcar o endereço do consultório.", false);
            this.close({ preservePickMode: true });
        });
        this.form.addEventListener("submit", (event) => this.submit(event));
        document.addEventListener("keydown", (event) => {
            if (event.key === "Escape" && this.isOpen()) this.close();
        });
    }

    async open() {
        this.waitingForLocation = false;
        this.map.setPickMode(false);
        this.root.classList.add("is-open");
        this.backdrop.classList.add("is-open");
        this.root.setAttribute("aria-hidden", "false");
        this.openButton.setAttribute("aria-expanded", "true");
        document.body.classList.add("drawer-open");
        this.updateCoordinates(this.map.getCenterCoordinates());
        if (!this.specialtiesLoaded) await this.loadSpecialties();
        this.root.querySelector("#vet-name").focus();
    }

    close({ preservePickMode = false } = {}) {
        this.root.classList.remove("is-open");
        this.backdrop.classList.remove("is-open");
        this.root.setAttribute("aria-hidden", "true");
        this.openButton.setAttribute("aria-expanded", "false");
        document.body.classList.remove("drawer-open");
        if (!preservePickMode) {
            this.waitingForLocation = false;
            this.map.setPickMode(false);
        }
        this.pickButton.classList.remove("is-active");
        this.map.invalidateSize();
    }

    isOpen() {
        return this.root.classList.contains("is-open");
    }

    updateCoordinates(location) {
        this.latitude.value = location.latitude.toFixed(6);
        this.longitude.value = location.longitude.toFixed(6);
        this.pickButton.classList.remove("is-active");
    }

    onMapLocationSelected(location) {
        this.updateCoordinates(location);
        if (this.waitingForLocation) this.open();
    }

    async loadSpecialties() {
        try {
            const specialties = await this.api.listSpecialties();
            this.options.replaceChildren();
            specialties.forEach((specialty) => {
                const label = document.createElement("label");
                label.className = "specialty-option";
                const checkbox = document.createElement("input");
                checkbox.type = "checkbox";
                checkbox.name = "especialidades";
                checkbox.value = specialty.id;
                const name = document.createElement("span");
                name.textContent = specialty.nome;
                label.append(checkbox, name);
                this.options.append(label);
            });
            this.specialtiesLoaded = true;
        } catch (error) {
            this.options.textContent = error.message;
            this.setMessage(error.message);
        }
    }

    async submit(event) {
        event.preventDefault();
        const formData = new FormData(this.form);
        const specialties = formData.getAll("especialidades").map(Number);
        if (specialties.length === 0) {
            this.setMessage("Selecione ao menos uma especialidade.");
            return;
        }

        const payload = {
            nome: String(formData.get("nome")).trim(),
            crmv: String(formData.get("crmv")).trim(),
            email: String(formData.get("email")).trim(),
            telefone: String(formData.get("telefone") ?? "").trim(),
            cidade: String(formData.get("cidade")).trim(),
            latitude: Number(this.latitude.value),
            longitude: Number(this.longitude.value),
            especialidades: specialties
        };

        this.submitButton.disabled = true;
        this.setMessage("Salvando cadastro…", false);
        try {
            const created = await this.api.createVeterinarian(payload);
            await this.onCreated(created);
            this.form.reset();
            this.setMessage("Cadastro concluído e marcador adicionado ao mapa.", false);
            this.close();
        } catch (error) {
            this.setMessage(error.message);
        } finally {
            this.submitButton.disabled = false;
        }
    }

    setMessage(message, isError = true) {
        this.message.textContent = message;
        this.message.classList.toggle("is-success", !isError);
    }
}
