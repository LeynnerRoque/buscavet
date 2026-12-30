export const REGISTER_MIN_PASSWORD_LENGTH = 6;
export const REGISTER_MAX_PASSWORD_LENGTH = 128;

/**
 * Synchronizes HTML5 constraints and placeholders on the shared email-auth
 * password field so registration enforces the minimum 6-character policy while
 * login never blocks legacy accounts by length.
 */
export function syncPasswordFieldConstraints(passwordInput, { isLoginMode, translate } = {}) {
    if (!passwordInput) return;

    passwordInput.required = true;
    passwordInput.setAttribute("required", "");
    passwordInput.setAttribute("maxlength", String(REGISTER_MAX_PASSWORD_LENGTH));
    passwordInput.autocomplete = isLoginMode ? "current-password" : "new-password";

    const placeholderKey = isLoginMode ? "auth.passwordLoginPlaceholder" : "auth.passwordPlaceholder";
    if (isLoginMode) {
        passwordInput.removeAttribute("minlength");
    } else {
        passwordInput.setAttribute("minlength", String(REGISTER_MIN_PASSWORD_LENGTH));
    }

    if (passwordInput.dataset) {
        passwordInput.dataset.i18nPlaceholder = placeholderKey;
    } else {
        passwordInput.setAttribute("data-i18n-placeholder", placeholderKey);
    }

    if (typeof translate === "function") {
        const translated = translate(placeholderKey);
        if (translated) {
            passwordInput.placeholder = translated;
        }
    }
}
