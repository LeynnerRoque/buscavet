const LIGHT_PALETTE = Object.freeze({
    background: "#ebf5f0",
    residential: "#e3f0e9",
    park: "#cbe7d9",
    wood: "#bce0cf",
    water: "#c4e2db",
    waterway: "#b4dad1",
    roadInner: "#ffffff",
    roadMinor: "#f9fcfb",
    roadCasing: "#c9dfd4",
    motorwayCasing: "#b5d3c5",
    buildingFlat: "#d8ebe1",
    buildingLow: "#dceee5",
    buildingMid: "#c2dfd1",
    buildingTall: "#a5cebc",
    boundary: "#b4cec2",
    labelText: "#23453a",
    labelHalo: "#eff7f3"
});

const DARK_PALETTE = Object.freeze({
    background: "#121d19",
    residential: "#16231e",
    park: "#183026",
    wood: "#142a21",
    water: "#13292d",
    waterway: "#1b3940",
    roadInner: "#283d35",
    roadMinor: "#1f312a",
    roadCasing: "#131f1b",
    motorwayCasing: "#305246",
    buildingFlat: "#1b2b25",
    buildingLow: "#1e3029",
    buildingMid: "#243c33",
    buildingTall: "#2e4d41",
    boundary: "#3c5e52",
    labelText: "#d3e5dd",
    labelHalo: "#0e1714"
});

export const MapConfig = Object.freeze({
    defaultCenter: [-22.9056, -47.0608],
    initialZoom: 15,
    defaultPitch: 52,
    defaultBearing: -16,
    radiusKm: 2,
    vectorStyleUrl: "https://tiles.openfreemap.org/styles/positron",
    apiBaseUrl: "/api/veterinarians",
    establishmentsApiBaseUrl: "/api/establishments",
    palette: LIGHT_PALETTE,
    palettes: Object.freeze({
        light: LIGHT_PALETTE,
        dark: DARK_PALETTE
    })
});
