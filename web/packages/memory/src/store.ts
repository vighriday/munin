// The encrypted store. Every record in IndexedDB is AES-256-GCM ciphertext. The key is a non-extractable WebCrypto key:
// the browser can use it but page script can never read its bytes, so a copy of the database alone reveals nothing.

import type { AiEvent, ServiceRequest } from "@munin/ai";
import type { Reel } from "./types.ts";

const DATABASE_VERSION = 1;
const DEFAULT_DATABASE = "munin-memory";
const KEY_STORE = "vault";
const KEY_ID = "main";
const IV_BYTES = 12;
const MAX_EVENTS = 2000;
const MAX_SERVICE_ROWS = 500;

type RecordStore = "reels" | "events" | "services" | "settings";
const RECORD_STORES: readonly RecordStore[] = ["reels", "events", "services", "settings"];

/** A stored record of a request to a service other than the AI endpoint. */
export interface ServiceRow extends ServiceRequest {
    readonly id: string;
}

interface SealedRecord {
    readonly id: string;
    readonly iv: Uint8Array<ArrayBuffer>;
    readonly data: ArrayBuffer;
}

export interface MemoryStoreOptions {
    readonly name?: string;
    readonly indexedDB?: IDBFactory;
    readonly subtle?: SubtleCrypto;
}

/** The store can't be opened, usually because the browser blocks storage for this page. */
export class StoreUnavailableError extends Error {
    override readonly name = "StoreUnavailableError";
}

function promised<T>(request: IDBRequest<T>): Promise<T> {
    return new Promise((resolve, reject) => {
        request.onsuccess = () => {
            resolve(request.result);
        };
        request.onerror = () => {
            reject(request.error ?? new Error("IndexedDB request failed"));
        };
    });
}

function committed(transaction: IDBTransaction): Promise<void> {
    return new Promise((resolve, reject) => {
        transaction.oncomplete = () => {
            resolve();
        };
        transaction.onabort = () => {
            reject(transaction.error ?? new Error("IndexedDB transaction aborted"));
        };
        transaction.onerror = () => {
            reject(transaction.error ?? new Error("IndexedDB transaction failed"));
        };
    });
}

function openDatabase(factory: IDBFactory, name: string): Promise<IDBDatabase> {
    const request = factory.open(name, DATABASE_VERSION);
    request.onupgradeneeded = () => {
        const db = request.result;
        for (const store of [KEY_STORE, ...RECORD_STORES]) {
            if (!db.objectStoreNames.contains(store)) db.createObjectStore(store, { keyPath: "id" });
        }
    };
    return promised(request);
}

// Binds a ciphertext to its place, so a record can't be moved onto another id or into another store.
function additionalData(store: RecordStore, id: string): Uint8Array<ArrayBuffer> {
    return new TextEncoder().encode(`munin:${store}:${id}`);
}

export class MemoryStore {
    private readonly db: IDBDatabase;
    private readonly key: CryptoKey;
    private readonly subtle: SubtleCrypto;
    private readonly factory: IDBFactory;
    private readonly databaseName: string;
    private readonly reelMap = new Map<string, Reel>();
    private readonly settingMap = new Map<string, unknown>();
    private eventList: AiEvent[] = [];
    private serviceList: ServiceRow[] = [];
    private unreadable = 0;

    private constructor(db: IDBDatabase, key: CryptoKey, subtle: SubtleCrypto, factory: IDBFactory, name: string) {
        this.db = db;
        this.key = key;
        this.subtle = subtle;
        this.factory = factory;
        this.databaseName = name;
    }

    /** Opens the store, creating its key on first use, and decrypts everything into memory. */
    static async open(options: MemoryStoreOptions = {}): Promise<MemoryStore> {
        const factory = options.indexedDB ?? globalThis.indexedDB;
        const subtle = options.subtle ?? globalThis.crypto.subtle;
        const name = options.name ?? DEFAULT_DATABASE;
        let db: IDBDatabase;
        let key: CryptoKey;
        try {
            db = await openDatabase(factory, name);
            // Another tab erasing the store must not be blocked by this connection.
            const connection = db;
            db.onversionchange = () => {
                connection.close();
            };
            key = await loadOrCreateKey(db, subtle);
        } catch (error) {
            throw new StoreUnavailableError(error instanceof Error ? error.message : "storage is not available");
        }
        const store = new MemoryStore(db, key, subtle, factory, name);
        await store.loadAll();
        return store;
    }

    private async loadAll(): Promise<void> {
        for (const record of await this.readAll("reels")) {
            const reel = await this.unseal<Reel>("reels", record);
            if (reel !== null) this.reelMap.set(reel.id, reel);
        }
        const events: AiEvent[] = [];
        for (const record of await this.readAll("events")) {
            const event = await this.unseal<AiEvent>("events", record);
            if (event !== null) events.push(event);
        }
        this.eventList = events.sort((a, b) => a.at - b.at);
        const services: ServiceRow[] = [];
        for (const record of await this.readAll("services")) {
            const row = await this.unseal<ServiceRow>("services", record);
            if (row !== null) services.push(row);
        }
        this.serviceList = services.sort((a, b) => a.at - b.at);
        for (const record of await this.readAll("settings")) {
            const setting = await this.unseal<{ value: unknown }>("settings", record);
            if (setting !== null) this.settingMap.set(record.id, setting.value);
        }
    }

    private async readAll(store: RecordStore): Promise<SealedRecord[]> {
        const transaction = this.db.transaction(store, "readonly");
        return promised(transaction.objectStore(store).getAll() as IDBRequest<SealedRecord[]>);
    }

    /** How many records could not be decrypted. They are left in place and reported, not silently dropped. */
    get unreadableCount(): number {
        return this.unreadable;
    }

    /** Every reel, most recently watched first. */
    get reels(): readonly Reel[] {
        return [...this.reelMap.values()].sort((a, b) => b.watchedAt - a.watchedAt);
    }

    reel(id: string): Reel | null {
        return this.reelMap.get(id) ?? null;
    }

    /** Adds reels or replaces the ones with the same id. */
    async putReels(reels: readonly Reel[]): Promise<void> {
        const sealed = await Promise.all(reels.map((reel) => this.seal("reels", reel.id, reel)));
        const transaction = this.db.transaction("reels", "readwrite");
        const objectStore = transaction.objectStore("reels");
        for (const record of sealed) objectStore.put(record);
        await committed(transaction);
        for (const reel of reels) this.reelMap.set(reel.id, reel);
    }

    /** Deletes reels by id. */
    async deleteReels(ids: readonly string[]): Promise<void> {
        const transaction = this.db.transaction("reels", "readwrite");
        const objectStore = transaction.objectStore("reels");
        for (const id of ids) objectStore.delete(id);
        await committed(transaction);
        for (const id of ids) this.reelMap.delete(id);
    }

    /** The ledger, oldest first. */
    get events(): readonly AiEvent[] {
        return this.eventList;
    }

    /** Stores a ledger row, replacing the row with the same id, and keeps the newest {@link MAX_EVENTS}. */
    async appendEvent(event: AiEvent): Promise<void> {
        const record = await this.seal("events", event.id, event);
        const existing = this.eventList.findIndex((row) => row.id === event.id);
        if (existing >= 0) {
            const transaction = this.db.transaction("events", "readwrite");
            transaction.objectStore("events").put(record);
            await committed(transaction);
            this.eventList = this.eventList.map((row) => (row.id === event.id ? event : row));
            return;
        }
        const overflow = Math.max(0, this.eventList.length + 1 - MAX_EVENTS);
        const dropped = this.eventList.slice(0, overflow);
        const transaction = this.db.transaction("events", "readwrite");
        const objectStore = transaction.objectStore("events");
        objectStore.put(record);
        for (const old of dropped) objectStore.delete(old.id);
        await committed(transaction);
        this.eventList = [...this.eventList.slice(overflow), event];
    }

    /** Requests to other services, oldest first. */
    get services(): readonly ServiceRow[] {
        return this.serviceList;
    }

    /** Records a request to another service, keeping the newest {@link MAX_SERVICE_ROWS}. */
    async appendService(request: ServiceRequest): Promise<void> {
        const row: ServiceRow = { ...request, id: crypto.randomUUID() };
        const record = await this.seal("services", row.id, row);
        const overflow = Math.max(0, this.serviceList.length + 1 - MAX_SERVICE_ROWS);
        const dropped = this.serviceList.slice(0, overflow);
        const transaction = this.db.transaction("services", "readwrite");
        const objectStore = transaction.objectStore("services");
        objectStore.put(record);
        for (const old of dropped) objectStore.delete(old.id);
        await committed(transaction);
        this.serviceList = [...this.serviceList.slice(overflow), row];
    }

    /** Clears the ledger. */
    async clearEvents(): Promise<void> {
        const transaction = this.db.transaction(["events", "services"], "readwrite");
        transaction.objectStore("events").clear();
        transaction.objectStore("services").clear();
        await committed(transaction);
        this.eventList = [];
        this.serviceList = [];
    }

    setting(key: string): unknown {
        return this.settingMap.get(key);
    }

    async setSetting(key: string, value: unknown): Promise<void> {
        const record = await this.seal("settings", key, { value });
        const transaction = this.db.transaction("settings", "readwrite");
        transaction.objectStore("settings").put(record);
        await committed(transaction);
        this.settingMap.set(key, value);
    }

    /** Deletes the whole database, key included. The store can't be used afterwards. */
    async eraseEverything(): Promise<void> {
        this.db.close();
        await promised(this.factory.deleteDatabase(this.databaseName));
        this.reelMap.clear();
        this.settingMap.clear();
        this.eventList = [];
        this.serviceList = [];
    }

    /** Closes the connection. */
    close(): void {
        this.db.close();
    }

    private async seal(store: RecordStore, id: string, value: unknown): Promise<SealedRecord> {
        const iv = crypto.getRandomValues(new Uint8Array(IV_BYTES));
        const plain = new TextEncoder().encode(JSON.stringify(value));
        const data = await this.subtle.encrypt(
            { name: "AES-GCM", iv, additionalData: additionalData(store, id) },
            this.key,
            plain,
        );
        return { id, iv, data };
    }

    private async unseal<T>(store: RecordStore, record: SealedRecord): Promise<T | null> {
        try {
            const plain = await this.subtle.decrypt(
                { name: "AES-GCM", iv: record.iv, additionalData: additionalData(store, record.id) },
                this.key,
                record.data,
            );
            return JSON.parse(new TextDecoder().decode(plain)) as T;
        } catch {
            this.unreadable++;
            return null;
        }
    }
}

async function loadOrCreateKey(db: IDBDatabase, subtle: SubtleCrypto): Promise<CryptoKey> {
    const read = db.transaction(KEY_STORE, "readonly");
    const existing = (await promised(read.objectStore(KEY_STORE).get(KEY_ID))) as { key: CryptoKey } | undefined;
    if (existing !== undefined) return existing.key;
    const key = await subtle.generateKey({ name: "AES-GCM", length: 256 }, false, ["encrypt", "decrypt"]);
    const write = db.transaction(KEY_STORE, "readwrite");
    // `add` fails if another tab created a key meanwhile; that tab's key is the one to use.
    const added = write.objectStore(KEY_STORE).add({ id: KEY_ID, key });
    added.onerror = (event) => {
        event.preventDefault();
    };
    await committed(write).catch(() => undefined);
    const confirm = db.transaction(KEY_STORE, "readonly");
    const stored = (await promised(confirm.objectStore(KEY_STORE).get(KEY_ID))) as { key: CryptoKey } | undefined;
    if (stored === undefined) throw new Error("could not store the encryption key");
    return stored.key;
}
