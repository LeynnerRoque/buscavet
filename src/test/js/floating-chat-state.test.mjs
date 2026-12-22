import assert from "node:assert/strict";
import test from "node:test";

// Minimal DOM & browser environment shim exercising the real FloatingChatBubbleView ES module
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
        parentNode: null,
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
            nodes.forEach((n) => {
                if (n && typeof n === "object") n.parentNode = el;
                children.push(n);
            });
        },
        removeChild: (child) => {
            const idx = children.indexOf(child);
            if (idx >= 0) {
                children.splice(idx, 1);
                if (child && typeof child === "object") child.parentNode = null;
            }
        },
        replaceChildren: (...nodes) => {
            children.forEach((c) => { if (c && typeof c === "object") c.parentNode = null; });
            children.length = 0;
            nodes.forEach((n) => {
                if (n && typeof n === "object") n.parentNode = el;
                children.push(n);
            });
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
    const data = new Map(Object.entries(initialByReq).map(([k, v]) => [Number(k), v]));

    return {
        calls,
        data,
        async listMessages(reqId, opts = {}) {
            calls.listMessages.push({ reqId, afterId: opts.afterId ?? null });
            const entry = data.get(Number(reqId));
            if (entry?.errorStatus) {
                const err = new Error(`Erro na requisição (HTTP ${entry.errorStatus}).`);
                err.status = entry.errorStatus;
                throw err;
            }
            return entry || { canSend: true, unreadCount: 0, messages: [] };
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

test("Unmounted by default before auth; historic/completed/pending records NEVER mount floating bubble", async () => {
    activeTimers.clear();
    document.body.replaceChildren();

    const completedWithOldUnread = {
        id: 101,
        tutorAccountId: 10,
        vetAccountId: 20,
        vetName: "Dra. Ana",
        petName: "Thor",
        status: "COMPLETED",
        canChat: true,
        canSendChat: false,
        unreadMessages: 2
    };
    const pendingNotAccepted = {
        id: 102,
        tutorAccountId: 10,
        vetAccountId: 20,
        vetName: "Dra. Ana",
        petName: "Thor",
        status: "PENDING",
        canChat: false,
        canSendChat: false,
        unreadMessages: 0
    };
    const activeRead = {
        id: 103,
        tutorAccountId: 10,
        vetAccountId: 20,
        vetName: "Dra. Ana",
        petName: "Thor",
        status: "ACCEPTED",
        canChat: true,
        canSendChat: true,
        unreadMessages: 0
    };

    const api = createFakeApi({
        101: { summary: completedWithOldUnread, canSend: false, unreadCount: 2, messages: [{ id: 1, senderName: "Dra. Ana", content: "Histórico", mine: false }] },
        103: { summary: activeRead, canSend: true, unreadCount: 0, messages: [] }
    });

    const chat = new FloatingChatBubbleView({ api, i18n: fakeI18n, viewerRole: "TUTOR" });

    // Before auth: unmounted and ignores all calls
    assert.equal(chat.isMounted(), false);
    assert.equal(chat.getState(), CHAT_STATES.HIDDEN);
    chat.setConversations([activeRead]);
    assert.equal(chat.isMounted(), false);

    // After auth as Tutor 10: completed (even with old unread!), pending, and read active conversations stay UNMOUNTED
    chat.setAuthenticatedAccount(10);
    chat.setConversations([completedWithOldUnread, pendingNotAccepted, activeRead]);
    assert.equal(chat.isMounted(), false);
    assert.equal(chat.getState(), CHAT_STATES.HIDDEN);
    assert.equal(activeTimers.size, 0);

    // Explicit open on active appointment mounts panel; close IMMEDIATELY unmounts from DOM
    await chat.openForRequest(103, activeRead);
    assert.equal(chat.isMounted(), true);
    assert.equal(chat.getState(), CHAT_STATES.OPEN);
    assert.equal(activeTimers.size, 1);

    chat.close();
    assert.equal(chat.isMounted(), false);
    assert.equal(chat.getState(), CHAT_STATES.HIDDEN);
    assert.equal(activeTimers.size, 0);
    assert.equal(window.localStorage.store.size, 0);

    chat.destroy();
});

test("Multi-account isolation: Tutor B rejects Tutor A conversations, logout wipes state, stale async responses discarded", async () => {
    activeTimers.clear();
    document.body.replaceChildren();

    const tutorAConv = {
        id: 301,
        tutorAccountId: 10,
        vetAccountId: 20,
        vetName: "Dra. Vet A",
        petName: "Rex",
        status: "ACCEPTED",
        canChat: true,
        canSendChat: true,
        unreadMessages: 3
    };

    let resolveDelayedMessages;
    const delayedApi = {
        async listMessages() {
            return new Promise((resolve) => { resolveDelayedMessages = resolve; });
        },
        async markMessagesRead() { return { markedRead: 0 }; },
        async listTutorRequests() { return { items: [tutorAConv] }; },
        async getRequestDetail() { return { request: tutorAConv }; }
    };

    const chat = new FloatingChatBubbleView({ api: delayedApi, i18n: fakeI18n, viewerRole: "TUTOR" });
    chat.setAuthenticatedAccount(10);

    // Account A initiates open (in-flight message load)
    const openPromise = chat.openForRequest(301, tutorAConv);
    assert.equal(chat.isMounted(), true);

    // Account A logs out -> full wipe + unmount
    chat.resetSession();
    assert.equal(chat.isMounted(), false);
    assert.equal(chat.getState(), CHAT_STATES.HIDDEN);
    assert.equal(chat.conversations.length, 0);

    // Account B (id=99) logs in
    chat.setAuthenticatedAccount(99);

    // Delayed response from Account A arrives AFTER Account B logged in -> MUST be discarded!
    resolveDelayedMessages({
        canSend: true,
        unreadCount: 3,
        messages: [{ id: 999, senderName: "Dra. Vet A", content: "Mensagem secreta de A", mine: false }]
    });
    await openPromise;

    assert.equal(chat.isMounted(), false);
    assert.equal(chat.messages.length, 0);

    // Even if Account A's conversation object is injected into Account B's session -> strictly dropped!
    chat.setConversations([tutorAConv]);
    assert.equal(chat.conversations.length, 0);
    assert.equal(chat.isMounted(), false);

    chat.destroy();
});

test("HTTP 502 error stops polling and shows retry WITHOUT falsely showing read-only closed banner; 403 closes & purges", async () => {
    activeTimers.clear();
    document.body.replaceChildren();

    const activeConv = {
        id: 401,
        tutorAccountId: 10,
        vetAccountId: 20,
        vetName: "Dr. Carlos",
        petName: "Bob",
        status: "ACCEPTED",
        canChat: true,
        canSendChat: true,
        unreadMessages: 0
    };
    const api = createFakeApi({
        401: { summary: activeConv, errorStatus: 502 }
    });

    const chat = new FloatingChatBubbleView({ api, i18n: fakeI18n, viewerRole: "TUTOR" });
    chat.setAuthenticatedAccount(10);
    await chat.openForRequest(401, activeConv);

    assert.equal(chat.hasLoadError, true);
    assert.equal(activeTimers.size, 0);
    assert.equal(chat.panel.querySelector(".floating-chat-readonly"), null);
    assert.notEqual(chat.panel.querySelector(".floating-chat-error-box"), null);

    // Simulate 403 Forbidden -> immediately closes, unmounts, and purges record
    api.data.set(401, { summary: activeConv, errorStatus: 403 });
    await chat.loadMessagesForActive();
    assert.equal(chat.isMounted(), false);
    assert.equal(chat.getState(), CHAT_STATES.HIDDEN);
    assert.equal(chat.conversations.length, 0);

    chat.destroy();
});
