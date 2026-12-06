const STORAGE_KEY = "buscavet:preferences";

export const DEFAULT_PREFERENCES = Object.freeze({
    theme: "light",           // "light" | "dark" | "system"
    fontSize: "normal",       // "small" | "normal" | "large"
    reducedMotion: false,     // boolean
    language: "pt-BR",        // "pt-BR" | "en" | "es"
    mapView: "2d",            // "2d" | "3d"
    markerSize: "normal",     // "compact" | "normal" | "large"
    mapAnimations: true,      // boolean
    rememberMapView: true     // boolean
});

const VALID_VALUES = Object.freeze({
    theme: new Set(["light", "dark", "system"]),
    fontSize: new Set(["small", "normal", "large"]),
    language: new Set(["pt-BR", "en", "es"]),
    mapView: new Set(["2d", "3d"]),
    markerSize: new Set(["compact", "normal", "large"])
});

export class UserPreferencesService {
    constructor() {
        this.listeners = new Set();
        this.darkMediaQuery = typeof window.matchMedia === "function"
            ? window.matchMedia("(prefers-color-scheme: dark)")
            : null;
        this.motionMediaQuery = typeof window.matchMedia === "function"
            ? window.matchMedia("(prefers-reduced-motion: reduce)")
            : null;

        this.preferences = this.load();
        this.applyToDocument();
        this.bindSystemListeners();
    }

    load() {
        try {
            const raw = window.localStorage.getItem(STORAGE_KEY);
            if (!raw) return { ...DEFAULT_PREFERENCES };
            const parsed = JSON.parse(raw);
            if (!parsed || typeof parsed !== "object") {
                return { ...DEFAULT_PREFERENCES };
            }
            return this.sanitize(parsed);
        } catch {
            return { ...DEFAULT_PREFERENCES };
        }
    }

    sanitize(raw) {
        return {
            theme: VALID_VALUES.theme.has(raw.theme) ? raw.theme : DEFAULT_PREFERENCES.theme,
            fontSize: VALID_VALUES.fontSize.has(raw.fontSize) ? raw.fontSize : DEFAULT_PREFERENCES.fontSize,
            reducedMotion: typeof raw.reducedMotion === "boolean" ? raw.reducedMotion : DEFAULT_PREFERENCES.reducedMotion,
            language: VALID_VALUES.language.has(raw.language) ? raw.language : DEFAULT_PREFERENCES.language,
            mapView: VALID_VALUES.mapView.has(raw.mapView) ? raw.mapView : DEFAULT_PREFERENCES.mapView,
            markerSize: VALID_VALUES.markerSize.has(raw.markerSize) ? raw.markerSize : DEFAULT_PREFERENCES.markerSize,
            mapAnimations: typeof raw.mapAnimations === "boolean" ? raw.mapAnimations : DEFAULT_PREFERENCES.mapAnimations,
            rememberMapView: typeof raw.rememberMapView === "boolean" ? raw.rememberMapView : DEFAULT_PREFERENCES.rememberMapView
        };
    }

    save() {
        try {
            window.localStorage.setItem(STORAGE_KEY, JSON.stringify(this.preferences));
        } catch {
            // Ignore quota or privacy mode errors
        }
    }

    getAll() {
        return { ...this.preferences };
    }

    get(key) {
        return this.preferences[key];
    }

    getResolvedTheme() {
        if (this.preferences.theme === "system") {
            return this.darkMediaQuery?.matches ? "dark" : "light";
        }
        return this.preferences.theme;
    }

    isSystemReducedMotion() {
        return Boolean(this.motionMediaQuery?.matches);
    }

    isReducedMotionEffective() {
        return Boolean(this.preferences.reducedMotion || this.isSystemReducedMotion());
    }

    shouldAnimateMap() {
        return Boolean(this.preferences.mapAnimations && !this.isReducedMotionEffective());
    }

    update(partial) {
        const next = this.sanitize({ ...this.preferences, ...partial });
        const changedKeys = Object.keys(next).filter((k) => next[k] !== this.preferences[k]);
        if (changedKeys.length === 0) return this.getAll();

        this.preferences = next;
        this.save();
        this.applyToDocument();
        this.notify(changedKeys);
        return this.getAll();
    }

    reset() {
        return this.update({ ...DEFAULT_PREFERENCES });
    }

    applyToDocument() {
        const root = document.documentElement;
        const resolvedTheme = this.getResolvedTheme();
        const reducedMotion = this.isReducedMotionEffective();

        root.dataset.theme = resolvedTheme;
        root.dataset.themeMode = this.preferences.theme;
        root.dataset.fontSize = this.preferences.fontSize;
        root.dataset.reducedMotion = String(reducedMotion);
        root.dataset.markerSize = this.preferences.markerSize;
        root.lang = this.preferences.language;

        const themeMeta = document.querySelector('meta[name="theme-color"]');
        if (themeMeta) {
            themeMeta.setAttribute("content", resolvedTheme === "dark" ? "#0e1613" : "#f7f8f4");
        }
    }

    bindSystemListeners() {
        if (this.darkMediaQuery) {
            const onThemeChange = () => {
                if (this.preferences.theme === "system") {
                    this.applyToDocument();
                    this.notify(["theme"]);
                }
            };
            if (typeof this.darkMediaQuery.addEventListener === "function") {
                this.darkMediaQuery.addEventListener("change", onThemeChange);
            } else if (typeof this.darkMediaQuery.addListener === "function") {
                this.darkMediaQuery.addListener(onThemeChange);
            }
        }

        if (this.motionMediaQuery) {
            const onMotionChange = () => {
                this.applyToDocument();
                this.notify(["reducedMotion"]);
            };
            if (typeof this.motionMediaQuery.addEventListener === "function") {
                this.motionMediaQuery.addEventListener("change", onMotionChange);
            } else if (typeof this.motionMediaQuery.addListener === "function") {
                this.motionMediaQuery.addListener(onMotionChange);
            }
        }
    }

    subscribe(listener) {
        this.listeners.add(listener);
        return () => this.listeners.delete(listener);
    }

    notify(changedKeys) {
        const snapshot = this.getAll();
        const meta = {
            changedKeys,
            resolvedTheme: this.getResolvedTheme(),
            reducedMotionEffective: this.isReducedMotionEffective(),
            shouldAnimateMap: this.shouldAnimateMap()
        };
        this.listeners.forEach((listener) => listener(snapshot, meta));
    }
}
