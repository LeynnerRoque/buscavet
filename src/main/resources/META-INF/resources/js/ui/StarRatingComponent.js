import { createIcon } from "./Icons.js";

const DEFAULT_SCALE = {
    1: {
        label: "Muito ruim",
        description: "Experiência frustrante; falhas graves ou não atendeu ao básico."
    },
    2: {
        label: "Ruim",
        description: "Abaixo do esperado; problemas recorrentes ou suporte lento."
    },
    3: {
        label: "Regular",
        description: "Cumpre o mínimo, mas tem pontos claros de melhoria."
    },
    4: {
        label: "Bom",
        description: "Boa experiência, confiável e com pequenos detalhes a ajustar."
    },
    5: {
        label: "Excelente",
        description: "Superou expectativas; recomendaria sem hesitar."
    }
};

function translateOrFallback(i18n, key, fallback) {
    if (!i18n) return fallback;
    const translated = i18n.t(key);
    return translated && translated !== key ? translated : fallback;
}

export function getRatingScaleMeta(rating, i18n = null) {
    const clamped = Math.max(1, Math.min(5, Math.round(Number(rating) || 1)));
    const fallback = DEFAULT_SCALE[clamped];
    const label = translateOrFallback(i18n, `reviews.scale.${clamped}.label`, fallback.label);
    const description = translateOrFallback(i18n, `reviews.scale.${clamped}.description`, fallback.description);
    return {
        value: clamped,
        label,
        description,
        formatted: `${clamped} — ${label}`
    };
}

export function createStarDisplay(rating, { i18n = null, size = 16, showLabel = true, showScore = false } = {}) {
    const numeric = Number(rating);
    const rounded = Number.isFinite(numeric) && numeric > 0 ? Math.max(1, Math.min(5, Math.round(numeric))) : 0;
    const meta = rounded > 0 ? getRatingScaleMeta(rounded, i18n) : null;

    const wrap = document.createElement("span");
    wrap.className = "bv-star-display";

    const starsWrap = document.createElement("span");
    starsWrap.className = "bv-star-display-icons";
    starsWrap.setAttribute("role", "img");
    const ariaText = meta
        ? translateOrFallback(i18n, "reviews.starsAriaValue", `${rounded} de 5 estrelas — ${meta.label}`)
            .replace("{value}", String(rounded))
            .replace("{label}", meta.label)
        : translateOrFallback(i18n, "reviews.noReviewsYet", "Ainda sem avaliações");
    starsWrap.setAttribute("aria-label", ariaText);

    for (let i = 1; i <= 5; i++) {
        const isFilled = i <= rounded;
        const icon = createIcon("star", {
            size,
            filled: isFilled,
            className: isFilled ? "bv-star-icon is-filled" : "bv-star-icon is-empty"
        });
        starsWrap.append(icon);
    }
    wrap.append(starsWrap);

    if (showScore && Number.isFinite(numeric) && numeric > 0) {
        const scoreEl = document.createElement("span");
        scoreEl.className = "bv-star-score";
        scoreEl.textContent = numeric.toFixed(1).replace(".", ",");
        wrap.append(scoreEl);
    }

    if (showLabel && meta) {
        const labelEl = document.createElement("span");
        labelEl.className = "bv-star-classification";
        labelEl.textContent = meta.formatted;
        wrap.append(labelEl);
    }

    return wrap;
}

export function createInlineRatingBadge(averageRating, reviewCount, { i18n = null, size = 13, showEmpty = true } = {}) {
    const count = Number(reviewCount || 0);
    const avg = Number(averageRating || 0);
    const hasReviews = Number.isFinite(count) && count > 0 && Number.isFinite(avg) && avg > 0;

    if (!hasReviews && !showEmpty) {
        return null;
    }

    const badge = document.createElement("span");
    badge.className = `bv-inline-rating-badge${hasReviews ? " has-rating" : " is-empty"}`;

    const starIcon = createIcon("star", {
        size,
        filled: hasReviews,
        className: hasReviews ? "bv-star-icon is-filled" : "bv-star-icon is-empty"
    });
    badge.append(starIcon);

    const scoreSpan = document.createElement("span");
    scoreSpan.className = "bv-inline-rating-score";

    if (hasReviews) {
        const formattedAvg = avg.toFixed(1).replace(".", ",");
        scoreSpan.textContent = formattedAvg;
        const countSpan = document.createElement("span");
        countSpan.className = "bv-inline-rating-count";
        countSpan.textContent = `(${count})`;
        badge.append(scoreSpan, countSpan);

        const label = `${formattedAvg} (${count} ${translateOrFallback(i18n, "reviews.reviewsCountLabel", "avaliações")})`;
        badge.setAttribute("aria-label", label);
        badge.title = label;
    } else {
        scoreSpan.textContent = "—";
        badge.append(scoreSpan);
        const emptyLabel = translateOrFallback(i18n, "reviews.noReviewsYet", "Ainda sem avaliações");
        badge.setAttribute("aria-label", emptyLabel);
        badge.title = emptyLabel;
    }

    return badge;
}

export function createStarRatingInput({
    initialValue = 5,
    i18n = null,
    onChange = null,
    groupLabel = ""
} = {}) {
    let selectedValue = Math.max(1, Math.min(5, Math.round(Number(initialValue) || 5)));
    let hoveredValue = 0;

    const root = document.createElement("div");
    root.className = "bv-star-rating-input";

    const radioGroup = document.createElement("div");
    radioGroup.className = "bv-star-radiogroup";
    radioGroup.setAttribute("role", "radiogroup");
    radioGroup.setAttribute(
        "aria-label",
        groupLabel || translateOrFallback(i18n, "reviews.ratingScaleAria", "Selecione uma nota de 1 a 5 estrelas")
    );

    const feedbackBox = document.createElement("div");
    feedbackBox.className = "bv-star-feedback";
    feedbackBox.setAttribute("aria-live", "polite");

    const badgeEl = document.createElement("strong");
    badgeEl.className = "bv-star-feedback-label";

    const descEl = document.createElement("p");
    descEl.className = "bv-star-feedback-desc";

    feedbackBox.append(badgeEl, descEl);

    const buttons = [];

    const syncVisual = () => {
        const activeDisplay = hoveredValue || selectedValue;
        const meta = getRatingScaleMeta(activeDisplay, i18n);
        buttons.forEach((btn, index) => {
            const starNum = index + 1;
            const isChecked = starNum === selectedValue;
            const isLit = starNum <= activeDisplay;
            btn.classList.toggle("is-active", isLit);
            btn.classList.toggle("is-selected", isChecked);
            btn.setAttribute("aria-checked", String(isChecked));
            btn.tabIndex = isChecked ? 0 : -1;
            const svg = btn.querySelector("svg");
            if (svg) {
                svg.setAttribute("fill", isLit ? "currentColor" : "none");
            }
        });
        badgeEl.textContent = meta.formatted;
        descEl.textContent = meta.description;
    };

    const selectValue = (nextValue, { focusButton = false } = {}) => {
        const clamped = Math.max(1, Math.min(5, nextValue));
        selectedValue = clamped;
        hoveredValue = 0;
        syncVisual();
        if (focusButton) {
            buttons[clamped - 1]?.focus();
        }
        onChange?.(selectedValue, getRatingScaleMeta(selectedValue, i18n));
    };

    for (let i = 1; i <= 5; i++) {
        const meta = getRatingScaleMeta(i, i18n);
        const btn = document.createElement("button");
        btn.type = "button";
        btn.className = "bv-star-picker-btn";
        btn.setAttribute("role", "radio");
        btn.setAttribute("aria-checked", String(i === selectedValue));
        btn.setAttribute("aria-label", `${meta.formatted} — ${meta.description}`);
        btn.dataset.starValue = String(i);
        btn.append(createIcon("star", { size: 22, filled: i <= selectedValue }));

        btn.addEventListener("click", () => selectValue(i));
        btn.addEventListener("mouseenter", () => {
            hoveredValue = i;
            syncVisual();
        });
        btn.addEventListener("mouseleave", () => {
            hoveredValue = 0;
            syncVisual();
        });
        btn.addEventListener("keydown", (event) => {
            if (event.key === "ArrowRight" || event.key === "ArrowUp") {
                event.preventDefault();
                selectValue(selectedValue < 5 ? selectedValue + 1 : 5, { focusButton: true });
            } else if (event.key === "ArrowLeft" || event.key === "ArrowDown") {
                event.preventDefault();
                selectValue(selectedValue > 1 ? selectedValue - 1 : 1, { focusButton: true });
            } else if (event.key === "Home") {
                event.preventDefault();
                selectValue(1, { focusButton: true });
            } else if (event.key === "End") {
                event.preventDefault();
                selectValue(5, { focusButton: true });
            } else if (event.key === " " || event.key === "Enter") {
                event.preventDefault();
                selectValue(i);
            }
        });

        buttons.push(btn);
        radioGroup.append(btn);
    }

    syncVisual();
    root.append(radioGroup, feedbackBox);

    return {
        element: root,
        getValue: () => selectedValue,
        setValue: (v) => selectValue(v)
    };
}

export function createReputationSummaryCard(reputation, { i18n = null, showDistribution = true } = {}) {
    const card = document.createElement("div");
    card.className = "care-reputation-card bv-reputation-card";

    const reviewCount = Number(reputation?.reviewCount || 0);
    const avg = Number(reputation?.averageRating || 0);

    const overview = document.createElement("div");
    overview.className = "bv-reputation-overview";

    const scoreRow = document.createElement("div");
    scoreRow.className = "bv-reputation-score-row";

    const bigStar = createIcon("star", { size: 26, filled: reviewCount > 0, className: "bv-star-icon is-filled" });
    const score = document.createElement("strong");
    score.className = "reputation-big-score";
    score.textContent = reviewCount > 0 ? avg.toFixed(1).replace(".", ",") : "—";
    scoreRow.append(bigStar, score);

    const meta = document.createElement("p");
    meta.className = "map-caption";
    if (reviewCount > 0) {
        const roundedMeta = getRatingScaleMeta(Math.round(avg), i18n);
        meta.textContent = `${roundedMeta.label} · ${reviewCount} ${translateOrFallback(i18n, "reviews.reviewsCountLabel", "avaliações")}`;
    } else {
        meta.textContent = translateOrFallback(i18n, "reviews.noReviewsYet", "Ainda sem avaliações");
    }

    overview.append(scoreRow, meta);
    card.append(overview);

    if (showDistribution && reviewCount > 0 && reputation?.distribution) {
        const distList = document.createElement("div");
        distList.className = "rating-dist-list";
        [5, 4, 3, 2, 1].forEach((star) => {
            const count = Number(reputation.distribution[star] || reputation.distribution[String(star)] || 0);
            const pct = Math.round((count / reviewCount) * 100);
            const scaleMeta = getRatingScaleMeta(star, i18n);

            const row = document.createElement("div");
            row.className = "rating-dist-row";
            row.setAttribute("aria-label", `${scaleMeta.formatted}: ${count}`);

            const lbl = document.createElement("span");
            lbl.className = "bv-dist-label";
            lbl.append(document.createTextNode(String(star)), createIcon("star", { size: 13, filled: true, className: "bv-star-icon is-filled" }));

            const track = document.createElement("div");
            track.className = "rating-dist-track";
            const fill = document.createElement("div");
            fill.className = "rating-dist-fill";
            fill.style.width = `${pct}%`;
            track.append(fill);

            const val = document.createElement("span");
            val.className = "map-caption bv-dist-count";
            val.textContent = String(count);

            row.append(lbl, track, val);
            distList.append(row);
        });
        card.append(distList);
    }

    return card;
}
