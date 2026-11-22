// The LiteRT-LM runtime behind the Gemma bridge. The bridge sees only `GemmaRuntime`, so its tests run against a fake
// and never load a model.

import type { Conversation, Engine, Message } from "@litert-lm/core";
import type { RuntimeFiles } from "./runtime-files.ts";

/** One complete request to the on-device model. */
export interface GemmaRequest {
    readonly system: string;
    readonly history: readonly { readonly role: "user" | "assistant"; readonly text: string }[];
    readonly input: string;
    readonly maxOutputTokens: number;
    readonly temperature: number;
    readonly signal?: AbortSignal;
}

export interface GemmaRuntime {
    /** Loads the model into memory, so the first answer doesn't pay for it. */
    prepare(): Promise<void>;
    generate(request: GemmaRequest): Promise<string>;
    stream(request: GemmaRequest): AsyncIterable<string>;
    /** Releases the model and its GPU memory. */
    dispose(): Promise<void>;
}

/** The engine could not be loaded at all, as opposed to one answer failing. */
export class GemmaLoadError extends Error {
    override readonly name = "GemmaLoadError";
}

// The model's context window: enough for the router's 3,500-token input budget plus an answer.
const CONTEXT_TOKENS = 4096;

function messageText(message: Message): string {
    const { content } = message;
    if (typeof content === "string") return content;
    if (content === undefined) return "";
    return content.map((part) => (part.type === "text" ? part.text : "")).join("");
}

/**
 * The real runtime: `@litert-lm/core` on WebGPU. The library is imported only when a model is first needed, and its
 * WebAssembly comes from this origin (see `RuntimeFiles`), so starting it makes no request to anyone else.
 */
export function createLiteRtRuntime(loadModel: () => Promise<Blob>, files: RuntimeFiles): GemmaRuntime {
    let engine: Promise<Engine> | null = null;

    const loadEngine = (): Promise<Engine> => {
        engine ??= (async () => {
            if (!(await files.isInstalled())) throw new GemmaLoadError("the Gemma runtime isn't on this device");
            const { Backend, Engine: LiteRtEngine, getOrLoadGlobalLiteRtLm } = await import("@litert-lm/core");
            await getOrLoadGlobalLiteRtLm(files.scriptUrl());
            return LiteRtEngine.create({
                model: await loadModel(),
                backend: Backend.GPU,
                mainExecutorSettings: { maxNumTokens: CONTEXT_TOKENS },
            });
        })().catch((error: unknown) => {
            engine = null;
            if (error instanceof GemmaLoadError) throw error;
            throw new GemmaLoadError(error instanceof Error ? error.message : "the Gemma engine could not start");
        });
        return engine;
    };

    const open = async (request: GemmaRequest): Promise<Conversation> => {
        const loaded = await loadEngine();
        return loaded.createConversation({
            preface: {
                messages: [
                    { role: "system", content: request.system },
                    ...request.history.map(({ role, text }) => ({ role, content: text })),
                ],
            },
            sessionConfig: {
                maxOutputTokens: request.maxOutputTokens,
                samplerParams: { temperature: request.temperature },
            },
        });
    };

    return {
        async prepare() {
            await loadEngine();
        },

        async generate(request) {
            const conversation = await open(request);
            const cancel = (): void => {
                conversation.cancel();
            };
            request.signal?.addEventListener("abort", cancel, { once: true });
            try {
                return messageText(await conversation.sendMessage(request.input));
            } finally {
                request.signal?.removeEventListener("abort", cancel);
                await conversation.delete();
            }
        },

        async *stream(request) {
            const conversation = await open(request);
            const cancel = (): void => {
                conversation.cancel();
            };
            request.signal?.addEventListener("abort", cancel, { once: true });
            const reader = conversation.sendMessageStreaming(request.input).getReader();
            try {
                for (;;) {
                    const { done, value } = await reader.read();
                    if (done) return;
                    const text = messageText(value);
                    if (text !== "") yield text;
                }
            } finally {
                request.signal?.removeEventListener("abort", cancel);
                await reader.cancel().catch(() => undefined);
                await conversation.delete();
            }
        },

        async dispose() {
            const loaded = engine;
            engine = null;
            if (loaded !== null) await (await loaded).delete();
        },
    };
}
