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

    rerender() {
        if (this.lastSelected) {
            this.render(this.lastSelected);
        }
    }

    render(selectedItem) {
        this.lastSelected = selectedItem;
        if (!selectedItem || !selectedItem.data) {
            this.panel.classList.remove("is-open");
            this.panel.setAttribute("aria-hidden", "true");
            this.content.replaceChildren();
            this.onVisibilityChange();
            return;
        }

        if (selectedItem.type === "establishment") {
            this.renderEstablishment(selectedItem.data);
        } else {
            this.renderVeterinarian(selectedItem.data);
        }

        this.panel.classList.add("is-open");
        this.panel.setAttribute("aria-hidden", "false");
        this.onVisibilityChange();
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
            actions.append(this.actionLink(this.t("profile.actionCall"), `tel:${est.phone.replace(/[^\d+]/g, "")}`, "profile-action-btn is-primary"));
        }
        const safeWebsite = this.sanitizeHttpUrl(est.website);
        if (safeWebsite) {
            actions.append(this.actionLink(this.t("profile.actionWebsite"), safeWebsite, "profile-action-btn", true));
        }
        const safeRouteUrl = this.sanitizeHttpUrl(est.googleMapsUrl);
        if (safeRouteUrl) {
            actions.append(this.actionLink(this.t("profile.actionRoute"), safeRouteUrl, "profile-action-btn is-accent", true));
        }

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
            this.infoRow("📍", this.t("profile.address"), formattedAddress),
            this.infoRow("↔", this.t("profile.distance"), distanceText),
            est.phone
                ? this.linkRow("☎", this.t("profile.phone"), est.phone, `tel:${est.phone.replace(/[^\d+]/g, "")}`, false)
                : this.infoRow("☎", this.t("profile.phone"), notInformed),
            est.whatsapp
                ? this.linkRow("💬", this.t("profile.whatsapp"), est.whatsapp, this.whatsappHref(est.whatsapp), true)
                : this.infoRow("💬", this.t("profile.whatsapp"), notInformed),
            est.email
                ? this.linkRow("✉", this.t("profile.email"), est.email, `mailto:${est.email}`, false)
                : this.infoRow("✉", this.t("profile.email"), notInformed),
            safeWebsite
                ? this.linkRow("🌐", this.t("profile.website"), safeWebsite, safeWebsite, true)
                : this.infoRow("🌐", this.t("profile.website"), notInformed),
            this.infoRow("🕒", this.t("profile.openingHours"), est.openingHours || notInformed)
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
        const initials = veterinarian.nome.split(/\s+/).slice(0, 2).map((part) => part[0]).join("");
        const avatar = this.element("div", "profile-avatar", initials);
        avatar.setAttribute("aria-hidden", "true");
        const label = this.element("p", "profile-label", this.t("profile.registeredProfessional"));
        const name = this.element("h2", "profile-name", veterinarian.nome);
        const crmv = this.element("p", "profile-crmv", `${veterinarian.crmv} · ${veterinarian.cidade}`);
        const specialtyTitle = this.element("p", "detail-title", this.t("profile.specialties"));
        const specialties = this.element("div", "specialty-list");
        veterinarian.especialidades.forEach((specialty) => {
            specialties.append(this.element("span", "specialty", specialty.nome));
        });
        const firstDivider = this.element("div", "profile-divider");
        const contactTitle = this.element("p", "detail-title", this.t("profile.contact"));
        const contacts = this.element("div", "contact-list");
        contacts.append(
            veterinarian.telefone
                ? this.linkRow("☎", this.t("profile.phone"), veterinarian.telefone, `tel:${veterinarian.telefone.replace(/[^\d+]/g, "")}`, false)
                : this.infoRow("☎", this.t("profile.phone"), notInformed),
            veterinarian.email
                ? this.linkRow("✉", this.t("profile.email"), veterinarian.email, `mailto:${veterinarian.email}`, false)
                : this.infoRow("✉", this.t("profile.email"), notInformed)
        );

        const secondDivider = this.element("div", "profile-divider");
        const routeUrl = `https://www.google.com/maps/dir/?api=1&destination=${veterinarian.latitude},${veterinarian.longitude}`;
        const actions = this.element("div", "profile-actions");
        if (veterinarian.telefone) {
            actions.append(this.actionLink(this.t("profile.actionCall"), `tel:${veterinarian.telefone.replace(/[^\d+]/g, "")}`, "profile-action-btn is-primary"));
        }
        actions.append(this.actionLink(this.t("profile.actionRoute"), routeUrl, "profile-action-btn is-accent", true));

        const meta = this.element("div", "profile-source-meta");
        meta.append(this.element("p", "", this.t("profile.buscavetSource")));

        this.content.replaceChildren(
            avatar, label, name, crmv, firstDivider, specialtyTitle, specialties,
            secondDivider, contactTitle, contacts, actions, meta
        );
    }

    sanitizeHttpUrl(rawUrl) {
        if (!rawUrl || typeof rawUrl !== "string") return null;
        try {
            const parsed = new URL(rawUrl.trim());
            if (parsed.protocol === "http:" || parsed.protocol === "https:") {
                return parsed.href;
            }
        } catch {
            // Invalid URL
        }
        return null;
    }

    infoRow(icon, fieldLabel, value) {
        const item = this.element("div", "contact-item");
        const iconElement = this.element("span", "contact-icon", icon);
        iconElement.setAttribute("aria-hidden", "true");
        const body = this.element("div", "contact-body");
        body.append(
            this.element("span", "contact-field", fieldLabel),
            this.element("span", "contact-value", value)
        );
        item.append(iconElement, body);
        return item;
    }

    linkRow(icon, fieldLabel, value, href, external) {
        const item = this.element("div", "contact-item");
        const iconElement = this.element("span", "contact-icon", icon);
        iconElement.setAttribute("aria-hidden", "true");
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
        row.append(this.element("dt", "", term), this.element("dd", "", value));
        return row;
    }

    actionLink(label, href, className, external = false) {
        const link = document.createElement("a");
        link.className = className;
        link.href = href;
        link.textContent = label;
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
