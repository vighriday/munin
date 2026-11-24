import { readFileSync } from "node:fs";
import { IDBFactory } from "fake-indexeddb";
import { beforeEach, describe, expect, test } from "vitest";
import {
    CAPTURE_SOURCE,
    MemoryStore,
    planQuery,
    reelsFromSample,
    SAMPLE_SOURCE,
    searchReels,
    sourceLabel,
    type Reel,
    type SampleFile,
} from "../src/index.ts";

const SAMPLE = JSON.parse(
    readFileSync(new URL("../../../../shared/sample-memory.json", import.meta.url), "utf8"),
) as SampleFile;
const base = reelsFromSample(SAMPLE, Date.UTC(2026, 10, 22, 12))[0]!;

describe("changing one reel", () => {
    let factory: IDBFactory;
    const open = (): Promise<MemoryStore> => MemoryStore.open({ indexedDB: factory, name: "test" });

    beforeEach(() => {
        factory = new IDBFactory();
    });

    test("creates a reel that isn't stored", async () => {
        const store = await open();
        const saved = await store.updateReel(base.id, (latest) => {
            expect(latest).toBeNull();
            return base;
        });
        expect(saved).toEqual(base);
        expect(store.reel(base.id)).toEqual(base);
        store.close();
        const reopened = await open();
        expect(reopened.reel(base.id)).toEqual(base);
        reopened.close();
    });

    test("changes the stored copy, not a stale one in memory", async () => {
        const stale = await open();
        await stale.putReels([base]);
        const other = await open();
        await other.updateReel(base.id, (latest) => (latest === null ? null : { ...latest, dwellSeconds: 99 }));
        expect(stale.reel(base.id)?.dwellSeconds).toBe(base.dwellSeconds);
        const merged = await stale.updateReel(base.id, (latest) =>
            latest === null ? null : { ...latest, ai: { readAt: 7 } },
        );
        expect(merged?.dwellSeconds).toBe(99);
        expect(merged?.ai.readAt).toBe(7);
        stale.close();
        other.close();
    });

    test("deletes the reel when the change returns null", async () => {
        const store = await open();
        await store.putReels([base]);
        expect(await store.updateReel(base.id, () => null)).toBeNull();
        expect(store.reel(base.id)).toBeNull();
        store.close();
        const reopened = await open();
        expect(reopened.reel(base.id)).toBeNull();
        reopened.close();
    });

    test("does nothing for a reel that was deleted while the change was on its way", async () => {
        const store = await open();
        const result = await store.updateReel("gone", (latest) =>
            latest === null ? null : { ...latest, saved: true },
        );
        expect(result).toBeNull();
        expect(store.reels).toEqual([]);
        store.close();
    });

    test("leaves the record alone when the change returns what it was given", async () => {
        const store = await open();
        await store.putReels([base]);
        const same = await store.updateReel(base.id, (latest) => latest);
        expect(same).toEqual(base);
        store.close();
    });

    test("refuses to move a reel to another id", async () => {
        const store = await open();
        await store.putReels([base]);
        await expect(store.updateReel(base.id, (latest) => ({ ...latest!, id: "other" }))).rejects.toThrow(RangeError);
        store.close();
    });

    test("runs concurrent changes one at a time, so none is lost", async () => {
        const store = await open();
        await store.putReels([{ ...base, dwellSeconds: 0 }]);
        await Promise.all(
            Array.from({ length: 20 }, () =>
                store.updateReel(base.id, (latest) =>
                    latest === null ? null : { ...latest, dwellSeconds: latest.dwellSeconds + 1 },
                ),
            ),
        );
        expect(store.reel(base.id)?.dwellSeconds).toBe(20);
        store.close();
    });

    test("carries on after a change that fails", async () => {
        const store = await open();
        await store.putReels([base]);
        await expect(
            store.updateReel(base.id, () => {
                throw new Error("no");
            }),
        ).rejects.toThrow("no");
        const after = await store.updateReel(base.id, (latest) =>
            latest === null ? null : { ...latest, saved: true },
        );
        expect(after?.saved).toBe(true);
        store.close();
    });

    test("uses the browser's lock across contexts when there is one", async () => {
        const store = await open();
        const names: string[] = [];
        const original = Object.getOwnPropertyDescriptor(globalThis, "navigator");
        Object.defineProperty(globalThis, "navigator", {
            configurable: true,
            value: {
                locks: {
                    request: (name: string, work: () => Promise<unknown>) => {
                        names.push(name);
                        return work();
                    },
                },
            },
        });
        try {
            await store.updateReel(base.id, () => base);
        } finally {
            if (original === undefined) delete (globalThis as { navigator?: unknown }).navigator;
            else Object.defineProperty(globalThis, "navigator", original);
        }
        expect(names).toEqual(["munin-reels:test"]);
        store.close();
    });

    test("a record that can't be decrypted is left in place", async () => {
        const first = await open();
        await first.putReels([base]);
        first.close();
        // A database with this record but another key: open the raw store and swap the key out.
        const raw = await new Promise<IDBDatabase>((resolve, reject) => {
            const request = factory.open("test", 1);
            request.onsuccess = () => {
                resolve(request.result);
            };
            request.onerror = () => {
                reject(new Error("could not open"));
            };
        });
        const key = await crypto.subtle.generateKey({ name: "AES-GCM", length: 256 }, false, ["encrypt", "decrypt"]);
        await new Promise<void>((resolve, reject) => {
            const transaction = raw.transaction("vault", "readwrite");
            transaction.objectStore("vault").put({ id: "main", key });
            transaction.oncomplete = () => {
                resolve();
            };
            transaction.onerror = () => {
                reject(new Error("could not write"));
            };
        });
        raw.close();
        const store = await open();
        expect(store.unreadableCount).toBe(1);
        let called = false;
        const result = await store.updateReel(base.id, () => {
            called = true;
            return null;
        });
        expect(called).toBe(false);
        expect(result).toBeNull();
        store.close();
    });
});

describe("a writer", () => {
    test("changes a reel without loading the memory, and an open store picks it up", async () => {
        const factory = new IDBFactory();
        const store = await MemoryStore.open({ indexedDB: factory, name: "test" });
        await store.putReels([base]);
        const writer = await MemoryStore.openWriter({ indexedDB: factory, name: "test" });
        const changed = await writer.updateReel(base.id, (latest) =>
            latest === null ? null : { ...latest, dwellSeconds: 321 },
        );
        expect(changed?.caption).toBe(base.caption);
        expect(store.reel(base.id)?.dwellSeconds).toBe(base.dwellSeconds);
        await store.refreshReel(base.id);
        expect(store.reel(base.id)?.dwellSeconds).toBe(321);
        await writer.updateReel(base.id, () => null);
        await store.refreshReel(base.id);
        expect(store.reel(base.id)).toBeNull();
        writer.close();
        store.close();
    });
});

describe("source labels", () => {
    test.each([
        [SAMPLE_SOURCE, "Sample"],
        [CAPTURE_SOURCE.youtube, "YouTube Shorts"],
        [CAPTURE_SOURCE.instagram, "Instagram Reels"],
        ["PHONE_IMPORT", "Captured"],
    ])("%s reads as %s", (source, label) => {
        expect(sourceLabel(source)).toBe(label);
    });
});

describe("search", () => {
    test("finds a reel by its music line", () => {
        const withMusic: Reel = { ...base, id: "yt:withmusic1", music: "Kesariya by Arijit Singh" };
        const hits = searchReels([withMusic, base], planQuery("kesariya"), base.watchedAt);
        expect(hits.map((hit) => hit.reel.id)).toEqual(["yt:withmusic1"]);
    });
});
