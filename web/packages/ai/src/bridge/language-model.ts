// The part of the browser's Prompt API that Firebase AI Logic calls, as the bridge needs it.

export type Availability = "unavailable" | "downloadable" | "downloading" | "available";

export interface LanguageModelContentPart {
    readonly type: string;
    readonly value: unknown;
}

export interface LanguageModelMessage {
    readonly role: "system" | "user" | "assistant";
    readonly content: string | readonly LanguageModelContentPart[];
}

/** Settings the Gemma engine honours. Chrome's own model ignores this member. */
export interface GemmaGeneration {
    readonly maxOutputTokens: number;
    readonly temperature: number;
}

export interface LanguageModelCreateOptions {
    readonly expectedInputs?: readonly { readonly type: string; readonly languages?: readonly string[] }[];
    readonly expectedOutputs?: readonly { readonly type: string; readonly languages?: readonly string[] }[];
    readonly initialPrompts?: readonly LanguageModelMessage[];
    readonly signal?: AbortSignal;
    readonly muninGemma?: GemmaGeneration;
}

export interface LanguageModelPromptOptions {
    readonly responseConstraint?: object;
    readonly signal?: AbortSignal;
}

export type LanguageModelInput = string | readonly LanguageModelMessage[];

export interface LanguageModelSession {
    prompt(input: LanguageModelInput, options?: LanguageModelPromptOptions): Promise<string>;
    promptStreaming(input: LanguageModelInput, options?: LanguageModelPromptOptions): ReadableStream<string>;
    measureInputUsage(input: LanguageModelInput, options?: LanguageModelPromptOptions): Promise<number>;
    destroy(): void;
}

export interface LanguageModelProvider {
    availability(options?: LanguageModelCreateOptions): Promise<Availability>;
    create(options?: LanguageModelCreateOptions): Promise<LanguageModelSession>;
}

/** The global the Firebase SDK reads `LanguageModel` from. */
export interface LanguageModelScope {
    LanguageModel?: LanguageModelProvider;
}
