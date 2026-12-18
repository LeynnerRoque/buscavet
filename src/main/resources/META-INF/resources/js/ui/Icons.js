const SVG_NS = "http://www.w3.org/2000/svg";

const ICON_DEFINITIONS = {
    menu: [
        ["line", { x1: "4", y1: "6", x2: "20", y2: "6" }],
        ["line", { x1: "4", y1: "12", x2: "20", y2: "12" }],
        ["line", { x1: "4", y1: "18", x2: "20", y2: "18" }]
    ],
    bell: [
        ["path", { d: "M18 8A6 6 0 0 0 6 8c0 7-3 9-3 9h18s-3-2-3-9" }],
        ["path", { d: "M13.73 21a2 2 0 0 1-3.46 0" }]
    ],
    settings: [
        ["circle", { cx: "12", cy: "12", r: "3" }],
        ["path", { d: "M19.4 15a1.65 1.65 0 0 0 .33 1.82l.06.06a2 2 0 1 1-2.83 2.83l-.06-.06a1.65 1.65 0 0 0-1.82-.33 1.65 1.65 0 0 0-1 1.51V21a2 2 0 0 1-4 0v-.09a1.65 1.65 0 0 0-1-1.51 1.65 1.65 0 0 0-1.82.33l-.06.06a2 2 0 1 1-2.83-2.83l.06-.06a1.65 1.65 0 0 0 .33-1.82 1.65 1.65 0 0 0-1.51-1H3a2 2 0 0 1 0-4h.09a1.65 1.65 0 0 0 1.51-1 1.65 1.65 0 0 0-.33-1.82l-.06-.06a2 2 0 1 1 2.83-2.83l.06.06a1.65 1.65 0 0 0 1.82.33H9a1.65 1.65 0 0 0 1-1.51V3a2 2 0 0 1 4 0v.09a1.65 1.65 0 0 0 1 1.51 1.65 1.65 0 0 0 1.82-.33l.06-.06a2 2 0 1 1 2.83 2.83l-.06.06a1.65 1.65 0 0 0-.33 1.82V9c.26.6.85 1 1.51 1H21a2 2 0 0 1 0 4h-.09c-.66 0-1.25.4-1.51 1z" }]
    ],
    user: [
        ["path", { d: "M20 21v-2a4 4 0 0 0-4-4H8a4 4 0 0 0-4 4v2" }],
        ["circle", { cx: "12", cy: "7", r: "4" }]
    ],
    stethoscope: [
        ["path", { d: "M4.8 2.3A.3.3 0 1 0 5 2H4a2 2 0 0 0-2 2v5a6 6 0 0 0 6 6v0a6 6 0 0 0 6-6V4a2 2 0 0 0-2-2h-1a.2.2 0 1 0 .3.3" }],
        ["path", { d: "M8 15v1a6 6 0 0 0 6 6v0a6 6 0 0 0 6-6v-4" }],
        ["circle", { cx: "20", cy: "10", r: "2" }]
    ],
    clipboard: [
        ["path", { d: "M16 4h2a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2h2" }],
        ["rect", { x: "8", y: "2", width: "8", height: "4", rx: "1" }],
        ["path", { d: "M9 14l2 2 4-4" }]
    ],
    inbox: [
        ["polyline", { points: "22 12 16 12 14 15 10 15 8 12 2 12" }],
        ["path", { d: "M5.45 5.11 2 12v6a2 2 0 0 0 2 2h16a2 2 0 0 0 2-2v-6l-3.45-6.89A2 2 0 0 0 16.76 4H7.24a2 2 0 0 0-1.79 1.11z" }]
    ],
    clock: [
        ["circle", { cx: "12", cy: "12", r: "10" }],
        ["polyline", { points: "12 6 12 12 16 14" }]
    ],
    calendar: [
        ["rect", { x: "3", y: "4", width: "18", height: "18", rx: "2", ry: "2" }],
        ["line", { x1: "16", y1: "2", x2: "16", y2: "6" }],
        ["line", { x1: "8", y1: "2", x2: "8", y2: "6" }],
        ["line", { x1: "3", y1: "10", x2: "21", y2: "10" }]
    ],
    message: [
        ["path", { d: "M21 15a2 2 0 0 1-2 2H7l-4 4V5a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2z" }]
    ],
    star: [
        ["polygon", { points: "12 2 15.09 8.26 22 9.27 17 14.14 18.18 21.02 12 17.77 5.82 21.02 7 14.14 2 9.27 8.91 8.26 12 2" }]
    ],
    "trending-up": [
        ["path", { d: "M3 3v18h18" }],
        ["path", { d: "m19 9-5 5-4-4-3 3" }]
    ],
    wallet: [
        ["path", { d: "M21 12V7H5a2 2 0 0 1 0-4h14v4" }],
        ["path", { d: "M3 5v14a2 2 0 0 0 2 2h16v-5" }],
        ["path", { d: "M18 12a2 2 0 0 0 0 4h4v-4Z" }]
    ],
    "map-pin": [
        ["path", { d: "M21 10c0 7-9 13-9 13s-9-6-9-13a9 9 0 0 1 18 0z" }],
        ["circle", { cx: "12", cy: "10", r: "3" }]
    ],
    map: [
        ["polygon", { points: "3 6 9 3 15 6 21 3 21 18 15 21 9 18 3 21" }],
        ["line", { x1: "9", y1: "3", x2: "9", y2: "18" }],
        ["line", { x1: "15", y1: "6", x2: "15", y2: "21" }]
    ],
    paw: [
        ["circle", { cx: "11", cy: "4", r: "2" }],
        ["circle", { cx: "18", cy: "8", r: "2" }],
        ["circle", { cx: "20", cy: "16", r: "2" }],
        ["path", { d: "M9 10a5 5 0 0 1 5 5v3.5a3.5 3.5 0 0 1-6.84 1.045Q6.52 17.48 4.46 16.84A3.5 3.5 0 0 1 5.5 10Z" }]
    ],
    home: [
        ["path", { d: "m3 9 9-7 9 7v11a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z" }],
        ["polyline", { points: "9 22 9 12 15 12 15 22" }]
    ],
    building: [
        ["rect", { x: "4", y: "2", width: "16", height: "20", rx: "2", ry: "2" }],
        ["path", { d: "M9 22v-4h6v4" }],
        ["line", { x1: "8", y1: "6", x2: "8.01", y2: "6" }],
        ["line", { x1: "16", y1: "6", x2: "16.01", y2: "6" }],
        ["line", { x1: "12", y1: "6", x2: "12.01", y2: "6" }],
        ["line", { x1: "12", y1: "10", x2: "12.01", y2: "10" }],
        ["line", { x1: "8", y1: "10", x2: "8.01", y2: "10" }],
        ["line", { x1: "16", y1: "10", x2: "16.01", y2: "10" }],
        ["line", { x1: "12", y1: "14", x2: "12.01", y2: "14" }],
        ["line", { x1: "8", y1: "14", x2: "8.01", y2: "14" }],
        ["line", { x1: "16", y1: "14", x2: "16.01", y2: "14" }]
    ],
    sliders: [
        ["line", { x1: "4", y1: "21", x2: "4", y2: "14" }],
        ["line", { x1: "4", y1: "10", x2: "4", y2: "3" }],
        ["line", { x1: "12", y1: "21", x2: "12", y2: "12" }],
        ["line", { x1: "12", y1: "8", x2: "12", y2: "3" }],
        ["line", { x1: "20", y1: "21", x2: "20", y2: "16" }],
        ["line", { x1: "20", y1: "12", x2: "20", y2: "3" }],
        ["line", { x1: "1", y1: "14", x2: "7", y2: "14" }],
        ["line", { x1: "9", y1: "8", x2: "15", y2: "8" }],
        ["line", { x1: "17", y1: "16", x2: "23", y2: "16" }]
    ],
    refresh: [
        ["path", { d: "M21 12a9 9 0 1 1-2.64-6.36" }],
        ["polyline", { points: "21 3 21 9 15 9" }]
    ],
    check: [
        ["polyline", { points: "20 6 9 17 4 12" }]
    ],
    x: [
        ["line", { x1: "18", y1: "6", x2: "6", y2: "18" }],
        ["line", { x1: "6", y1: "6", x2: "18", y2: "18" }]
    ],
    "chevron-right": [
        ["polyline", { points: "9 18 15 12 9 6" }]
    ],
    "chevron-down": [
        ["polyline", { points: "6 9 12 15 18 9" }]
    ],
    logout: [
        ["path", { d: "M9 21H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h4" }],
        ["polyline", { points: "16 17 21 12 16 7" }],
        ["line", { x1: "21", y1: "12", x2: "9", y2: "12" }]
    ],
    shield: [
        ["path", { d: "M12 22s8-4 8-10V5l-8-3-8 3v7c0 6 8 10 8 10z" }]
    ]
};

export function createIcon(name, { size = 18, filled = false, className = "", ariaLabel = "" } = {}) {
    const shapes = ICON_DEFINITIONS[name] || ICON_DEFINITIONS.clipboard;
    const svg = document.createElementNS(SVG_NS, "svg");
    svg.setAttribute("width", String(size));
    svg.setAttribute("height", String(size));
    svg.setAttribute("viewBox", "0 0 24 24");
    svg.setAttribute("fill", filled ? "currentColor" : "none");
    svg.setAttribute("stroke", "currentColor");
    svg.setAttribute("stroke-width", "2");
    svg.setAttribute("stroke-linecap", "round");
    svg.setAttribute("stroke-linejoin", "round");
    svg.classList.add("bv-icon");
    if (className) {
        className.split(/\s+/).filter(Boolean).forEach((c) => svg.classList.add(c));
    }
    if (ariaLabel) {
        svg.setAttribute("role", "img");
        svg.setAttribute("aria-label", ariaLabel);
    } else {
        svg.setAttribute("aria-hidden", "true");
    }

    shapes.forEach(([tag, attrs]) => {
        const el = document.createElementNS(SVG_NS, tag);
        Object.entries(attrs).forEach(([k, v]) => el.setAttribute(k, v));
        svg.append(el);
    });
    return svg;
}
