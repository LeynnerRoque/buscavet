(function () {
    try {
        var raw = window.localStorage.getItem("buscavet:preferences");
        var prefs = raw ? JSON.parse(raw) : {};
        var themeMode = prefs.theme === "dark" || prefs.theme === "light" || prefs.theme === "system" ? prefs.theme : "light";
        var prefersDark = window.matchMedia && window.matchMedia("(prefers-color-scheme: dark)").matches;
        var resolvedTheme = themeMode === "system" ? (prefersDark ? "dark" : "light") : themeMode;
        var fontSize = prefs.fontSize === "small" || prefs.fontSize === "large" ? prefs.fontSize : "normal";
        var prefersReduced = window.matchMedia && window.matchMedia("(prefers-reduced-motion: reduce)").matches;
        var reducedMotion = Boolean(prefs.reducedMotion || prefersReduced);
        var markerSize = prefs.markerSize === "compact" || prefs.markerSize === "large" ? prefs.markerSize : "normal";
        var lang = prefs.language === "en" || prefs.language === "es" ? prefs.language : "pt-BR";
        var root = document.documentElement;
        root.dataset.theme = resolvedTheme;
        root.dataset.themeMode = themeMode;
        root.dataset.fontSize = fontSize;
        root.dataset.reducedMotion = String(reducedMotion);
        root.dataset.markerSize = markerSize;
        root.lang = lang;
        var meta = document.querySelector('meta[name="theme-color"]');
        if (meta) {
            meta.setAttribute("content", resolvedTheme === "dark" ? "#0b110f" : "#f8f9f7");
        }
    } catch (e) {
        // Keep safe defaults
    }
})();
