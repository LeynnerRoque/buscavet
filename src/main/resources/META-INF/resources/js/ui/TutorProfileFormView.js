import { compressAvatarFile } from "./ImageResizer.js";

const MAX_PHOTO_BYTES = 10 * 1024 * 1024;
const ALLOWED_MIME_TYPES = new Set(["image/png", "image/jpeg", "image/webp"]);

export class TutorProfileFormView {
    constructor({ form, api, i18n, onProfileUpdated }) {
        this.form = form;
        this.api = api;
        this.i18n = i18n;
        this.onProfileUpdated = onProfileUpdated;

        this.fullNameInput = form.querySelector("#tutor-fullname");
        this.emailInput = form.querySelector("#tutor-email");
        this.phoneInput = form.querySelector("#tutor-phone");
        this.cityInput = form.querySelector("#tutor-city");
        this.photoInput = form.querySelector("#tutor-photo-file");
        this.photoTriggerBtn = form.querySelector("#tutor-photo-trigger");
        this.photoRemoveBtn = form.querySelector("#tutor-photo-remove");
        this.photoPreviewImg = form.querySelector("#tutor-photo-preview");
        this.photoPlaceholder = form.querySelector("#tutor-photo-placeholder");
        this.marketingCheckbox = form.querySelector("#tutor-marketing-consent");
        this.privacyInfoEl = form.querySelector("#tutor-privacy-status");
        this.messageEl = form.querySelector("#tutor-profile-message");
        this.submitBtn = form.querySelector("#save-tutor-profile");

        this.currentProfile = null;
        this.photoDataUrl = null;

        this.photoTriggerBtn?.addEventListener("click", () => this.photoInput?.click());
        this.photoInput?.addEventListener("change", () => this.handlePhotoSelected());
        this.photoRemoveBtn?.addEventListener("click", () => {
            this.photoDataUrl = null;
            if (this.photoInput) this.photoInput.value = "";
            this.syncPhotoPreview();
        });

        this.form.addEventListener("submit", (event) => this.handleSubmit(event));
        this.i18n.subscribe(() => this.renderPrivacyStatus());
    }

    fill(profile) {
        this.currentProfile = profile;
        if (!profile) return;
        this.fullNameInput.value = profile.fullName || "";
        this.emailInput.value = profile.email || "";
        this.phoneInput.value = profile.phone || "";
        this.cityInput.value = profile.city || "";
        this.photoDataUrl = profile.photoUrl || null;
        this.marketingCheckbox.checked = Boolean(profile.marketingConsent);
        this.syncPhotoPreview();
        this.renderPrivacyStatus();
    }

    async handlePhotoSelected() {
        const file = this.photoInput?.files?.[0];
        if (!file) return;
        this.messageEl.classList.remove("is-success");
        if (!ALLOWED_MIME_TYPES.has(file.type)) {
            this.messageEl.textContent = this.i18n.t("pets.photoInvalidType");
            this.photoInput.value = "";
            return;
        }
        if (file.size > MAX_PHOTO_BYTES) {
            this.messageEl.textContent = this.i18n.t("pets.photoTooLarge");
            this.photoInput.value = "";
            return;
        }
        try {
            this.photoDataUrl = await compressAvatarFile(file);
            this.messageEl.textContent = "";
            this.syncPhotoPreview();
        } catch {
            this.messageEl.textContent = this.i18n.t("pets.photoInvalidType");
        }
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
        if (this.photoRemoveBtn) {
            this.photoRemoveBtn.hidden = !hasPhoto;
        }
    }

    renderPrivacyStatus() {
        if (!this.privacyInfoEl) return;
        if (this.currentProfile?.privacyNoticeAcceptedAt) {
            const formatted = this.i18n.formatDateTime(this.currentProfile.privacyNoticeAcceptedAt);
            this.privacyInfoEl.textContent = this.i18n.t("tutor.privacyAcceptedAt", { value: formatted });
        } else {
            this.privacyInfoEl.textContent = this.i18n.t("tutor.privacyDefaultNote");
        }
    }

    async handleSubmit(event) {
        event.preventDefault();
        this.messageEl.classList.remove("is-success");
        const fullName = this.fullNameInput.value.trim();
        if (!fullName) {
            this.messageEl.textContent = this.i18n.t("tutor.fullNameRequired");
            this.fullNameInput.focus();
            return;
        }

        this.submitBtn.disabled = true;
        this.messageEl.textContent = this.i18n.t("tutor.savingProfile");

        try {
            const updated = await this.api.updateMyProfile({
                fullName,
                phone: this.phoneInput.value.trim() || null,
                city: this.cityInput.value.trim() || null,
                photoUrl: this.photoDataUrl || null,
                marketingConsent: Boolean(this.marketingCheckbox.checked)
            });
            this.fill(updated);
            this.messageEl.classList.add("is-success");
            this.messageEl.textContent = this.i18n.t("tutor.profileSaved");
            this.onProfileUpdated?.(updated);
        } catch (error) {
            this.messageEl.textContent = error.message || this.i18n.t("tutor.profileSaveError");
        } finally {
            this.submitBtn.disabled = false;
        }
    }
}
