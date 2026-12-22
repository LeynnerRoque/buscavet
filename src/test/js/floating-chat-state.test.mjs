import assert from "node:assert/strict";
import test from "node:test";

// Minimal DOM & browser environment shim so we can exercise the real FloatingChatBubbleView ES module in Node
function createMockElement(tagName) {
    const attrs = new Map();
    const classes = new Set();
    const listeners = new Map();
    const children = [];

    const el = {
        tagName: String(tagName || "div").toUpperCase(),
        id: "",
        type: "",
        value: "",
        hidden: false,
        disabled: false,
        title: "",
        textContent: "",
        scrollTop: 0,
        scrollHeight: 0,
        dataset: {},
        children,
        classList: {
            add: (...c) => c.forEach((x) => classes.add(x)),
            remove: (...c) => c.forEach((x) => classes.delete(x)),
            toggle: (c, force) => (force === undefined ? (classes.has(c) ? classes.delete(c) : classes.add(c)) : (force ? classes.add(c) : classes.delete(c))),
            contains: (c) => classes.has(c)
        },
        setAttribute: (k, v) => attrs.set(k, String(v)),
        getAttribute: (k) => attrs.get(k) ?? null,
        addEventListener: (type, fn) => {
            if (!listeners.has(type)) listeners.set(type, new Set());
            listeners.get(type).add(fn);
        },
        removeEventListener: (type, fn) => listeners.get(type)?.delete(fn),
        dispatchEvent: (event) => {
            listeners.get(event.type)?.forEach((fn) => fn(event));
        },
        append: (...nodes) => {
            nodes.forEach((n) => children.push(n));
        },
        replaceChildren: (...nodes) => {
            children.length = 0;
            nodes.forEach((n) => children.push(n));
        },
        focus: () => {},
        querySelector: (selector) => {
            const match = (node) => {
                if (!node || typeof node !== "object") return null;
                if (selector.startsWith("#") && node.id === selector.slice(1)) return node;
                if (selector.startsWith(".") && node.className && node.className.split(/\s+/).includes(selector.slice(1))) return node;
                for (const c of node.children || []) {
                    const found = match(c);
                    if (found) return found;
                }
                return null;
            };
            return match(el);
        }
    };
    Object.defineProperty(el, "className", {
        get: () => [...classes].join(" "),
        set: (val) => {
            classes.clear();
            String(val || "").split(/\s+/).filter(Boolean).forEach((x) => classes.add(x));
        }
    });
    return el;
}

const activeTimers = new Map();
let nextTimerId = 1;
const docListeners = new Map();
const winListeners = new Map();

globalThis.Node = class {};
globalThis.document = {
    visibilityState: "visible",
    body: createMockElement("body"),
    createElement: (tag) => createMockElement(tag),
    createElementNS: (_ns, tag) => createMockElement(tag),
    createTextNode: (text) => ({ nodeType: 3, textContent: String(text) }),
    addEventListener: (type, fn) => {
        if (!docListeners.has(type)) docListeners.set(type, new Set());
        docListeners.get(type).add(fn);
    },
    removeEventListener: (type, fn) => docListeners.get(type)?.delete(fn)
};
globalThis.window = {
    setInterval: (fn, ms) => {
        const id = nextTimerId++;
        activeTimers.set(id, { fn, ms });
        return id;
    },
    clearInterval: (id) => activeTimers.delete(id),
    addEventListener: (type, fn) => {
        if (!winListeners.has(type)) winListeners.set(type, new Set());
        winListeners.get(type).add(fn);
    },
    removeEventListener: (type, fn) => winListeners.get(type)?.delete(fn),
    localStorage: {
        store: new Map(),
        setItem(k, v) { this.store.set(k, v); },
        getItem(k) { return this.store.get(k) ?? null; }
    },
    sessionStorage: {
        store: new Map(),
        setItem(k, v) { this.store.set(k, v); },
        getItem(k) { return this.store.get(k) ?? null; }
    }
};

const { FloatingChatBubbleView, CHAT_STATES } = await import(
    "../../main/resources/META-INF/resources/js/ui/FloatingChatBubbleView.js"
);

function createFakeApi(initialByReq = {}) {
    const calls = { listMessages: [], markRead: [], listConversations: 0 };
    const abortedSignals = [];
    const data = new Map(Object.entries(initialByReq).map(([k, v]) => [Number(k), v]));

    return {
        calls,
        abortedSignals,
        async listMessages(reqId, opts = {}) {
            if (opts.signal) {
                opts.signal.addEventListener("abort", () => abortedSignals.push(reqId));
            }
            calls.listMessages.push({ reqId, afterId: opts.afterId ?? null });
            const entry = data.get(Number(reqId)) || { canSend: true, unreadCount: 0, messages: [] };
            return entry;
        },
        async markMessagesRead(reqId) {
            calls.markRead.push(Number(reqId));
            const entry = data.get(Number(reqId));
            if (entry) entry.unreadCount = 0;
            return { markedRead: 1 };
        },
        async listTutorRequests() {
            calls.listConversations += 1;
            return { items: [...data.values()].map((e) => e.summary).filter(Boolean) };
        },
        async listVetRequests() {
            calls.listConversations += 1;
            return { items: [...data.values()].map((e) => e.summary).filter(Boolean) };
        },
        async getRequestDetail(reqId) {
            const entry = data.get(Number(reqId));
            return { request: entry?.summary };
        }
    };
}

const fakeI18n = {
    t: (k) => k,
    formatDateTime: (iso) => String(iso || "")
};

test("Contextual chat lifecycle: hidden on boot, historic conversations stay hidden, opens on action, minimizes & closes cleanly without persistence", async () => {
    activeTimers.clear();
    window.localStorage.store.clear();
    window.sessionStorage.store.clear();

    const historicSummary = {
        id: 101,
        vetName: "Dra. Ana",
        vetPhotoUrl: "/api/media/avatar/vet/1",
        vetAverageRating: 4.9,
        vetReviewCount: 10,
        petName: "Thor",
        status: "ACCEPTED",
        canChat: true,
        unreadMessages: 0
    };
    const api = createFakeApi({
        101: {
            summary: historicSummary,
            canSend: true,
            unreadCount: 0,
            messages: [
                { id: 1, senderName: "Dra. Ana", content: "Oi!", mine: false, readByRecipient: true, createdAt: "2026-12-22T10:00:00Z" }
            ]
        }
    });

    const chat = new FloatingChatBubbleView({ api, i18n: fakeI18n, viewerRole: "TUTOR" });

    // 1. Page load -> HIDDEN, no timers
    assert.equal(chat.getState(), CHAT_STATES.HIDDEN);
    assert.equal(chat.root.hidden, true);
    assert.equal(chat.panel.hidden, true);
    assert.equal(activeTimers.size, 0);

    // 2. Existing historic conversation with 0 unread -> stays HIDDEN!
    chat.setConversations([historicSummary]);
    assert.equal(chat.getState(), CHAT_STATES.HIDDEN);
    assert.equal(chat.root.hidden, true);
    assert.equal(activeTimers.size, 0);

    // 3. Opening appointment details makes chat AVAILABLE without popping up the bubble
    chat.markContextualAvailable(historicSummary);
    assert.equal(chat.getState(), CHAT_STATES.AVAILABLE);
    assert.equal(chat.root.hidden, true);
    assert.equal(activeTimers.size, 0);

    // 4. Explicit user click ("Abrir conversa") -> OPEN + starts 1 message polling timer
    await chat.openForRequest(101, historicSummary);
    assert.equal(chat.getState(), CHAT_STATES.OPEN);
    assert.equal(chat.root.hidden, false);
    assert.equal(chat.panel.hidden, false);
    assert.equal(chat.messages.length, 1);
    assert.equal(activeTimers.size, 1);

    // 5. Minimize -> MINIMIZED, panel hidden, bubble stays visible, intensive polling STOPPED
    chat.minimize();
    assert.equal(chat.getState(), CHAT_STATES.MINIMIZED);
    assert.equal(chat.root.hidden, false);
    assert.equal(chat.panel.hidden, true);
    assert.equal(activeTimers.size, 0);

    // 6. Close -> HIDDEN (no unread left), zero polling, nothing persisted in storage
    chat.close();
    assert.equal(chat.getState(), CHAT_STATES.HIDDEN);
    assert.equal(chat.root.hidden, true);
    assert.equal(chat.panel.hidden, true);
    assert.equal(activeTimers.size, 0);
    assert.equal(window.localStorage.store.size, 0);
    assert.equal(window.sessionStorage.store.size, 0);

    chat.destroy();
});

test("Unread message notification shows floating bubble, opening marks only that appointment read, and switching cancels previous poll", async () => {
    activeTimers.clear();

    const conv1 = {
        id: 201,
        tutorName: "Lucas",
        tutorPhotoUrl: "/api/media/avatar/tutor/2",
        tutorAverageRating: 5.0,
        tutorReviewCount: 3,
        petName: "Mel",
        status: "ACCEPTED",
        canChat: true,
        unreadMessages: 2
    };
    const conv2 = {
        id: 202,
        tutorName: "Marina",
        tutorPhotoUrl: "/api/media/avatar/tutor/3",
        tutorAverageRating: 4.8,
        tutorReviewCount: 5,
        petName: "Bob",
        status: "ACCEPTED",
        canChat: true,
        unreadMessages: 1
    };

    const api = createFakeApi({
        201: { summary: conv1, canSend: true, unreadCount: 2, messages: [{ id: 10, senderName: "Lucas", content: "Chegando!", mine: false, createdAt: "2026-12-22T12:00:00Z" }] },
        202: { summary: conv2, canSend: true, unreadCount: 1, messages: [{ id: 20, senderName: "Marina", content: "Boa tarde!", mine: false, createdAt: "2026-12-22T12:05:00Z" }] }
    });

    const markedReadIds = [];
    const chat = new FloatingChatBubbleView({
        api,
        i18n: fakeI18n,
        viewerRole: "VETERINARIAN",
        onMarkedRead: (id) => markedReadIds.push(id)
    });

    // 1. Receiving unread CHAT_MESSAGE notification triggers UNREAD floating bubble
    await chat.syncFromUnreadNotifications([
        { id: 1, type: "CHAT_MESSAGE", referenceRequestId: 201, read: false },
        { id: 2, type: "CHAT_MESSAGE", referenceRequestId: 202, read: false }
    ]);
    assert.equal(chat.getState(), CHAT_STATES.UNREAD);
    assert.equal(chat.root.hidden, false);
    assert.equal(chat.panel.hidden, true);
    assert.equal(chat.getTotalUnreadCount(), 3);

    // 2. Opening conv 201 marks ONLY 201 as read; conv 202 stays unread
    await chat.openForRequest(201);
    assert.equal(chat.getState(), CHAT_STATES.OPEN);
    assert.deepEqual(api.calls.markRead, [201]);
    assert.deepEqual(markedReadIds, [201]);
    assert.equal(chat.getTotalUnreadCount(), 1);
    assert.equal(activeTimers.size, 1);

    // 3. Closing while conv 202 still has 1 unread transitions back to UNREAD targeting 202 (NOT hidden!)
    chat.close();
    assert.equal(chat.getState(), CHAT_STATES.UNREAD);
    assert.equal(chat.root.hidden, false);
    assert.equal(chat.activeRequestId, 202);
    assert.equal(activeTimers.size, 0);

    // 4. Opening conv 202 marks 202 read, and then closing transitions cleanly to HIDDEN
    await chat.openForRequest(202);
    assert.equal(chat.getTotalUnreadCount(), 0);
    assert.equal(activeTimers.size, 1);

    chat.close();
    assert.equal(chat.getState(), CHAT_STATES.HIDDEN);
    assert.equal(chat.root.hidden, true);
    assert.equal(activeTimers.size, 0);

    chat.destroy();
});
