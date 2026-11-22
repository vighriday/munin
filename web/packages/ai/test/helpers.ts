import type {
    GemmaRequest,
    GemmaRuntime,
    RuntimeCache,
    RuntimeCacheStorage,
    RuntimeFiles,
    StoreDirectory,
    StoreFile,
    StoreWritable,
} from "../src/index.ts";

/** An in-memory origin-private directory, with the commit-on-close behaviour of the real one. */
export class MemoryDirectory implements StoreDirectory {
    readonly files = new Map<string, Blob>();
    readonly directories = new Map<string, MemoryDirectory>();

    getDirectoryHandle(name: string, options?: { create?: boolean }): Promise<StoreDirectory> {
        let directory = this.directories.get(name);
        if (directory === undefined) {
            if (options?.create !== true) return Promise.reject(new DOMException("missing", "NotFoundError"));
            directory = new MemoryDirectory();
            this.directories.set(name, directory);
        }
        return Promise.resolve(directory);
    }

    getFileHandle(name: string, options?: { create?: boolean }): Promise<StoreFile> {
        if (!this.files.has(name)) {
            if (options?.create !== true) return Promise.reject(new DOMException("missing", "NotFoundError"));
            this.files.set(name, new Blob([]));
        }
        const files = this.files;
        return Promise.resolve({
            getFile: () => Promise.resolve(new File([files.get(name)!], name)),
            createWritable: (): Promise<StoreWritable> => {
                const parts: BlobPart[] = [];
                return Promise.resolve({
                    write: (data) => {
                        parts.push(data);
                        return Promise.resolve();
                    },
                    close: () => {
                        files.set(name, new Blob(parts));
                        return Promise.resolve();
                    },
                });
            },
        });
    }

    removeEntry(name: string): Promise<void> {
        if (!this.files.delete(name) && !this.directories.delete(name)) {
            return Promise.reject(new DOMException("missing", "NotFoundError"));
        }
        return Promise.resolve();
    }

    async *keys(): AsyncIterable<string> {
        await Promise.resolve();
        yield* this.files.keys();
        yield* this.directories.keys();
    }
}

/** A Gemma runtime that answers from a script and records every request. No model is loaded. */
export class FakeGemmaRuntime implements GemmaRuntime {
    readonly requests: GemmaRequest[] = [];
    prepared = 0;
    disposed = 0;
    failPrepare = false;
    private readonly replies: (string | Error)[];

    constructor(...replies: (string | Error)[]) {
        this.replies = replies;
    }

    prepare(): Promise<void> {
        this.prepared++;
        return this.failPrepare ? Promise.reject(new Error("no GPU")) : Promise.resolve();
    }

    generate(request: GemmaRequest): Promise<string> {
        this.requests.push(request);
        const reply = this.replies.shift() ?? "fake reply";
        return reply instanceof Error ? Promise.reject(reply) : Promise.resolve(reply);
    }

    async *stream(request: GemmaRequest): AsyncIterable<string> {
        this.requests.push(request);
        const reply = this.replies.shift() ?? "fake reply";
        if (reply instanceof Error) throw reply;
        await Promise.resolve();
        for (const word of reply.split(/(?<= )/)) yield word;
    }

    dispose(): Promise<void> {
        this.disposed++;
        return Promise.resolve();
    }
}

/** A successful Gemini reply, in the wire format. */
export function geminiResponse(text: string): Response {
    return new Response(
        JSON.stringify({
            candidates: [{ index: 0, finishReason: "STOP", content: { role: "model", parts: [{ text }] } }],
        }),
        { status: 200, headers: { "Content-Type": "application/json" } },
    );
}

/** A streaming Gemini reply, in the wire format. */
export function geminiStream(...chunks: readonly string[]): Response {
    const body = chunks
        .map(
            (text) =>
                `data: ${JSON.stringify({ candidates: [{ index: 0, content: { role: "model", parts: [{ text }] } }] })}\r\n\r\n`,
        )
        .join("");
    return new Response(body, { status: 200, headers: { "Content-Type": "text/event-stream" } });
}

/** Runtime files that are always there and cost nothing to download. */
export function fakeRuntimeFiles(overrides: Partial<RuntimeFiles> = {}): RuntimeFiles {
    return {
        downloadBytes: 0,
        isInstalled: () => Promise.resolve(true),
        install: () => Promise.resolve(),
        scriptUrl: () => "/munin-runtime/fake.js",
        remove: () => Promise.resolve(),
        ...overrides,
    };
}

/** An in-memory Cache Storage. */
export class MemoryCaches implements RuntimeCacheStorage {
    readonly stores = new Map<string, Map<string, Response>>();

    open(name: string): Promise<RuntimeCache> {
        const entries = this.stores.get(name) ?? new Map<string, Response>();
        this.stores.set(name, entries);
        return Promise.resolve({
            match: (request) => Promise.resolve(entries.get(request)?.clone()),
            put: (request, response) => {
                entries.set(request, response);
                return Promise.resolve();
            },
        });
    }

    delete(name: string): Promise<boolean> {
        return Promise.resolve(this.stores.delete(name));
    }
}
