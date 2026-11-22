// The Gemma model file in origin storage: downloaded once with consent, resumed after an interruption, and verified
// against its pinned SHA-256 before it is ever used.
//
// The file is kept as fixed-size chunks. An origin-private file only commits when its writer closes, so one 2.3 GB
// writer would lose everything on a crash; a chunk is either fully there or not there, and the parts read back as a
// single Blob without being copied.

import { Sha256 } from "../sha256.ts";

export interface GemmaManifest {
    readonly url: string;
    readonly sizeBytes: number;
    readonly sha256: string;
}

const GEMMA_REVISION = "2d74ac41a33d7da82f39f7d5720a04c68514a103";

/** Gemma 4 E2B for WebGPU, pinned to one revision of the Apache-2.0 repository. */
export const GEMMA_E2B_WEB: GemmaManifest = Object.freeze({
    url: `https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/${GEMMA_REVISION}/gemma-4-E2B-it-gpu.litertlm`,
    sizeBytes: 2_340_870_772,
    sha256: "d3cfec6ae2e027a994e51366d44dbf522ec7531a4a35fbbfcd3e9cc9b927afc1",
});

const DIRECTORY = "munin-gemma-4-e2b";
const VERIFIED = "verified.json";
const CHUNK_PREFIX = "chunk-";
const DEFAULT_CHUNK_BYTES = 64 * 1024 * 1024;
const HASH_SLICE_BYTES = 4 * 1024 * 1024;
const STORAGE_MARGIN_BYTES = 256 * 1024 * 1024;

export interface StoreWritable {
    write(data: BufferSource | Blob | string): Promise<void>;
    close(): Promise<void>;
}

export interface StoreFile {
    getFile(): Promise<File>;
    createWritable(): Promise<StoreWritable>;
}

export interface StoreDirectory {
    getDirectoryHandle(name: string, options?: { create?: boolean }): Promise<StoreDirectory>;
    getFileHandle(name: string, options?: { create?: boolean }): Promise<StoreFile>;
    removeEntry(name: string, options?: { recursive?: boolean }): Promise<void>;
    keys(): AsyncIterable<string>;
}

/** The storage questions the download asks before it starts. */
export interface StorageLike {
    estimate?(): Promise<StorageEstimate>;
    persist?(): Promise<boolean>;
}

export interface GemmaProgress {
    readonly phase: "downloading" | "verifying";
    readonly loaded: number;
    readonly total: number;
}

export type GemmaStoreStatus = "absent" | "partial" | "ready";

/** The download could not finish; `kind` says what the user can do about it. */
export class GemmaStoreError extends Error {
    override readonly name = "GemmaStoreError";
    readonly kind: "storage" | "network" | "integrity";

    constructor(kind: "storage" | "network" | "integrity", message: string) {
        super(message);
        this.kind = kind;
    }
}

export interface GemmaStoreDeps {
    readonly root: () => Promise<StoreDirectory>;
    readonly fetch: typeof globalThis.fetch;
    readonly storage?: StorageLike;
    readonly manifest?: GemmaManifest;
    readonly chunkBytes?: number;
}

function isNotFound(error: unknown): boolean {
    return error instanceof DOMException && error.name === "NotFoundError";
}

function chunkName(index: number): string {
    return `${CHUNK_PREFIX}${String(index).padStart(5, "0")}`;
}

export class GemmaStore {
    private readonly deps: GemmaStoreDeps;
    private readonly manifest: GemmaManifest;
    private readonly chunkBytes: number;

    constructor(deps: GemmaStoreDeps) {
        this.deps = deps;
        this.manifest = deps.manifest ?? GEMMA_E2B_WEB;
        this.chunkBytes = deps.chunkBytes ?? DEFAULT_CHUNK_BYTES;
    }

    get sizeBytes(): number {
        return this.manifest.sizeBytes;
    }

    async status(): Promise<GemmaStoreStatus> {
        const directory = await this.directory(false);
        if (directory === null) return "absent";
        if (await this.isVerified(directory)) return "ready";
        return (await this.chunkNames(directory)).length > 0 ? "partial" : "absent";
    }

    /** Downloads what's missing and verifies the whole file. Resolves only when the model is safe to use. */
    async download(onProgress: (progress: GemmaProgress) => void, signal?: AbortSignal): Promise<void> {
        const directory = await this.directory(true);
        if (directory === null) throw new GemmaStoreError("storage", "could not open origin storage");
        if (await this.isVerified(directory)) return;

        const { sizeBytes, sha256 } = this.manifest;
        let hash = new Sha256();
        let written = 0;
        for (const name of await this.chunkNames(directory)) {
            const file = await (await directory.getFileHandle(name)).getFile();
            await hashBlob(hash, file, signal);
            written += file.size;
            onProgress({ phase: "verifying", loaded: written, total: sizeBytes });
        }
        await this.assertRoom(sizeBytes - written);

        if (written < sizeBytes) {
            const response = await this.request(written, signal);
            if (written > 0 && response.status === 200) {
                // The server ignored the range and is sending the whole file: start over from it.
                await this.clearChunks(directory);
                hash = new Sha256();
                written = 0;
            }
            written = await this.receive(directory, response, hash, written, onProgress, signal);
        }

        // A response that ended early keeps its complete chunks, so the next attempt resumes from them.
        if (written !== sizeBytes) throw new GemmaStoreError("network", "the download ended early");
        onProgress({ phase: "verifying", loaded: sizeBytes, total: sizeBytes });
        const digest = hash.digestHex();
        if (digest !== sha256) {
            await this.clearChunks(directory);
            throw new GemmaStoreError("integrity", "the downloaded file does not match its checksum");
        }
        const marker = await (await directory.getFileHandle(VERIFIED, { create: true })).createWritable();
        await marker.write(JSON.stringify({ sha256, sizeBytes }));
        await marker.close();
    }

    /** The verified model as one Blob. */
    async open(): Promise<Blob> {
        const directory = await this.directory(false);
        if (directory === null || !(await this.isVerified(directory))) {
            throw new GemmaStoreError("integrity", "the model is not installed");
        }
        const files = await Promise.all(
            (await this.chunkNames(directory)).map(async (name) => (await directory.getFileHandle(name)).getFile()),
        );
        return new Blob(files);
    }

    /** Deletes the model and everything downloaded so far. */
    async remove(): Promise<void> {
        try {
            const root = await this.deps.root();
            await root.removeEntry(DIRECTORY, { recursive: true });
        } catch (error) {
            if (!isNotFound(error)) throw error;
        }
    }

    private async directory(create: boolean): Promise<StoreDirectory | null> {
        try {
            const root = await this.deps.root();
            return await root.getDirectoryHandle(DIRECTORY, { create });
        } catch (error) {
            if (isNotFound(error)) return null;
            throw error;
        }
    }

    private async isVerified(directory: StoreDirectory): Promise<boolean> {
        try {
            const file = await (await directory.getFileHandle(VERIFIED)).getFile();
            const marker = JSON.parse(await file.text()) as { sha256?: unknown; sizeBytes?: unknown };
            return marker.sha256 === this.manifest.sha256 && marker.sizeBytes === this.manifest.sizeBytes;
        } catch (error) {
            if (isNotFound(error) || error instanceof SyntaxError) return false;
            throw error;
        }
    }

    private async chunkNames(directory: StoreDirectory): Promise<string[]> {
        const names: string[] = [];
        for await (const name of directory.keys()) {
            if (name.startsWith(CHUNK_PREFIX)) names.push(name);
        }
        return names.sort();
    }

    private async clearChunks(directory: StoreDirectory): Promise<void> {
        for (const name of await this.chunkNames(directory)) await directory.removeEntry(name);
    }

    private async assertRoom(needed: number): Promise<void> {
        const storage = this.deps.storage;
        const estimate = await storage?.estimate?.();
        if (estimate?.quota !== undefined) {
            const free = estimate.quota - (estimate.usage ?? 0);
            if (free < needed + STORAGE_MARGIN_BYTES) {
                throw new GemmaStoreError("storage", "this browser doesn't have enough storage for the model");
            }
        }
        // Without this the browser may evict a 2.3 GB file under storage pressure; refusal is not an error.
        await storage?.persist?.().catch(() => false);
    }

    private async request(offset: number, signal?: AbortSignal): Promise<Response> {
        let response: Response;
        try {
            response = await this.deps.fetch(this.manifest.url, {
                ...(offset > 0 ? { headers: { Range: `bytes=${String(offset)}-` } } : {}),
                ...(signal === undefined ? {} : { signal }),
            });
        } catch (error) {
            if (signal?.aborted === true) throw error;
            throw new GemmaStoreError("network", "could not reach the model download");
        }
        const expected = offset > 0 ? [200, 206] : [200];
        if (!expected.includes(response.status) || response.body === null) {
            throw new GemmaStoreError("network", `the model download answered ${String(response.status)}`);
        }
        if (response.status === 206) {
            const start = /^bytes (\d+)-/.exec(response.headers.get("Content-Range") ?? "")?.[1];
            if (Number(start) !== offset)
                throw new GemmaStoreError("network", "the download resumed at the wrong place");
        }
        return response;
    }

    private async receive(
        directory: StoreDirectory,
        response: Response,
        hash: Sha256,
        startAt: number,
        onProgress: (progress: GemmaProgress) => void,
        signal?: AbortSignal,
    ): Promise<number> {
        const { sizeBytes } = this.manifest;
        const buffer = new Uint8Array(Math.min(this.chunkBytes, sizeBytes));
        const reader = (response.body as ReadableStream<Uint8Array>).getReader();
        let index = Math.floor(startAt / this.chunkBytes);
        let filled = 0;
        let received = startAt;

        const flush = async (): Promise<void> => {
            const writable = await (await directory.getFileHandle(chunkName(index), { create: true })).createWritable();
            await writable.write(buffer.slice(0, filled));
            await writable.close();
            index++;
            filled = 0;
        };

        try {
            for (;;) {
                signal?.throwIfAborted();
                let chunk: ReadableStreamReadResult<Uint8Array>;
                try {
                    chunk = await reader.read();
                } catch (error) {
                    if (signal?.aborted === true) throw error;
                    throw new GemmaStoreError("network", "the connection dropped during the download");
                }
                if (chunk.done) break;
                const bytes = chunk.value;
                received += bytes.length;
                if (received > sizeBytes) {
                    await this.clearChunks(directory);
                    throw new GemmaStoreError("integrity", "the download is larger than the model");
                }
                hash.update(bytes);
                for (let at = 0; at < bytes.length;) {
                    const take = Math.min(buffer.length - filled, bytes.length - at);
                    buffer.set(bytes.subarray(at, at + take), filled);
                    filled += take;
                    at += take;
                    if (filled === buffer.length) await flush();
                }
                onProgress({ phase: "downloading", loaded: received, total: sizeBytes });
            }
            // The last chunk is shorter than the others. A partial one from a dropped connection isn't kept, so a
            // resume restarts at a chunk boundary.
            if (filled > 0 && received === sizeBytes) await flush();
            return received;
        } finally {
            reader.releaseLock();
        }
    }
}

async function hashBlob(hash: Sha256, blob: Blob, signal?: AbortSignal): Promise<void> {
    for (let offset = 0; offset < blob.size; offset += HASH_SLICE_BYTES) {
        signal?.throwIfAborted();
        const slice = await blob.slice(offset, offset + HASH_SLICE_BYTES).arrayBuffer();
        hash.update(new Uint8Array(slice));
    }
}
