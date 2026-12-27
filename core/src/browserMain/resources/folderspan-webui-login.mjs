const name = "folderspan-webui-login";
const entry = "access-key";
const encoder = new TextEncoder();
let channel;

async function transaction(mode, request) {
    const db = await new Promise((resolve, reject) => {
        const open = indexedDB.open(name, 1);
        open.onupgradeneeded = () => open.result.createObjectStore("login");
        open.onsuccess = () => resolve(open.result);
        open.onerror = () => reject(open.error);
    });
    try {
        return await new Promise((resolve, reject) => {
            const tx = db.transaction("login", mode);
            tx.onabort = () => reject(tx.error ?? new Error("Login storage transaction aborted"));
            const result = request(tx.objectStore("login"));
            tx.oncomplete = () => resolve(result.result);
        });
    } finally {
        db.close();
    }
}

// Order logout after pending encryption as well as the database write.
function ordered(action) {
    if (!globalThis.isSecureContext || !/^https?:$/.test(location.protocol)) {
        throw new Error("Remembered login requires a secure browser origin");
    }
    return navigator.locks ? navigator.locks.request(name, action) : action();
}

function parameters(iv) {
    return {name: "AES-GCM", iv, additionalData: encoder.encode(location.origin)};
}

export async function read() {
    return ordered(async () => {
        const record = await transaction("readonly", store => store.get(entry));
        if (!record) return null;
        const cleartext = new Uint8Array(await crypto.subtle.decrypt(parameters(record.iv), record.key, record.ciphertext));
        try {
            return new TextDecoder("utf-8", {fatal: true}).decode(cleartext);
        } finally {
            cleartext.fill(0);
        }
    });
}

export async function save(secret) {
    return ordered(async () => {
        const key = await crypto.subtle.generateKey({name: "AES-GCM", length: 256}, false, ["encrypt", "decrypt"]);
        const iv = crypto.getRandomValues(new Uint8Array(12));
        const bytes = encoder.encode(secret);
        try {
            const ciphertext = await crypto.subtle.encrypt(parameters(iv), key, bytes);
            await transaction("readwrite", store => store.put({key, iv, ciphertext}, entry));
        } finally {
            bytes.fill(0);
        }
    });
}

export async function clear() {
    await ordered(() => transaction("readwrite", store => store.delete(entry)));
    if (globalThis.BroadcastChannel) {
        (channel ??= new BroadcastChannel(name)).postMessage("logout");
    } else {
        localStorage.setItem(name, crypto.randomUUID());
    }
}

export function listenLogout(onLogout) {
    // Frozen pages may miss logout broadcasts. Recheck persisted login on restoration.
    const restore = event => { if (event.persisted) window.location.reload(); };
    const receive = event => {
        if (event.type === "message" ? event.data === "logout" : event.key === name && event.newValue) onLogout();
    };
    const target = globalThis.BroadcastChannel ? (channel ??= new BroadcastChannel(name)) : window;
    const type = target === window ? "storage" : "message";
    target.addEventListener(type, receive);
    window.addEventListener("pageshow", restore);
    return () => {
        target.removeEventListener(type, receive);
        window.removeEventListener("pageshow", restore);
    };
}
