const SUPPORTED_LOCALES = Object.freeze(["pt-BR", "en", "es"]);
const FALLBACK_LOCALE = "pt-BR";
const LOCALE_VERSION = "20261228-pricing1";

export class I18nService {
    constructor(basePath = "/js/i18n/locales") {
        this.basePath = basePath;
        this.locale = FALLBACK_LOCALE;
        this.dictionaries = new Map();
        this.listeners = new Set();
        this.missingKeysWarned = new Set();
    }

    async init(initialLocale = FALLBACK_LOCALE) {
        await this.loadLocale(FALLBACK_LOCALE);
        await this.setLanguage(initialLocale);
    }

    async loadLocale(locale) {
        const normalized = SUPPORTED_LOCALES.includes(locale) ? locale : FALLBACK_LOCALE;
        if (this.dictionaries.has(normalized)) {
            return this.dictionaries.get(normalized);
        }
        try {
            const response = await fetch(`${this.basePath}/${normalized}.json?v=${LOCALE_VERSION}`, {
                cache: "no-cache",
                headers: { Accept: "application/json" }
            });
            if (!response.ok) {
                throw new Error(`HTTP ${response.status}`);
            }
            const data = await response.json();
            this.dictionaries.set(normalized, data);
            return data;
        } catch (error) {
            console.warn(`[BuscaVet i18n] Could not load locale '${normalized}':`, error);
            if (!this.dictionaries.has(normalized)) {
                this.dictionaries.set(normalized, {});
            }
            return this.dictionaries.get(normalized);
        }
    }

    async setLanguage(locale) {
        const target = SUPPORTED_LOCALES.includes(locale) ? locale : FALLBACK_LOCALE;
        if (!this.dictionaries.has(FALLBACK_LOCALE)) {
            await this.loadLocale(FALLBACK_LOCALE);
        }
        await this.loadLocale(target);
        this.locale = target;
        document.documentElement.lang = target;
        this.applyToDom();
        this.notify();
        return target;
    }

    getLanguage() {
        return this.locale;
    }

    t(key, params = {}) {
        const currentDict = this.dictionaries.get(this.locale) ?? {};
        const fallbackDict = this.dictionaries.get(FALLBACK_LOCALE) ?? {};
        let template = currentDict[key] ?? fallbackDict[key];

        if (template === undefined) {
            if (!this.missingKeysWarned.has(key)) {
                this.missingKeysWarned.add(key);
                console.warn(`[BuscaVet i18n] Missing translation key: ${key}`);
            }
            return key;
        }

        return String(template).replace(/\{(\w+)\}/g, (_, name) =>
            params[name] !== undefined && params[name] !== null ? String(params[name]) : ""
        );
    }

    has(key) {
        const currentDict = this.dictionaries.get(this.locale) ?? {};
        const fallbackDict = this.dictionaries.get(FALLBACK_LOCALE) ?? {};
        return currentDict[key] !== undefined || fallbackDict[key] !== undefined;
    }

    applyToDom(root = document) {
        const title = this.t("app.pageTitle");
        if (title && title !== "app.pageTitle") {
            document.title = title;
        }

        root.querySelectorAll("[data-i18n]").forEach((el) => {
            const key = el.getAttribute("data-i18n");
            if (key && this.has(key)) el.textContent = this.t(key);
        });

        root.querySelectorAll("[data-i18n-placeholder]").forEach((el) => {
            const key = el.getAttribute("data-i18n-placeholder");
            if (key && this.has(key)) el.setAttribute("placeholder", this.t(key));
        });

        root.querySelectorAll("[data-i18n-aria-label]").forEach((el) => {
            const key = el.getAttribute("data-i18n-aria-label");
            if (key && this.has(key)) el.setAttribute("aria-label", this.t(key));
        });

        root.querySelectorAll("[data-i18n-title]").forEach((el) => {
            const key = el.getAttribute("data-i18n-title");
            if (key && this.has(key)) el.setAttribute("title", this.t(key));
        });

        root.querySelectorAll("[data-i18n-alt]").forEach((el) => {
            const key = el.getAttribute("data-i18n-alt");
            if (key && this.has(key)) el.setAttribute("alt", this.t(key));
        });
    }

    formatNumber(value, options = {}) {
        try {
            return new Intl.NumberFormat(this.locale, options).format(value);
        } catch {
            return String(value);
        }
    }

    formatDistance(distanceKm) {
        if (typeof distanceKm !== "number" || !Number.isFinite(distanceKm)) {
            return this.t("common.notInformed");
        }
        if (distanceKm < 1) {
            const meters = Math.round(distanceKm * 1000);
            return this.t("profile.distanceMeters", { value: this.formatNumber(meters) });
        }
        const formatted = this.formatNumber(distanceKm, { minimumFractionDigits: 1, maximumFractionDigits: 1 });
        return this.t("profile.distanceKm", { value: formatted });
    }

    formatDateTime(isoString) {
        if (!isoString) return this.t("common.notInformed");
        const date = new Date(isoString);
        if (Number.isNaN(date.getTime())) return this.t("common.notInformed");
        try {
            return new Intl.DateTimeFormat(this.locale, {
                dateStyle: "short",
                timeStyle: "short"
            }).format(date);
        } catch {
            return date.toLocaleString();
        }
    }

    translateEstablishmentType(typeCode, fallbackLabel) {
        if (!typeCode) return fallbackLabel || this.t("common.notInformed");
        const key = `establishment.type.${String(typeCode).toUpperCase()}`;
        const translated = this.t(key);
        return translated === key ? (fallbackLabel || this.t("common.notInformed")) : translated;
    }

    translateGeoPrecision(code) {
        if (!code) return null;
        const key = `establishment.precision.${String(code).toUpperCase()}`;
        const translated = this.t(key);
        return translated === key ? code : translated;
    }

    subscribe(listener) {
        this.listeners.add(listener);
        return () => this.listeners.delete(listener);
    }

    notify() {
        this.listeners.forEach((listener) => listener(this.locale));
    }
}
