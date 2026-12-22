import { createIcon } from "./Icons.js";
import { createInlineRatingBadge } from "./StarRatingComponent.js";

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

export class FloatingChatBubbleView {
    constructor({ api, i18n, viewerRole, onOpenDetail, onUnreadChanged }) {
        this.api = api;
        this.i18n = i18n;
        this.viewerRole = viewerRole; // "TUTOR" | "VETERINARIAN"
        this.onOpenDetail = onOpenDetail;
        this.onUnreadChanged = onUnreadChanged;

        this.conversations = [];
        this.activeRequestId = null;
        this.messages = [];
        this.canSend = false;
        this.lastMessageId = null;
        this.openState = false;
        this.loadingMessages = false;
        this.errorText = "";
        this.messagePollTimer = null;
        this.listPollTimer = null;

        this.root = document.createElement("div");
        this.root.className = "floating-chat-root";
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
            if (this.openState) {
                this.close();
            } else {
                const target = this.getActiveConversation() || this.conversations[0];
                if (target) this.openForRequest(target.id, target);
            }
        });

        this.root.append(this.panel, this.bubbleBtn);
        document.body.append(this.root);

        document.addEventListener("keydown", (event) => {
            if (event.key === "Escape" && this.openState) {
                event.preventDefault();
                this.close();
                this.bubbleBtn.focus();
            }
        });
    }

    t(key, params) {
        return this.i18n ? this.i18n.t(key, params) : key;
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
        if (!this.activeRequestId) return this.conversations[0] || null;
        return this.conversations.find((c) => Number(c.id) === Number(this.activeRequestId)) || this.conversations[0] || null;
    }

    sortConversations(items) {
        return [...items]
            .filter((item) => item && item.canChat)
            .sort((a, b) => {
                const aActive = ["ACCEPTED", "SCHEDULED", "IN_PROGRESS"].includes(a.status) ? 1 : 0;
                const bActive = ["ACCEPTED", "SCHEDULED", "IN_PROGRESS"].includes(b.status) ? 1 : 0;
                if (bActive !== aActive) return bActive - aActive;
                const unreadDiff = Number(b.unreadMessages || 0) - Number(a.unreadMessages || 0);
                if (unreadDiff !== 0) return unreadDiff;
                const tsA = a.lastMessageAt ? new Date(a.lastMessageAt).getTime() : new Date(a.requestedAt || 0).getTime();
                const tsB = b.lastMessageAt ? new Date(b.lastMessageAt).getTime() : new Date(b.requestedAt || 0).getTime();
                return tsB - tsA;
            });
    }

    setConversations(items) {
        this.conversations = this.sortConversations(Array.isArray(items) ? items : []);
        if (this.conversations.length === 0) {
            this.close();
            this.root.hidden = true;
            return;
        }
        this.root.hidden = false;
        if (!this.activeRequestId || !this.conversations.some((c) => Number(c.id) === Number(this.activeRequestId))) {
            this.activeRequestId = this.conversations[0].id;
        }
        this.renderBubble();
        if (this.openState) {
            this.renderPanel();
        }
    }

    async refreshConversations() {
        try {
            const paged = this.viewerRole === "TUTOR"
                ? await this.api.listTutorRequests({ bucket: "conversations", page: 0, size: 30 })
                : await this.api.listVetRequests({ bucket: "conversations", page: 0, size: 30 });
            const items = Array.isArray(paged?.items) ? paged.items : [];
            this.setConversations(items);
            this.onUnreadChanged?.(items);
        } catch {
            // Silently wait for next cycle
        }
    }

    startPolling(intervalMs = 15000) {
        this.stopPolling();
        this.refreshConversations();
        this.listPollTimer = window.setInterval(() => {
            if (document.visibilityState === "visible") {
                this.refreshConversations();
            }
        }, intervalMs);
    }

    stopPolling() {
        if (this.listPollTimer) {
            window.clearInterval(this.listPollTimer);
            this.listPollTimer = null;
        }
        this.stopMessagePolling();
    }

    startMessagePolling() {
        this.stopMessagePolling();
        this.messagePollTimer = window.setInterval(async () => {
            if (!this.openState || !this.activeRequestId || document.visibilityState !== "visible") return;
            await this.pollNewMessages();
        }, 5000);
    }

    stopMessagePolling() {
        if (this.messagePollTimer) {
            window.clearInterval(this.messagePollTimer);
            this.messagePollTimer = null;
        }
    }

    async openForRequest(requestId, reqObj = null) {
        if (!requestId) return;
        if (reqObj && reqObj.canChat && !this.conversations.some((c) => Number(c.id) === Number(requestId))) {
            this.conversations = this.sortConversations([reqObj, ...this.conversations]);
        }
        if (this.conversations.length === 0) {
            await this.refreshConversations();
        }
        const match = this.conversations.find((c) => Number(c.id) === Number(requestId)) || this.conversations[0];
        if (!match) return;

        this.root.hidden = false;
        this.activeRequestId = match.id;
        this.openState = true;
        this.errorText = "";
        this.messages = [];
        this.lastMessageId = null;
        this.loadingMessages = true;

        this.panel.hidden = false;
        this.root.classList.add("is-open");
        this.bubbleBtn.setAttribute("aria-expanded", "true");
        this.renderBubble();
        this.renderPanel();

        await this.loadMessagesForActive();
        this.startMessagePolling();

        const inputEl = this.panel.querySelector(".floating-chat-input");
        if (inputEl && !inputEl.disabled) {
            inputEl.focus();
        }
    }

    close() {
        this.openState = false;
        this.stopMessagePolling();
        this.panel.hidden = true;
        this.root.classList.remove("is-open");
        this.bubbleBtn.setAttribute("aria-expanded", "false");
    }

    async loadMessagesForActive() {
        if (!this.activeRequestId) return;
        this.loadingMessages = true;
        this.errorText = "";
        try {
            const page = await this.api.listMessages(this.activeRequestId, { limit: 100 });
            this.messages = Array.isArray(page?.messages) ? page.messages : [];
            this.canSend = Boolean(page?.canSend);
            this.lastMessageId = this.messages.length ? this.messages[this.messages.length - 1].id : null;
            if (page?.unreadCount > 0) {
                await this.api.markMessagesRead(this.activeRequestId).catch(() => {});
                this.conversations = this.conversations.map((c) =>
                    Number(c.id) === Number(this.activeRequestId) ? { ...c, unreadMessages: 0 } : c
                );
                this.onUnreadChanged?.(this.conversations);
            }
        } catch (err) {
            this.errorText = err.message || this.t("care.loadError");
        } finally {
            this.loadingMessages = false;
            this.renderBubble();
            if (this.openState) this.renderPanel();
        }
    }

    async pollNewMessages() {
        if (!this.activeRequestId) return;
        try {
            const page = await this.api.listMessages(this.activeRequestId, { afterId: this.lastMessageId, limit: 50 });
            this.canSend = Boolean(page?.canSend);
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
                    await this.api.markMessagesRead(this.activeRequestId).catch(() => {});
                    this.populateMessagesList();
                }
            }
        } catch {
            // Wait for next poll
        }
    }

    formatDate(iso) {
        if (!iso) return "";
        return this.i18n ? this.i18n.formatDateTime(iso) : new Date(iso).toLocaleString();
    }

    renderBubble() {
        const active = this.getActiveConversation();
        if (!active) return;
        const counterpart = this.getCounterpart(active);
        const totalUnread = this.conversations.reduce((sum, c) => sum + Number(c.unreadMessages || 0), 0);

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

        // Multi-conversation switcher if user has > 1 chat-enabled appointment
        if (this.conversations.length > 1) {
            const switcher = document.createElement("div");
            switcher.className = "floating-chat-switcher";
            switcher.setAttribute("role", "tablist");
            switcher.setAttribute("aria-label", this.t("chat.switchConversationAria"));

            this.conversations.forEach((conv) => {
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

    rerender() {
        if (this.conversations.length > 0) {
            this.renderBubble();
            if (this.openState) this.renderPanel();
        }
    }
}
