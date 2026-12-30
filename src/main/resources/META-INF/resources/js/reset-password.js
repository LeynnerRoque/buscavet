import { UserPreferencesService } from "./services/UserPreferencesService.js";
import { I18nService } from "./i18n/I18nService.js?v=20261230-auth2";
import {
    evaluatePasswordPolicy,
    passwordsMatchExact,
    extractAndScrubResetToken
} from "./ui/AuthPasswordPolicy.js";

const preferences = new UserPreferencesService();
const i18n = new I18nService();

const stateLoading = document.querySelector("#reset-state-loading");
const stateInvalid = document.querySelector("#reset-state-invalid");
const stateForm = document.querySelector("#reset-state-form");
const stateSuccess = document.querySelector("#reset-state-success");

const invalidMsgEl = document.querySelector("#reset-invalid-message");
const form = document.querySelector("#reset-password-form");
const newPasswordInput = document.querySelector("#reset-new-password");
const confirmPasswordInput = document.querySelector("#reset-confirm-password");
const toggleNewBtn = document.querySelector("#toggle-new-password");
const toggleConfirmBtn = document.querySelector("#toggle-confirm-password");
const submitBtn = document.querySelector("#submit-reset-password");
const formMsgEl = document.querySelector("#reset-form-message");

const reqMinLengthEl = document.querySelector("#req-min-length");
const reqLetterDigitEl = document.querySelector("#req-letter-digit");
const reqDistinctEl = document.querySelector("#req-distinct");

// Keep the one-time token strictly in memory; never persist to storage or leave in URL
let activeResetToken = extractAndScrubResetToken(window);

function showState(target) {
    [stateLoading, stateInvalid, stateForm, stateSuccess].forEach((panel) => {
        if (panel) panel.hidden = panel !== target;
    });
}

function setFormMessage(text, { isSuccess = false } = {}) {
    if (!formMsgEl) return;
    formMsgEl.textContent = text || "";
    formMsgEl.classList.toggle("is-success", Boolean(isSuccess && text));
}

function updateRequirementsChecklist(rawPassword) {
    const status = evaluatePasswordPolicy(rawPassword);
    const hasValue = typeof rawPassword === "string" && rawPassword.length > 0;
    reqMinLengthEl?.classList.toggle("is-met", hasValue && status.minLengthOk);
    reqLetterDigitEl?.classList.toggle("is-met", hasValue && status.hasLetterAndDigit);
    reqDistinctEl?.classList.toggle("is-met", hasValue && status.distinctOk);
}

function bindVisibilityToggle(button, input, showKey, hideKey) {
    if (!button || !input) return;
    button.addEventListener("click", () => {
        const showing = input.type === "text";
        input.type = showing ? "password" : "text";
        button.setAttribute("aria-pressed", String(!showing));
        button.setAttribute("aria-label", i18n.t(showing ? showKey : hideKey));
    });
}

async function parseJsonSafe(response) {
    const raw = await response.text();
    if (!raw) return {};
    try {
        return JSON.parse(raw);
    } catch {
        return { message: raw };
    }
}

async function validateTokenOnLoad() {
    if (!activeResetToken || activeResetToken.length < 16 || activeResetToken.length > 256) {
        activeResetToken = "";
        showState(stateInvalid);
        return;
    }

    try {
        const res = await fetch("/api/auth/password/validate-reset-token", {
            method: "POST",
            headers: {
                "Content-Type": "application/json",
                "X-BuscaVet-Client": "web"
            },
            credentials: "include",
            body: JSON.stringify({ token: activeResetToken })
        });

        const data = await parseJsonSafe(res);
        if (res.status === 429) {
            if (invalidMsgEl) {
                invalidMsgEl.textContent = data.message || i18n.t("resetPassword.rateLimited");
            }
            showState(stateInvalid);
            return;
        }
        if (!res.ok || data.valid !== true) {
            activeResetToken = "";
            showState(stateInvalid);
            return;
        }

        showState(stateForm);
        newPasswordInput?.focus();
    } catch {
        if (invalidMsgEl) {
            invalidMsgEl.textContent = i18n.t("auth.connectionError");
        }
        showState(stateInvalid);
    }
}

bindVisibilityToggle(toggleNewBtn, newPasswordInput, "resetPassword.showPassword", "resetPassword.hidePassword");
bindVisibilityToggle(toggleConfirmBtn, confirmPasswordInput, "resetPassword.showConfirmPassword", "resetPassword.hideConfirmPassword");

newPasswordInput?.addEventListener("input", () => {
    updateRequirementsChecklist(newPasswordInput.value);
    if (formMsgEl?.textContent) setFormMessage("");
});

confirmPasswordInput?.addEventListener("input", () => {
    if (formMsgEl?.textContent) setFormMessage("");
});

form?.addEventListener("submit", async (event) => {
    event.preventDefault();
    setFormMessage("");

    // Preserve exact characters (leading/trailing spaces, Unicode, symbols) without trim()
    const newPassword = newPasswordInput?.value || "";
    const confirmPassword = confirmPasswordInput?.value || "";

    const policy = evaluatePasswordPolicy(newPassword);
    if (!policy.valid) {
        setFormMessage(i18n.t(policy.errorKey || "resetPassword.errorTooShort"));
        newPasswordInput?.focus();
        return;
    }

    if (!passwordsMatchExact(newPassword, confirmPassword)) {
        setFormMessage(i18n.t("resetPassword.errorMismatch"));
        confirmPasswordInput?.focus();
        return;
    }

    if (!activeResetToken) {
        showState(stateInvalid);
        return;
    }

    const originalLabel = submitBtn?.textContent || i18n.t("resetPassword.submit");
    if (submitBtn) {
        submitBtn.disabled = true;
        submitBtn.textContent = i18n.t("resetPassword.submitting");
    }

    try {
        const res = await fetch("/api/auth/password/reset", {
            method: "POST",
            headers: {
                "Content-Type": "application/json",
                "X-BuscaVet-Client": "web"
            },
            credentials: "include",
            body: JSON.stringify({
                token: activeResetToken,
                newPassword
            })
        });

        const data = await parseJsonSafe(res);
        if (res.status === 429) {
            setFormMessage(data.message || i18n.t("resetPassword.rateLimited"));
            return;
        }

        if (!res.ok) {
            const msg = data.message || i18n.t("resetPassword.genericError");
            const tokenExpiredOrInvalid = /link de redefini|inválido ou expirado|expired/i.test(msg);
            if (tokenExpiredOrInvalid) {
                activeResetToken = "";
                if (invalidMsgEl) invalidMsgEl.textContent = msg;
                showState(stateInvalid);
                return;
            }
            setFormMessage(msg);
            newPasswordInput?.focus();
            return;
        }

        // Wipe token and password inputs from memory/DOM; never auto-login
        activeResetToken = "";
        if (newPasswordInput) newPasswordInput.value = "";
        if (confirmPasswordInput) confirmPasswordInput.value = "";
        showState(stateSuccess);
        document.querySelector("#reset-go-login")?.focus();
    } catch {
        setFormMessage(i18n.t("auth.connectionError"));
    } finally {
        if (submitBtn) {
            submitBtn.disabled = false;
            submitBtn.textContent = originalLabel;
        }
    }
});

(async () => {
    await i18n.init(preferences.get("language"));
    const pageTitle = i18n.t("resetPassword.pageTitle");
    if (pageTitle && pageTitle !== "resetPassword.pageTitle") {
        document.title = pageTitle;
    }
    await validateTokenOnLoad();
})();
