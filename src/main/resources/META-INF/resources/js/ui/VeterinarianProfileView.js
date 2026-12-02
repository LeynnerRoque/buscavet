export class VeterinarianProfileView {
    constructor(panel, content, onClose, onVisibilityChange) {
        this.panel = panel;
        this.content = content;
        this.onVisibilityChange = onVisibilityChange;
        document.querySelector("#close-profile").addEventListener("click", onClose);
    }

    render(veterinarian) {
        if (!veterinarian) {
            this.panel.classList.remove("is-open");
            this.panel.setAttribute("aria-hidden", "true");
            this.content.replaceChildren();
            this.onVisibilityChange();
            return;
        }

        const initials = veterinarian.nome.split(/\s+/).slice(0, 2).map((part) => part[0]).join("");
        const avatar = this.element("div", "profile-avatar", initials);
        const label = this.element("p", "profile-label", "PERFIL DO PROFISSIONAL");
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
        if (veterinarian.telefone) {
            contacts.append(this.contactItem(
                "☎", veterinarian.telefone, `tel:${veterinarian.telefone.replace(/[^\d+]/g, "")}`
            ));
        }
        if (veterinarian.email) {
            contacts.append(this.contactItem("✉", veterinarian.email, `mailto:${veterinarian.email}`));
        }
        const secondDivider = this.element("div", "profile-divider");

        this.content.replaceChildren(
            avatar, label, name, crmv, firstDivider, specialtyTitle, specialties,
            secondDivider, contactTitle, contacts
        );
        this.panel.classList.add("is-open");
        this.panel.setAttribute("aria-hidden", "false");
        this.onVisibilityChange();
    }

    contactItem(icon, value, href) {
        const item = this.element("div", "contact-item");
        const iconElement = this.element("span", "contact-icon", icon);
        const link = document.createElement("a");
        link.href = href;
        link.textContent = value;
        item.append(iconElement, link);
        return item;
    }

    element(tag, className, text) {
        const element = document.createElement(tag);
        element.className = className;
        element.textContent = text;
        return element;
    }
}
