import { FocusTrap } from "./FocusTrap.js";
import { MapConfig } from "../config/MapConfig.js";
import { createIcon } from "./Icons.js";
import { createStarDisplay, createStarRatingInput, createInlineRatingBadge, getRatingScaleMeta } from "./StarRatingComponent.js";

export class AppointmentDetailDrawerView {
    constructor({ drawer, backdrop, contentEl, closeBtn, api, i18n, preferences, viewerRole, onUpdated, onBeforeOpen, onOpenChat, onLoaded, onClosed }) {
        this.drawer = drawer;
        this.backdrop = backdrop;
        this.contentEl = contentEl;
        this.closeBtn = closeBtn;
        this.api = api;
        this.i18n = i18n;
        this.preferences = preferences;
        this.viewerRole = viewerRole; // "TUTOR" | "VETERINARIAN"
        this.onUpdated = onUpdated;
        this.onBeforeOpen = onBeforeOpen;
        this.onOpenChat = onOpenChat;
        this.onLoaded = onLoaded;
        this.onClosed = onClosed;

        this.requestId = null;
        this.detail = null;
        this.pollTimer = null;
        this.pollInFlight = false;
        this.travelMap = null;
        this.travelMarkers = [];
        this.routeAbortController = null;
        this.feedbackText = "";
        this.feedbackSuccess = false;

        this.focusTrap = drawer ? new FocusTrap(drawer, { onEscape: () => this.close() }) : null;
        this.closeBtn?.addEventListener("click", () => this.close());
        this.backdrop?.addEventListener("click", () => this.close());
        this.boundPageHide = () => {
            this.stopPolling();
            this.destroyTravelMap();
        };
        window.addEventListener("pagehide", this.boundPageHide);
    }

    t(key, params) {
        return this.i18n ? this.i18n.t(key, params) : key;
    }

    isOpen() {
        return Boolean(this.drawer?.classList.contains("is-open"));
    }

    async open(requestId, triggerEl = null) {
        if (!this.drawer || !requestId) return;
        this.onBeforeOpen?.();
        this.requestId = requestId;
        this.feedbackText = "";
        this.destroyTravelMap();

        this.drawer.classList.add("is-open");
        this.drawer.setAttribute("aria-hidden", "false");
        this.backdrop?.classList.add("is-open");
        this.renderLoading();
        this.focusTrap?.activate(triggerEl);

        await this.reloadAll();
        this.startPolling();
    }

    close({ restoreFocus = true } = {}) {
        this.stopPolling();
        this.destroyTravelMap();
        this.requestId = null;
        if (!this.drawer) return;
        this.drawer.classList.remove("is-open");
        this.drawer.setAttribute("aria-hidden", "true");
        this.backdrop?.classList.remove("is-open");
        this.focusTrap?.deactivate({ restoreFocus });
        this.onClosed?.();
    }

    startPolling() {
        this.stopPolling();
        this.pollTimer = window.setInterval(async () => {
            if (!this.isOpen() || !this.requestId || this.pollInFlight || document.visibilityState !== "visible") return;
            this.pollInFlight = true;
            try {
                await this.pollIncremental();
            } finally {
                this.pollInFlight = false;
            }
        }, 12000);
    }

    stopPolling() {
        if (this.pollTimer) {
            window.clearInterval(this.pollTimer);
            this.pollTimer = null;
        }
    }

    destroyTravelMap() {
        if (this.routeAbortController) {
            this.routeAbortController.abort();
            this.routeAbortController = null;
        }
        this.travelMarkers.forEach((m) => m.remove());
        this.travelMarkers = [];
        if (this.travelMap) {
            this.travelMap.remove();
            this.travelMap = null;
        }
    }

    renderLoading() {
        if (!this.contentEl) return;
        this.contentEl.replaceChildren();
        const p = document.createElement("p");
        p.className = "map-caption";
        p.textContent = this.t("care.loadingDetail");
        this.contentEl.append(p);
    }

    async reloadAll() {
        if (!this.requestId) return;
        try {
            this.detail = await this.api.getRequestDetail(this.requestId);
            if (this.detail?.request) {
                this.onLoaded?.(this.detail.request);
            }
            this.render();
        } catch (err) {
            this.contentEl?.replaceChildren();
            const p = document.createElement("p");
            p.className = "drawer-message";
            p.textContent = err.message || this.t("care.loadError");
            this.contentEl?.append(p);
        }
    }

    async pollIncremental() {
        if (!this.requestId) return;
        try {
            const freshDetail = await this.api.getRequestDetail(this.requestId);
            const prevReq = this.detail?.request;
            const prevTravel = this.detail?.travel;
            const prevReviewCount = this.detail?.reviews?.length ?? 0;

            const changed = prevReq?.status !== freshDetail?.request?.status
                || prevReq?.unreadMessages !== freshDetail?.request?.unreadMessages
                || prevTravel?.status !== freshDetail?.travel?.status
                || prevTravel?.lastUpdatedAt !== freshDetail?.travel?.lastUpdatedAt
                || prevTravel?.estimatedDurationMinutes !== freshDetail?.travel?.estimatedDurationMinutes
                || prevTravel?.currentLat !== freshDetail?.travel?.currentLat
                || prevTravel?.currentLng !== freshDetail?.travel?.currentLng
                || prevReviewCount !== (freshDetail?.reviews?.length ?? 0);

            this.detail = freshDetail;
            if (changed) {
                this.render();
                this.onUpdated?.();
            }
        } catch {
            // Transient network error: wait for next poll
        }
    }

    formatStatus(status) {
        return this.t(`care.status.${status}`);
    }

    formatDate(iso) {
        if (!iso) return "—";
        return this.i18n ? this.i18n.formatDateTime(iso) : new Date(iso).toLocaleString();
    }

    formatTimeOnly(iso) {
        if (!iso) return "";
        try {
            const locale = this.i18n?.getLanguage?.() || "pt-BR";
            return new Intl.DateTimeFormat(locale, { hour: "2-digit", minute: "2-digit" }).format(new Date(iso));
        } catch {
            return "";
        }
    }

    render() {
        if (!this.contentEl || !this.detail?.request) return;
        this.destroyTravelMap();
        this.contentEl.replaceChildren();

        const req = this.detail.request;
        const travel = this.detail.travel;
        const events = Array.isArray(this.detail.events) ? this.detail.events : [];
        const reviews = Array.isArray(this.detail.reviews) ? this.detail.reviews : [];

        // Header block
        const header = document.createElement("div");
        header.className = "care-detail-header";
        const topRow = document.createElement("div");
        topRow.className = "request-card-top";
        const idTag = document.createElement("strong");
        idTag.textContent = `#${req.id} · ${req.specialty || req.reason}`;
        const badge = document.createElement("span");
        badge.className = `request-status status-${String(req.status).toLowerCase()}`;
        badge.textContent = this.formatStatus(req.status);
        topRow.append(idTag, badge);

        const participantRow = document.createElement("div");
        participantRow.className = "care-participant-row";
        const isTutorViewer = this.viewerRole === "TUTOR";
        const counterpartName = isTutorViewer ? req.vetName : req.tutorName;
        const counterpartPhoto = isTutorViewer ? req.vetPhotoUrl : req.tutorPhotoUrl;
        const counterpartAvg = isTutorViewer ? req.vetAverageRating : req.tutorAverageRating;
        const counterpartCount = isTutorViewer ? req.vetReviewCount : req.tutorReviewCount;

        if (counterpartPhoto) {
            const img = document.createElement("img");
            img.src = counterpartPhoto;
            img.alt = counterpartName || "";
            img.className = "wizard-pet-thumb";
            participantRow.append(img);
        }
        const pInfo = document.createElement("div");
        const pTitleRow = document.createElement("div");
        pTitleRow.className = "bv-name-with-rating";
        const pTitle = document.createElement("strong");
        pTitle.textContent = counterpartName || "—";
        pTitleRow.append(pTitle);
        const ratingBadge = createInlineRatingBadge(counterpartAvg, counterpartCount, { i18n: this.i18n, size: 13 });
        if (ratingBadge) pTitleRow.append(ratingBadge);

        const pSub = document.createElement("p");
        pSub.className = "map-caption";
        const modalityLabel = req.modality === "HOME_VISIT" ? this.t("care.modalityHome") : this.t("care.modalityClinic");
        pSub.textContent = `${this.t("care.petLabel")}: ${req.petName} · ${modalityLabel}`;
        pInfo.append(pTitleRow, pSub);
        participantRow.append(pInfo);
        header.append(topRow, participantRow);

        // Info grid
        const dl = document.createElement("dl");
        dl.className = "detail-grid";
        const pairs = [
            [this.t("care.scheduleLabel"), req.scheduledAt ? this.formatDate(req.scheduledAt) : this.t("care.urgencyImmediate")],
            [this.t("care.locationLabel"), req.addressRevealed ? (req.serviceAddress || "—") : `${req.serviceRegion || "—"} (${this.t("care.addressAfterAccept")})`],
            [this.t("wizard.reasonLabel"), req.reason || "—"]
        ];
        if (req.notes) pairs.push([this.t("wizard.notesLabel"), req.notes]);
        if (req.addressRevealed && req.serviceAccessNotes) {
            pairs.push([this.t("wizard.accessNotesLabel"), req.serviceAccessNotes]);
        }
        if (Number.isFinite(req.approxDistanceKm)) {
            pairs.push([this.t("care.approxDistanceLabel"), this.i18n ? this.i18n.formatDistance(req.approxDistanceKm) : `${req.approxDistanceKm} km`]);
        }
        if (req.insuranceName) pairs.push([this.t("tutor.insurances"), req.insuranceName]);
        if (req.rejectionReason) pairs.push([this.t("care.rejectionReasonLabel"), req.rejectionReason]);
        if (req.cancellationReason) pairs.push([this.t("care.cancellationReasonLabel"), req.cancellationReason]);

        pairs.forEach(([k, v]) => {
            const row = document.createElement("div");
            row.className = "detail-pair";
            const dt = document.createElement("dt");
            dt.textContent = k;
            const dd = document.createElement("dd");
            dd.textContent = v;
            row.append(dt, dd);
            dl.append(row);
        });

        const feedbackEl = document.createElement("p");
        feedbackEl.className = `drawer-message${this.feedbackSuccess ? " is-success" : ""}`;
        feedbackEl.setAttribute("role", "status");
        feedbackEl.setAttribute("aria-live", "polite");
        feedbackEl.textContent = this.feedbackText || "";

        this.contentEl.append(header, dl, feedbackEl);

        // Role-specific lifecycle actions
        const actionsSection = this.buildActionsSection(req);
        if (actionsSection) this.contentEl.append(actionsSection);

        // Travel section (HOME_VISIT only when travel session exists)
        if (req.modality === "HOME_VISIT" && travel) {
            this.contentEl.append(this.buildTravelSection(req, travel));
        }

        // Chat shortcut button -> opens FloatingChatBubbleView in the corner
        if (req.canChat && this.onOpenChat) {
            const chatLaunchBox = document.createElement("section");
            chatLaunchBox.className = "care-section-box care-chat-launcher-box";
            const chatLaunchBtn = document.createElement("button");
            chatLaunchBtn.type = "button";
            chatLaunchBtn.className = "text-button vet-icon-btn care-chat-launcher-btn";
            chatLaunchBtn.append(
                createIcon("message", { size: 16 }),
                document.createTextNode(this.t("chat.openFloatingButton"))
            );
            if (req.unreadMessages > 0) {
                const unreadPill = document.createElement("span");
                unreadPill.className = "filter-count-badge";
                unreadPill.textContent = String(req.unreadMessages);
                chatLaunchBtn.append(unreadPill);
            }
            chatLaunchBtn.addEventListener("click", () => {
                this.onOpenChat(req);
            });
            chatLaunchBox.append(chatLaunchBtn);
            this.contentEl.append(chatLaunchBox);
        }

        // Reviews section
        if (req.status === "COMPLETED") {
            this.contentEl.append(this.buildReviewSection(req, reviews));
        }

        // Timeline events
        this.contentEl.append(this.buildTimelineSection(events));

        // Initialize mini travel map after DOM attach
        if (req.modality === "HOME_VISIT" && travel) {
            this.initTravelMiniMap(req, travel);
        }
    }

    buildActionsSection(req) {
        const box = document.createElement("section");
        box.className = "care-section-box";
        const actions = document.createElement("div");
        actions.className = "care-actions-row";

        const runAction = async (fn, successKey) => {
            this.feedbackText = "";
            this.feedbackSuccess = false;
            try {
                await fn();
                this.feedbackSuccess = true;
                this.feedbackText = this.t(successKey);
                await this.reloadAll();
                this.onUpdated?.();
            } catch (err) {
                this.feedbackSuccess = false;
                this.feedbackText = err.message || this.t("care.actionError");
                this.render();
            }
        };

        if (this.viewerRole === "VETERINARIAN") {
            if (req.status === "PENDING") {
                const acceptBtn = document.createElement("button");
                acceptBtn.type = "button";
                acceptBtn.className = "submit-button vet-icon-btn";
                acceptBtn.append(createIcon("check", { size: 15 }), document.createTextNode(this.t("care.actionAccept")));
                acceptBtn.addEventListener("click", () => runAction(
                    () => this.api.acceptRequest(req.id, {}),
                    "care.acceptedSuccess"
                ));

                const rejectBtn = document.createElement("button");
                rejectBtn.type = "button";
                rejectBtn.className = "danger-button vet-icon-btn";
                rejectBtn.append(createIcon("x", { size: 15 }), document.createTextNode(this.t("care.actionReject")));
                rejectBtn.addEventListener("click", () => {
                    const reason = window.prompt(this.t("care.rejectReasonPrompt")) || "";
                    runAction(() => this.api.rejectRequest(req.id, reason), "care.rejectedSuccess");
                });
                actions.append(acceptBtn, rejectBtn);
            } else if (req.status === "ACCEPTED" || req.status === "SCHEDULED") {
                const startBtn = document.createElement("button");
                startBtn.type = "button";
                startBtn.className = "submit-button";
                startBtn.textContent = this.t("care.actionStartCare");
                startBtn.addEventListener("click", () => runAction(
                    () => this.api.startCare(req.id, ""),
                    "care.startedSuccess"
                ));

                const noShowBtn = document.createElement("button");
                noShowBtn.type = "button";
                noShowBtn.className = "text-button";
                noShowBtn.textContent = this.t("care.actionNoShow");
                noShowBtn.addEventListener("click", () => {
                    const reason = window.prompt(this.t("care.noShowPrompt")) || "";
                    runAction(() => this.api.markNoShow(req.id, reason), "care.noShowSuccess");
                });

                const cancelBtn = document.createElement("button");
                cancelBtn.type = "button";
                cancelBtn.className = "danger-button";
                cancelBtn.textContent = this.t("care.actionCancel");
                cancelBtn.addEventListener("click", () => {
                    const reason = window.prompt(this.t("care.cancelReasonPrompt")) || "";
                    runAction(() => this.api.cancelRequest(req.id, reason), "care.cancelledSuccess");
                });
                actions.append(startBtn, noShowBtn, cancelBtn);
            } else if (req.status === "IN_PROGRESS") {
                const completeBtn = document.createElement("button");
                completeBtn.type = "button";
                completeBtn.className = "submit-button vet-icon-btn";
                completeBtn.append(createIcon("check", { size: 15 }), document.createTextNode(this.t("care.actionCompleteCare")));
                completeBtn.addEventListener("click", () => {
                    const note = window.prompt(this.t("care.completeNotePrompt")) || "";
                    runAction(() => this.api.completeCare(req.id, { note }), "care.completedSuccess");
                });
                actions.append(completeBtn);
            }
        } else if (this.viewerRole === "TUTOR") {
            if (req.status === "PENDING" || req.status === "ACCEPTED" || req.status === "SCHEDULED") {
                const cancelBtn = document.createElement("button");
                cancelBtn.type = "button";
                cancelBtn.className = "danger-button";
                cancelBtn.textContent = this.t("care.actionCancel");
                cancelBtn.addEventListener("click", () => {
                    const reason = window.prompt(this.t("care.cancelReasonPrompt")) || "";
                    runAction(() => this.api.cancelRequest(req.id, reason), "care.cancelledSuccess");
                });
                actions.append(cancelBtn);
            }
        }

        if (actions.childElementCount === 0) return null;
        box.append(actions);
        return box;
    }

    resolveTravelCoordinates(req, travel) {
        const hasLive = travel.sharingActive && Number.isFinite(travel.currentLat) && Number.isFinite(travel.currentLng);
        const hasOrigin = Number.isFinite(travel.originLat) && Number.isFinite(travel.originLng);
        const hasVetCoords = Number.isFinite(req.vetLatitude) && Number.isFinite(req.vetLongitude);

        const startLat = hasLive ? travel.currentLat : (hasOrigin ? travel.originLat : (hasVetCoords ? req.vetLatitude : null));
        const startLng = hasLive ? travel.currentLng : (hasOrigin ? travel.originLng : (hasVetCoords ? req.vetLongitude : null));

        const destLat = Number.isFinite(travel.destinationLat) ? travel.destinationLat : (Number.isFinite(req.serviceLatitude) ? req.serviceLatitude : null);
        const destLng = Number.isFinite(travel.destinationLng) ? travel.destinationLng : (Number.isFinite(req.serviceLongitude) ? req.serviceLongitude : null);

        return { startLat, startLng, destLat, destLng, hasLive };
    }

    buildTravelSection(req, travel) {
        const box = document.createElement("section");
        box.className = "care-section-box care-travel-section";

        const headRow = document.createElement("div");
        headRow.className = "travel-section-head";
        const title = document.createElement("h3");
        title.className = "travel-section-title";
        title.append(createIcon("route", { size: 17 }), document.createTextNode(this.t("travel.sectionTitle")));

        const statusPill = document.createElement("span");
        statusPill.className = `travel-status-pill is-${String(travel.status || "NOT_STARTED").toLowerCase()}`;
        statusPill.textContent = this.t(`travel.status.${travel.status}`);
        headRow.append(title, statusPill);
        box.append(headRow);

        // Structured ETA + Arrival Clock + Distance cards
        const strip = document.createElement("div");
        strip.className = "travel-eta-strip";

        const makeStat = (iconName, labelText, valueText, subText = "", id = "") => {
            const stat = document.createElement("div");
            stat.className = "travel-eta-stat";
            const head = document.createElement("span");
            head.className = "travel-eta-label";
            head.append(createIcon(iconName, { size: 14 }), document.createTextNode(labelText));
            const val = document.createElement("strong");
            val.className = "travel-eta-value";
            if (id) val.id = id;
            val.textContent = valueText;
            stat.append(head, val);
            if (subText) {
                const sub = document.createElement("span");
                sub.className = "travel-eta-sub";
                if (id) sub.id = `${id}-sub`;
                sub.textContent = subText;
                stat.append(sub);
            }
            return stat;
        };

        const etaMins = Number.isFinite(travel.estimatedDurationMinutes) ? Math.round(travel.estimatedDurationMinutes) : null;
        const etaIso = travel.etaAt || (etaMins != null ? new Date(Date.now() + etaMins * 60000).toISOString() : null);
        const arrivalClock = etaIso ? this.formatTimeOnly(etaIso) : "";
        const etaValueText = travel.status === "ARRIVED"
            ? this.t("travel.arrivedShort")
            : (etaMins != null ? `${etaMins} min` : "—");
        const etaSubText = travel.status === "ARRIVED"
            ? (travel.arrivedAt ? this.formatTimeOnly(travel.arrivedAt) : "")
            : (arrivalClock ? this.t("travel.etaClockLabel", { time: arrivalClock }) : (travel.approximate ? this.t("travel.approximateTag") : ""));

        const distValueText = Number.isFinite(travel.estimatedDistanceKm)
            ? `${travel.estimatedDistanceKm.toFixed(1).replace(".", ",")} km`
            : "—";
        const distSubText = travel.approximate ? this.t("travel.approximateTag") : this.t("travel.routeEstimatedLabel");

        strip.append(
            makeStat("clock", this.t("travel.etaLabel"), etaValueText, etaSubText, "travel-eta-duration"),
            makeStat("navigation", this.t("travel.distanceLabel"), distValueText, distSubText, "travel-eta-distance")
        );
        box.append(strip);

        if (travel.lastUpdatedAt) {
            const updatedLine = document.createElement("p");
            updatedLine.className = "settings-hint";
            updatedLine.textContent = this.t("travel.lastUpdated", { value: this.formatDate(travel.lastUpdatedAt) });
            box.append(updatedLine);
        }

        const coords = this.resolveTravelCoordinates(req, travel);
        if (Number.isFinite(coords.destLat) && Number.isFinite(coords.destLng)) {
            const mapHolder = document.createElement("div");
            mapHolder.id = "care-travel-mini-map";
            mapHolder.className = "care-travel-mini-map";
            box.append(mapHolder);

            // Compact visual legend for the route
            const legend = document.createElement("div");
            legend.className = "travel-map-legend";
            const vetLeg = document.createElement("span");
            vetLeg.className = "travel-legend-item";
            const vetDot = document.createElement("span");
            vetDot.className = `travel-legend-dot is-vet${coords.hasLive ? " is-live" : ""}`;
            vetLeg.append(vetDot, document.createTextNode(coords.hasLive ? this.t("travel.legendVetLive") : this.t("travel.legendVetOrigin")));

            const destLeg = document.createElement("span");
            destLeg.className = "travel-legend-item";
            const destDot = document.createElement("span");
            destDot.className = "travel-legend-dot is-dest";
            destLeg.append(destDot, document.createTextNode(this.t("travel.legendDestination")));

            const lineLeg = document.createElement("span");
            lineLeg.className = "travel-legend-item";
            const lineSwatch = document.createElement("span");
            lineSwatch.className = "travel-legend-line";
            lineLeg.append(lineSwatch, document.createTextNode(this.t("travel.legendRoute")));

            legend.append(vetLeg, destLeg, lineLeg);
            box.append(legend);
        }

        if (this.viewerRole === "VETERINARIAN" && ["ACCEPTED", "SCHEDULED", "IN_PROGRESS"].includes(req.status)) {
            const controls = document.createElement("div");
            controls.className = "care-actions-row";

            const runTravel = async (fn, key) => {
                try {
                    await fn();
                    this.feedbackSuccess = true;
                    this.feedbackText = this.t(key);
                    await this.reloadAll();
                    this.onUpdated?.();
                } catch (err) {
                    this.feedbackSuccess = false;
                    this.feedbackText = err.message || this.t("care.actionError");
                    this.render();
                }
            };

            if (travel.status === "NOT_STARTED" || travel.status === "ENDED") {
                const startBtn = document.createElement("button");
                startBtn.type = "button";
                startBtn.className = "submit-button vet-icon-btn";
                startBtn.append(createIcon("navigation", { size: 15 }), document.createTextNode(this.t("travel.startWithGps")));
                startBtn.addEventListener("click", () => {
                    if (navigator.geolocation) {
                        navigator.geolocation.getCurrentPosition(
                            (pos) => runTravel(
                                () => this.api.startTravel(req.id, {
                                    currentLat: pos.coords.latitude,
                                    currentLng: pos.coords.longitude,
                                    shareLocation: true
                                }),
                                "travel.startedSuccess"
                            ),
                            () => runTravel(
                                () => this.api.startTravel(req.id, { shareLocation: false }),
                                "travel.startedSuccess"
                            ),
                            { enableHighAccuracy: true, timeout: 6000 }
                        );
                    } else {
                        runTravel(() => this.api.startTravel(req.id, { shareLocation: false }), "travel.startedSuccess");
                    }
                });
                controls.append(startBtn);
            }

            if (travel.status === "EN_ROUTE") {
                const updatePosBtn = document.createElement("button");
                updatePosBtn.type = "button";
                updatePosBtn.className = "text-button vet-icon-btn";
                updatePosBtn.append(createIcon("crosshair", { size: 15 }), document.createTextNode(this.t("travel.updateGps")));
                updatePosBtn.addEventListener("click", () => {
                    if (!navigator.geolocation) return;
                    navigator.geolocation.getCurrentPosition(
                        (pos) => runTravel(
                            () => this.api.updateTravelLocation(req.id, pos.coords.latitude, pos.coords.longitude),
                            "travel.locationUpdated"
                        ),
                        () => {},
                        { enableHighAccuracy: true, timeout: 6000 }
                    );
                });

                const etaBtn = document.createElement("button");
                etaBtn.type = "button";
                etaBtn.className = "text-button vet-icon-btn";
                etaBtn.append(createIcon("clock", { size: 15 }), document.createTextNode(this.t("travel.updateEta")));
                etaBtn.addEventListener("click", () => {
                    const minsRaw = window.prompt(this.t("travel.etaPrompt"), String(travel.estimatedDurationMinutes || 15));
                    const mins = Number(minsRaw);
                    if (Number.isFinite(mins) && mins >= 1) {
                        runTravel(() => this.api.updateTravelEta(req.id, Math.round(mins)), "travel.etaUpdated");
                    }
                });

                const arrivedBtn = document.createElement("button");
                arrivedBtn.type = "button";
                arrivedBtn.className = "submit-button vet-icon-btn";
                arrivedBtn.append(createIcon("check", { size: 15 }), document.createTextNode(this.t("travel.markArrived")));
                arrivedBtn.addEventListener("click", () => runTravel(
                    () => this.api.markArrived(req.id),
                    "travel.arrivedSuccess"
                ));

                const stopBtn = document.createElement("button");
                stopBtn.type = "button";
                stopBtn.className = "danger-button vet-icon-btn";
                stopBtn.append(createIcon("x", { size: 15 }), document.createTextNode(this.t("travel.stopSharing")));
                stopBtn.addEventListener("click", () => runTravel(
                    () => this.api.stopTravelSharing(req.id),
                    "travel.stoppedSuccess"
                ));

                controls.append(updatePosBtn, etaBtn, arrivedBtn, stopBtn);
            }

            if (controls.childElementCount > 0) box.append(controls);
        }

        const privacyNote = document.createElement("p");
        privacyNote.className = "settings-hint";
        privacyNote.textContent = this.t("travel.privacyNotice");
        box.append(privacyNote);
        return box;
    }

    createTravelPinElement(kind, title, isLive = false) {
        const pin = document.createElement("div");
        pin.className = `travel-map-pin is-${kind}${isLive ? " is-live" : ""}`;
        pin.title = title;
        pin.setAttribute("aria-label", title);
        pin.append(createIcon(kind === "vet" ? "stethoscope" : "home", { size: 15 }));
        return pin;
    }

    applyMiniMapTheme(map) {
        const resolved = this.preferences?.getResolvedTheme?.() || "light";
        const palette = MapConfig.palettes?.[resolved] || MapConfig.palette;
        try {
            const layers = map.getStyle()?.layers || [];
            layers.forEach((layer) => {
                if (layer.id.startsWith("care-travel-")) return;
                if (layer.type === "background") {
                    map.setPaintProperty(layer.id, "background-color", palette.background);
                } else if (layer.type === "fill" && /water/i.test(layer.id)) {
                    map.setPaintProperty(layer.id, "fill-color", palette.water);
                } else if (layer.type === "fill" && /park|green|grass/i.test(layer.id)) {
                    map.setPaintProperty(layer.id, "fill-color", palette.park);
                } else if (layer.type === "fill" && /building/i.test(layer.id)) {
                    map.setPaintProperty(layer.id, "fill-color", palette.buildingFlat);
                } else if (layer.type === "line" && /road|highway|street|motorway|trunk|primary|secondary/i.test(layer.id)) {
                    const isCasing = /casing/i.test(layer.id);
                    map.setPaintProperty(layer.id, "line-color", isCasing ? palette.roadCasing : palette.roadInner);
                } else if (layer.type === "symbol" && layer.layout?.["text-field"]) {
                    map.setPaintProperty(layer.id, "text-color", palette.labelText);
                    map.setPaintProperty(layer.id, "text-halo-color", palette.labelHalo);
                }
            });
        } catch {
            // Keep default vector palette if any layer property is unsupported
        }
    }

    initTravelMiniMap(req, travel) {
        const el = this.contentEl?.querySelector("#care-travel-mini-map");
        if (!el || typeof maplibregl === "undefined") return;

        const { startLat, startLng, destLat, destLng, hasLive } = this.resolveTravelCoordinates(req, travel);
        if (!Number.isFinite(destLat) || !Number.isFinite(destLng)) return;

        const hasStart = Number.isFinite(startLat) && Number.isFinite(startLng);
        const centerLat = hasStart ? (startLat + destLat) / 2 : destLat;
        const centerLng = hasStart ? (startLng + destLng) / 2 : destLng;

        try {
            const map = new maplibregl.Map({
                container: el,
                style: MapConfig.vectorStyleUrl,
                center: [centerLng, centerLat],
                zoom: 13,
                attributionControl: false
            });
            this.travelMap = map;

            const destEl = this.createTravelPinElement("dest", this.t("travel.legendDestination"), false);
            const destMarker = new maplibregl.Marker({ element: destEl, anchor: "center" })
                .setLngLat([destLng, destLat])
                .addTo(map);
            this.travelMarkers.push(destMarker);

            if (hasStart) {
                const vetEl = this.createTravelPinElement(
                    "vet",
                    hasLive ? this.t("travel.legendVetLive") : this.t("travel.legendVetOrigin"),
                    hasLive
                );
                const vetMarker = new maplibregl.Marker({ element: vetEl, anchor: "center" })
                    .setLngLat([startLng, startLat])
                    .addTo(map);
                this.travelMarkers.push(vetMarker);
            }

            map.on("load", () => {
                if (this.travelMap !== map) return;
                this.applyMiniMapTheme(map);

                if (!hasStart) return;

                const fallbackCoords = [[startLng, startLat], [destLng, destLat]];
                const geojson = {
                    type: "Feature",
                    geometry: { type: "LineString", coordinates: fallbackCoords }
                };

                map.addSource("care-travel-route", { type: "geojson", data: geojson });
                map.addLayer({
                    id: "care-travel-route-casing",
                    type: "line",
                    source: "care-travel-route",
                    layout: { "line-join": "round", "line-cap": "round" },
                    paint: {
                        "line-color": "#ffffff",
                        "line-width": 7,
                        "line-opacity": 0.72
                    }
                });
                map.addLayer({
                    id: "care-travel-route-line",
                    type: "line",
                    source: "care-travel-route",
                    layout: { "line-join": "round", "line-cap": "round" },
                    paint: {
                        "line-color": "#1d7b62",
                        "line-width": 4,
                        "line-opacity": 0.92,
                        "line-dasharray": [2, 1.5]
                    }
                });

                this.fitMapToCoords(map, fallbackCoords);
                this.upgradeTravelRouteWithOsrm(map, { startLat, startLng, destLat, destLng }, travel);
            });
        } catch {
            // MapLibre optional gracefully degrades
        }
    }

    fitMapToCoords(map, coords) {
        if (!Array.isArray(coords) || coords.length === 0) return;
        let minLng = Infinity;
        let maxLng = -Infinity;
        let minLat = Infinity;
        let maxLat = -Infinity;
        coords.forEach(([lng, lat]) => {
            if (!Number.isFinite(lng) || !Number.isFinite(lat)) return;
            if (lng < minLng) minLng = lng;
            if (lng > maxLng) maxLng = lng;
            if (lat < minLat) minLat = lat;
            if (lat > maxLat) maxLat = lat;
        });
        if (!Number.isFinite(minLng)) return;
        if (Math.abs(maxLng - minLng) < 0.0004 && Math.abs(maxLat - minLat) < 0.0004) {
            map.setCenter([(minLng + maxLng) / 2, (minLat + maxLat) / 2]);
            map.setZoom(15);
            return;
        }
        map.fitBounds([[minLng, minLat], [maxLng, maxLat]], { padding: 44, maxZoom: 15.5, duration: 0 });
    }

    async upgradeTravelRouteWithOsrm(map, { startLat, startLng, destLat, destLng }, travel) {
        if (this.routeAbortController) this.routeAbortController.abort();
        const controller = new AbortController();
        this.routeAbortController = controller;
        const timeoutId = window.setTimeout(() => controller.abort(), 4500);

        try {
            const url = `https://router.project-osrm.org/route/v1/driving/${startLng},${startLat};${destLng},${destLat}?overview=full&geometries=geojson`;
            const res = await fetch(url, { signal: controller.signal });
            if (!res.ok) return;
            const data = await res.json();
            const route = data?.routes?.[0];
            const routeCoords = route?.geometry?.coordinates;
            if (!Array.isArray(routeCoords) || routeCoords.length < 2) return;
            if (this.travelMap !== map || !map.getSource("care-travel-route")) return;

            map.getSource("care-travel-route").setData({
                type: "Feature",
                geometry: route.geometry
            });
            if (map.getLayer("care-travel-route-line")) {
                map.setPaintProperty("care-travel-route-line", "line-dasharray", [1, 0]);
            }
            this.fitMapToCoords(map, routeCoords);

            // Refine displayed road distance & ETA when backend wasn't manually overridden
            if (travel.status !== "ARRIVED" && travel.estimationMethod !== "MANUAL") {
                const roadKm = Number(route.distance) / 1000;
                const roadMins = Math.max(1, Math.round(Number(route.duration) / 60));
                if (Number.isFinite(roadKm) && roadKm > 0) {
                    const distEl = this.contentEl?.querySelector("#travel-eta-distance");
                    const distSub = this.contentEl?.querySelector("#travel-eta-distance-sub");
                    if (distEl) distEl.textContent = `${roadKm.toFixed(1).replace(".", ",")} km`;
                    if (distSub) distSub.textContent = this.t("travel.routeRoadLabel");
                }
                if (Number.isFinite(roadMins)) {
                    const durEl = this.contentEl?.querySelector("#travel-eta-duration");
                    const durSub = this.contentEl?.querySelector("#travel-eta-duration-sub");
                    if (durEl) durEl.textContent = `${roadMins} min`;
                    const arrivalIso = new Date(Date.now() + roadMins * 60000).toISOString();
                    const arrivalTime = this.formatTimeOnly(arrivalIso);
                    if (durSub && arrivalTime) durSub.textContent = this.t("travel.etaClockLabel", { time: arrivalTime });
                }
            }
        } catch {
            // Keep clean dashed fallback trajectory silently
        } finally {
            window.clearTimeout(timeoutId);
        }
    }

    buildReviewSection(req, reviews) {
        const box = document.createElement("section");
        box.className = "care-section-box";
        const title = document.createElement("h3");
        title.textContent = this.t("reviews.sectionTitle");
        box.append(title);

        if (reviews.length > 0) {
            reviews.forEach((rev) => {
                const card = document.createElement("article");
                card.className = "review-card";
                const top = document.createElement("div");
                top.className = "request-card-top";
                const author = document.createElement("strong");
                author.textContent = `${rev.reviewerName} (${rev.reviewerRole === "TUTOR" ? this.t("auth.roleTutor") : this.t("auth.roleVet")})`;
                const stars = createStarDisplay(rev.overallRating, {
                    i18n: this.i18n,
                    size: 15,
                    showLabel: true
                });
                top.append(author, stars);
                card.append(top);
                if (rev.createdAt) {
                    const dt = document.createElement("p");
                    dt.className = "settings-hint";
                    dt.textContent = this.formatDate(rev.createdAt);
                    card.append(dt);
                }
                if (rev.comment) {
                    const p = document.createElement("p");
                    p.textContent = rev.comment;
                    card.append(p);
                }
                box.append(card);
            });
        }

        if (req.canReview && !req.viewerHasReviewed) {
            const form = document.createElement("form");
            form.className = "vet-form review-form";
            const formTitle = document.createElement("p");
            formTitle.className = "settings-field-label";
            formTitle.textContent = this.viewerRole === "TUTOR"
                ? this.t("reviews.rateVetPrompt")
                : this.t("reviews.rateTutorPrompt");
            form.append(formTitle);

            const ratingInput = createStarRatingInput({
                initialValue: 5,
                i18n: this.i18n,
                groupLabel: formTitle.textContent
            });
            form.append(ratingInput.element);

            const criteriaKeys = this.viewerRole === "TUTOR"
                ? ["careQuality", "punctuality", "communication", "professionalism"]
                : ["communication", "punctuality", "organization"];
            const criteriaSelects = {};
            const criteriaGrid = document.createElement("div");
            criteriaGrid.className = "coordinate-grid";
            criteriaKeys.forEach((ck) => {
                const wrap = document.createElement("div");
                const lbl = document.createElement("label");
                lbl.textContent = this.t(`reviews.criteria.${ck}`);
                const sel = document.createElement("select");
                [5, 4, 3, 2, 1].forEach((val) => {
                    const o = document.createElement("option");
                    o.value = String(val);
                    o.textContent = getRatingScaleMeta(val, this.i18n).formatted;
                    sel.append(o);
                });
                criteriaSelects[ck] = sel;
                lbl.append(sel);
                wrap.append(lbl);
                criteriaGrid.append(wrap);
            });
            form.append(criteriaGrid);

            const commentLbl = document.createElement("label");
            commentLbl.textContent = this.t("reviews.commentLabel");
            const commentArea = document.createElement("textarea");
            commentArea.rows = 2;
            commentArea.maxLength = 800;
            commentArea.placeholder = this.t("reviews.commentPlaceholder");
            commentLbl.append(commentArea);
            form.append(commentLbl);

            const submitBtn = document.createElement("button");
            submitBtn.type = "submit";
            submitBtn.className = "submit-button";
            submitBtn.textContent = this.t("reviews.submitButton");
            form.append(submitBtn);

            form.addEventListener("submit", async (e) => {
                e.preventDefault();
                submitBtn.disabled = true;
                try {
                    const criteriaRatings = {};
                    Object.entries(criteriaSelects).forEach(([k, sel]) => {
                        criteriaRatings[k] = Number(sel.value);
                    });
                    await this.api.submitReview(req.id, {
                        overallRating: ratingInput.getValue(),
                        criteriaRatings,
                        comment: commentArea.value.trim()
                    });
                    this.feedbackSuccess = true;
                    this.feedbackText = this.t("reviews.submittedSuccess");
                    await this.reloadAll();
                    this.onUpdated?.();
                } catch (err) {
                    this.feedbackSuccess = false;
                    this.feedbackText = err.message || this.t("care.actionError");
                    this.render();
                } finally {
                    submitBtn.disabled = false;
                }
            });
            box.append(form);
        }

        return box;
    }

    buildTimelineSection(events) {
        const box = document.createElement("section");
        box.className = "care-section-box";
        const title = document.createElement("h3");
        title.textContent = this.t("care.timelineTitle");
        box.append(title);

        if (events.length === 0) {
            const p = document.createElement("p");
            p.className = "map-caption";
            p.textContent = "—";
            box.append(p);
            return box;
        }

        const ul = document.createElement("ul");
        ul.className = "care-timeline-list";
        events.forEach((ev) => {
            const li = document.createElement("li");
            li.className = "care-timeline-item";
            const head = document.createElement("strong");
            head.textContent = `${this.formatStatus(ev.newStatus)} · ${this.formatDate(ev.createdAt)}`;
            const sub = document.createElement("p");
            sub.className = "map-caption";
            sub.textContent = `${ev.actorName || ev.actorRole}${ev.note ? ` — ${ev.note}` : ""}`;
            li.append(head, sub);
            ul.append(li);
        });
        box.append(ul);
        return box;
    }
}
