import { createIcon } from "./Icons.js";
import { createInlineRatingBadge } from "./StarRatingComponent.js";

export const CHAT_STATES = Object.freeze({
    HIDDEN: "HIDDEN",
    AVAILABLE: "AVAILABLE",
    OPEN: "OPEN",
    MINIMIZED: "MINIMIZED",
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
 * Contextual Floating Chat Component.
 *
 * Visibility contract:
 * - Starts HIDDEN on page load, reload, and fresh login (never auto-opens old conversations).
 * - Historic conversations alone NEVER keep the floating bubble visible.
 * - Appears ONLY on valid contextual triggers:
 *   1. User explicitly opens chat from Appointment Details or Conversations tab -> OPEN
 *   2. User minimizes an open chat -> MINIMIZED (bubble stays for current session only; never persisted)
 *   3. A new unread message is detected (or unread CHAT_MESSAGE notification arrives) -> UNREAD
 *   4. User clicks a CHAT_MESSAGE notification -> OPEN on that exact appointment
 * - Closing stops message polling immediately, preserves full persisted history, and transitions
 *   to UNREAD (only if another appointment still has unread messages) or HIDDEN.
 */
export class FloatingChatBubbleView {
    constructor({ api, i18n, viewerRole, onOpenDetail, onUnreadChanged, onMarkedRead }) {
        this.api = api;
        this.i18n = i18n;
        this.viewerRole = viewerRole; // "TUTOR" | "VETERINARIAN"
        this.onOpenDetail = onOpenDetail;
        this.onUnreadChanged = onUnreadChanged;
        this.onMarkedRead = onMarkedRead;

        this.state = CHAT_STATES.HIDDEN;
        this.conversations = [];
        this.activeRequestId = null;
        this.messages = [];
        this.canSend = false;
        this.lastMessageId = null;
        this.loadingMessages = false;
        this.errorText = "";
        this.messagePollTimer = null;
        this.listInFlight = false;
        this.msgInFlight = false;
        this.activeFetchController = null;
        this.destroyed = false;

        this.root = document.createElement("div");
        this.root.className = "floating-chat-root";
        this.root.dataset.chatState = this.state;
        this.root.hidden = true;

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
                this.minimize();
            } else {
                const target = this.pickBestTargetForBubble();
                if (target) {
                    this.openForRequest(target.id, target);
                }
            }
        });

        this.root.append(this.panel, this.bubbleBtn);
        document.body.append(this.root);

        this.boundKeydown = (event) => {
            if (event.key === "Escape" && this.state === CHAT_STATES.OPEN) {
                event.preventDefault();
                this.close();
            }
        };
        this.boundPageHide = () => this.destroy();

        document.addEventListener("keydown", this.boundKeydown);
        window.addEventListener("pagehide", this.boundPageHide);
    }

    t(key, params) {
        return this.i18n ? this.i18n.t(key, params) : key;
    }

    getState() {
        return this.state;
    }

    getUnreadConversations() {
        return this.conversations.filter((c) => c && c.canChat && Number(c.unreadMessages || 0) > 0);
    }

    getTotalUnreadCount() {
        return this.getUnreadConversations().reduce((sum, c) => sum + Number(c.unreadMessages || 0), 0);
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
        const unread = this.getUnreadConversations();
        if (this.state === CHAT_STATES.UNREAD && unread.length > 0) {
            return unread[0];
        }
        const current = this.getActiveConversation();
        if (current) return current;
        return unread[0] || this.conversations[0] || null;
    }

    sortConversations(items) {
        return [...items]
            .filter((item) => item && item.canChat)
            .sort((a, b) => {
                const unreadDiff = Number(b.unreadMessages || 0) - Number(a.unreadMessages || 0);
                if (unreadDiff !== 0) return unreadDiff;
                const aActive = ["ACCEPTED", "SCHEDULED", "IN_PROGRESS"].includes(a.status) ? 1 : 0;
                const bActive = ["ACCEPTED", "SCHEDULED", "IN_PROGRESS"].includes(b.status) ? 1 : 0;
                if (bActive !== aActive) return bActive - aActive;
                const tsA = a.lastMessageAt ? new Date(a.lastMessageAt).getTime() : new Date(a.requestedAt || 0).getTime();
                const tsB = b.lastMessageAt ? new Date(b.lastMessageAt).getTime() : new Date(b.requestedAt || 0).getTime();
                return tsB - tsA;
            });
    }

    /**
     * Marks a conversation as contextually available (e.g., when Appointment Details drawer opens).
     * Does NOT show the floating bubble unless there are unread messages or the user explicitly opens/minimizes it.
     */
    markContextualAvailable(req) {
        if (!req || !req.canChat) return;
        this.upsertConversation(req);
        if (this.state === CHAT_STATES.HIDDEN) {
            this.activeRequestId = req.id;
            this.transitionTo(Number(req.unreadMessages || 0) > 0 ? CHAT_STATES.UNREAD : CHAT_STATES.AVAILABLE);
        }
    }

    /**
     * Clears contextual availability when the user closes Appointment Details without opening chat.
     */
    clearContextualAvailable() {
        if (this.state === CHAT_STATES.AVAILABLE) {
            const unread = this.getUnreadConversations();
            this.transitionTo(unread.length > 0 ? CHAT_STATES.UNREAD : CHAT_STATES.HIDDEN);
        }
    }

    upsertConversation(req) {
        if (!req || !req.id || !req.canChat) return;
        const without = this.conversations.filter((c) => Number(c.id) !== Number(req.id));
        this.conversations = this.sortConversations([req, ...without]);
    }

    /**
     * Updates cached conversations from already-fetched API responses without auto-showing the bubble
     * unless there are actual unread messages or an actively open/minimized session.
     */
    setConversations(items) {
        this.conversations = this.sortConversations(Array.isArray(items) ? items : []);
        const unread = this.getUnreadConversations();

        if (this.state === CHAT_STATES.OPEN) {
            if (!this.getActiveConversation()) {
                this.close();
                return;
            }
            this.syncDomVisibility();
            this.renderBubble();
            this.renderPanel();
            return;
        }

        if (this.state === CHAT_STATES.MINIMIZED) {
            if (!this.getActiveConversation()) {
                this.transitionTo(unread.length > 0 ? CHAT_STATES.UNREAD : CHAT_STATES.HIDDEN);
                return;
            }
            this.syncDomVisibility();
            this.renderBubble();
            return;
        }

        // In HIDDEN, AVAILABLE, UNREAD, or CLOSED: only show floating bubble when unread messages exist!
        if (unread.length > 0) {
            if (!this.activeRequestId || !unread.some((u) => Number(u.id) === Number(this.activeRequestId))) {
                this.activeRequestId = unread[0].id;
            }
            this.transitionTo(CHAT_STATES.UNREAD);
        } else if (this.state === CHAT_STATES.UNREAD) {
            this.transitionTo(CHAT_STATES.HIDDEN);
        } else {
            this.syncDomVisibility();
        }
    }

    /**
     * Triggered by NotificationBellView when lightweight notification polling detects
     * unread CHAT_MESSAGE notifications — avoids continuous heavy polling when chat is HIDDEN.
     */
    async syncFromUnreadNotifications(unreadChatNotifications) {
        if (this.destroyed) return;
        const unreadChatList = Array.isArray(unreadChatNotifications)
            ? unreadChatNotifications.filter((n) => n && !n.read && n.type === "CHAT_MESSAGE" && n.referenceRequestId)
            : [];

        if (unreadChatList.length === 0) {
            // If there are no unread chat notifications and no unread messages in memory, keep/return HIDDEN when not open/minimized
            if (this.state === CHAT_STATES.UNREAD && this.getTotalUnreadCount() === 0) {
                this.transitionTo(CHAT_STATES.HIDDEN);
            }
            return;
        }

        // Only fetch conversation summaries when a real unread message notification arrived!
        await this.refreshConversations();

        // Ensure bubble becomes UNREAD if user isn't currently reading that exact request
        const unreadConvs = this.getUnreadConversations();
        if (unreadConvs.length > 0 && this.state !== CHAT_STATES.OPEN && this.state !== CHAT_STATES.MINIMIZED) {
            this.activeRequestId = unreadConvs[0].id;
            this.transitionTo(CHAT_STATES.UNREAD);
        }
    }

    async refreshConversations() {
        if (this.listInFlight || this.destroyed) return;
        this.listInFlight = true;
        try {
            const paged = this.viewerRole === "TUTOR"
                ? await this.api.listTutorRequests({ bucket: "conversations", page: 0, size: 30 })
                : await this.api.listVetRequests({ bucket: "conversations", page: 0, size: 30 });
            const items = Array.isArray(paged?.items) ? paged.items : [];
            this.setConversations(items);
            this.onUnreadChanged?.(items);
        } catch {
            // Keep resilient on transient errors
        } finally {
            this.listInFlight = false;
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
        if (this.shouldShowBubble()) {
            this.renderBubble();
        }
        if (nextState === CHAT_STATES.OPEN) {
            this.renderPanel();
        }
    }

    shouldShowBubble() {
        return this.state === CHAT_STATES.OPEN
            || this.state === CHAT_STATES.MINIMIZED
            || (this.state === CHAT_STATES.UNREAD && this.getTotalUnreadCount() > 0);
    }

    syncDomVisibility() {
        const showRoot = this.shouldShowBubble();
        const showPanel = this.state === CHAT_STATES.OPEN;
        this.root.hidden = !showRoot;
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

    startMessagePolling() {
        this.stopMessagePolling();
        if (this.destroyed || this.state !== CHAT_STATES.OPEN || !this.canSend) {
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
     * Opens the floating chat specifically for the given appointment ID.
     * Cancels any previous appointment polling/fetch before loading the new one.
     */
    async openForRequest(requestId, reqObj = null) {
        if (!requestId || this.destroyed) return;

        // Cancel any previous conversation fetch & polling before switching
        this.stopMessagePolling();
        this.abortActiveFetch();

        if (reqObj && reqObj.canChat) {
            this.upsertConversation(reqObj);
        }

        let match = this.conversations.find((c) => Number(c.id) === Number(requestId));
        if (!match) {
            try {
                const detail = await this.api.getRequestDetail(requestId);
                if (detail?.request?.canChat) {
                    this.upsertConversation(detail.request);
                    match = detail.request;
                }
            } catch {
                // Fallback to refreshing conversations list
                await this.refreshConversations();
                match = this.conversations.find((c) => Number(c.id) === Number(requestId));
            }
        }
        if (!match || !match.canChat) {
            return;
        }

        this.activeRequestId = match.id;
        this.errorText = "";
        this.messages = [];
        this.lastMessageId = null;
        this.canSend = false;
        this.loadingMessages = true;

        this.transitionTo(CHAT_STATES.OPEN);
        await this.loadMessagesForActive();

        if (this.state === CHAT_STATES.OPEN && this.canSend) {
            this.startMessagePolling();
        }

        const inputEl = this.panel.querySelector(".floating-chat-input");
        if (inputEl && !inputEl.disabled) {
            inputEl.focus();
        }
    }

    /**
     * Minimizes the open chat window to the corner avatar button for this session only
     * (stops intensive message polling; never persisted across reloads).
     */
    minimize() {
        if (this.state !== CHAT_STATES.OPEN) return;
        this.transitionTo(CHAT_STATES.MINIMIZED);
        this.bubbleBtn.focus();
    }

    /**
     * Closes the chat window completely, stops polling, preserves all persisted messages,
     * and hides the floating button unless another appointment still has unread messages.
     */
    close() {
        this.stopMessagePolling();
        this.abortActiveFetch();
        this.messages = [];
        this.lastMessageId = null;
        this.errorText = "";

        const remainingUnread = this.getUnreadConversations();
        if (remainingUnread.length > 0) {
            this.activeRequestId = remainingUnread[0].id;
            this.transitionTo(CHAT_STATES.UNREAD);
        } else {
            this.activeRequestId = null;
            this.transitionTo(CHAT_STATES.HIDDEN);
        }
    }

    destroy() {
        this.destroyed = true;
        this.stopMessagePolling();
        this.abortActiveFetch();
        document.removeEventListener("keydown", this.boundKeydown);
        window.removeEventListener("pagehide", this.boundPageHide);
    }

    async loadMessagesForActive() {
        const targetRequestId = this.activeRequestId;
        if (!targetRequestId || this.destroyed) return;

        this.abortActiveFetch();
        const controller = new AbortController();
        this.activeFetchController = controller;

        this.loadingMessages = true;
        this.errorText = "";
        try {
            const page = await this.api.listMessages(targetRequestId, { limit: 100, signal: controller.signal });
            if (controller.signal.aborted || Number(this.activeRequestId) !== Number(targetRequestId)) {
                return;
            }
            this.messages = Array.isArray(page?.messages) ? page.messages : [];
            this.canSend = Boolean(page?.canSend);
            this.lastMessageId = this.messages.length ? this.messages[this.messages.length - 1].id : null;

            const activeConv = this.getActiveConversation();
            if (Number(page?.unreadCount || 0) > 0 || Number(activeConv?.unreadMessages || 0) > 0) {
                await this.api.markMessagesRead(targetRequestId).catch(() => {});
                this.conversations = this.conversations.map((c) =>
                    Number(c.id) === Number(targetRequestId) ? { ...c, unreadMessages: 0 } : c
                );
                this.onUnreadChanged?.(this.conversations);
                this.onMarkedRead?.(targetRequestId);
            }
        } catch (err) {
            if (err?.name === "AbortError") return;
            this.errorText = err.message || this.t("care.loadError");
        } finally {
            if (Number(this.activeRequestId) === Number(targetRequestId)) {
                this.loadingMessages = false;
                if (this.shouldShowBubble()) this.renderBubble();
                if (this.state === CHAT_STATES.OPEN) this.renderPanel();
            }
        }
    }

    async pollNewMessages() {
        const targetRequestId = this.activeRequestId;
        if (!targetRequestId || this.destroyed || this.state !== CHAT_STATES.OPEN) return;

        const controller = new AbortController();
        this.activeFetchController = controller;
        try {
            const page = await this.api.listMessages(targetRequestId, {
                afterId: this.lastMessageId,
                limit: 50,
                signal: controller.signal
            });
            if (controller.signal.aborted || Number(this.activeRequestId) !== Number(targetRequestId)) {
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
                    this.conversations = this.conversations.map((c) =>
                        Number(c.id) === Number(targetRequestId) ? { ...c, unreadMessages: 0 } : c
                    );
                    this.onUnreadChanged?.(this.conversations);
                    this.onMarkedRead?.(targetRequestId);
                    this.populateMessagesList();
                }
            }
        } catch (err) {
            if (err?.name === "AbortError") return;
            // Wait for next poll on transient network errors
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

        const minimizeBtn = document.createElement("button");
        minimizeBtn.type = "button";
        minimizeBtn.className = "floating-chat-icon-btn";
        minimizeBtn.title = this.t("chat.minimizeButton");
        minimizeBtn.setAttribute("aria-label", this.t("chat.minimizeButton"));
        minimizeBtn.append(createIcon("minus", { size: 16 }));
        minimizeBtn.addEventListener("click", () => this.minimize());
        headActions.append(minimizeBtn);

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

        // Switcher shown only when multiple appointments have unread messages (keeps each appointment clearly separated)
        const switchable = this.conversations.filter(
            (c) => Number(c.id) === Number(active.id) || Number(c.unreadMessages || 0) > 0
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

        if (this.errorText) {
            const err = document.createElement("p");
            err.className = "drawer-message floating-chat-error";
            err.setAttribute("role", "status");
            err.textContent = this.errorText;
            this.panel.append(err);
        }

        // Composer or read-only banner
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
                if (!text || !this.activeRequestId) return;
                sendBtn.disabled = true;
                this.errorText = "";
                try {
                    const msg = await this.api.sendMessage(this.activeRequestId, text);
                    input.value = "";
                    this.messages.push(msg);
                    this.lastMessageId = msg.id;
                    this.populateMessagesList();
                } catch (err) {
                    this.errorText = err.message || this.t("chat.sendError");
                    this.renderPanel();
                } finally {
                    sendBtn.disabled = false;
                    input.focus();
                }
            });
            this.panel.append(form);
        } else if (!this.loadingMessages) {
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
        if (this.shouldShowBubble()) {
            this.renderBubble();
        }
        if (this.state === CHAT_STATES.OPEN) {
            this.renderPanel();
        }
    }
}
