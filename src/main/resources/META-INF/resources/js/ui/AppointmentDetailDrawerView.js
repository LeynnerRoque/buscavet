import { FocusTrap } from "./FocusTrap.js";
import { MapConfig } from "../config/MapConfig.js";
import { createStarDisplay, createStarRatingInput, getRatingScaleMeta } from "./StarRatingComponent.js";

export class AppointmentDetailDrawerView {
    constructor({ drawer, backdrop, contentEl, closeBtn, api, i18n, preferences, viewerRole, onUpdated, onBeforeOpen }) {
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

        this.requestId = null;
        this.detail = null;
        this.messages = [];
        this.canSendChat = false;
        this.lastMessageId = null;
        this.pollTimer = null;
        this.travelMap = null;
        this.travelMarkers = [];
        this.feedbackText = "";
        this.feedbackSuccess = false;

        this.focusTrap = drawer ? new FocusTrap(drawer, { onEscape: () => this.close() }) : null;
        this.closeBtn?.addEventListener("click", () => this.close());
        this.backdrop?.addEventListener("click", () => this.close());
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
        this.messages = [];
        this.lastMessageId = null;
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
    }

    startPolling() {
        this.stopPolling();
        this.pollTimer = window.setInterval(async () => {
            if (!this.isOpen() || !this.requestId || document.visibilityState !== "visible") return;
            await this.pollIncremental();
        }, 6000);
    }

    stopPolling() {
        if (this.pollTimer) {
            window.clearInterval(this.pollTimer);
            this.pollTimer = null;
        }
    }

    destroyTravelMap() {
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
            if (this.detail?.request?.canChat) {
                const msgPage = await this.api.listMessages(this.requestId, { limit: 100 });
                this.messages = Array.isArray(msgPage?.messages) ? msgPage.messages : [];
                this.canSendChat = Boolean(msgPage?.canSend);
                this.lastMessageId = this.messages.length ? this.messages[this.messages.length - 1].id : null;
                if (msgPage?.unreadCount > 0) {
                    await this.api.markMessagesRead(this.requestId).catch(() => {});
                }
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
            const prevStatus = this.detail?.request?.status;
            const prevTravelTs = this.detail?.travel?.lastUpdatedAt;
            const prevReviewCount = this.detail?.reviews?.length ?? 0;
            this.detail = freshDetail;

            let newChatArrived = false;
            if (freshDetail?.request?.canChat) {
                const page = await this.api.listMessages(this.requestId, { afterId: this.lastMessageId, limit: 50 });
                this.canSendChat = Boolean(page?.canSend);
                if (Array.isArray(page?.messages) && page.messages.length > 0) {
                    const existingIds = new Set(this.messages.map((m) => m.id));
                    page.messages.forEach((m) => {
                        if (!existingIds.has(m.id)) this.messages.push(m);
                    });
                    this.lastMessageId = this.messages[this.messages.length - 1].id;
                    newChatArrived = true;
                    await this.api.markMessagesRead(this.requestId).catch(() => {});
                }
            }

            if (prevStatus !== freshDetail?.request?.status
                || prevTravelTs !== freshDetail?.travel?.lastUpdatedAt
                || prevReviewCount !== (freshDetail?.reviews?.length ?? 0)) {
                this.render();
                this.onUpdated?.();
            } else if (newChatArrived) {
                this.renderChatListOnly();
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
        const counterpartName = this.viewerRole === "TUTOR" ? req.vetName : req.tutorName;
        const counterpartPhoto = this.viewerRole === "TUTOR" ? req.vetPhotoUrl : req.tutorPhotoUrl;
        if (counterpartPhoto) {
            const img = document.createElement("img");
            img.src = counterpartPhoto;
            img.alt = counterpartName;
            img.className = "wizard-pet-thumb";
            participantRow.append(img);
        }
        const pInfo = document.createElement("div");
        const pTitle = document.createElement("strong");
        pTitle.textContent = counterpartName || "—";
        const pSub = document.createElement("p");
        pSub.className = "map-caption";
        const modalityLabel = req.modality === "HOME_VISIT" ? this.t("care.modalityHome") : this.t("care.modalityClinic");
        pSub.textContent = `${this.t("care.petLabel")}: ${req.petName} · ${modalityLabel}`;
        pInfo.append(pTitle, pSub);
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

        // Travel section (HOME_VISIT only when accepted/in-progress/arrived)
        if (req.modality === "HOME_VISIT" && travel) {
            this.contentEl.append(this.buildTravelSection(req, travel));
        }

        // Chat section
        if (req.canChat) {
            this.contentEl.append(this.buildChatSection(req));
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
                acceptBtn.className = "submit-button";
                acceptBtn.textContent = this.t("care.actionAccept");
                acceptBtn.addEventListener("click", () => runAction(
                    () => this.api.acceptRequest(req.id, {}),
                    "care.acceptedSuccess"
                ));

                const rejectBtn = document.createElement("button");
                rejectBtn.type = "button";
                rejectBtn.className = "danger-button";
                rejectBtn.textContent = this.t("care.actionReject");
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
                completeBtn.className = "submit-button";
                completeBtn.textContent = this.t("care.actionCompleteCare");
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

    buildTravelSection(req, travel) {
        const box = document.createElement("section");
        box.className = "care-section-box";
        const title = document.createElement("h3");
        title.textContent = this.t("travel.sectionTitle");
        box.append(title);

        const statusLine = document.createElement("p");
        statusLine.className = "map-caption";
        const distPart = Number.isFinite(travel.estimatedDistanceKm) ? `${travel.estimatedDistanceKm.toFixed(1)} km` : "—";
        const etaPart = Number.isFinite(travel.estimatedDurationMinutes) ? `${travel.estimatedDurationMinutes} min` : "—";
        const approxTag = travel.approximate ? ` (${this.t("travel.approximateTag")})` : "";
        statusLine.textContent = `${this.t(`travel.status.${travel.status}`)} · ${distPart} · ETA ${etaPart}${approxTag}`;
        box.append(statusLine);

        if (travel.lastUpdatedAt) {
            const updatedLine = document.createElement("p");
            updatedLine.className = "settings-hint";
            updatedLine.textContent = this.t("travel.lastUpdated", { value: this.formatDate(travel.lastUpdatedAt) });
            box.append(updatedLine);
        }

        // Mini MapLibre container if destination or live coords exist
        if (Number.isFinite(travel.destinationLat) && Number.isFinite(travel.destinationLng)) {
            const mapHolder = document.createElement("div");
            mapHolder.id = "care-travel-mini-map";
            mapHolder.className = "care-travel-mini-map";
            box.append(mapHolder);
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
                startBtn.className = "submit-button";
                startBtn.textContent = this.t("travel.startWithGps");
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
                updatePosBtn.className = "text-button";
                updatePosBtn.textContent = this.t("travel.updateGps");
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
                etaBtn.className = "text-button";
                etaBtn.textContent = this.t("travel.updateEta");
                etaBtn.addEventListener("click", () => {
                    const minsRaw = window.prompt(this.t("travel.etaPrompt"), String(travel.estimatedDurationMinutes || 15));
                    const mins = Number(minsRaw);
                    if (Number.isFinite(mins) && mins >= 1) {
                        runTravel(() => this.api.updateTravelEta(req.id, Math.round(mins)), "travel.etaUpdated");
                    }
                });

                const arrivedBtn = document.createElement("button");
                arrivedBtn.type = "button";
                arrivedBtn.className = "submit-button";
                arrivedBtn.textContent = this.t("travel.markArrived");
                arrivedBtn.addEventListener("click", () => runTravel(
                    () => this.api.markArrived(req.id),
                    "travel.arrivedSuccess"
                ));

                const stopBtn = document.createElement("button");
                stopBtn.type = "button";
                stopBtn.className = "danger-button";
                stopBtn.textContent = this.t("travel.stopSharing");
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

    initTravelMiniMap(req, travel) {
        const el = this.contentEl?.querySelector("#care-travel-mini-map");
        if (!el || typeof maplibregl === "undefined") return;
        const centerLat = Number.isFinite(travel.currentLat) ? travel.currentLat : travel.destinationLat;
        const centerLng = Number.isFinite(travel.currentLng) ? travel.currentLng : travel.destinationLng;
        if (!Number.isFinite(centerLat) || !Number.isFinite(centerLng)) return;

        try {
            this.travelMap = new maplibregl.Map({
                container: el,
                style: MapConfig.vectorStyleUrl,
                center: [centerLng, centerLat],
                zoom: 13.5,
                attributionControl: false
            });
            const destMarker = new maplibregl.Marker({ color: "#1d7b62" })
                .setLngLat([travel.destinationLng, travel.destinationLat])
                .addTo(this.travelMap);
            this.travelMarkers.push(destMarker);

            if (travel.sharingActive && Number.isFinite(travel.currentLat) && Number.isFinite(travel.currentLng)) {
                const vetEl = document.createElement("div");
                vetEl.className = "user-pin";
                const vetMarker = new maplibregl.Marker({ element: vetEl })
                    .setLngLat([travel.currentLng, travel.currentLat])
                    .addTo(this.travelMap);
                this.travelMarkers.push(vetMarker);
            }
        } catch {
            // MapLibre optional gracefully degrades
        }
    }

    buildChatSection(req) {
        const box = document.createElement("section");
        box.className = "care-section-box";
        const title = document.createElement("h3");
        title.textContent = this.t("chat.sectionTitle");
        box.append(title);

        const list = document.createElement("div");
        list.className = "care-chat-list";
        list.id = "care-chat-list";
        box.append(list);
        this.populateChatList(list);

        if (this.canSendChat) {
            const form = document.createElement("form");
            form.className = "care-chat-form";
            const input = document.createElement("input");
            input.type = "text";
            input.maxLength = 1000;
            input.required = true;
            input.placeholder = this.t("chat.inputPlaceholder");
            input.setAttribute("aria-label", this.t("chat.inputPlaceholder"));

            const sendBtn = document.createElement("button");
            sendBtn.type = "submit";
            sendBtn.className = "submit-button";
            sendBtn.textContent = this.t("chat.sendButton");

            form.append(input, sendBtn);
            form.addEventListener("submit", async (e) => {
                e.preventDefault();
                const text = input.value.trim();
                if (!text) return;
                sendBtn.disabled = true;
                try {
                    const msg = await this.api.sendMessage(req.id, text);
                    input.value = "";
                    this.messages.push(msg);
                    this.lastMessageId = msg.id;
                    this.renderChatListOnly();
                } catch (err) {
                    this.feedbackSuccess = false;
                    this.feedbackText = err.message || this.t("chat.sendError");
                    this.render();
                } finally {
                    sendBtn.disabled = false;
                }
            });
            box.append(form);
        } else {
            const ro = document.createElement("p");
            ro.className = "settings-hint";
            ro.textContent = this.t("chat.readOnlyHint");
            box.append(ro);
        }
        return box;
    }

    renderChatListOnly() {
        const list = this.contentEl?.querySelector("#care-chat-list");
        if (list) this.populateChatList(list);
    }

    populateChatList(list) {
        list.replaceChildren();
        if (this.messages.length === 0) {
            const empty = document.createElement("p");
            empty.className = "map-caption";
            empty.textContent = this.t("chat.empty");
            list.append(empty);
            return;
        }
        this.messages.forEach((m) => {
            const bubble = document.createElement("div");
            bubble.className = `care-chat-bubble${m.mine ? " is-mine" : ""}`;
            const meta = document.createElement("div");
            meta.className = "care-chat-meta";
            const sender = document.createElement("strong");
            sender.textContent = m.senderName;
            const time = document.createElement("span");
            time.textContent = this.formatDate(m.createdAt);
            meta.append(sender, time);

            const body = document.createElement("p");
            body.textContent = m.content;
            bubble.append(meta, body);
            list.append(bubble);
        });
        list.scrollTop = list.scrollHeight;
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
