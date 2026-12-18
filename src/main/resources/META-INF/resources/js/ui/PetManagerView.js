import {
    BREEDS_BY_SPECIES,
    PET_SEX_OPTIONS,
    PET_SIZE_OPTIONS,
    PET_SPECIES,
    SPECIAL_BREED_VALUES
} from "../config/PetCatalog.js";
import { trapFocusInContainer } from "./FocusTrap.js";

const MAX_PHOTO_BYTES = 10 * 1024 * 1024;
const ALLOWED_MIME_TYPES = new Set(["image/png", "image/jpeg", "image/webp"]);

export class PetManagerView {
    constructor({
        listContainer,
        drawer,
        backdrop,
        addButtons,
        api,
        i18n,
        onBeforeOpenDrawer,
        onPetsChanged
    }) {
        this.listContainer = listContainer;
        this.drawer = drawer;
        this.backdrop = backdrop;
        this.api = api;
        this.i18n = i18n;
        this.onBeforeOpenDrawer = onBeforeOpenDrawer;
        this.onPetsChanged = onPetsChanged;

        this.pets = [];
        this.editingPetId = null;
        this.photoDataUrl = null;
        this.lastTrigger = null;

        this.form = drawer.querySelector("#pet-form");
        this.titleEl = drawer.querySelector("#pet-drawer-title");
        this.closeBtn = drawer.querySelector("#close-pet-drawer");
        this.nameInput = drawer.querySelector("#pet-name");
        this.speciesSelect = drawer.querySelector("#pet-species");
        this.breedSelect = drawer.querySelector("#pet-breed-select");
        this.breedCustomWrap = drawer.querySelector("#pet-breed-custom-wrap");
        this.breedCustomInput = drawer.querySelector("#pet-breed-custom");
        this.extraDetails = drawer.querySelector("#pet-extra-details");
        this.sexSelect = drawer.querySelector("#pet-sex");
        this.birthDateInput = drawer.querySelector("#pet-birthdate");
        this.ageInput = drawer.querySelector("#pet-approx-age");
        this.sizeSelect = drawer.querySelector("#pet-size");
        this.photoInput = drawer.querySelector("#pet-photo-file");
        this.photoTriggerBtn = drawer.querySelector("#pet-photo-trigger");
        this.photoPlaceholder = drawer.querySelector("#pet-photo-placeholder");
        this.photoPreviewImg = drawer.querySelector("#pet-photo-preview");
        this.removePhotoBtn = drawer.querySelector("#pet-photo-remove");
        this.notesInput = drawer.querySelector("#pet-notes");
        this.messageEl = drawer.querySelector("#pet-form-message");
        this.submitBtn = drawer.querySelector("#pet-submit-btn");

        if (this.birthDateInput) {
            this.birthDateInput.max = new Date().toISOString().slice(0, 10);
        }

        addButtons.forEach((btn) => {
            btn?.addEventListener("click", () => this.openCreate(btn));
        });

        this.closeBtn.addEventListener("click", () => this.closeDrawer());
        this.backdrop.addEventListener("click", () => this.closeDrawer());

        this.speciesSelect.addEventListener("change", () => {
            this.populateBreedOptions(this.speciesSelect.value);
        });

        this.breedSelect.addEventListener("change", () => {
            const isOther = this.breedSelect.value === SPECIAL_BREED_VALUES.OTHER;
            this.breedCustomWrap.hidden = !isOther;
            if (isOther) {
                this.breedCustomInput.focus();
            } else {
                this.breedCustomInput.value = "";
            }
        });

        this.photoTriggerBtn?.addEventListener("click", () => this.photoInput?.click());
        this.photoInput.addEventListener("change", () => this.handlePhotoSelected());
        this.removePhotoBtn.addEventListener("click", () => {
            this.photoDataUrl = null;
            this.photoInput.value = "";
            this.syncPhotoPreview();
        });

        this.form.addEventListener("submit", (event) => this.handleSubmit(event));

        document.addEventListener("keydown", (event) => {
            if (!this.isOpen()) return;
            if (event.key === "Escape") {
                event.preventDefault();
                this.closeDrawer();
                return;
            }
            trapFocusInContainer(event, this.drawer);
        });

        this.populateStaticSelects();
        this.populateBreedOptions(this.speciesSelect.value || "DOG");
        this.i18n.subscribe(() => {
            const currentSpecies = this.speciesSelect.value || "DOG";
            const currentSex = this.sexSelect.value;
            const currentSize = this.sizeSelect.value;
            const currentBreed = this.getSelectedBreedValue();
            this.populateStaticSelects();
            this.speciesSelect.value = currentSpecies;
            this.sexSelect.value = currentSex;
            this.sizeSelect.value = currentSize;
            this.populateBreedOptions(currentSpecies, currentBreed);
            this.renderList();
        });
    }

    t(key, params) {
        return this.i18n.t(key, params);
    }

    setPets(pets) {
        this.pets = Array.isArray(pets) ? pets : [];
        this.renderList();
    }

    getPets() {
        return this.pets;
    }

    isOpen() {
        return this.drawer.classList.contains("is-open");
    }

    populateStaticSelects() {
        this.speciesSelect.replaceChildren();
        PET_SPECIES.forEach((species) => {
            const opt = document.createElement("option");
            opt.value = species;
            opt.textContent = this.t(`pets.species.${species}`);
            this.speciesSelect.append(opt);
        });

        this.sexSelect.replaceChildren();
        const emptySex = document.createElement("option");
        emptySex.value = "";
        emptySex.textContent = this.t("common.notInformed");
        this.sexSelect.append(emptySex);
        PET_SEX_OPTIONS.forEach((sex) => {
            const opt = document.createElement("option");
            opt.value = sex;
            opt.textContent = this.t(`pets.sex.${sex}`);
            this.sexSelect.append(opt);
        });

        this.sizeSelect.replaceChildren();
        const emptySize = document.createElement("option");
        emptySize.value = "";
        emptySize.textContent = this.t("common.notInformed");
        this.sizeSelect.append(emptySize);
        PET_SIZE_OPTIONS.forEach((size) => {
            const opt = document.createElement("option");
            opt.value = size;
            opt.textContent = this.t(`pets.size.${size}`);
            this.sizeSelect.append(opt);
        });
    }

    populateBreedOptions(species, preselectedBreed = "") {
        const catalog = BREEDS_BY_SPECIES[species] ?? [];
        this.breedSelect.replaceChildren();

        const defaultEmpty = document.createElement("option");
        defaultEmpty.value = "";
        defaultEmpty.textContent = this.t("pets.breedOptionalPlaceholder");
        this.breedSelect.append(defaultEmpty);

        const mixedOpt = document.createElement("option");
        mixedOpt.value = SPECIAL_BREED_VALUES.MIXED;
        mixedOpt.textContent = this.t("pets.breedMixed");
        this.breedSelect.append(mixedOpt);

        const unknownOpt = document.createElement("option");
        unknownOpt.value = SPECIAL_BREED_VALUES.UNKNOWN;
        unknownOpt.textContent = this.t("pets.breedUnknown");
        this.breedSelect.append(unknownOpt);

        catalog.forEach((breedName) => {
            const opt = document.createElement("option");
            opt.value = breedName;
            opt.textContent = breedName;
            this.breedSelect.append(opt);
        });

        const otherOpt = document.createElement("option");
        otherOpt.value = SPECIAL_BREED_VALUES.OTHER;
        otherOpt.textContent = this.t("pets.breedOther");
        this.breedSelect.append(otherOpt);

        if (!preselectedBreed) {
            this.breedSelect.value = "";
            this.breedCustomWrap.hidden = true;
            this.breedCustomInput.value = "";
            return;
        }

        const mixedLabel = this.t("pets.breedMixed");
        const unknownLabel = this.t("pets.breedUnknown");
        if (preselectedBreed === mixedLabel || preselectedBreed === "Sem raça definida") {
            this.breedSelect.value = SPECIAL_BREED_VALUES.MIXED;
            this.breedCustomWrap.hidden = true;
            this.breedCustomInput.value = "";
        } else if (preselectedBreed === unknownLabel || preselectedBreed === "Não sei") {
            this.breedSelect.value = SPECIAL_BREED_VALUES.UNKNOWN;
            this.breedCustomWrap.hidden = true;
            this.breedCustomInput.value = "";
        } else if (catalog.includes(preselectedBreed)) {
            this.breedSelect.value = preselectedBreed;
            this.breedCustomWrap.hidden = true;
            this.breedCustomInput.value = "";
        } else {
            this.breedSelect.value = SPECIAL_BREED_VALUES.OTHER;
            this.breedCustomWrap.hidden = false;
            this.breedCustomInput.value = preselectedBreed;
        }
    }

    getSelectedBreedValue() {
        const val = this.breedSelect.value;
        if (!val) return "";
        if (val === SPECIAL_BREED_VALUES.MIXED) return this.t("pets.breedMixed");
        if (val === SPECIAL_BREED_VALUES.UNKNOWN) return this.t("pets.breedUnknown");
        if (val === SPECIAL_BREED_VALUES.OTHER) return this.breedCustomInput.value.trim();
        return val;
    }

    openCreate(trigger) {
        this.editingPetId = null;
        this.lastTrigger = trigger;
        this.form.reset();
        this.photoDataUrl = null;
        this.speciesSelect.value = "DOG";
        this.populateBreedOptions("DOG", "");
        this.extraDetails.open = false;
        this.syncPhotoPreview();
        this.titleEl.textContent = this.t("pets.addTitle");
        this.submitBtn.textContent = this.t("pets.saveNew");
        this.messageEl.textContent = "";
        this.messageEl.classList.remove("is-success");
        this.openDrawer();
    }

    openEdit(pet, trigger) {
        this.editingPetId = pet.id;
        this.lastTrigger = trigger;
        this.form.reset();
        this.nameInput.value = pet.name || "";
        this.speciesSelect.value = pet.species || "OTHER";
        this.populateBreedOptions(this.speciesSelect.value, pet.breed || "");
        this.sexSelect.value = pet.sex || "";
        this.birthDateInput.value = pet.birthDate || "";
        this.ageInput.value = pet.approximateAge || "";
        this.sizeSelect.value = pet.size || "";
        this.notesInput.value = pet.notes || "";
        this.photoDataUrl = pet.photoUrl || null;
        this.syncPhotoPreview();

        const hasExtra = Boolean(pet.sex || pet.birthDate || pet.approximateAge || pet.notes);
        this.extraDetails.open = hasExtra;

        this.titleEl.textContent = this.t("pets.editTitle");
        this.submitBtn.textContent = this.t("pets.saveChanges");
        this.messageEl.textContent = "";
        this.messageEl.classList.remove("is-success");
        this.openDrawer();
    }

    openDrawer() {
        this.onBeforeOpenDrawer?.();
        this.drawer.classList.add("is-open");
        this.backdrop.classList.add("is-open");
        this.drawer.setAttribute("aria-hidden", "false");
        document.body.classList.add("drawer-open");
        this.nameInput?.focus();
    }

    closeDrawer({ restoreFocus = true } = {}) {
        if (!this.isOpen()) return;
        this.drawer.classList.remove("is-open");
        this.backdrop.classList.remove("is-open");
        this.drawer.setAttribute("aria-hidden", "true");
        document.body.classList.remove("drawer-open");
        if (restoreFocus) {
            this.lastTrigger?.focus();
        }
    }

    handlePhotoSelected() {
        const file = this.photoInput.files?.[0];
        if (!file) return;
        this.messageEl.classList.remove("is-success");
        if (!ALLOWED_MIME_TYPES.has(file.type)) {
            this.messageEl.textContent = this.t("pets.photoInvalidType");
            this.photoInput.value = "";
            return;
        }
        if (file.size > MAX_PHOTO_BYTES) {
            this.messageEl.textContent = this.t("pets.photoTooLarge");
            this.photoInput.value = "";
            return;
        }
        const reader = new FileReader();
        reader.onload = () => {
            if (typeof reader.result === "string") {
                this.photoDataUrl = reader.result;
                this.messageEl.textContent = "";
                this.syncPhotoPreview();
            }
        };
        reader.readAsDataURL(file);
    }

    syncPhotoPreview() {
        const hasPhoto = Boolean(this.photoDataUrl);
        if (this.photoPreviewImg) {
            if (hasPhoto) {
                this.photoPreviewImg.src = this.photoDataUrl;
                this.photoPreviewImg.hidden = false;
            } else {
                this.photoPreviewImg.removeAttribute("src");
                this.photoPreviewImg.hidden = true;
            }
        }
        if (this.photoPlaceholder) {
            this.photoPlaceholder.hidden = hasPhoto;
        }
        if (this.removePhotoBtn) {
            this.removePhotoBtn.hidden = !hasPhoto;
        }
    }

    async handleSubmit(event) {
        event.preventDefault();
        this.messageEl.classList.remove("is-success");
        const name = this.nameInput.value.trim();
        if (!name) {
            this.messageEl.textContent = this.t("pets.nameRequired");
            this.nameInput.focus();
            return;
        }

        const payload = {
            name,
            species: this.speciesSelect.value,
            breed: this.getSelectedBreedValue() || null,
            sex: this.sexSelect.value || null,
            birthDate: this.birthDateInput.value || null,
            approximateAge: this.ageInput.value.trim() || null,
            size: this.sizeSelect.value || null,
            photoUrl: this.photoDataUrl || null,
            notes: this.notesInput.value.trim() || null
        };

        this.submitBtn.disabled = true;
        this.messageEl.textContent = this.t("pets.saving");

        try {
            if (this.editingPetId) {
                const updated = await this.api.updateMyPet(this.editingPetId, payload);
                this.pets = this.pets.map((item) => (item.id === updated.id ? updated : item));
            } else {
                const created = await this.api.createMyPet(payload);
                this.pets = [created, ...this.pets];
            }
            this.renderList();
            this.onPetsChanged?.(this.pets);
            this.closeDrawer();
        } catch (error) {
            this.messageEl.textContent = error.message || this.t("pets.saveError");
        } finally {
            this.submitBtn.disabled = false;
        }
    }

    async handleDelete(pet) {
        const confirmed = window.confirm(this.t("pets.deleteConfirm", { name: pet.name }));
        if (!confirmed) return;
        try {
            await this.api.deleteMyPet(pet.id);
            this.pets = this.pets.filter((item) => item.id !== pet.id);
            this.renderList();
            this.onPetsChanged?.(this.pets);
        } catch (error) {
            window.alert(error.message || this.t("pets.deleteError"));
        }
    }

    renderList() {
        this.listContainer.replaceChildren();

        if (this.pets.length === 0) {
            const empty = document.createElement("div");
            empty.className = "pet-empty-state";

            const heading = document.createElement("h3");
            heading.textContent = this.t("pets.emptyTitle");
            const desc = document.createElement("p");
            desc.className = "map-caption";
            desc.textContent = this.t("pets.emptyDesc");

            const cta = document.createElement("button");
            cta.type = "button";
            cta.className = "menu-button";
            cta.textContent = this.t("pets.emptyCta");
            cta.addEventListener("click", () => this.openCreate(cta));

            empty.append(heading, desc, cta);
            this.listContainer.append(empty);
            return;
        }

        const grid = document.createElement("div");
        grid.className = "pet-cards-grid";

        this.pets.forEach((pet) => {
            const card = document.createElement("article");
            card.className = "pet-card";

            const header = document.createElement("div");
            header.className = "pet-card-header";

            if (pet.photoUrl) {
                const img = document.createElement("img");
                img.className = "pet-avatar-photo";
                img.src = pet.photoUrl;
                img.alt = pet.name;
                header.append(img);
            } else {
                const avatar = document.createElement("div");
                avatar.className = "profile-avatar pet-avatar-monogram";
                avatar.setAttribute("aria-hidden", "true");
                avatar.textContent = (pet.name || "P").slice(0, 2).toUpperCase();
                header.append(avatar);
            }

            const titleWrap = document.createElement("div");
            titleWrap.className = "pet-card-heading";
            const nameEl = document.createElement("h3");
            nameEl.textContent = pet.name;
            const speciesPill = document.createElement("span");
            speciesPill.className = "specialty";
            speciesPill.textContent = this.t(`pets.species.${pet.species}`);
            titleWrap.append(nameEl, speciesPill);
            header.append(titleWrap);

            const metaList = document.createElement("dl");
            metaList.className = "detail-grid pet-meta-grid";
            if (pet.breed) {
                metaList.append(this.metaPair(this.t("pets.breed"), pet.breed));
            }
            if (pet.sex) {
                metaList.append(this.metaPair(this.t("pets.sexLabel"), this.t(`pets.sex.${pet.sex}`)));
            }
            if (pet.size) {
                metaList.append(this.metaPair(this.t("pets.sizeLabel"), this.t(`pets.size.${pet.size}`)));
            }
            const ageText = this.formatPetAge(pet);
            if (ageText) {
                metaList.append(this.metaPair(this.t("pets.ageLabel"), ageText));
            }

            card.append(header);
            if (metaList.childElementCount > 0) {
                card.append(metaList);
            }
            if (pet.notes) {
                const notesEl = document.createElement("p");
                notesEl.className = "pet-card-notes";
                notesEl.textContent = pet.notes;
                card.append(notesEl);
            }

            const actions = document.createElement("div");
            actions.className = "pet-card-actions";
            const editBtn = document.createElement("button");
            editBtn.type = "button";
            editBtn.className = "text-button";
            editBtn.textContent = this.t("pets.editAction");
            editBtn.addEventListener("click", () => this.openEdit(pet, editBtn));

            const deleteBtn = document.createElement("button");
            deleteBtn.type = "button";
            deleteBtn.className = "danger-button";
            deleteBtn.textContent = this.t("pets.deleteAction");
            deleteBtn.addEventListener("click", () => this.handleDelete(pet));

            actions.append(editBtn, deleteBtn);
            card.append(actions);
            grid.append(card);
        });

        this.listContainer.append(grid);
    }

    formatPetAge(pet) {
        if (pet.approximateAge) return pet.approximateAge;
        if (!pet.birthDate) return "";
        const birth = new Date(`${pet.birthDate}T00:00:00`);
        if (Number.isNaN(birth.getTime())) return pet.birthDate;
        const now = new Date();
        let years = now.getFullYear() - birth.getFullYear();
        let months = now.getMonth() - birth.getMonth();
        if (months < 0) {
            years -= 1;
            months += 12;
        }
        if (years > 0) {
            return years === 1 ? this.t("pets.ageYearSingular") : this.t("pets.ageYearPlural", { count: years });
        }
        return months <= 1 ? this.t("pets.ageMonthSingular") : this.t("pets.ageMonthPlural", { count: months });
    }

    metaPair(term, value) {
        const row = document.createElement("div");
        row.className = "detail-pair";
        const dt = document.createElement("dt");
        dt.textContent = term;
        const dd = document.createElement("dd");
        dd.textContent = value;
        row.append(dt, dd);
        return row;
    }
}
