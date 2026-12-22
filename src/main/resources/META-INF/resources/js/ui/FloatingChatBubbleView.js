import { createIcon } from "./Icons.js";
import { createInlineRatingBadge } from "./StarRatingComponent.js";

export const CHAT_STATES = Object.freeze({
    HIDDEN: "HIDDEN",
    AVAILABLE: "AVAILABLE",
    OPEN: "OPEN",
    UNREAD: "UNREAD",
    CLOSED: "CLOSED"
});

function initialsFromName(name) {
    return (name || "")
        .trim()
        .split(/\s+/)
        .filter(Boolean)
        .slice(0, 2)
        .map((part) => part[0])
        .join("")
        .toUpperCase() || "BV";
}

/**
 * Strictly session-isolated, on-demand mounted Floating Chat component.
 *
 * Security & visibility invariants:
 * 1. Remains UNMOUNTED from the DOM and in state HIDDEN until an authenticated accountId is bound
 *    via setAuthenticatedAccount(accountId) AND a valid contextual trigger occurs.
 * 2. Every conversation item is verified against (sessionAccountId, viewerRole, tutorAccountId, vetAccountId).
 *    Foreign or unconfirmed records are immediately rejected.
 * 3. Every async response is guarded by sessionEpoch + sessionAccountId; stale responses from
 *    previous accounts/sessions are silently discarded.
 * 4. Terminal/closed appointments (COMPLETED, CANCELLED, NO_SHOW) NEVER trigger the floating UNREAD bubble;
 *    their persisted history is viewable ONLY when explicitly opened from Appointment Details.
 * 5. Closing immediately stops polling, aborts fetches, clears view state, and UNMOUNTS the bubble from DOM.
 * 6. Logout / account switch / 401 wipes all in-memory state, listeners, timers, and unmounts the component.
 * 7. Never persists open/visibility state to localStorage or sessionStorage.
 */
export class FloatingChatBubbleView {
    constructor({ api, i18n, viewerRole, onOpenDetail, onUnreadChanged, onMarkedRead, onUnauthorized }) {
        this.api = api;
        this.i18n = i18n;
        this.viewerRole = viewerRole; // "TUTOR" | "VETERINARIAN"
        this.onOpenDetail = onOpenDetail;
        this.onUnreadChanged = onUnreadChanged;
        this.onMarkedRead = onMarkedRead;
        this.onUnauthorized = onUnauthorized;

        this.sessionAccountId = null;
        this.sessionEpoch = 0;

        this.state = CHAT_STATES.HIDDEN;
        this.conversations = [];
        this.activeRequestId = null;
        this.messages = [];
        this.canSend = false;
        this.lastMessageId = null;
        this.loadingMessages = false;
        this.hasLoadError = false;
        this.errorText = "";
        this.dismissedUnreadCounts = new Map(); // requestId -> unread count at dismissal (in-memory only)
        this.seenChatNotifIds = new Set();

        this.messagePollTimer = null;
        this.listInFlight = false;
        this.msgInFlight = false;
        this.activeFetchController = null;
        this.listFetchController = null;
        this.destroyed = false;

        this.root = document.createElement("div");
        this.root.className = "floating-chat-root";
        this.root.dataset.chatState = this.state;

        this.panel = document.createElement("section");
        this.panel.className = "floating-chat-panel";
        this.panel.id = "floating-chat-panel";
        this.panel.setAttribute("role", "dialog");
        this.panel.setAttribute("aria-modal", "false");
        this.panel.hidden = true;

        this.bubbleBtn = document.createElement("button");
        this.bubbleBtn.type = "button";
        this.bubbleBtn.className = "floating-chat-bubble";
        this.bubbleBtn.setAttribute("aria-controls", "floating-chat-panel");
        this.bubbleBtn.setAttribute("aria-expanded", "false");
        this.bubbleBtn.addEventListener("click", () => {
            if (this.state === CHAT_STATES.OPEN) {
                this.close();
            } else {
                const target = this.pickBestTargetForBubble();
                if (target) {
                    this.openForRequest(target.id, target);
                }
            }
        });

        this.root.append(this.panel, this.bubbleBtn);
        // IMPORTANT: Do NOT append this.root to document.body in constructor!
        // Mounted strictly on-demand when an authenticated session has an active valid trigger.

        this.boundKeydown = (event) => {
            if (event.key === "Escape" && this.state === CHAT_STATES.OPEN) {
                event.preventDefault();
                this.close();
            }
        };
        this.boundPageHide = () => this.resetSession();

        document.addEventListener("keydown", this.boundKeydown);
        window.addEventListener("pagehide", this.boundPageHide);
    }

    t(key, params) {
        return this.i18n ? this.i18n.t(key, params) : key;
    }

    getState() {
        return this.state;
    }

    isMounted() {
        return Boolean(this.root && this.root.parentNode === document.body);
    }

    /**
     * Binds this component to the verified authenticated accountId from /api/auth/me.
     * Changing or clearing accountId performs a full session wipe and DOM unmount.
     */
    setAuthenticatedAccount(accountId) {
        const parsed = accountId != null && Number.isFinite(Number(accountId)) ? Number(accountId) : null;
        if (this.sessionAccountId !== parsed) {
            this.resetSession();
            this.sessionAccountId = parsed;
        }
    }

    /**
     * Complete session isolation teardown: aborts all requests, stops timers,
     * wipes all in-memory user/conversation/message data, and unmounts from DOM.
     */
    resetSession() {
        this.sessionEpoch += 1;
        this.sessionAccountId = null;
        this.stopMessagePolling();
        this.abortActiveFetch();
        this.abortListFetch();
        this.conversations = [];
        this.activeRequestId = null;
        this.messages = [];
        this.canSend = false;
        this.lastMessageId = null;
        this.loadingMessages = false;
        this.hasLoadError = false;
        this.errorText = "";
        this.dismissedUnreadCounts.clear();
        this.seenChatNotifIds.clear();
        this.state = CHAT_STATES.HIDDEN;
        this.root.dataset.chatState = this.state;
        this.panel.hidden = true;
        this.panel.replaceChildren();
        this.bubbleBtn.replaceChildren();
        this.unmount();
    }

    mount() {
        if (this.destroyed || this.sessionAccountId == null) return;
        if (this.root.parentNode !== document.body) {
            document.body.append(this.root);
        }
    }

    unmount() {
        if (this.root && this.root.parentNode) {
            this.root.parentNode.removeChild(this.root);
        }
    }

    isCurrentSession(epoch, accountId) {
        return !this.destroyed
            && this.sessionEpoch === epoch
            && this.sessionAccountId != null
            && this.sessionAccountId === accountId;
    }

    /**
     * Strictly verifies that the conversation record belongs to the currently authenticated user
     * AND has both confirmed participants (tutor + accepted veterinarian).
     */
    belongsToCurrentSession(req) {
        if (this.sessionAccountId == null || !req || !req.id || !req.canChat) {
            return false;
        }
        if (req.tutorAccountId == null || req.vetAccountId == null) {
            return false;
        }
        if (this.viewerRole === "TUTOR") {
            return Number(req.tutorAccountId) === this.sessionAccountId;
        }
        if (this.viewerRole === "VETERINARIAN") {
            return Number(req.vetAccountId) === this.sessionAccountId;
        }
        return false;
    }

    /**
     * Only actively accepted appointments (ACCEPTED, SCHEDULED, IN_PROGRESS) may trigger
     * the floating UNREAD bubble. Closed/historical appointments never pop up the bubble.
     */
    isActiveAcceptedAppointment(req) {
        return this.belongsToCurrentSession(req) && Boolean(req.canSendChat);
    }

    getActiveUnreadConversations() {
        return this.conversations.filter((c) => {
            if (!this.isActiveAcceptedAppointment(c)) return false;
            const unread = Number(c.unreadMessages || 0);
            if (unread <= 0) return false;
            const dismissedAt = this.dismissedUnreadCounts.get(Number(c.id));
            return dismissedAt === undefined || unread > dismissedAt;
        });
    }

    getTotalUnreadCount() {
        return this.getActiveUnreadConversations().reduce((sum, c) => sum + Number(c.unreadMessages || 0), 0);
    }

    getCounterpart(req) {
        if (!req) return { name: "", photoUrl: null, avg: null, count: 0 };
        if (this.viewerRole === "TUTOR") {
            return {
                name: req.vetName || this.t("care.vetLabel"),
                photoUrl: req.vetPhotoUrl || null,
                avg: req.vetAverageRating,
                count: req.vetReviewCount
            };
        }
        return {
            name: req.tutorName || "Tutor",
            photoUrl: req.tutorPhotoUrl || null,
            avg: req.tutorAverageRating,
            count: req.tutorReviewCount
        };
    }

    getActiveConversation() {
        if (!this.activeRequestId) return null;
        return this.conversations.find((c) => Number(c.id) === Number(this.activeRequestId)) || null;
    }

    pickBestTargetForBubble() {
        const unread = this.getActiveUnreadConversations();
        if (unread.length > 0) return unread[0];
        return this.getActiveConversation();
    }

    sortConversations(items) {
        return [...items]
            .filter((item) => this.belongsToCurrentSession(item))
            .sort((a, b) => {
                const unreadDiff = Number(b.unreadMessages || 0) - Number(a.unreadMessages || 0);
                if (unreadDiff !== 0) return unreadDiff;
                const aActive = a.canSendChat ? 1 : 0;
                const bActive = b.canSendChat ? 1 : 0;
                if (bActive !== aActive) return bActive - aActive;
                const tsA = a.lastMessageAt ? new Date(a.lastMessageAt).getTime() : new Date(a.requestedAt || 0).getTime();
                const tsB = b.lastMessageAt ? new Date(b.lastMessageAt).getTime() : new Date(b.requestedAt || 0).getTime();
                return tsB - tsA;
            });
    }

    markContextualAvailable(req) {
        if (!this.belongsToCurrentSession(req)) return;
        this.upsertConversation(req);
        if (this.state === CHAT_STATES.HIDDEN) {
            this.activeRequestId = req.id;
            this.transitionTo(CHAT_STATES.AVAILABLE);
        }
    }

    clearContextualAvailable() {
        if (this.state === CHAT_STATES.AVAILABLE) {
            this.activeRequestId = null;
            this.transitionTo(this.getActiveUnreadConversations().length > 0 ? CHAT_STATES.UNREAD : CHAT_STATES.HIDDEN);
        }
    }

    upsertConversation(req) {
        if (!this.belongsToCurrentSession(req)) return;
        const without = this.conversations.filter((c) => Number(c.id) !== Number(req.id));
        this.conversations = this.sortConversations([req, ...without]);
    }

    /**
     * Updates cached conversations from already-fetched API responses strictly for the current account.
     * Historic/read/closed conversations NEVER cause the floating bubble to mount or appear.
     */
    setConversations(items) {
        if (this.sessionAccountId == null) return;
        this.conversations = this.sortConversations(Array.isArray(items) ? items : []);

        // Drop dismissed tracking once unread reaches 0
        for (const [reqId] of [...this.dismissedUnreadCounts.entries()]) {
            const match = this.conversations.find((c) => Number(c.id) === reqId);
            if (!match || Number(match.unreadMessages || 0) === 0 || !match.canSendChat) {
                this.dismissedUnreadCounts.delete(reqId);
            }
        }

        if (this.state === CHAT_STATES.OPEN) {
            const current = this.getActiveConversation();
            if (!current) {
                this.close();
                return;
            }
            this.syncDomVisibility();
            this.renderBubble();
            this.renderPanel();
            return;
        }

        const activeUnread = this.getActiveUnreadConversations();
        if (activeUnread.length > 0) {
            if (!this.activeRequestId || !activeUnread.some((u) => Number(u.id) === Number(this.activeRequestId))) {
                this.activeRequestId = activeUnread[0].id;
            }
            this.transitionTo(CHAT_STATES.UNREAD);
        } else if (this.state === CHAT_STATES.UNREAD) {
            this.activeRequestId = null;
            this.transitionTo(CHAT_STATES.HIDDEN);
        } else {
            this.syncDomVisibility();
        }
    }

    /**
     * Triggered by NotificationBellView when lightweight notification polling detects
     * genuinely new unread CHAT_MESSAGE notifications for the current authenticated session.
     */
    async syncFromUnreadNotifications(notifications) {
        if (this.destroyed || this.sessionAccountId == null) return;
        const epoch = this.sessionEpoch;
        const accountId = this.sessionAccountId;

        const unreadChatNotifs = Array.isArray(notifications)
            ? notifications.filter((n) => n && !n.read && n.type === "CHAT_MESSAGE" && n.referenceRequestId)
            : [];

        if (unreadChatNotifs.length === 0) {
            if (this.state === CHAT_STATES.UNREAD && this.getTotalUnreadCount() === 0) {
                this.activeRequestId = null;
                this.transitionTo(CHAT_STATES.HIDDEN);
            }
            return;
        }

        // Only clear dismissal if a genuinely NEW notification ID arrived after dismissal
        let hasFreshNotification = false;
        unreadChatNotifs.forEach((n) => {
            const nid = Number(n.id);
            if (!this.seenChatNotifIds.has(nid)) {
                this.seenChatNotifIds.add(nid);
                this.dismissedUnreadCounts.delete(Number(n.referenceRequestId));
                hasFreshNotification = true;
            }
        });

        if (!hasFreshNotification && this.state === CHAT_STATES.HIDDEN) {
            return;
        }

        await this.refreshConversations();
        if (!this.isCurrentSession(epoch, accountId)) return;

        const activeUnread = this.getActiveUnreadConversations();
        if (activeUnread.length > 0 && this.state !== CHAT_STATES.OPEN) {
            this.activeRequestId = activeUnread[0].id;
            this.transitionTo(CHAT_STATES.UNREAD);
        }
    }

    async refreshConversations() {
        if (this.listInFlight || this.destroyed || this.sessionAccountId == null) return;
        const epoch = this.sessionEpoch;
        const accountId = this.sessionAccountId;
        this.listInFlight = true;
        this.abortListFetch();
        const controller = new AbortController();
        this.listFetchController = controller;

        try {
            const paged = this.viewerRole === "TUTOR"
                ? await this.api.listTutorRequests({ bucket: "conversations", page: 0, size: 30, signal: controller.signal })
                : await this.api.listVetRequests({ bucket: "conversations", page: 0, size: 30, signal: controller.signal });
            if (!this.isCurrentSession(epoch, accountId)) return;
            const items = Array.isArray(paged?.items) ? paged.items : [];
            this.setConversations(items);
            this.onUnreadChanged?.(this.conversations);
        } catch (err) {
            if (err?.name === "AbortError") return;
            if (err?.status === 401) {
                this.resetSession();
                this.onUnauthorized?.();
            }
        } finally {
            this.listInFlight = false;
            if (this.listFetchController === controller) {
                this.listFetchController = null;
            }
        }
    }

    transitionTo(nextState) {
        this.state = nextState;
        this.root.dataset.chatState = nextState;
        if (nextState !== CHAT_STATES.OPEN) {
            this.stopMessagePolling();
            this.abortActiveFetch();
        }
        this.syncDomVisibility();
        if (this.shouldRenderInDom()) {
            this.renderBubble();
        }
        if (nextState === CHAT_STATES.OPEN) {
            this.renderPanel();
        }
    }

    shouldRenderInDom() {
        if (this.destroyed || this.sessionAccountId == null) {
            return false;
        }
        if (this.state === CHAT_STATES.OPEN) {
            return Boolean(this.getActiveConversation());
        }
        if (this.state === CHAT_STATES.UNREAD) {
            return this.getActiveUnreadConversations().length > 0;
        }
        return false;
    }

    syncDomVisibility() {
        const shouldMount = this.shouldRenderInDom();
        if (!shouldMount) {
            this.panel.hidden = true;
            this.root.classList.remove("is-open");
            this.bubbleBtn.setAttribute("aria-expanded", "false");
            this.unmount();
            return;
        }
        this.mount();
        const showPanel = this.state === CHAT_STATES.OPEN;
        this.panel.hidden = !showPanel;
        this.root.classList.toggle("is-open", showPanel);
        this.bubbleBtn.setAttribute("aria-expanded", String(showPanel));
    }

    abortActiveFetch() {
        if (this.activeFetchController) {
            this.activeFetchController.abort();
            this.activeFetchController = null;
        }
    }

    abortListFetch() {
        if (this.listFetchController) {
            this.listFetchController.abort();
            this.listFetchController = null;
        }
    }

    startMessagePolling() {
        this.stopMessagePolling();
        if (this.destroyed || this.sessionAccountId == null || this.state !== CHAT_STATES.OPEN || !this.canSend || this.hasLoadError) {
            return;
        }
        this.messagePollTimer = window.setInterval(async () => {
            if (this.destroyed || this.state !== CHAT_STATES.OPEN || !this.activeRequestId || this.msgInFlight || document.visibilityState !== "visible") {
                return;
            }
            this.msgInFlight = true;
            try {
                await this.pollNewMessages();
            } finally {
                this.msgInFlight = false;
            }
        }, 6000);
    }

    stopMessagePolling() {
        if (this.messagePollTimer) {
            window.clearInterval(this.messagePollTimer);
            this.messagePollTimer = null;
        }
    }

    /**
     * Explicitly opens the chat for a verified appointment belonging to the current session.
     * Cancels any previous fetch/poll before switching.
     */
    async openForRequest(requestId, reqObj = null) {
        if (!requestId || this.destroyed || this.sessionAccountId == null) return;
        const epoch = this.sessionEpoch;
        const accountId = this.sessionAccountId;

        this.stopMessagePolling();
        this.abortActiveFetch();

        if (reqObj && this.belongsToCurrentSession(reqObj)) {
            this.upsertConversation(reqObj);
        }

        let match = this.conversations.find((c) => Number(c.id) === Number(requestId));
        if (!match) {
            try {
                const detail = await this.api.getRequestDetail(requestId);
                if (!this.isCurrentSession(epoch, accountId)) return;
                if (detail?.request && this.belongsToCurrentSession(detail.request)) {
                    this.upsertConversation(detail.request);
                    match = detail.request;
                }
            } catch (err) {
                if (!this.isCurrentSession(epoch, accountId)) return;
                if (err?.status === 401) {
                    this.resetSession();
                    this.onUnauthorized?.();
                }
                return;
            }
        }
        if (!match || !this.belongsToCurrentSession(match)) {
            return;
        }

        this.dismissedUnreadCounts.delete(Number(match.id));
        this.activeRequestId = match.id;
        this.errorText = "";
        this.hasLoadError = false;
        this.messages = [];
        this.lastMessageId = null;
        this.canSend = Boolean(match.canSendChat);
        this.loadingMessages = true;

        this.transitionTo(CHAT_STATES.OPEN);
        await this.loadMessagesForActive();

        if (!this.isCurrentSession(epoch, accountId)) return;
        if (this.state === CHAT_STATES.OPEN && this.canSend && !this.hasLoadError) {
            this.startMessagePolling();
        }

        const inputEl = this.panel.querySelector(".floating-chat-input");
        if (inputEl && !inputEl.disabled) {
            inputEl.focus();
        }
    }

    /**
     * Immediately closes the chat window, stops polling, aborts fetches, preserves server history,
     * and UNMOUNTS the floating bubble completely from DOM.
     */
    close() {
        this.stopMessagePolling();
        this.abortActiveFetch();

        // Remember current unread counts as dismissed for this page session so closing ALWAYS hides the bubble
        this.conversations.forEach((c) => {
            const unread = Number(c.unreadMessages || 0);
            if (unread > 0) {
                this.dismissedUnreadCounts.set(Number(c.id), unread);
            }
        });

        this.messages = [];
        this.lastMessageId = null;
        this.errorText = "";
        this.hasLoadError = false;
        this.activeRequestId = null;
        this.transitionTo(CHAT_STATES.HIDDEN);
    }

    destroy() {
        this.destroyed = true;
        this.resetSession();
        document.removeEventListener("keydown", this.boundKeydown);
        window.removeEventListener("pagehide", this.boundPageHide);
    }

    async loadMessagesForActive() {
        const targetRequestId = this.activeRequestId;
        const epoch = this.sessionEpoch;
        const accountId = this.sessionAccountId;
        if (!targetRequestId || !this.isCurrentSession(epoch, accountId)) return;

        this.abortActiveFetch();
        const controller = new AbortController();
        this.activeFetchController = controller;

        this.loadingMessages = true;
        this.hasLoadError = false;
        this.errorText = "";
        try {
            const page = await this.api.listMessages(targetRequestId, { limit: 100, signal: controller.signal });
            if (controller.signal.aborted || !this.isCurrentSession(epoch, accountId) || Number(this.activeRequestId) !== Number(targetRequestId)) {
                return;
            }
            this.messages = Array.isArray(page?.messages) ? page.messages : [];
            this.canSend = Boolean(page?.canSend);
            this.lastMessageId = this.messages.length ? this.messages[this.messages.length - 1].id : null;
            this.hasLoadError = false;

            const activeConv = this.getActiveConversation();
            if (Number(page?.unreadCount || 0) > 0 || Number(activeConv?.unreadMessages || 0) > 0) {
                await this.api.markMessagesRead(targetRequestId).catch(() => {});
                if (!this.isCurrentSession(epoch, accountId)) return;
                this.conversations = this.conversations.map((c) =>
                    Number(c.id) === Number(targetRequestId) ? { ...c, unreadMessages: 0 } : c
                );
                this.dismissedUnreadCounts.delete(Number(targetRequestId));
                this.onUnreadChanged?.(this.conversations);
                this.onMarkedRead?.(targetRequestId);
            }
        } catch (err) {
            if (err?.name === "AbortError" || !this.isCurrentSession(epoch, accountId)) return;
            if (err?.status === 401) {
                this.resetSession();
                this.onUnauthorized?.();
                return;
            }
            if (err?.status === 403 || err?.status === 404) {
                this.conversations = this.conversations.filter((c) => Number(c.id) !== Number(targetRequestId));
                this.close();
                return;
            }
            this.messages = [];
            this.canSend = false;
            this.hasLoadError = true;
            this.errorText = err?.status === 502 || err?.status === 503 || err?.status === 504
                ? this.t("chat.serverTemporarilyUnavailable")
                : (err.message || this.t("care.loadError"));
            this.stopMessagePolling();
        } finally {
            if (this.isCurrentSession(epoch, accountId) && Number(this.activeRequestId) === Number(targetRequestId)) {
                this.loadingMessages = false;
                if (this.shouldRenderInDom()) this.renderBubble();
                if (this.state === CHAT_STATES.OPEN) this.renderPanel();
            }
        }
    }

    async pollNewMessages() {
        const targetRequestId = this.activeRequestId;
        const epoch = this.sessionEpoch;
        const accountId = this.sessionAccountId;
        if (!targetRequestId || !this.isCurrentSession(epoch, accountId) || this.state !== CHAT_STATES.OPEN) return;

        const controller = new AbortController();
        this.activeFetchController = controller;
        try {
            const page = await this.api.listMessages(targetRequestId, {
                afterId: this.lastMessageId,
                limit: 50,
                signal: controller.signal
            });
            if (controller.signal.aborted || !this.isCurrentSession(epoch, accountId) || Number(this.activeRequestId) !== Number(targetRequestId)) {
                return;
            }
            const nextCanSend = Boolean(page?.canSend);
            if (nextCanSend !== this.canSend) {
                this.canSend = nextCanSend;
                if (!this.canSend) this.stopMessagePolling();
                this.renderPanel();
            }
            if (Array.isArray(page?.messages) && page.messages.length > 0) {
                const seen = new Set(this.messages.map((m) => m.id));
                let added = false;
                page.messages.forEach((m) => {
                    if (!seen.has(m.id)) {
                        this.messages.push(m);
                        added = true;
                    }
                });
                if (added) {
                    this.lastMessageId = this.messages[this.messages.length - 1].id;
                    await this.api.markMessagesRead(targetRequestId).catch(() => {});
                    if (!this.isCurrentSession(epoch, accountId)) return;
                    this.conversations = this.conversations.map((c) =>
                        Number(c.id) === Number(targetRequestId) ? { ...c, unreadMessages: 0 } : c
                    );
                    this.onUnreadChanged?.(this.conversations);
                    this.onMarkedRead?.(targetRequestId);
                    this.populateMessagesList();
                }
            }
        } catch (err) {
            if (err?.name === "AbortError" || !this.isCurrentSession(epoch, accountId)) return;
            if (err?.status === 401) {
                this.resetSession();
                this.onUnauthorized?.();
                return;
            }
            if (err?.status === 403 || err?.status === 404) {
                this.conversations = this.conversations.filter((c) => Number(c.id) !== Number(targetRequestId));
                this.close();
            }
        }
    }

    formatDate(iso) {
        if (!iso) return "";
        return this.i18n ? this.i18n.formatDateTime(iso) : new Date(iso).toLocaleString();
    }

    renderBubble() {
        const target = this.pickBestTargetForBubble();
        if (!target) return;
        const counterpart = this.getCounterpart(target);
        const totalUnread = this.getTotalUnreadCount();

        this.bubbleBtn.replaceChildren();
        const ariaLabel = totalUnread > 0
            ? `${this.t("chat.floatingAriaLabel", { name: counterpart.name })} (${totalUnread})`
            : this.t("chat.floatingAriaLabel", { name: counterpart.name });
        this.bubbleBtn.setAttribute("aria-label", ariaLabel);
        this.bubbleBtn.title = ariaLabel;

        const avatarWrap = document.createElement("span");
        avatarWrap.className = "floating-chat-avatar";
        if (counterpart.photoUrl) {
            const img = document.createElement("img");
            img.src = counterpart.photoUrl;
            img.alt = counterpart.name;
            avatarWrap.append(img);
        } else {
            const initials = document.createElement("span");
            initials.className = "floating-chat-initials";
            initials.textContent = initialsFromName(counterpart.name);
            avatarWrap.append(initials);
        }
        this.bubbleBtn.append(avatarWrap);

        const iconChip = document.createElement("span");
        iconChip.className = "floating-chat-mini-icon";
        iconChip.setAttribute("aria-hidden", "true");
        iconChip.append(createIcon("message", { size: 12 }));
        this.bubbleBtn.append(iconChip);

        if (totalUnread > 0) {
            const unreadBadge = document.createElement("span");
            unreadBadge.className = "floating-chat-unread-badge";
            unreadBadge.textContent = totalUnread > 99 ? "99+" : String(totalUnread);
            this.bubbleBtn.append(unreadBadge);
        }
    }

    renderPanel() {
        const active = this.getActiveConversation();
        if (!active) return;
        const counterpart = this.getCounterpart(active);
        this.panel.setAttribute("aria-label", this.t("chat.floatingAriaLabel", { name: counterpart.name }));
        this.panel.replaceChildren();

        // Header
        const header = document.createElement("div");
        header.className = "floating-chat-header";

        const headId = document.createElement("div");
        headId.className = "floating-chat-head-identity";

        const avatar = document.createElement("div");
        avatar.className = "floating-chat-head-avatar";
        if (counterpart.photoUrl) {
            const img = document.createElement("img");
            img.src = counterpart.photoUrl;
            img.alt = counterpart.name;
            avatar.append(img);
        } else {
            avatar.textContent = initialsFromName(counterpart.name);
        }

        const headText = document.createElement("div");
        headText.className = "floating-chat-head-text";

        const nameRow = document.createElement("div");
        nameRow.className = "bv-name-with-rating";
        const nameStrong = document.createElement("strong");
        nameStrong.textContent = counterpart.name;
        nameRow.append(nameStrong);
        const ratingBadge = createInlineRatingBadge(counterpart.avg, counterpart.count, { i18n: this.i18n, size: 12 });
        if (ratingBadge) nameRow.append(ratingBadge);

        const sub = document.createElement("span");
        sub.className = "floating-chat-head-sub";
        sub.textContent = `${active.petName} · #${active.id} · ${this.t(`care.status.${active.status}`)}`;
        headText.append(nameRow, sub);
        headId.append(avatar, headText);

        const headActions = document.createElement("div");
        headActions.className = "floating-chat-head-actions";
        if (this.onOpenDetail) {
            const detailBtn = document.createElement("button");
            detailBtn.type = "button";
            detailBtn.className = "floating-chat-icon-btn";
            detailBtn.title = this.t("care.viewDetailsOnly");
            detailBtn.setAttribute("aria-label", this.t("care.viewDetailsOnly"));
            detailBtn.append(createIcon("clipboard", { size: 15 }));
            detailBtn.addEventListener("click", () => this.onOpenDetail(active.id));
            headActions.append(detailBtn);
        }

        const closeBtn = document.createElement("button");
        closeBtn.type = "button";
        closeBtn.className = "floating-chat-icon-btn";
        closeBtn.title = this.t("common.close");
        closeBtn.setAttribute("aria-label", this.t("common.close"));
        closeBtn.append(createIcon("x", { size: 16 }));
        closeBtn.addEventListener("click", () => this.close());
        headActions.append(closeBtn);

        header.append(headId, headActions);
        this.panel.append(header);

        // Switcher shown only when multiple active appointments have unread messages
        const switchable = this.conversations.filter(
            (c) => Number(c.id) === Number(active.id)
                || (this.isActiveAcceptedAppointment(c) && Number(c.unreadMessages || 0) > 0)
        );
        if (switchable.length > 1) {
            const switcher = document.createElement("div");
            switcher.className = "floating-chat-switcher";
            switcher.setAttribute("role", "tablist");
            switcher.setAttribute("aria-label", this.t("chat.switchConversationAria"));

            switchable.forEach((conv) => {
                const cp = this.getCounterpart(conv);
                const isSelected = Number(conv.id) === Number(active.id);
                const pill = document.createElement("button");
                pill.type = "button";
                pill.className = `floating-chat-switch-pill${isSelected ? " is-active" : ""}`;
                pill.setAttribute("role", "tab");
                pill.setAttribute("aria-selected", String(isSelected));

                const thumb = document.createElement("span");
                thumb.className = "floating-chat-pill-avatar";
                if (cp.photoUrl) {
                    const img = document.createElement("img");
                    img.src = cp.photoUrl;
                    img.alt = "";
                    thumb.append(img);
                } else {
                    thumb.textContent = initialsFromName(cp.name);
                }

                const firstName = (cp.name || "").split(/\s+/)[0] || `#${conv.id}`;
                const lbl = document.createElement("span");
                lbl.textContent = `${firstName} #${conv.id}`;
                pill.append(thumb, lbl);

                if (conv.unreadMessages > 0 && !isSelected) {
                    const dot = document.createElement("span");
                    dot.className = "floating-chat-pill-unread";
                    dot.textContent = String(conv.unreadMessages);
                    pill.append(dot);
                }

                pill.addEventListener("click", () => {
                    if (Number(conv.id) !== Number(this.activeRequestId)) {
                        this.openForRequest(conv.id, conv);
                    }
                });
                switcher.append(pill);
            });
            this.panel.append(switcher);
        }

        // Messages container
        const list = document.createElement("div");
        list.className = "floating-chat-messages";
        list.id = "floating-chat-messages-list";
        this.panel.append(list);
        this.populateMessagesList();

        if (this.hasLoadError && this.errorText) {
            const errBox = document.createElement("div");
            errBox.className = "floating-chat-error-box";
            const err = document.createElement("p");
            err.className = "drawer-message floating-chat-error";
            err.setAttribute("role", "status");
            err.textContent = this.errorText;
            const retryBtn = document.createElement("button");
            retryBtn.type = "button";
            retryBtn.className = "text-button vet-icon-btn";
            retryBtn.append(createIcon("refresh", { size: 14 }), document.createTextNode(this.t("chat.retryButton")));
            retryBtn.addEventListener("click", async () => {
                await this.loadMessagesForActive();
                if (this.state === CHAT_STATES.OPEN && this.canSend && !this.hasLoadError) {
                    this.startMessagePolling();
                }
            });
            errBox.append(err, retryBtn);
            this.panel.append(errBox);
            return;
        }

        if (this.errorText) {
            const err = document.createElement("p");
            err.className = "drawer-message floating-chat-error";
            err.setAttribute("role", "status");
            err.textContent = this.errorText;
            this.panel.append(err);
        }

        // Composer OR genuine read-only history banner (ONLY when backend confirmed !canSend without error!)
        if (this.canSend) {
            const form = document.createElement("form");
            form.className = "floating-chat-form";
            const input = document.createElement("input");
            input.type = "text";
            input.className = "floating-chat-input";
            input.maxLength = 1000;
            input.required = true;
            input.placeholder = this.t("chat.inputPlaceholder");
            input.setAttribute("aria-label", this.t("chat.inputPlaceholder"));

            const sendBtn = document.createElement("button");
            sendBtn.type = "submit";
            sendBtn.className = "floating-chat-send-btn";
            sendBtn.setAttribute("aria-label", this.t("chat.sendButton"));
            sendBtn.title = this.t("chat.sendButton");
            sendBtn.append(createIcon("send", { size: 16 }));

            form.append(input, sendBtn);
            form.addEventListener("submit", async (e) => {
                e.preventDefault();
                const text = input.value.trim();
                const targetId = this.activeRequestId;
                const epoch = this.sessionEpoch;
                const accountId = this.sessionAccountId;
                if (!text || !targetId || !this.isCurrentSession(epoch, accountId)) return;
                sendBtn.disabled = true;
                this.errorText = "";
                try {
                    const msg = await this.api.sendMessage(targetId, text);
                    if (!this.isCurrentSession(epoch, accountId) || Number(this.activeRequestId) !== Number(targetId)) {
                        return;
                    }
                    input.value = "";
                    this.messages.push(msg);
                    this.lastMessageId = msg.id;
                    this.populateMessagesList();
                } catch (err) {
                    if (!this.isCurrentSession(epoch, accountId)) return;
                    if (err?.status === 401) {
                        this.resetSession();
                        this.onUnauthorized?.();
                        return;
                    }
                    this.errorText = err.message || this.t("chat.sendError");
                    this.renderPanel();
                } finally {
                    sendBtn.disabled = false;
                    if (this.state === CHAT_STATES.OPEN) input.focus();
                }
            });
            this.panel.append(form);
        } else if (!this.loadingMessages && !this.hasLoadError) {
            const ro = document.createElement("p");
            ro.className = "floating-chat-readonly";
            ro.textContent = this.t("chat.readOnlyHint");
            this.panel.append(ro);
        }
    }

    populateMessagesList() {
        const list = this.panel.querySelector("#floating-chat-messages-list");
        if (!list) return;
        list.replaceChildren();

        if (this.loadingMessages) {
            const loading = document.createElement("p");
            loading.className = "map-caption";
            loading.textContent = this.t("care.loadingDetail");
            list.append(loading);
            return;
        }

        if (this.hasLoadError) {
            return;
        }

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
            const timeWrap = document.createElement("span");
            timeWrap.className = "care-chat-time";
            timeWrap.textContent = this.formatDate(m.createdAt);
            if (m.mine) {
                const receipt = createIcon(m.readByRecipient ? "check-check" : "check", {
                    size: 12,
                    className: `care-chat-receipt${m.readByRecipient ? " is-read" : ""}`,
                    ariaLabel: m.readByRecipient ? this.t("chat.statusRead") : this.t("chat.statusSent")
                });
                timeWrap.append(receipt);
            }
            meta.append(sender, timeWrap);

            const body = document.createElement("p");
            body.textContent = m.content;
            bubble.append(meta, body);
            list.append(bubble);
        });
        list.scrollTop = list.scrollHeight;
    }

    rerender() {
        if (this.shouldRenderInDom()) {
            this.renderBubble();
        }
        if (this.state === CHAT_STATES.OPEN) {
            this.renderPanel();
        }
    }
}
