const NOT_INFORMED = "Não informado";

export class VeterinarianProfileView {
    constructor(panel, content, onClose, onVisibilityChange) {
        this.panel = panel;
        this.content = content;
        this.onVisibilityChange = onVisibilityChange;
        document.querySelector("#close-profile").addEventListener("click", onClose);
    }

    render(selectedItem) {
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
        const displayName = est.name || NOT_INFORMED;
        const initials = (est.name || est.typeLabel || "BV")
            .split(/\s+/)
            .filter(Boolean)
            .slice(0, 2)
            .map((part) => part[0])
            .join("")
            .toUpperCase();

        const headerRow = this.element("div", "profile-top-row");
        const avatar = this.element("div", "profile-avatar", initials || "BV");
        const badges = this.element("div", "profile-top-badges");
        if (est.open24Hours) {
            badges.append(this.element("span", "profile-pill-24h", "24H"));
        }
        if (est.openNow === true) {
            badges.append(this.element("span", "specialty", "Aberto agora"));
        } else if (est.openNow === false) {
            badges.append(this.element("span", "specialty specialty-muted", "Fechado agora"));
        }
        headerRow.append(avatar, badges);

        const label = this.element("p", "profile-label", (est.typeLabel || "ESTABELECIMENTO").toUpperCase());
        const name = this.element("h2", "profile-name", displayName);

        const distanceText = typeof est.distanceKm === "number"
            ? (est.distanceKm < 1
                ? `${Math.round(est.distanceKm * 1000)} m de distância`
                : `${est.distanceKm.toFixed(1).replace(".", ",")} km de distância`)
            : NOT_INFORMED;
        const subtitle = this.element("p", "profile-crmv", `${est.typeLabel || NOT_INFORMED} · ${distanceText}`);

        // Primary action bar: Ligar, Website, Traçar rota
        const actions = this.element("div", "profile-actions");
        if (est.phone) {
            actions.append(this.actionLink("☎ Ligar", `tel:${est.phone.replace(/[^\d+]/g, "")}`, "profile-action-btn is-primary"));
        }
        if (est.website) {
            actions.append(this.actionLink("🌐 Website", est.website, "profile-action-btn", true));
        }
        actions.append(this.actionLink("↗ Traçar rota", est.googleMapsUrl, "profile-action-btn is-accent", true));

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
        const formattedAddress = addressParts.length ? addressParts.join(", ") : NOT_INFORMED;

        const firstDivider = this.element("div", "profile-divider");
        const contactTitle = this.element("p", "detail-title", "Contato e localização");
        const contactList = this.element("div", "contact-list");
        contactList.append(
            this.infoRow("📍", "Endereço", formattedAddress),
            this.infoRow("↔", "Distância", distanceText),
            est.phone
                ? this.linkRow("☎", "Telefone", est.phone, `tel:${est.phone.replace(/[^\d+]/g, "")}`, false)
                : this.infoRow("☎", "Telefone", NOT_INFORMED),
            est.whatsapp
                ? this.linkRow("💬", "WhatsApp", est.whatsapp, this.whatsappHref(est.whatsapp), true)
                : this.infoRow("💬", "WhatsApp", NOT_INFORMED),
            est.email
                ? this.linkRow("✉", "E-mail", est.email, `mailto:${est.email}`, false)
                : this.infoRow("✉", "E-mail", NOT_INFORMED),
            est.website
                ? this.linkRow("🌐", "Website", est.website, est.website, true)
                : this.infoRow("🌐", "Website", NOT_INFORMED),
            this.infoRow("🕒", "Horário de funcionamento", est.openingHours || NOT_INFORMED)
        );

        const secondDivider = this.element("div", "profile-divider");
        const careTitle = this.element("p", "detail-title", "Atendimento e informações");
        const careGrid = this.element("dl", "detail-grid");
        careGrid.append(
            this.detailPair("Atendimento 24 horas", est.open24Hours ? "Sim" : NOT_INFORMED),
            this.detailPair("Emergência", est.emergencyCare ? "Sim" : NOT_INFORMED),
            this.detailPair("Animais silvestres", est.wildAnimalsCare ? "Sim" : NOT_INFORMED),
            this.detailPair("Animais exóticos", est.exoticAnimalsCare ? "Sim" : NOT_INFORMED),
            this.detailPair("Cirurgias", est.surgeryService ? "Sim" : NOT_INFORMED),
            this.detailPair("Internação", est.hospitalizationService ? "Sim" : NOT_INFORMED),
            this.detailPair("Especialidades", est.specialties?.length ? est.specialties.join(", ") : NOT_INFORMED),
            this.detailPair("Serviços", est.services?.length ? est.services.join(", ") : NOT_INFORMED),
            this.detailPair("CRMV", est.crmv || NOT_INFORMED),
            ...(est.cnpj ? [this.detailPair("CNPJ", this.formatCnpj(est.cnpj))] : []),
            ...(est.geoPrecision ? [this.detailPair("Precisão geográfica", est.geoPrecision)] : [])
        );

        const thirdDivider = this.element("div", "profile-divider");
        const meta = this.element("div", "profile-source-meta");
        const updatedText = est.lastUpdated
            ? new Date(est.lastUpdated).toLocaleString("pt-BR")
            : NOT_INFORMED;
        meta.append(
            this.element("p", "", `Origem dos dados: ${est.dataSource || NOT_INFORMED}`),
            this.element("p", "", `Última atualização: ${updatedText}`)
        );

        this.content.replaceChildren(
            headerRow, label, name, subtitle, actions,
            firstDivider, contactTitle, contactList,
            secondDivider, careTitle, careGrid,
            thirdDivider, meta
        );
    }

    renderVeterinarian(veterinarian) {
        const initials = veterinarian.nome.split(/\s+/).slice(0, 2).map((part) => part[0]).join("");
        const avatar = this.element("div", "profile-avatar", initials);
        const label = this.element("p", "profile-label", "PROFISSIONAL CADASTRADO");
        const name = this.element("h2", "profile-name", veterinarian.nome);
        const crmv = this.element("p", "profile-crmv", `${veterinarian.crmv} · ${veterinarian.cidade}`);
        const specialtyTitle = this.element("p", "detail-title", "Especialidades");
        const specialties = this.element("div", "specialty-list");
        veterinarian.especialidades.forEach((specialty) => {
            specialties.append(this.element("span", "specialty", specialty.nome));
        });
        const firstDivider = this.element("div", "profile-divider");
        const contactTitle = this.element("p", "detail-title", "Contato");
        const contacts = this.element("div", "contact-list");
        contacts.append(
            veterinarian.telefone
                ? this.linkRow("☎", "Telefone", veterinarian.telefone, `tel:${veterinarian.telefone.replace(/[^\d+]/g, "")}`, false)
                : this.infoRow("☎", "Telefone", NOT_INFORMED),
            veterinarian.email
                ? this.linkRow("✉", "E-mail", veterinarian.email, `mailto:${veterinarian.email}`, false)
                : this.infoRow("✉", "E-mail", NOT_INFORMED)
        );

        const secondDivider = this.element("div", "profile-divider");
        const routeUrl = `https://www.google.com/maps/dir/?api=1&destination=${veterinarian.latitude},${veterinarian.longitude}`;
        const actions = this.element("div", "profile-actions");
        if (veterinarian.telefone) {
            actions.append(this.actionLink("☎ Ligar", `tel:${veterinarian.telefone.replace(/[^\d+]/g, "")}`, "profile-action-btn is-primary"));
        }
        actions.append(this.actionLink("↗ Traçar rota", routeUrl, "profile-action-btn is-accent", true));

        const meta = this.element("div", "profile-source-meta");
        meta.append(this.element("p", "", "Origem dos dados: Cadastro BuscaVet"));

        this.content.replaceChildren(
            avatar, label, name, crmv, firstDivider, specialtyTitle, specialties,
            secondDivider, contactTitle, contacts, actions, meta
        );
    }

    infoRow(icon, fieldLabel, value) {
        const item = this.element("div", "contact-item");
        const iconElement = this.element("span", "contact-icon", icon);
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
