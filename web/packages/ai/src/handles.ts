// The four model handles, one per Firebase AI Logic inference mode. Their types are the privacy boundary: only the
// on-device handle takes a prompt that may hold private text.

import {
    getGenerativeModel,
    InferenceMode,
    InferenceSource,
    type EnhancedGenerateContentResponse,
    type GenerationConfig,
    type GenerativeModel,
    type LanguageModelCreateOptions as SdkCreateOptions,
    type OnDeviceParams,
    type SchemaRequest,
} from "firebase/ai";
import { AiTask } from "@munin/router";
import type {
    LanguageModelCreateOptions,
    LanguageModelPromptOptions,
    LanguageModelScope,
} from "./bridge/language-model.ts";
import type { FirebaseBootstrap } from "./firebase-bootstrap.ts";
import type { CloudPrompt, DevicePrompt } from "./prompts.ts";
import type { AiRemoteValues } from "./remote-values.ts";
import { toJsonSchema } from "./schema.ts";

/**
 * Where an on-device-only model would send a request if the SDK ever tried the cloud. The `.invalid` domain never
 * resolves, so nothing could leave even then.
 */
export const ON_DEVICE_ONLY_BASE_URL = "https://on-device-only.invalid";

const ON_DEVICE_TIMEOUT_MS = 120_000;
const CLOUD_TIMEOUT_MS = 30_000;

/** No on-device engine is installed. Raised before the SDK is called, because its fallback would be the cloud. */
export class OnDeviceUnavailableError extends Error {
    override readonly name = "OnDeviceUnavailableError";
}

/** An on-device engine took longer than Munin allows. */
export class InferenceTimeoutError extends Error {
    override readonly name = "InferenceTimeoutError";
}

export interface ModelReply {
    readonly text: string;
    readonly onDevice: boolean;
}

/** One model call, already configured for its task and inference mode. */
export interface ModelHandle {
    readonly mode: InferenceMode;
    readonly cloudModel: string;
    generate(input: string): Promise<ModelReply>;
    /** Streams the reply; `onText` receives the whole text so far. */
    stream(input: string, onText: (text: string) => void): Promise<ModelReply>;
}

function toReply(response: EnhancedGenerateContentResponse): ModelReply {
    return { text: response.text(), onDevice: response.inferenceSource === InferenceSource.ON_DEVICE };
}

/** Bounds a call and tells the engine to stop; the deadline holds even if the engine ignores the signal. */
async function withDeadline<T>(work: Promise<T>, timeoutMs: number, abort: AbortController): Promise<T> {
    let timer: ReturnType<typeof setTimeout> | undefined;
    const deadline = new Promise<never>((_resolve, reject) => {
        timer = setTimeout(() => {
            const error = new InferenceTimeoutError(`no reply within ${String(timeoutMs)} ms`);
            abort.abort(error);
            reject(error);
        }, timeoutMs);
    });
    try {
        return await Promise.race([work, deadline]);
    } finally {
        clearTimeout(timer);
    }
}

class FirebaseHandle implements ModelHandle {
    readonly mode: InferenceMode;
    readonly cloudModel: string;
    private readonly model: GenerativeModel;
    private readonly timeoutMs: number;
    private readonly abort: AbortController;

    constructor(
        model: GenerativeModel,
        mode: InferenceMode,
        cloudModel: string,
        timeoutMs: number,
        abort: AbortController,
    ) {
        this.model = model;
        this.mode = mode;
        this.cloudModel = cloudModel;
        this.timeoutMs = timeoutMs;
        this.abort = abort;
    }

    async generate(input: string): Promise<ModelReply> {
        const result = await withDeadline(
            this.model.generateContent(input, { timeout: this.timeoutMs }),
            this.timeoutMs,
            this.abort,
        );
        return toReply(result.response);
    }

    async stream(input: string, onText: (text: string) => void): Promise<ModelReply> {
        const work = async (): Promise<ModelReply> => {
            const { stream, response } = await this.model.generateContentStream(input, { timeout: this.timeoutMs });
            let text = "";
            for await (const chunk of stream) {
                const delta = chunk.text();
                if (delta !== "") {
                    text += delta;
                    onText(text);
                }
            }
            return toReply(await response);
        };
        return withDeadline(work(), this.timeoutMs, this.abort);
    }
}

function languagesFor(languageCode: string): string[] {
    // Chrome rejects a language its model doesn't list. A Hindi caption is sent as a best effort under English, which
    // is what the router means when it keeps one on this engine.
    return languageCode === "es" ? ["en", "es"] : ["en"];
}

function onDeviceParams(
    prompt: DevicePrompt | CloudPrompt,
    languageCode: string,
    abort: AbortController,
): OnDeviceParams {
    const languages = languagesFor(languageCode);
    const { spec } = prompt;
    const createOptions: LanguageModelCreateOptions = {
        expectedInputs: [{ type: "text", languages }],
        expectedOutputs: [{ type: "text", languages }],
        // The SDK's on-device path ignores systemInstruction and generationConfig, so they travel here.
        initialPrompts: [{ role: "system", content: [{ type: "text", value: spec.system }] }],
        muninGemma: { maxOutputTokens: spec.maxOutputTokens, temperature: spec.temperature },
    };
    return {
        createOptions: createOptions as unknown as SdkCreateOptions,
        // The SDK hands these to `prompt()` as they are, so the signal reaches the engine.
        promptOptions: {
            signal: abort.signal,
            ...(spec.schema === null ? {} : { responseConstraint: toJsonSchema(spec.schema) }),
        } as LanguageModelPromptOptions,
    };
}

// `temperature` stays on the device: the SDK marks it deprecated because Gemini 3 and later ignore it.
function generationConfig(prompt: DevicePrompt | CloudPrompt): GenerationConfig {
    const { schema, maxOutputTokens } = prompt.spec;
    return schema === null
        ? { maxOutputTokens }
        : {
              maxOutputTokens,
              responseMimeType: "application/json",
              responseSchema: schema as unknown as SchemaRequest,
          };
}

export interface ModelHandlesDeps {
    readonly bootstrap: FirebaseBootstrap;
    readonly remote: () => AiRemoteValues;
    readonly scope: LanguageModelScope;
}

export class ModelHandles {
    private readonly deps: ModelHandlesDeps;

    constructor(deps: ModelHandlesDeps) {
        this.deps = deps;
    }

    /**
     * `ONLY_ON_DEVICE`, on the sealed app. With no `LanguageModel` the SDK would quietly call the cloud in this mode, so
     * that case throws here, before the SDK is reached.
     */
    onlyOnDevice(prompt: DevicePrompt | CloudPrompt, languageCode: string): ModelHandle {
        if (typeof this.deps.scope.LanguageModel?.create !== "function") {
            throw new OnDeviceUnavailableError("no on-device engine is installed");
        }
        const cloudModel = this.cloudModelFor(prompt);
        const abort = new AbortController();
        const model = getGenerativeModel(
            this.deps.bootstrap.deviceAi(),
            {
                mode: InferenceMode.ONLY_ON_DEVICE,
                onDeviceParams: onDeviceParams(prompt, languageCode, abort),
                inCloudParams: { model: cloudModel },
            },
            { baseUrl: ON_DEVICE_ONLY_BASE_URL },
        );
        return new FirebaseHandle(model, InferenceMode.ONLY_ON_DEVICE, cloudModel, ON_DEVICE_TIMEOUT_MS, abort);
    }

    /**
     * Asks Chrome to download its built-in model, through the SDK. Chrome requires a user gesture for this, so call it
     * from a click. `onProgress` receives a fraction from 0 to 1.
     */
    async downloadBuiltInModel(onProgress: (fraction: number) => void, signal?: AbortSignal): Promise<void> {
        if (typeof this.deps.scope.LanguageModel?.create !== "function") {
            throw new OnDeviceUnavailableError("this browser has no built-in model");
        }
        const text = [{ type: "text" as const, languages: ["en"] }];
        const model = getGenerativeModel(
            this.deps.bootstrap.deviceAi(),
            {
                mode: InferenceMode.ONLY_ON_DEVICE,
                onDeviceParams: {
                    createOptions: {
                        expectedInputs: text,
                        expectedOutputs: text,
                        ...(signal === undefined ? {} : { signal }),
                    },
                },
                inCloudParams: { model: this.deps.remote().cloudModel },
            },
            { baseUrl: ON_DEVICE_ONLY_BASE_URL },
        );
        await model.initializeDeviceModel(onProgress);
    }

    /**
     * `PREFER_ON_DEVICE`: this device first, the cloud if it has no model ready. When the device is ready the answer
     * will come from here, so App Check and its reCAPTCHA script have no reason to wake up: the model is built on the
     * sealed app. If the SDK turned to the cloud anyway, the unroutable address would stop it and the caller retries.
     */
    async preferOnDevice(prompt: CloudPrompt, languageCode: string): Promise<ModelHandle> {
        const abort = new AbortController();
        const params = onDeviceParams(prompt, languageCode, abort);
        const provider = this.deps.scope.LanguageModel;
        const options = params.createOptions as LanguageModelCreateOptions | undefined;
        const availability = await provider?.availability(options).catch(() => "unavailable" as const);
        if (availability !== "available") {
            return this.hybrid(InferenceMode.PREFER_ON_DEVICE, prompt, languageCode, CLOUD_TIMEOUT_MS);
        }
        const cloudModel = this.cloudModelFor(prompt);
        const model = getGenerativeModel(
            this.deps.bootstrap.deviceAi(),
            { mode: InferenceMode.PREFER_ON_DEVICE, onDeviceParams: params, inCloudParams: { model: cloudModel } },
            { baseUrl: ON_DEVICE_ONLY_BASE_URL },
        );
        return new FirebaseHandle(model, InferenceMode.PREFER_ON_DEVICE, cloudModel, ON_DEVICE_TIMEOUT_MS, abort);
    }

    /** `PREFER_IN_CLOUD`: the cloud first, this device if the cloud can't be reached. */
    preferInCloud(prompt: CloudPrompt, languageCode: string): Promise<ModelHandle> {
        return this.hybrid(InferenceMode.PREFER_IN_CLOUD, prompt, languageCode, CLOUD_TIMEOUT_MS);
    }

    /** `ONLY_IN_CLOUD`: never touches an on-device engine. */
    onlyInCloud(prompt: CloudPrompt, languageCode: string): Promise<ModelHandle> {
        return this.hybrid(InferenceMode.ONLY_IN_CLOUD, prompt, languageCode, CLOUD_TIMEOUT_MS);
    }

    private async hybrid(
        mode: InferenceMode,
        prompt: CloudPrompt,
        languageCode: string,
        timeoutMs: number,
    ): Promise<ModelHandle> {
        const ai = await this.deps.bootstrap.cloudAi();
        const cloudModel = this.cloudModelFor(prompt);
        const abort = new AbortController();
        const model = getGenerativeModel(ai, {
            mode,
            onDeviceParams: onDeviceParams(prompt, languageCode, abort),
            inCloudParams: {
                model: cloudModel,
                systemInstruction: prompt.spec.system,
                generationConfig: generationConfig(prompt),
            },
        });
        return new FirebaseHandle(model, mode, cloudModel, timeoutMs, abort);
    }

    private cloudModelFor(prompt: DevicePrompt | CloudPrompt): string {
        const remote = this.deps.remote();
        return prompt.task === AiTask.CARD_CHAT ? remote.chatModel : remote.cloudModel;
    }
}
