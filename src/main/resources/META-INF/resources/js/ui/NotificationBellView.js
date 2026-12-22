import { FocusTrap } from "./FocusTrap.js";

export class NotificationBellView {
    constructor({ button, badge, drawer, backdrop, listEl, markAllBtn, closeBtn, api, i18n, onSelectRequest, onSelectNotification, onNotificationsUpdated, onBeforeOpen }) {
        this.button = button;
        this.badge = badge;
        this.drawer = drawer;
        this.backdrop = backdrop;
        this.listEl = listEl;
        this.markAllBtn = markAllBtn;
        this.closeBtn = closeBtn;
        this.api = api;
        this.i18n = i18n;
        this.onSelectRequest = onSelectRequest;
        this.onSelectNotification = onSelectNotification;
        this.onNotificationsUpdated = onNotificationsUpdated;
        this.onBeforeOpen = onBeforeOpen;
        this.items = [];
        this.unreadCount = 0;
        this.pollTimer = null;
        this.inFlight = false;
        this.sessionEpoch = 0;
        this.sessionAccountId = null;
        this.boundPageHide = () => this.resetSession();
        window.addEventListener("pagehide", this.boundPageHide);

        this.focusTrap = drawer ? new FocusTrap(drawer, { onEscape: () => this.close() }) : null;

        this.button?.addEventListener("click", () => {
            if (this.isOpen()) this.close();
            else this.open();
        });
        this.closeBtn?.addEventListener("click", () => this.close());
        this.backdrop?.addEventListener("click", () => this.close());
        this.markAllBtn?.addEventListener("click", async () => {
            try {
                await this.api.markAllNotificationsRead();
                await this.refresh();
            } catch {
                // Keep UI resilient
            }
        });
    }

    t(key, params) {
        return this.i18n ? this.i18n.t(key, params) : key;
    }

    isOpen() {
        return Boolean(this.drawer?.classList.contains("is-open"));
    }

    open() {
        if (!this.drawer) return;
        this.onBeforeOpen?.();
        this.drawer.classList.add("is-open");
        this.drawer.setAttribute("aria-hidden", "false");
        this.backdrop?.classList.add("is-open");
        this.button?.setAttribute("aria-expanded", "true");
        this.focusTrap?.activate(this.button);
        this.refresh();
    }

    close({ restoreFocus = true } = {}) {
        if (!this.drawer) return;
        this.drawer.classList.remove("is-open");
        this.drawer.setAttribute("aria-hidden", "true");
        this.backdrop?.classList.remove("is-open");
        this.button?.setAttribute("aria-expanded", "false");
        this.focusTrap?.deactivate({ restoreFocus });
    }

    startPolling(intervalMs = 15000) {
        this.stopPolling();
        this.refresh();
        this.pollTimer = window.setInterval(() => {
            if (document.visibilityState === "visible") {
                this.refresh();
            }
        }, intervalMs);
    }

    stopPolling() {
        if (this.pollTimer) {
            window.clearInterval(this.pollTimer);
            this.pollTimer = null;
        }
    }

    setAuthenticatedAccount(accountId) {
        const parsed = accountId != null && Number.isFinite(Number(accountId)) ? Number(accountId) : null;
        if (this.sessionAccountId !== parsed) {
            this.resetSession();
            this.sessionAccountId = parsed;
        }
    }

    resetSession() {
        this.sessionEpoch += 1;
        this.sessionAccountId = null;
        this.stopPolling();
        this.items = [];
        this.unreadCount = 0;
        this.renderBadge();
        this.listEl?.replaceChildren();
        this.close({ restoreFocus: false });
    }

    async refresh() {
        if (this.inFlight || this.sessionAccountId == null) return;
        const epoch = this.sessionEpoch;
        const accountId = this.sessionAccountId;
        this.inFlight = true;
        try {
            const data = await this.api.listNotifications({ page: 0, size: 25 });
            if (this.sessionEpoch !== epoch || this.sessionAccountId !== accountId) return;
            this.items = Array.isArray(data?.items) ? data.items : [];
            this.unreadCount = Number(data?.unreadCount || 0);
            this.renderBadge();
            if (this.isOpen()) {
                this.renderList();
            }
            this.onNotificationsUpdated?.(this.items, this.unreadCount);
        } catch (err) {
            if (err?.status === 401) {
                this.resetSession();
            }
        } finally {
            this.inFlight = false;
        }
    }

    renderBadge() {
        if (!this.badge) return;
        if (this.unreadCount > 0) {
            this.badge.textContent = this.unreadCount > 99 ? "99+" : String(this.unreadCount);
            this.badge.hidden = false;
        } else {
            this.badge.textContent = "0";
            this.badge.hidden = true;
        }
    }

    renderList() {
        if (!this.listEl) return;
        this.listEl.replaceChildren();
        if (this.items.length === 0) {
            const empty = document.createElement("p");
            empty.className = "map-caption";
            empty.textContent = this.t("notifications.empty");
            this.listEl.append(empty);
            return;
        }

        this.items.forEach((n) => {
            const card = document.createElement("button");
            card.type = "button";
            card.className = `notification-item${n.read ? "" : " is-unread"}`;

            const top = document.createElement("div");
            top.className = "notification-item-top";
            const title = document.createElement("strong");
            title.textContent = n.title || this.t("notifications.defaultTitle");
            const time = document.createElement("span");
            time.className = "notification-time";
            time.textContent = this.i18n ? this.i18n.formatDateTime(n.createdAt) : new Date(n.createdAt).toLocaleString();
            top.append(title, time);

            const body = document.createElement("p");
            body.className = "notification-body";
            body.textContent = n.message || "";

            card.append(top, body);
            card.addEventListener("click", async () => {
                if (!n.read) {
                    await this.api.markNotificationRead(n.id).catch(() => {});
                    await this.refresh();
                }
                if (n.referenceRequestId) {
                    this.close({ restoreFocus: false });
                    if (this.onSelectNotification) {
                        this.onSelectNotification(n);
                    } else {
                        this.onSelectRequest?.(n.referenceRequestId);
                    }
                }
            });

            this.listEl.append(card);
        });
    }
}
