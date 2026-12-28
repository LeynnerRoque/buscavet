import { FocusTrap } from "./FocusTrap.js";
import { GeocodingService } from "../services/GeocodingService.js";
import { createInlineRatingBadge } from "./StarRatingComponent.js";
import { formatBrl } from "./CarePricingHelpers.js";

export class ServiceRequestWizardView {
    constructor({ drawer, backdrop, contentEl, closeBtn, api, i18n, getPets, getDefaultPetId, getUserLocation, onQuickAddPet, onRequestCreated, onBeforeOpen }) {
        this.drawer = drawer;
        this.backdrop = backdrop;
        this.contentEl = contentEl;
        this.closeBtn = closeBtn;
        this.api = api;
        this.i18n = i18n;
        this.geocoder = new GeocodingService(i18n);
        this.getPets = getPets;
        this.getDefaultPetId = getDefaultPetId;
        this.getUserLocation = getUserLocation;
        this.onQuickAddPet = onQuickAddPet;
        this.onRequestCreated = onRequestCreated;
        this.onBeforeOpen = onBeforeOpen;

        this.vet = null;
        this.step = 1;
        this.submitting = false;
        this.availableSlots = [];
        this.slotsLoading = false;
        this.state = this.createEmptyState();

        this.focusTrap = drawer ? new FocusTrap(drawer, { onEscape: () => this.close() }) : null;
        this.closeBtn?.addEventListener("click", () => this.close());
        this.backdrop?.addEventListener("click", () => this.close());
    }

    t(key, params) {
        return this.i18n ? this.i18n.t(key, params) : key;
    }

    createEmptyState() {
        const tomorrow = new Date(Date.now() + 24 * 60 * 60 * 1000);
        const yyyy = tomorrow.getFullYear();
        const mm = String(tomorrow.getMonth() + 1).padStart(2, "0");
        const dd = String(tomorrow.getDate()).padStart(2, "0");
        return {
            petId: "",
            petName: "",
            petSpecies: "DOG",
            specialty: "",
            modality: "CLINIC",
            urgency: "IMMEDIATE",
            scheduleDate: `${yyyy}-${mm}-${dd}`,
            scheduledAt: "",
            serviceAddress: "",
            serviceRegion: "",
            serviceAccessNotes: "",
            serviceLatitude: null,
            serviceLongitude: null,
            searchLatitude: null,
            searchLongitude: null,
            reason: "",
            notes: "",
            insuranceName: "",
            error: ""
        };
    }

    isOpen() {
        return Boolean(this.drawer?.classList.contains("is-open"));
    }

    open(vet, triggerEl = null) {
        if (!this.drawer || !vet) return;
        this.onBeforeOpen?.();
        this.vet = vet;
        this.step = 1;
        this.state = this.createEmptyState();

        const pets = this.getPets?.() ?? [];
        const defaultPetId = this.getDefaultPetId?.() || "";
        if (defaultPetId && pets.some((p) => String(p.id) === String(defaultPetId))) {
            this.state.petId = String(defaultPetId);
        } else if (pets.length === 1) {
            this.state.petId = String(pets[0].id);
        }

        const specs = Array.isArray(vet.especialidades) && vet.especialidades.length > 0
            ? vet.especialidades
            : ["Clínica Geral"];
        this.state.specialty = specs[0];
        const homeAvailable = Boolean(vet.homeService) && Number(vet.homeVisitPrice) > 0;
        const clinicAvailable = Number(vet.clinicPrice) > 0;
        this.state.modality = homeAvailable ? "HOME_VISIT" : (clinicAvailable ? "CLINIC" : (vet.homeService ? "HOME_VISIT" : "CLINIC"));

        // Separate Search Location from Destination Location (never silently treat search coords as home-visit address)
        const userLoc = this.getUserLocation?.();
        if (userLoc && Number.isFinite(userLoc.latitude) && Number.isFinite(userLoc.longitude)) {
            this.state.searchLatitude = userLoc.latitude;
            this.state.searchLongitude = userLoc.longitude;
        }

        this.drawer.classList.add("is-open");
        this.drawer.setAttribute("aria-hidden", "false");
        this.backdrop?.classList.add("is-open");
        this.render();
        this.focusTrap?.activate(triggerEl);
    }

    close({ restoreFocus = true } = {}) {
        if (!this.drawer) return;
        this.drawer.classList.remove("is-open");
        this.drawer.setAttribute("aria-hidden", "true");
        this.backdrop?.classList.remove("is-open");
        this.focusTrap?.deactivate({ restoreFocus });
    }

    refreshPets() {
        if (this.isOpen() && this.step === 1) {
            this.render();
        }
    }

    async loadSlotsForDate() {
        if (!this.vet || !this.state.scheduleDate) return;
        this.slotsLoading = true;
        this.availableSlots = [];
        this.render();
        try {
            const res = await this.api.getAvailability(this.vet.id, this.state.scheduleDate);
            this.availableSlots = Array.isArray(res?.slots) ? res.slots : [];
        } catch {
            this.availableSlots = [];
        } finally {
            this.slotsLoading = false;
            this.render();
        }
    }

    render() {
        if (!this.contentEl || !this.vet) return;
        this.contentEl.replaceChildren();

        // Stepper header
        const stepper = document.createElement("div");
        stepper.className = "wizard-stepper";
        stepper.setAttribute("aria-label", this.t("wizard.progressAria"));
        for (let i = 1; i <= 6; i++) {
            const dot = document.createElement("span");
            dot.className = `wizard-step-dot${i === this.step ? " is-current" : ""}${i < this.step ? " is-done" : ""}`;
            dot.textContent = String(i);
            stepper.append(dot);
        }

        const vetBanner = document.createElement("div");
        vetBanner.className = "wizard-vet-banner";
        const vetNameRow = document.createElement("div");
        vetNameRow.className = "bv-name-with-rating";
        const vetName = document.createElement("strong");
        vetName.textContent = this.vet.nome;
        vetNameRow.append(vetName);
        const vetRating = createInlineRatingBadge(this.vet.averageRating, this.vet.reviewCount, { i18n: this.i18n, size: 13 });
        if (vetRating) vetNameRow.append(vetRating);
        const vetMeta = document.createElement("span");
        vetMeta.className = "map-caption";
        vetMeta.textContent = [this.vet.crmv, this.vet.cidade].filter(Boolean).join(" · ");
        vetBanner.append(vetNameRow, vetMeta);

        const body = document.createElement("div");
        body.className = "wizard-body";

        if (this.step === 1) this.renderStepPet(body);
        else if (this.step === 2) this.renderStepSpecialty(body);
        else if (this.step === 3) this.renderStepModality(body);
        else if (this.step === 4) this.renderStepSchedule(body);
        else if (this.step === 5) this.renderStepDescription(body);
        else if (this.step === 6) this.renderStepReview(body);

        const errEl = document.createElement("p");
        errEl.className = "drawer-message";
        errEl.setAttribute("role", "status");
        errEl.setAttribute("aria-live", "polite");
        errEl.textContent = this.state.error || "";

        const footer = document.createElement("div");
        footer.className = "wizard-footer";
        if (this.step > 1) {
            const prevBtn = document.createElement("button");
            prevBtn.type = "button";
            prevBtn.className = "text-button";
            prevBtn.textContent = this.t("wizard.back");
            prevBtn.addEventListener("click", () => {
                this.state.error = "";
                this.step -= 1;
                this.render();
            });
            footer.append(prevBtn);
        }

        if (this.step < 6) {
            const nextBtn = document.createElement("button");
            nextBtn.type = "button";
            nextBtn.className = "submit-button";
            nextBtn.textContent = this.t("wizard.next");
            nextBtn.addEventListener("click", () => this.goNext());
            footer.append(nextBtn);
        } else {
            const submitBtn = document.createElement("button");
            submitBtn.type = "button";
            submitBtn.className = "submit-button";
            submitBtn.disabled = this.submitting;
            submitBtn.textContent = this.submitting ? this.t("tutor.sendingRequest") : this.t("wizard.submit");
            submitBtn.addEventListener("click", () => this.handleSubmit());
            footer.append(submitBtn);
        }

        this.contentEl.append(stepper, vetBanner, body, errEl, footer);
    }

    renderStepPet(container) {
        const title = document.createElement("h3");
        title.textContent = this.t("wizard.step1Title");
        container.append(title);

        const pets = this.getPets?.() ?? [];
        const list = document.createElement("div");
        list.className = "wizard-choice-list";

        pets.forEach((pet) => {
            const btn = document.createElement("button");
            btn.type = "button";
            btn.className = `wizard-choice-card${String(this.state.petId) === String(pet.id) ? " is-selected" : ""}`;
            if (pet.photoUrl) {
                const img = document.createElement("img");
                img.src = pet.photoUrl;
                img.alt = pet.name;
                img.className = "wizard-pet-thumb";
                btn.append(img);
            }
            const info = document.createElement("div");
            const name = document.createElement("strong");
            name.textContent = pet.name;
            const species = document.createElement("span");
            species.className = "map-caption";
            species.textContent = this.t(`pets.species.${pet.species}`);
            info.append(name, species);
            btn.append(info);
            btn.addEventListener("click", () => {
                this.state.petId = String(pet.id);
                this.state.error = "";
                this.render();
            });
            list.append(btn);
        });

        const manualBtn = document.createElement("button");
        manualBtn.type = "button";
        manualBtn.className = `wizard-choice-card${this.state.petId === "" ? " is-selected" : ""}`;
        const manualTitle = document.createElement("strong");
        manualTitle.textContent = this.t("wizard.noRegisteredPetOption");
        manualBtn.append(manualTitle);
        manualBtn.addEventListener("click", () => {
            this.state.petId = "";
            this.render();
        });
        list.append(manualBtn);
        container.append(list);

        if (this.state.petId === "") {
            const nameLabel = document.createElement("label");
            nameLabel.textContent = this.t("pets.name");
            const nameInput = document.createElement("input");
            nameInput.type = "text";
            nameInput.maxLength = 120;
            nameInput.value = this.state.petName;
            nameInput.placeholder = this.t("pets.namePlaceholder");
            nameInput.addEventListener("input", () => { this.state.petName = nameInput.value; });
            nameLabel.append(nameInput);

            const spLabel = document.createElement("label");
            spLabel.textContent = this.t("pets.species");
            const spSelect = document.createElement("select");
            ["DOG", "CAT", "BIRD", "REPTILE", "RODENT", "FISH", "OTHER"].forEach((code) => {
                const opt = document.createElement("option");
                opt.value = code;
                opt.textContent = this.t(`pets.species.${code}`);
                spSelect.append(opt);
            });
            spSelect.value = this.state.petSpecies || "DOG";
            spSelect.addEventListener("change", () => { this.state.petSpecies = spSelect.value; });
            spLabel.append(spSelect);

            container.append(nameLabel, spLabel);
        }

        if (this.onQuickAddPet) {
            const addPetBtn = document.createElement("button");
            addPetBtn.type = "button";
            addPetBtn.className = "text-button";
            addPetBtn.textContent = this.t("pets.addButton");
            addPetBtn.addEventListener("click", () => this.onQuickAddPet());
            container.append(addPetBtn);
        }
    }

    renderStepSpecialty(container) {
        const title = document.createElement("h3");
        title.textContent = this.t("wizard.step2Title");
        const hint = document.createElement("p");
        hint.className = "map-caption";
        hint.textContent = this.t("wizard.step2Hint");
        container.append(title, hint);

        const specs = Array.isArray(this.vet.especialidades) && this.vet.especialidades.length > 0
            ? this.vet.especialidades
            : ["Clínica Geral"];

        const list = document.createElement("div");
        list.className = "wizard-choice-list";
        specs.forEach((spec) => {
            const btn = document.createElement("button");
            btn.type = "button";
            btn.className = `wizard-choice-card${this.state.specialty === spec ? " is-selected" : ""}`;
            const label = document.createElement("strong");
            label.textContent = spec;
            btn.append(label);
            btn.addEventListener("click", () => {
                this.state.specialty = spec;
                this.state.error = "";
                this.render();
            });
            list.append(btn);
        });
        container.append(list);
    }

    renderStepModality(container) {
        const title = document.createElement("h3");
        title.textContent = this.t("wizard.step3Title");
        container.append(title);

        const list = document.createElement("div");
        list.className = "wizard-choice-list";

        const homePriceNum = Number(this.vet.homeVisitPrice);
        const homePriceConfigured = Number.isFinite(homePriceNum) && homePriceNum > 0;
        const homeAvailable = Boolean(this.vet.homeService) && homePriceConfigured;

        const clinicPriceNum = Number(this.vet.clinicPrice);
        const clinicAvailable = Number.isFinite(clinicPriceNum) && clinicPriceNum > 0;

        // Home visit option
        const homeBtn = document.createElement("button");
        homeBtn.type = "button";
        homeBtn.className = `wizard-choice-card${this.state.modality === "HOME_VISIT" ? " is-selected" : ""}`;
        homeBtn.disabled = !homeAvailable;
        const hTitle = document.createElement("strong");
        hTitle.textContent = homeAvailable
            ? `${this.t("care.modalityHome")} · ${formatBrl(homePriceNum)}`
            : this.t("care.modalityHome");
        const hDesc = document.createElement("span");
        hDesc.className = "map-caption";
        hDesc.textContent = !this.vet.homeService
            ? this.t("wizard.homeVisitUnavailable")
            : (!homePriceConfigured ? this.t("pricing.modalityPriceMissing") : this.t("wizard.homeVisitDesc"));
        homeBtn.append(hTitle, hDesc);
        homeBtn.addEventListener("click", () => {
            if (!homeAvailable) return;
            this.state.modality = "HOME_VISIT";
            this.state.error = "";
            this.render();
        });

        // Clinic option
        const clinicBtn = document.createElement("button");
        clinicBtn.type = "button";
        clinicBtn.className = `wizard-choice-card${this.state.modality === "CLINIC" ? " is-selected" : ""}`;
        clinicBtn.disabled = !clinicAvailable;
        const cTitle = document.createElement("strong");
        cTitle.textContent = clinicAvailable
            ? `${this.t("care.modalityClinic")} · ${formatBrl(clinicPriceNum)}`
            : this.t("care.modalityClinic");
        const cDesc = document.createElement("span");
        cDesc.className = "map-caption";
        const distPart = Number.isFinite(this.vet.distanceKm) ? ` · ${this.i18n.formatDistance(this.vet.distanceKm)}` : "";
        cDesc.textContent = clinicAvailable
            ? `${this.vet.cidade || this.t("common.notInformed")}${distPart}`
            : this.t("pricing.modalityPriceMissing");
        clinicBtn.append(cTitle, cDesc);
        clinicBtn.addEventListener("click", () => {
            if (!clinicAvailable) return;
            this.state.modality = "CLINIC";
            this.state.error = "";
            this.render();
        });

        list.append(homeBtn, clinicBtn);
        container.append(list);

        if (this.state.modality === "HOME_VISIT") {
            const addrBox = document.createElement("div");
            addrBox.className = "wizard-address-box";

            const privacyNote = document.createElement("p");
            privacyNote.className = "settings-hint";
            privacyNote.textContent = this.t("wizard.addressPrivacyNote");

            const geoRow = document.createElement("div");
            geoRow.className = "wizard-inline-actions";
            const gpsBtn = document.createElement("button");
            gpsBtn.type = "button";
            gpsBtn.className = "text-button";
            gpsBtn.textContent = this.t("wizard.useCurrentGps");
            gpsBtn.addEventListener("click", () => {
                if (!navigator.geolocation) return;
                gpsBtn.disabled = true;
                navigator.geolocation.getCurrentPosition(
                    (pos) => {
                        this.state.serviceLatitude = pos.coords.latitude;
                        this.state.serviceLongitude = pos.coords.longitude;
                        this.state.error = "";
                        gpsBtn.disabled = false;
                        this.render();
                    },
                    () => { gpsBtn.disabled = false; },
                    { enableHighAccuracy: true, timeout: 8000 }
                );
            });

            const geocodeBtn = document.createElement("button");
            geocodeBtn.type = "button";
            geocodeBtn.className = "text-button";
            geocodeBtn.textContent = this.t("wizard.locateAddress");
            geocodeBtn.addEventListener("click", async () => {
                if (!this.state.serviceAddress.trim()) return;
                geocodeBtn.disabled = true;
                try {
                    const loc = await this.geocoder.search(this.state.serviceAddress.trim());
                    this.state.serviceLatitude = loc.latitude;
                    this.state.serviceLongitude = loc.longitude;
                    this.state.error = "";
                } catch {
                    this.state.error = this.t("wizard.addressNotGeocoded");
                } finally {
                    geocodeBtn.disabled = false;
                    this.render();
                }
            });
            geoRow.append(gpsBtn, geocodeBtn);

            const addrLabel = document.createElement("label");
            addrLabel.textContent = this.t("wizard.fullAddressLabel");
            const addrInput = document.createElement("input");
            addrInput.type = "text";
            addrInput.maxLength = 320;
            addrInput.value = this.state.serviceAddress;
            addrInput.placeholder = this.t("wizard.fullAddressPlaceholder");
            addrInput.addEventListener("input", () => { this.state.serviceAddress = addrInput.value; });
            addrLabel.append(addrInput);

            const regLabel = document.createElement("label");
            regLabel.textContent = this.t("wizard.regionLabel");
            const regInput = document.createElement("input");
            regInput.type = "text";
            regInput.maxLength = 200;
            regInput.value = this.state.serviceRegion;
            regInput.placeholder = this.t("wizard.regionPlaceholder");
            regInput.addEventListener("input", () => { this.state.serviceRegion = regInput.value; });
            regLabel.append(regInput);

            const accessLabel = document.createElement("label");
            accessLabel.textContent = this.t("wizard.accessNotesLabel");
            const accessInput = document.createElement("input");
            accessInput.type = "text";
            accessInput.maxLength = 400;
            accessInput.value = this.state.serviceAccessNotes;
            accessInput.placeholder = this.t("wizard.accessNotesPlaceholder");
            accessInput.addEventListener("input", () => { this.state.serviceAccessNotes = accessInput.value; });
            accessLabel.append(accessInput);

            addrBox.append(privacyNote, addrLabel, regLabel, accessLabel, geoRow);
            if (Number.isFinite(this.state.serviceLatitude) && Number.isFinite(this.state.serviceLongitude)) {
                const coordsHint = document.createElement("p");
                coordsHint.className = "settings-hint";
                coordsHint.textContent = this.t("wizard.coordsCaptured", {
                    lat: this.state.serviceLatitude.toFixed(4),
                    lng: this.state.serviceLongitude.toFixed(4)
                });
                addrBox.append(coordsHint);
            }
            container.append(addrBox);
        }
    }

    renderStepSchedule(container) {
        const title = document.createElement("h3");
        title.textContent = this.t("wizard.step4Title");
        container.append(title);

        const list = document.createElement("div");
        list.className = "wizard-choice-list";

        const immBtn = document.createElement("button");
        immBtn.type = "button";
        immBtn.className = `wizard-choice-card${this.state.urgency === "IMMEDIATE" ? " is-selected" : ""}`;
        const iTitle = document.createElement("strong");
        iTitle.textContent = this.t("care.urgencyImmediate");
        const iDesc = document.createElement("span");
        iDesc.className = "map-caption";
        iDesc.textContent = this.t("wizard.immediateNote");
        immBtn.append(iTitle, iDesc);
        immBtn.addEventListener("click", () => {
            this.state.urgency = "IMMEDIATE";
            this.state.scheduledAt = "";
            this.state.error = "";
            this.render();
        });

        const schBtn = document.createElement("button");
        schBtn.type = "button";
        schBtn.className = `wizard-choice-card${this.state.urgency === "SCHEDULED" ? " is-selected" : ""}`;
        const sTitle = document.createElement("strong");
        sTitle.textContent = this.t("care.urgencyScheduled");
        const sDesc = document.createElement("span");
        sDesc.className = "map-caption";
        sDesc.textContent = this.t("wizard.scheduledNote");
        schBtn.append(sTitle, sDesc);
        schBtn.addEventListener("click", () => {
            this.state.urgency = "SCHEDULED";
            this.state.error = "";
            this.loadSlotsForDate();
        });

        list.append(immBtn, schBtn);
        container.append(list);

        if (this.state.urgency === "SCHEDULED") {
            const dateLabel = document.createElement("label");
            dateLabel.textContent = this.t("wizard.pickDate");
            const dateInput = document.createElement("input");
            dateInput.type = "date";
            dateInput.value = this.state.scheduleDate;
            dateInput.addEventListener("change", () => {
                this.state.scheduleDate = dateInput.value;
                this.state.scheduledAt = "";
                this.loadSlotsForDate();
            });
            dateLabel.append(dateInput);
            container.append(dateLabel);

            const slotsWrap = document.createElement("div");
            slotsWrap.className = "wizard-slots-grid";
            if (this.slotsLoading) {
                const p = document.createElement("p");
                p.className = "map-caption";
                p.textContent = this.t("wizard.loadingSlots");
                slotsWrap.append(p);
            } else if (this.availableSlots.length === 0) {
                const p = document.createElement("p");
                p.className = "map-caption";
                p.textContent = this.t("wizard.noSlotsForDate");
                slotsWrap.append(p);
            } else {
                this.availableSlots.forEach((slot) => {
                    const btn = document.createElement("button");
                    btn.type = "button";
                    btn.className = `wizard-slot-btn${this.state.scheduledAt === slot.startIso ? " is-selected" : ""}`;
                    btn.disabled = !slot.available;
                    btn.textContent = slot.label;
                    btn.addEventListener("click", () => {
                        this.state.scheduledAt = slot.startIso;
                        this.state.error = "";
                        this.render();
                    });
                    slotsWrap.append(btn);
                });
            }
            container.append(slotsWrap);
        }
    }

    renderStepDescription(container) {
        const title = document.createElement("h3");
        title.textContent = this.t("wizard.step5Title");
        container.append(title);

        const reasonLabel = document.createElement("label");
        reasonLabel.textContent = this.t("wizard.reasonLabel");
        const reasonInput = document.createElement("input");
        reasonInput.type = "text";
        reasonInput.required = true;
        reasonInput.maxLength = 240;
        reasonInput.value = this.state.reason;
        reasonInput.placeholder = this.t("wizard.reasonPlaceholder");
        reasonInput.addEventListener("input", () => { this.state.reason = reasonInput.value; });
        reasonLabel.append(reasonInput);

        const notesLabel = document.createElement("label");
        notesLabel.textContent = this.t("wizard.notesLabel");
        const notesInput = document.createElement("textarea");
        notesInput.rows = 3;
        notesInput.maxLength = 1000;
        notesInput.value = this.state.notes;
        notesInput.placeholder = this.t("wizard.notesPlaceholder");
        notesInput.addEventListener("input", () => { this.state.notes = notesInput.value; });
        notesLabel.append(notesInput);

        container.append(reasonLabel, notesLabel);

        if (this.vet.acceptsInsurance && Array.isArray(this.vet.insurances) && this.vet.insurances.length > 0) {
            const insLabel = document.createElement("label");
            insLabel.textContent = this.t("wizard.insuranceOptional");
            const insSelect = document.createElement("select");
            const noneOpt = document.createElement("option");
            noneOpt.value = "";
            noneOpt.textContent = this.t("wizard.noInsurance");
            insSelect.append(noneOpt);
            this.vet.insurances.forEach((ins) => {
                const opt = document.createElement("option");
                opt.value = ins;
                opt.textContent = ins;
                insSelect.append(opt);
            });
            insSelect.value = this.state.insuranceName;
            insSelect.addEventListener("change", () => { this.state.insuranceName = insSelect.value; });
            insLabel.append(insSelect);
            container.append(insLabel);
        }
    }

    renderStepReview(container) {
        const title = document.createElement("h3");
        title.textContent = this.t("wizard.step6Title");
        container.append(title);

        const pets = this.getPets?.() ?? [];
        const selectedPet = pets.find((p) => String(p.id) === String(this.state.petId));
        const petText = selectedPet
            ? `${selectedPet.name} (${this.t(`pets.species.${selectedPet.species}`)})`
            : `${this.state.petName || this.t("wizard.noRegisteredPetOption")} (${this.t(`pets.species.${this.state.petSpecies || "OTHER"}`)})`;

        const dl = document.createElement("dl");
        dl.className = "detail-grid";
        const contractedPrice = this.state.modality === "HOME_VISIT"
            ? Number(this.vet.homeVisitPrice)
            : Number(this.vet.clinicPrice);
        const pairs = [
            [this.t("care.vetLabel"), this.vet.nome],
            [this.t("care.specialtyLabel"), this.state.specialty],
            [this.t("care.petLabel"), petText],
            [this.t("care.modalityLabel"), this.state.modality === "HOME_VISIT" ? this.t("care.modalityHome") : this.t("care.modalityClinic")],
            [this.t("pricing.contractedPriceLabel"), Number.isFinite(contractedPrice) && contractedPrice > 0 ? formatBrl(contractedPrice) : this.t("pricing.notConfigured")],
            [this.t("care.locationLabel"), this.state.modality === "HOME_VISIT" ? this.state.serviceAddress : this.vet.cidade],
            [this.t("care.scheduleLabel"), this.state.urgency === "SCHEDULED" && this.state.scheduledAt
                ? this.i18n.formatDateTime(this.state.scheduledAt)
                : this.t("care.urgencyImmediate")],
            [this.t("wizard.reasonLabel"), this.state.reason]
        ];
        if (this.state.notes) pairs.push([this.t("wizard.notesLabel"), this.state.notes]);
        if (this.state.insuranceName) pairs.push([this.t("tutor.insurances"), this.state.insuranceName]);

        pairs.forEach(([k, v]) => {
            const row = document.createElement("div");
            row.className = "detail-pair";
            const dt = document.createElement("dt");
            dt.textContent = k;
            const dd = document.createElement("dd");
            dd.textContent = v || "—";
            row.append(dt, dd);
            dl.append(row);
        });
        container.append(dl);
    }

    goNext() {
        this.state.error = "";
        if (this.step === 3) {
            const selectedPrice = this.state.modality === "HOME_VISIT"
                ? Number(this.vet.homeVisitPrice)
                : Number(this.vet.clinicPrice);
            if (!Number.isFinite(selectedPrice) || selectedPrice <= 0) {
                this.state.error = this.t("pricing.modalityPriceMissing");
                this.render();
                return;
            }
            if (this.state.modality === "HOME_VISIT" && !this.state.serviceAddress.trim()) {
                this.state.error = this.t("wizard.errorAddressRequired");
                this.render();
                return;
            }
        }
        if (this.step === 4 && this.state.urgency === "SCHEDULED" && !this.state.scheduledAt) {
            this.state.error = this.t("wizard.errorSlotRequired");
            this.render();
            return;
        }
        if (this.step === 5 && !this.state.reason.trim()) {
            this.state.error = this.t("wizard.errorReasonRequired");
            this.render();
            return;
        }
        this.step += 1;
        if (this.step === 4 && this.state.urgency === "SCHEDULED" && this.availableSlots.length === 0) {
            this.loadSlotsForDate();
            return;
        }
        this.render();
    }

    async handleSubmit() {
        this.submitting = true;
        this.state.error = "";
        this.render();
        try {
            const payload = {
                vetProfileId: this.vet.id,
                petId: this.state.petId ? Number(this.state.petId) : null,
                petName: this.state.petId ? null : (this.state.petName.trim() || null),
                petSpecies: this.state.petId ? null : this.state.petSpecies,
                specialty: this.state.specialty,
                modality: this.state.modality,
                urgency: this.state.urgency,
                scheduledAt: this.state.urgency === "SCHEDULED" ? this.state.scheduledAt : null,
                durationMinutes: 45,
                reason: this.state.reason.trim(),
                notes: this.state.notes.trim(),
                insuranceName: this.state.insuranceName,
                serviceRegion: this.state.serviceRegion.trim() || null,
                serviceAddress: this.state.modality === "HOME_VISIT" ? this.state.serviceAddress.trim() : null,
                serviceAccessNotes: this.state.modality === "HOME_VISIT" ? this.state.serviceAccessNotes.trim() : null,
                serviceLatitude: this.state.modality === "HOME_VISIT" ? this.state.serviceLatitude : null,
                serviceLongitude: this.state.modality === "HOME_VISIT" ? this.state.serviceLongitude : null,
                searchLatitude: this.state.searchLatitude,
                searchLongitude: this.state.searchLongitude
            };
            const created = await this.api.createRequest(payload);
            this.close({ restoreFocus: false });
            this.onRequestCreated?.(created);
        } catch (err) {
            this.state.error = err.message || this.t("tutor.requestSentError");
        } finally {
            this.submitting = false;
            if (this.isOpen()) this.render();
        }
    }
}
