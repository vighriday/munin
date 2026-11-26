import { afterEach, beforeEach, describe, expect, test, vi } from "vitest";
import { CaptureClient } from "../src/panel/capture-client.ts";
import { SETTINGS_KEY, type CaptureSettings } from "../src/settings.ts";

type StorageListener = (changes: Record<string, { newValue?: unknown }>, area: string) => void;

function fakeChrome(granted = true) {
    const local = new Map<string, unknown>();
    const session = new Map<string, unknown>();
    const listeners: StorageListener[] = [];
    const activated: (() => void)[] = [];
    const request = vi.fn(() => Promise.resolve(granted));
    const remove = vi.fn(() => Promise.resolve(true));
    const area = (name: "local" | "session", map: Map<string, unknown>) => ({
        get: (key: string) => Promise.resolve(map.has(key) ? { [key]: map.get(key) } : {}),
        set(values: Record<string, unknown>) {
            const changes: Record<string, { newValue: unknown }> = {};
            for (const [key, value] of Object.entries(values)) {
                map.set(key, value);
                changes[key] = { newValue: value };
            }
            for (const listener of listeners) listener(changes, name);
            return Promise.resolve();
        },
        clear() {
            map.clear();
            for (const listener of listeners) listener({}, name);
            return Promise.resolve();
        },
    });
    const api = {
        storage: {
            local: area("local", local),
            session: area("session", session),
            onChanged: {
                addListener: (listener: StorageListener) => {
                    listeners.push(listener);
                },
            },
        },
        tabs: {
            query: () => Promise.resolve([{ id: 7 }]),
            onActivated: {
                addListener: (listener: () => void) => {
                    activated.push(listener);
                },
            },
        },
        permissions: { request, remove },
    };
    vi.stubGlobal("chrome", api);
    return { local, session, request, remove, api, activated };
}

const stored = (local: Map<string, unknown>): CaptureSettings => local.get(SETTINGS_KEY) as CaptureSettings;

describe("the panel's capture client", () => {
    beforeEach(() => {
        vi.unstubAllGlobals();
    });

    afterEach(() => {
        vi.unstubAllGlobals();
    });

    test("starts with everything off, and asks for nothing", async () => {
        const { request } = fakeChrome();
        const client = new CaptureClient();
        await client.start();
        expect(client.settings.sites).toEqual({ youtube: false, instagram: false });
        expect(request).not.toHaveBeenCalled();
    });

    test("turning a site on asks for that one site", async () => {
        const { request, local } = fakeChrome();
        const client = new CaptureClient();
        await client.start();
        expect(await client.setSite("youtube", true)).toBe(true);
        expect(request).toHaveBeenCalledWith({ origins: ["https://www.youtube.com/*"] });
        expect(stored(local).sites).toEqual({ youtube: true, instagram: false });
    });

    test("asks straight from the click, before anything else waits", async () => {
        const { request } = fakeChrome();
        const client = new CaptureClient();
        await client.start();
        const pending = client.setSite("instagram", true);
        expect(request).toHaveBeenCalledTimes(1);
        await pending;
    });

    test("a site the person declines stays off", async () => {
        const { local } = fakeChrome(false);
        const client = new CaptureClient();
        await client.start();
        expect(await client.setSite("instagram", true)).toBe(false);
        expect(client.settings.sites.instagram).toBe(false);
        expect(local.has(SETTINGS_KEY)).toBe(false);
    });

    test("turning a site off gives its access back", async () => {
        const { remove, local } = fakeChrome();
        const client = new CaptureClient();
        await client.start();
        await client.setSite("youtube", true);
        await client.setSite("youtube", false);
        expect(remove).toHaveBeenCalledWith({ origins: ["https://www.youtube.com/*"] });
        expect(stored(local).sites.youtube).toBe(false);
    });

    test("pause keeps the switches", async () => {
        const { local } = fakeChrome();
        const client = new CaptureClient();
        await client.start();
        await client.setSite("youtube", true);
        await client.setPaused(true);
        expect(stored(local)).toEqual({ sites: { youtube: true, instagram: false }, paused: true });
        await client.setPaused(false);
        expect(stored(local).paused).toBe(false);
    });

    test("follows the status of the active tab", async () => {
        const { session, activated, api } = fakeChrome();
        const client = new CaptureClient();
        await client.start();
        expect(client.status).toBeNull();
        const listener = vi.fn();
        client.subscribe(listener);
        const status = { state: "watching", platform: "youtube", refusal: null, reelId: "yt:abcDEF12345" };
        await api.storage.session.set({ "status:7": status });
        await vi.waitFor(() => {
            expect(client.status).toEqual(status);
        });
        expect(listener).toHaveBeenCalled();
        session.delete("status:7");
        for (const notify of activated) notify();
        await vi.waitFor(() => {
            expect(client.status).toBeNull();
        });
    });

    test("an erase turns capture off and gives back every site", async () => {
        const { remove, local, session } = fakeChrome();
        const client = new CaptureClient();
        await client.start();
        await client.setSite("youtube", true);
        session.set("status:7", { state: "watching" });
        await client.resetForErase();
        expect(stored(local).sites).toEqual({ youtube: false, instagram: false });
        expect(session.size).toBe(0);
        expect(remove).toHaveBeenLastCalledWith({
            origins: ["https://www.youtube.com/*", "https://www.instagram.com/*"],
        });
    });
});
