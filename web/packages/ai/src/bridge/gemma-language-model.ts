// A `LanguageModel` backed by Gemma 4. Firebase AI Logic's on-device path calls this exactly as it would call Chrome's
// built-in model, so the same SDK call runs Gemini Nano where Chrome has it and Gemma everywhere else.

import type { GemmaRequest, GemmaRuntime } from "./gemma-runtime.ts";
import type {
    GemmaGeneration,
    LanguageModelCreateOptions,
    LanguageModelInput,
    LanguageModelMessage,
    LanguageModelPromptOptions,
    LanguageModelProvider,
    LanguageModelSession,
} from "./language-model.ts";

const DEFAULT_GENERATION: GemmaGeneration = { maxOutputTokens: 256, temperature: 0.2 };

function messageText(message: LanguageModelMessage): string {
    if (typeof message.content === "string") return message.content;
    return message.content
        .map((part) => {
            if (part.type !== "text" || typeof part.value !== "string") {
                throw new DOMException("The Gemma engine takes text only", "NotSupportedError");
            }
            return part.value;
        })
        .join("");
}

function asMessages(input: LanguageModelInput): readonly LanguageModelMessage[] {
    return typeof input === "string" ? [{ role: "user", content: input }] : input;
}

class GemmaSession implements LanguageModelSession {
    private readonly runtime: GemmaRuntime;
    private readonly options: LanguageModelCreateOptions;
    private destroyed = false;

    constructor(runtime: GemmaRuntime, options: LanguageModelCreateOptions) {
        this.runtime = runtime;
        this.options = options;
    }

    prompt(input: LanguageModelInput, options?: LanguageModelPromptOptions): Promise<string> {
        return Promise.resolve().then(() => this.runtime.generate(this.request(input, options)));
    }

    promptStreaming(input: LanguageModelInput, options?: LanguageModelPromptOptions): ReadableStream<string> {
        const request = this.request(input, options);
        const chunks = this.runtime.stream(request)[Symbol.asyncIterator]();
        return new ReadableStream<string>({
            async pull(controller) {
                const next: IteratorResult<string, unknown> = await chunks.next();
                if (next.done === true) controller.close();
                else controller.enqueue(next.value);
            },
            async cancel() {
                await chunks.return?.();
            },
        });
    }

    measureInputUsage(input: LanguageModelInput): Promise<number> {
        const characters = asMessages(input).reduce((sum, message) => sum + messageText(message).length, 0);
        return Promise.resolve(Math.ceil(characters / 4));
    }

    destroy(): void {
        this.destroyed = true;
    }

    private request(input: LanguageModelInput, options?: LanguageModelPromptOptions): GemmaRequest {
        if (this.destroyed) throw new DOMException("The session was destroyed", "InvalidStateError");
        const initial = this.options.initialPrompts ?? [];
        const system = initial
            .filter((message) => message.role === "system")
            .map(messageText)
            .join("\n");
        const turns = [...initial.filter((message) => message.role !== "system"), ...asMessages(input)];
        const last = turns.at(-1);
        if (last?.role !== "user") throw new DOMException("A prompt ends with a user turn", "SyntaxError");
        const history = turns.slice(0, -1).map((message) => ({
            role: message.role === "assistant" ? ("assistant" as const) : ("user" as const),
            text: messageText(message),
        }));
        // LiteRT-LM has no schema-constrained decoding on the web, so the schema goes in the prompt and the reply is
        // validated, with one repair, by the caller.
        const constraint =
            options?.responseConstraint === undefined
                ? ""
                : `\n\nReply with only a JSON value matching this JSON Schema, and nothing else:\n${JSON.stringify(options.responseConstraint)}`;
        const generation = this.options.muninGemma ?? DEFAULT_GENERATION;
        const signal = options?.signal ?? this.options.signal;
        return {
            system,
            history,
            input: messageText(last) + constraint,
            maxOutputTokens: generation.maxOutputTokens,
            temperature: generation.temperature,
            ...(signal === undefined ? {} : { signal }),
        };
    }
}

/** Builds the `LanguageModel` the bridge installs. It reports available because it is installed only once it is. */
export function createGemmaLanguageModel(runtime: GemmaRuntime): LanguageModelProvider {
    return {
        availability: () => Promise.resolve("available"),
        create: (options = {}) => {
            if (options.signal?.aborted === true) return Promise.reject(options.signal.reason as Error);
            return Promise.resolve(new GemmaSession(runtime, options));
        },
    };
}
