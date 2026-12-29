import { createIcon } from "./Icons.js";
import { createStarDisplay, createInlineRatingBadge } from "./StarRatingComponent.js";
import { formatBrl } from "./CarePricingHelpers.js";

export class VeterinarianProfileView {
    constructor(panel, content, onClose, onVisibilityChange, i18n = null) {
        this.panel = panel;
        this.content = content;
        this.onClose = onClose;
        this.onVisibilityChange = onVisibilityChange;
        this.i18n = i18n;
        this.closeButton = document.querySelector("#close-profile");
        this.closeButton.addEventListener("click", onClose);
        this.lastSelected = null;
        this.serviceRequestConfig = null;

        document.addEventListener("keydown", (event) => {
            if (event.key === "Escape" && this.isOpen()) {
                event.preventDefault();
                this.onClose?.();
            }
        });
    }

    t(key, params) {
        return this.i18n ? this.i18n.t(key, params) : key;
    }

    isOpen() {
        return this.panel.classList.contains("is-open");
    }

    setServiceRequestConfig(config) {
        this.serviceRequestConfig = config;
        if (this.lastSelected) {
            this.rerender();
        }
    }

    rerender() {
        if (this.lastSelected) {
            this.render(this.lastSelected);
        }
    }

    render(selectedItem) {
        const wasOpen = this.isOpen();
        this.lastSelected = selectedItem;
        if (!selectedItem || !selectedItem.data) {
            this.panel.classList.remove("is-open");
            this.panel.setAttribute("aria-hidden", "true");
            this.content.replaceChildren();
            if (wasOpen) {
                this.onVisibilityChange();
            }
            return;
        }

        if (selectedItem.type === "establishment") {
            this.renderEstablishment(selectedItem.data);
        } else {
            this.renderVeterinarian(selectedItem.data);
        }

        this.panel.classList.add("is-open");
        this.panel.setAttribute("aria-hidden", "false");
        if (!wasOpen) {
            this.onVisibilityChange();
        }
    }

    renderEstablishment(est) {
        const notInformed = this.t("common.notInformed");
        const yesLabel = this.t("common.yes");
        const typeLabel = this.i18n
            ? this.i18n.translateEstablishmentType(est.type, est.typeLabel)
            : (est.typeLabel || notInformed);

        const displayName = est.name || notInformed;
        const initials = (est.name || typeLabel || "BV")
            .split(/\s+/)
            .filter(Boolean)
            .slice(0, 2)
            .map((part) => part[0])
            .join("")
            .toUpperCase();

        const headerRow = this.element("div", "profile-top-row");
        const avatar = this.element("div", "profile-avatar", initials || "BV");
        avatar.setAttribute("aria-hidden", "true");
        const badges = this.element("div", "profile-top-badges");
        if (est.open24Hours) {
            badges.append(this.element("span", "profile-pill-24h", "24H"));
        }
        if (est.openNow === true) {
            badges.append(this.element("span", "specialty", this.t("profile.openNow")));
        } else if (est.openNow === false) {
            badges.append(this.element("span", "specialty specialty-muted", this.t("profile.closedNow")));
        }
        headerRow.append(avatar, badges);

        const label = this.element("p", "profile-label", (typeLabel || this.t("profile.establishmentFallback")).toUpperCase());
        const name = this.element("h2", "profile-name", displayName);

        const distanceText = this.i18n
            ? this.i18n.formatDistance(est.distanceKm)
            : notInformed;
        const subtitle = this.element("p", "profile-crmv", `${typeLabel || notInformed} · ${distanceText}`);

        const actions = this.element("div", "profile-actions");
        if (est.phone) {
            actions.append(this.actionLink(this.t("profile.actionCall"), `tel:${est.phone.replace(/[^\d+]/g, "")}`, "profile-action-btn is-primary", false, "phone"));
        }
        if (est.website) {
            actions.append(this.actionLink(this.t("profile.actionWebsite"), est.website, "profile-action-btn", true, "globe"));
        }
        actions.append(this.actionLink(this.t("profile.actionRoute"), est.googleMapsUrl, "profile-action-btn is-accent", true, "navigation"));

        // Endereço original preservado sem tradução automática
        const addressParts = [];
        if (est.address) addressParts.push(est.address);
        if (est.city && est.state) {
            const cityUf = `${est.city} - ${est.state}`;
            if (!est.address || !est.address.includes(est.city)) addressParts.push(cityUf);
        } else if (est.city && (!est.address || !est.address.includes(est.city))) {
            addressParts.push(est.city);
        } else if (est.state && !est.address) {
            addressParts.push(est.state);
        }
        if (est.postalCode && (!est.address || !est.address.includes(est.postalCode))) {
            addressParts.push(`CEP ${est.postalCode}`);
        }
        const formattedAddress = addressParts.length ? addressParts.join(", ") : notInformed;

        const firstDivider = this.element("div", "profile-divider");
        const contactTitle = this.element("p", "detail-title", this.t("profile.contactLocation"));
        const contactList = this.element("div", "contact-list");
        contactList.append(
            this.infoRow("map-pin", this.t("profile.address"), formattedAddress),
            this.infoRow("arrows-horizontal", this.t("profile.distance"), distanceText),
            est.phone
                ? this.linkRow("phone", this.t("profile.phone"), est.phone, `tel:${est.phone.replace(/[^\d+]/g, "")}`, false)
                : this.infoRow("phone", this.t("profile.phone"), notInformed),
            est.whatsapp
                ? this.linkRow("message", this.t("profile.whatsapp"), est.whatsapp, this.whatsappHref(est.whatsapp), true)
                : this.infoRow("message", this.t("profile.whatsapp"), notInformed),
            est.email
                ? this.linkRow("mail", this.t("profile.email"), est.email, `mailto:${est.email}`, false)
                : this.infoRow("mail", this.t("profile.email"), notInformed),
            est.website
                ? this.linkRow("globe", this.t("profile.website"), est.website, est.website, true)
                : this.infoRow("globe", this.t("profile.website"), notInformed),
            this.infoRow("clock", this.t("profile.openingHours"), est.openingHours || notInformed)
        );

        const secondDivider = this.element("div", "profile-divider");
        const careTitle = this.element("p", "detail-title", this.t("profile.careInfo"));
        const careGrid = this.element("dl", "detail-grid");
        const precisionLabel = est.geoPrecision
            ? (this.i18n ? this.i18n.translateGeoPrecision(est.geoPrecision) : est.geoPrecision)
            : null;

        careGrid.append(
            this.detailPair(this.t("profile.open24h"), est.open24Hours ? yesLabel : notInformed),
            this.detailPair(this.t("profile.emergency"), est.emergencyCare ? yesLabel : notInformed),
            this.detailPair(this.t("profile.wildAnimals"), est.wildAnimalsCare ? yesLabel : notInformed),
            this.detailPair(this.t("profile.exoticAnimals"), est.exoticAnimalsCare ? yesLabel : notInformed),
            this.detailPair(this.t("profile.surgery"), est.surgeryService ? yesLabel : notInformed),
            this.detailPair(this.t("profile.hospitalization"), est.hospitalizationService ? yesLabel : notInformed),
            this.detailPair(this.t("profile.specialties"), est.specialties?.length ? est.specialties.join(", ") : notInformed),
            this.detailPair(this.t("profile.services"), est.services?.length ? est.services.join(", ") : notInformed),
            this.detailPair(this.t("profile.crmv"), est.crmv || notInformed),
            ...(est.cnpj ? [this.detailPair(this.t("profile.cnpj"), this.formatCnpj(est.cnpj))] : []),
            ...(precisionLabel ? [this.detailPair(this.t("profile.geoPrecision"), precisionLabel)] : [])
        );

        const thirdDivider = this.element("div", "profile-divider");
        const meta = this.element("div", "profile-source-meta");
        const updatedText = this.i18n
            ? this.i18n.formatDateTime(est.lastUpdated)
            : (est.lastUpdated ? new Date(est.lastUpdated).toLocaleString("pt-BR") : notInformed);
        meta.append(
            this.element("p", "", this.t("profile.dataSource", { value: est.dataSource || notInformed })),
            this.element("p", "", this.t("profile.lastUpdated", { value: updatedText }))
        );

        this.content.replaceChildren(
            headerRow, label, name, subtitle, actions,
            firstDivider, contactTitle, contactList,
            secondDivider, careTitle, careGrid,
            thirdDivider, meta
        );
    }

    renderVeterinarian(veterinarian) {
        const notInformed = this.t("common.notInformed");
        const yesLabel = this.t("common.yes");
        const initials = (veterinarian.nome || "BV").split(/\s+/).filter(Boolean).slice(0, 2).map((part) => part[0]).join("").toUpperCase();
        let avatar;
        if (veterinarian.photoUrl) {
            avatar = document.createElement("img");
            avatar.className = "pet-avatar-photo";
            avatar.src = veterinarian.photoUrl;
            avatar.alt = veterinarian.nome || "Veterinário";
        } else {
            avatar = this.element("div", "profile-avatar", initials || "BV");
            avatar.setAttribute("aria-hidden", "true");
        }
        const label = this.element("p", "profile-label", this.t("profile.registeredProfessional"));
        const nameRow = this.element("div", "bv-name-with-rating profile-name-row");
        const name = this.element("h2", "profile-name", veterinarian.nome || notInformed);
        nameRow.append(name);
        if (veterinarian.isPortalProfile) {
            const nameBadge = createInlineRatingBadge(veterinarian.averageRating, veterinarian.reviewCount, { i18n: this.i18n, size: 15 });
            if (nameBadge) nameRow.append(nameBadge);
        }
        const distancePart = Number.isFinite(veterinarian.distanceKm) && this.i18n
            ? ` · ${this.i18n.formatDistance(veterinarian.distanceKm)}`
            : "";
        const crmv = this.element("p", "profile-crmv", `${veterinarian.crmv || notInformed} · ${veterinarian.cidade || notInformed}${distancePart}`);
        const specialtyTitle = this.element("p", "detail-title", this.t("profile.specialties"));
        const specialties = this.element("div", "specialty-list");
        const rawSpecs = Array.isArray(veterinarian.especialidades) ? veterinarian.especialidades : [];
        if (rawSpecs.length === 0) {
            specialties.append(this.element("span", "specialty specialty-muted", notInformed));
        } else {
            rawSpecs.forEach((specialty) => {
                const specName = typeof specialty === "string" ? specialty : specialty?.nome;
                if (specName) specialties.append(this.element("span", "specialty", specName));
            });
        }
        const firstDivider = this.element("div", "profile-divider");
        const contactTitle = this.element("p", "detail-title", this.t("profile.contact"));
        const contacts = this.element("div", "contact-list");
        contacts.append(
            veterinarian.telefone
                ? this.linkRow("phone", this.t("profile.phone"), veterinarian.telefone, `tel:${veterinarian.telefone.replace(/[^\d+]/g, "")}`, false)
                : this.infoRow("phone", this.t("profile.phone"), notInformed),
            veterinarian.email
                ? this.linkRow("mail", this.t("profile.email"), veterinarian.email, `mailto:${veterinarian.email}`, false)
                : this.infoRow("mail", this.t("profile.email"), notInformed)
        );

        const nodes = [avatar, label, nameRow, crmv, firstDivider, specialtyTitle, specialties];

        if (veterinarian.isPortalProfile) {
            const careDivider = this.element("div", "profile-divider");
            const careTitle = this.element("p", "detail-title", this.t("profile.careInfo"));
            const careGrid = this.element("dl", "detail-grid");
            const ratingNode = createInlineRatingBadge(veterinarian.averageRating, veterinarian.reviewCount, { i18n: this.i18n, size: 14 });
            const modalityDisplay = veterinarian.homeService
                ? `${this.t("care.modalityClinic")} · ${this.t("care.modalityHome")}`
                : this.t("care.modalityClinic");
            careGrid.append(
                this.detailPair(this.t("reviews.ratingLabel"), ratingNode || this.t("reviews.noReviewsYet")),
                this.detailPair(this.t("care.modalityLabel"), modalityDisplay),
                this.detailPair(
                    this.t("pricing.clinicPriceLabel"),
                    Number(veterinarian.clinicPrice) > 0 ? formatBrl(veterinarian.clinicPrice) : this.t("pricing.notConfigured")
                ),
                ...(veterinarian.homeService ? [this.detailPair(
                    this.t("pricing.homeVisitPriceLabel"),
                    Number(veterinarian.homeVisitPrice) > 0 ? formatBrl(veterinarian.homeVisitPrice) : this.t("pricing.notConfigured")
                )] : []),
                this.detailPair(this.t("profile.open24h"), veterinarian.open24Hours ? yesLabel : notInformed),
                this.detailPair(this.t("tutor.homeService"), veterinarian.homeService ? yesLabel : notInformed),
                this.detailPair(
                    this.t("tutor.insurances"),
                    veterinarian.acceptsInsurance && Array.isArray(veterinarian.insurances) && veterinarian.insurances.length
                        ? veterinarian.insurances.join(", ")
                        : notInformed
                )
            );
            nodes.push(careDivider, careTitle, careGrid);
        }

        const secondDivider = this.element("div", "profile-divider");
        const routeUrl = `https://www.google.com/maps/dir/?api=1&destination=${veterinarian.latitude},${veterinarian.longitude}`;
        const actions = this.element("div", "profile-actions");
        if (veterinarian.isPortalProfile && this.serviceRequestConfig?.onStartWizard) {
            const immediateBtn = this.element("button", "profile-action-btn is-primary");
            immediateBtn.type = "button";
            immediateBtn.append(createIcon("clock", { size: 15 }), document.createTextNode(this.t("tutor.urgentCareButton")));
            immediateBtn.addEventListener("click", (e) => {
                this.serviceRequestConfig.onStartWizard(veterinarian, e.currentTarget, { initialUrgency: "IMMEDIATE" });
            });

            const scheduleBtn = this.element("button", "profile-action-btn is-schedule");
            scheduleBtn.type = "button";
            scheduleBtn.append(createIcon("calendar", { size: 15 }), document.createTextNode(this.t("tutor.scheduleCareButton")));
            scheduleBtn.addEventListener("click", (e) => {
                this.serviceRequestConfig.onStartWizard(veterinarian, e.currentTarget, { initialUrgency: "SCHEDULED" });
            });

            actions.append(immediateBtn, scheduleBtn);
        } else if (veterinarian.telefone) {
            actions.append(this.actionLink(this.t("profile.actionCall"), `tel:${veterinarian.telefone.replace(/[^\d+]/g, "")}`, "profile-action-btn is-primary", false, "phone"));
        }
        actions.append(this.actionLink(this.t("profile.actionRoute"), routeUrl, "profile-action-btn is-accent", true, "navigation"));

        nodes.push(secondDivider, contactTitle, contacts, actions);

        if (veterinarian.isPortalProfile && this.serviceRequestConfig?.onSubmit && !this.serviceRequestConfig?.onStartWizard) {
            nodes.push(this.buildServiceRequestSection(veterinarian));
        }

        const meta = this.element("div", "profile-source-meta");
        meta.append(this.element("p", "", this.t("profile.buscavetSource")));
        nodes.push(meta);

        let reviewsSlot = null;
        if (veterinarian.isPortalProfile && veterinarian.id) {
            reviewsSlot = this.element("div", "profile-public-reviews");
            nodes.splice(nodes.length - 1, 0, reviewsSlot);
        }

        this.content.replaceChildren(...nodes);

        if (reviewsSlot) {
            this.loadPublicReviewsInto(veterinarian.id, reviewsSlot);
        }
    }

    async loadPublicReviewsInto(vetProfileId, container) {
        try {
            const res = await fetch(`/api/vet-portal/public/profiles/${encodeURIComponent(vetProfileId)}/reviews`);
            if (!res.ok) return;
            const rep = await res.json();
            if (!rep || !Array.isArray(rep.reviews) || rep.reviews.length === 0) return;
            if (!container.isConnected) return;

            const divider = this.element("div", "profile-divider");
            const title = this.element("p", "detail-title", `${this.t("reviews.sectionTitle")} (${Number(rep.averageRating || 0).toFixed(1).replace(".", ",")} · ${rep.reviewCount})`);
            const list = this.element("div", "profile-reviews-list");
            rep.reviews.slice(0, 3).forEach((rev) => {
                const item = this.element("div", "review-card");
                const top = this.element("div", "request-card-top");
                top.append(
                    this.element("strong", "", rev.reviewerName),
                    createStarDisplay(rev.overallRating, { i18n: this.i18n, size: 14, showLabel: true })
                );
                item.append(top);
                if (rev.comment) {
                    item.append(this.element("p", "", rev.comment));
                }
                list.append(item);
            });
            container.replaceChildren(divider, title, list);
        } catch {
            // Optional progressive enhancement
        }
    }

    buildServiceRequestSection(veterinarian) {
        const wrapper = this.element("div", "profile-service-request");
        const divider = this.element("div", "profile-divider");
        const title = this.element("p", "detail-title", this.t("tutor.requestCareTitle"));
        const form = document.createElement("form");
        form.className = "vet-form profile-request-form";

        const pets = this.serviceRequestConfig.getPets?.() ?? [];
        const selectedPetId = this.serviceRequestConfig.getSelectedPetId?.() ?? "";

        const petNameLabel = this.element("label", "", this.t("pets.name"));
        const petNameInput = document.createElement("input");
        petNameInput.type = "text";
        petNameInput.required = true;
        petNameInput.maxLength = 120;
        petNameInput.placeholder = this.t("pets.namePlaceholder");
        petNameLabel.append(petNameInput);

        const petSpeciesLabel = this.element("label", "", this.t("pets.species"));
        const petSpeciesInput = document.createElement("input");
        petSpeciesInput.type = "text";
        petSpeciesInput.maxLength = 80;
        petSpeciesInput.placeholder = this.t("pets.speciesPlaceholder");
        petSpeciesLabel.append(petSpeciesInput);

        if (pets.length > 0) {
            const petSelectLabel = this.element("label", "", this.t("tutor.selectRegisteredPet"));
            const petSelect = document.createElement("select");
            const manualOpt = document.createElement("option");
            manualOpt.value = "";
            manualOpt.textContent = this.t("tutor.otherPetOption");
            petSelect.append(manualOpt);
            pets.forEach((pet) => {
                const opt = document.createElement("option");
                opt.value = String(pet.id);
                const speciesLabel = this.t(`pets.species.${pet.species}`);
                opt.textContent = `${pet.name} (${speciesLabel})`;
                petSelect.append(opt);
            });
            const applySelectedPet = (idValue) => {
                const match = pets.find((p) => String(p.id) === String(idValue));
                if (match) {
                    petNameInput.value = match.name || "";
                    petSpeciesInput.value = this.t(`pets.species.${match.species}`);
                }
            };
            petSelect.addEventListener("change", () => applySelectedPet(petSelect.value));
            if (selectedPetId) {
                petSelect.value = String(selectedPetId);
                applySelectedPet(selectedPetId);
            }
            petSelectLabel.append(petSelect);
            form.append(petSelectLabel);
        }

        const serviceLabel = this.element("label", "", this.t("tutor.serviceType"));
        const serviceSelect = document.createElement("select");
        ["Consulta", "Vacinação", "Retorno", "Atendimento domiciliar", "Emergência", "Outro"].forEach((optionText) => {
            const opt = document.createElement("option");
            opt.value = optionText;
            opt.textContent = optionText;
            serviceSelect.append(opt);
        });
        serviceLabel.append(serviceSelect);

        const notesLabel = this.element("label", "", this.t("tutor.requestNotes"));
        const notesInput = document.createElement("textarea");
        notesInput.rows = 2;
        notesInput.maxLength = 600;
        notesInput.placeholder = this.t("tutor.requestNotesPlaceholder");
        notesLabel.append(notesInput);

        const feedback = this.element("p", "drawer-message", "");
        feedback.setAttribute("role", "status");
        feedback.setAttribute("aria-live", "polite");

        const submitBtn = this.element("button", "submit-button", this.t("tutor.sendRequest"));
        submitBtn.type = "submit";

        form.append(petNameLabel, petSpeciesLabel, serviceLabel, notesLabel, feedback, submitBtn);

        form.addEventListener("submit", async (event) => {
            event.preventDefault();
            feedback.classList.remove("is-success");
            feedback.textContent = this.t("tutor.sendingRequest");
            submitBtn.disabled = true;
            try {
                const tutorName = this.serviceRequestConfig.getTutorName?.() || "Tutor BuscaVet";
                await this.serviceRequestConfig.onSubmit(veterinarian.id, {
                    tutorName,
                    petName: petNameInput.value.trim(),
                    petSpecies: petSpeciesInput.value.trim() || "Pet",
                    serviceType: serviceSelect.value,
                    insuranceName: "",
                    notes: notesInput.value.trim()
                });
                feedback.classList.add("is-success");
                feedback.textContent = this.t("tutor.requestSentSuccess");
                notesInput.value = "";
            } catch (error) {
                feedback.textContent = error.message || this.t("tutor.requestSentError");
            } finally {
                submitBtn.disabled = false;
            }
        });

        wrapper.append(divider, title, form);
        return wrapper;
    }

    infoRow(iconName, fieldLabel, value) {
        const item = this.element("div", "contact-item");
        const iconElement = this.element("span", "contact-icon");
        iconElement.setAttribute("aria-hidden", "true");
        iconElement.append(createIcon(iconName, { size: 15 }));
        const body = this.element("div", "contact-body");
        body.append(
            this.element("span", "contact-field", fieldLabel),
            this.element("span", "contact-value", value)
        );
        item.append(iconElement, body);
        return item;
    }

    linkRow(iconName, fieldLabel, value, href, external) {
        const item = this.element("div", "contact-item");
        const iconElement = this.element("span", "contact-icon");
        iconElement.setAttribute("aria-hidden", "true");
        iconElement.append(createIcon(iconName, { size: 15 }));
        const body = this.element("div", "contact-body");
        const link = document.createElement("a");
        link.className = "contact-value";
        link.href = href;
        link.textContent = value;
        if (external) {
            link.target = "_blank";
            link.rel = "noopener noreferrer";
        }
        body.append(this.element("span", "contact-field", fieldLabel), link);
        item.append(iconElement, body);
        return item;
    }

    detailPair(term, value) {
        const row = this.element("div", "detail-pair");
        const dt = this.element("dt", "", term);
        const dd = document.createElement("dd");
        if (value instanceof Node) {
            dd.append(value);
        } else {
            dd.textContent = value;
        }
        row.append(dt, dd);
        return row;
    }

    actionLink(label, href, className, external = false, iconName = null) {
        const link = document.createElement("a");
        link.className = className;
        link.href = href;
        if (iconName) {
            link.append(createIcon(iconName, { size: 15 }), document.createTextNode(label));
        } else {
            link.textContent = label;
        }
        if (external) {
            link.target = "_blank";
            link.rel = "noopener noreferrer";
        }
        return link;
    }

    formatCnpj(raw) {
        const d = String(raw).replace(/\D/g, "");
        if (d.length !== 14) return raw;
        return `${d.slice(0, 2)}.${d.slice(2, 5)}.${d.slice(5, 8)}/${d.slice(8, 12)}-${d.slice(12)}`;
    }

    whatsappHref(raw) {
        const digits = String(raw).replace(/\D/g, "");
        return digits.length >= 10 ? `https://wa.me/${digits}` : `tel:${digits}`;
    }

    element(tag, className, text) {
        const element = document.createElement(tag);
        if (className) element.className = className;
        if (text !== undefined) element.textContent = text;
        return element;
    }
}
