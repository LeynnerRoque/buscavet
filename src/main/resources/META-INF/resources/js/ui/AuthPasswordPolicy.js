export const REGISTER_MIN_PASSWORD_LENGTH = 6;
export const REGISTER_MAX_PASSWORD_LENGTH = 128;
export const REGISTER_MIN_DISTINCT_CHARS = 4;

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

/**
 * Evaluates client-side password rules matching the BuscaVet backend policy
 * (min 6, max 128, at least one Unicode letter and one digit, >= 4 distinct characters).
 * Never trims or normalizes the raw password so spaces and Unicode characters are preserved.
 */
export function evaluatePasswordPolicy(rawPassword) {
    const pwd = typeof rawPassword === "string" ? rawPassword : "";
    const minLengthOk = pwd.length >= REGISTER_MIN_PASSWORD_LENGTH;
    const maxLengthOk = pwd.length <= REGISTER_MAX_PASSWORD_LENGTH;
    const hasLetter = /\p{L}/u.test(pwd);
    const hasDigit = /\p{Nd}/u.test(pwd);
    const hasLetterAndDigit = hasLetter && hasDigit;
    const distinctCount = new Set(Array.from(pwd)).size;
    const distinctOk = distinctCount >= REGISTER_MIN_DISTINCT_CHARS;

    let errorKey = null;
    if (!minLengthOk) {
        errorKey = "resetPassword.errorTooShort";
    } else if (!maxLengthOk) {
        errorKey = "resetPassword.errorTooLong";
    } else if (!hasLetterAndDigit) {
        errorKey = "resetPassword.errorLetterAndDigit";
    } else if (!distinctOk) {
        errorKey = "resetPassword.errorDistinctChars";
    }

    return {
        valid: minLengthOk && maxLengthOk && hasLetterAndDigit && distinctOk,
        minLengthOk,
        maxLengthOk,
        hasLetterAndDigit,
        distinctOk,
        errorKey
    };
}

/**
 * Exact confirmation comparison without trimming spaces or normalizing Unicode.
 */
export function passwordsMatchExact(newPassword, confirmPassword) {
    return typeof newPassword === "string"
        && typeof confirmPassword === "string"
        && newPassword.length > 0
        && newPassword === confirmPassword;
}

/**
 * Extracts the one-time reset token from the URL query string and immediately scrubs it
 * from the browser address bar via history.replaceState to minimize leakage via history/Referer.
 * Never persists the token to localStorage or sessionStorage.
 */
export function extractAndScrubResetToken(win = globalThis.window) {
    if (!win?.location) return "";
    const params = new URLSearchParams(win.location.search || "");
    const raw = (params.get("token") || "").trim();
    if (params.has("token") && win.history && typeof win.history.replaceState === "function") {
        params.delete("token");
        const remaining = params.toString();
        const cleanUrl = `${win.location.pathname || "/reset-password.html"}${remaining ? `?${remaining}` : ""}`;
        try {
            win.history.replaceState(null, "", cleanUrl);
        } catch {
            // Ignore restricted history contexts
        }
    }
    return raw;
}
