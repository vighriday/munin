// Every AI call in Munin comes through here: the router decides, the matching handle runs, the reply is validated with
// one repair, and a ledger event records what ran, where, why, and every byte that left.

import {
    AiTask,
    DataOrigin,
    LanguageDetector,
    mayUseCloud,
    mostRestrictive,
    PayloadForm,
    PrivacyRouter,
    ReasonCode,
    Route,
    SensitivityLevel,
    TokenEstimator,
    type CloudState,
    type DeviceState,
    type DetectedLanguage,
    type PrivacyMode,
    type RouteDecision,
    type RouteRequest,
} from "@munin/router";
import { EgressBlockedError, type EgressGuard, type EgressRecord } from "./egress.ts";
import type { ModelHandle, ModelHandles, ModelReply } from "./handles.ts";
import { SensitivityCategory, type TaskOutputs } from "./outputs.ts";
import { asCloudVars, PrivateText, type CloudText, type DeviceText, type MinimizedText } from "./payload.ts";
import { cloudPrompt, devicePrompt, TASK_SPECS, type CloudPrompt, type DevicePrompt } from "./prompts.ts";
import type { AiRemoteValues } from "./remote-values.ts";
import { mostProtective, SensitivityClassifier, sensitivityLevel } from "./sensitivity.ts";
import { parseTaskOutput, repairInput } from "./structured.ts";

/** What produced an answer. The names match the Android ledger's engine column. */
export const Engine = Object.freeze({
    NANO: "NANO",
    GEMMA: "GEMMA",
    CLOUD: "CLOUD",
    RULES: "RULES",
} as const);
export type Engine = (typeof Engine)[keyof typeof Engine];

// The literal a chat prompt carries when there are no earlier turns.
const EMPTY_HISTORY = "(none)";

export const MODEL_IDS = Object.freeze({ NANO: "gemini-nano", GEMMA: "gemma-4-e2b-litertlm", RULES: "rules" });

/** How a request ended: a model's answer, the rules, a wait for the foreground, or a refusal. */
export type OutcomeStatus = "model" | "rules" | "deferred" | "refused";

/** A ledger row's status: an outcome, or `sending` while a request is in the air. */
export type EventStatus = OutcomeStatus | "sending";

/** One row of the ledger: one AI call. */
export interface AiEvent {
    readonly id: string;
    readonly at: number;
    readonly task: AiTask;
    readonly route: Route;
    /** Whose data the request carried, the most restrictive of its parts. */
    readonly origin: DataOrigin;
    /** Whether a full or a minimized payload was allowed out. */
    readonly payload: PayloadForm;
    readonly engine: Engine;
    readonly modelId: string;
    readonly inferenceMode: string | null;
    readonly reasons: readonly ReasonCode[];
    readonly latencyMs: number;
    readonly estimatedTokens: number;
    readonly status: EventStatus;
    /** Every request that left the device for this call, byte for byte. */
    readonly sends: readonly EgressRecord[];
}

export interface TaskRequest<K extends AiTask> {
    readonly task: K;
    readonly vars: Readonly<Record<string, DeviceText>>;
    /** What replaces the private inputs if Boost sends this task's minimized form. */
    readonly minimized?: Readonly<Record<string, MinimizedText>>;
    /** The sensitivity already stored for the memory this request draws on. */
    readonly storedSensitivity?: SensitivityLevel;
    /** The deterministic answer. It is what the user sees whenever no model may or can run. */
    readonly fallback: () => TaskOutputs[K];
}

export interface ProducedOutcome<T> {
    readonly status: "model" | "rules" | "deferred";
    readonly value: T;
    readonly event: AiEvent;
}

export interface RefusedOutcome {
    readonly status: "refused";
    readonly value: null;
    readonly event: AiEvent;
}

export type AiOutcome<T> = ProducedOutcome<T> | RefusedOutcome;

/** What the inference service reads and reports through. */
export interface InferenceContext {
    readonly handles: ModelHandles;
    readonly guard: EgressGuard;
    /** Resolves once the on-device engines are known, so a request isn't routed on a guess. */
    enginesKnown(): Promise<void>;
    device(): DeviceState;
    cloud(): CloudState;
    mode(): PrivacyMode;
    remote(): AiRemoteValues;
    /** The engine `LanguageModel` runs right now. */
    onDeviceEngine(): "NANO" | "GEMMA" | null;
    /** Counts one request against the day's cloud budget. */
    spendBudget(): void;
    /** Stores a ledger row. A later call with the same id replaces it. A rejection stops a send. */
    onEvent(event: AiEvent): void | Promise<void>;
    now(): number;
    newId(): string;
}

interface Attempt<T> {
    readonly value: T;
    readonly reply: ModelReply;
    readonly handle: ModelHandle;
    readonly reasons: readonly ReasonCode[];
}

class CallFailed extends Error {
    override readonly name = "CallFailed";
}

export class HybridInference {
    private readonly context: InferenceContext;
    private tail: Promise<unknown> = Promise.resolve();

    constructor(context: InferenceContext) {
        this.context = context;
    }

    /** Runs a task to completion. Never rejects for a model failure: it falls back to the rules. */
    run<K extends AiTask>(request: TaskRequest<K>): Promise<AiOutcome<TaskOutputs[K]>> {
        return this.enqueue(() => this.execute(request, null));
    }

    /** Like {@link run}, for free-text tasks: `onText` receives the answer as it grows. */
    stream<K extends AiTask>(
        request: TaskRequest<K>,
        onText: (text: string) => void,
    ): Promise<AiOutcome<TaskOutputs[K]>> {
        return this.enqueue(() => this.execute(request, onText));
    }

    /** Where this request would go right now, without running it. */
    preview(request: TaskRequest<AiTask>): RouteDecision {
        return PrivacyRouter.route(this.routeRequest(request));
    }

    // One call at a time: on-device engines can't overlap, and it keeps each egress permit to exactly one request.
    private enqueue<T>(work: () => Promise<T>): Promise<T> {
        const result = this.tail.then(work, work);
        this.tail = result.catch(() => undefined);
        return result;
    }

    private async execute<K extends AiTask>(
        request: TaskRequest<K>,
        onText: ((text: string) => void) | null,
    ): Promise<AiOutcome<TaskOutputs[K]>> {
        await this.context.enginesKnown();
        const startedAt = this.context.now();
        const routeRequest = this.routeRequest(request);
        const decision = await this.decide(request, routeRequest);
        const sends: EgressRecord[] = [];
        const eventId = this.context.newId();

        // On disk before the request leaves, so a tab closed mid-flight can't lose the row. No row, no flight.
        const onSend = async (record: EgressRecord): Promise<void> => {
            sends.push(record);
            const remote = this.context.remote();
            try {
                await this.context.onEvent({
                    id: eventId,
                    at: startedAt,
                    task: request.task,
                    route: decision.route,
                    origin: routeRequest.origin,
                    payload: decision.payload,
                    engine: Engine.CLOUD,
                    modelId: request.task === AiTask.CARD_CHAT ? remote.chatModel : remote.cloudModel,
                    inferenceMode: decision.route.toLowerCase(),
                    reasons: decision.reasons,
                    latencyMs: this.context.now() - startedAt,
                    estimatedTokens: routeRequest.estimatedTokens,
                    status: "sending",
                    sends: [...sends],
                });
            } catch {
                sends.pop();
                throw new EgressBlockedError("the ledger couldn't record this request, so it wasn't sent");
            }
            this.context.spendBudget();
        };

        const finish = (
            status: OutcomeStatus,
            engine: Engine,
            modelId: string,
            inferenceMode: string | null,
            reasons: readonly ReasonCode[],
        ): AiEvent => {
            const event: AiEvent = {
                id: eventId,
                at: startedAt,
                task: request.task,
                route: decision.route,
                origin: routeRequest.origin,
                payload: decision.payload,
                engine,
                modelId,
                inferenceMode,
                reasons,
                latencyMs: this.context.now() - startedAt,
                estimatedTokens: routeRequest.estimatedTokens,
                status,
                sends,
            };
            this.record(event);
            return event;
        };

        if (decision.route === Route.REFUSE) {
            return {
                status: "refused",
                value: null,
                event: finish("refused", Engine.RULES, MODEL_IDS.RULES, null, decision.reasons),
            };
        }
        if (decision.route === Route.RULES || decision.route === Route.DEFER) {
            const status = decision.route === Route.DEFER ? "deferred" : "rules";
            const value = request.fallback();
            return { status, value, event: finish(status, Engine.RULES, MODEL_IDS.RULES, null, decision.reasons) };
        }

        try {
            const attempt = await this.attempt(request, decision, routeRequest.language, onText, onSend);
            const engine = attempt.reply.onDevice ? (this.context.onDeviceEngine() ?? Engine.NANO) : Engine.CLOUD;
            const modelId = engine === Engine.CLOUD ? attempt.handle.cloudModel : MODEL_IDS[engine];
            const event = finish("model", engine, modelId, attempt.handle.mode, attempt.reasons);
            return { status: "model", value: attempt.value, event };
        } catch (error) {
            if (!isModelFailure(error)) throw error;
            const reasons = [...decision.reasons, ReasonCode.RULES_NO_MODEL];
            const value = request.fallback();
            return { status: "rules", value, event: finish("rules", Engine.RULES, MODEL_IDS.RULES, null, reasons) };
        }
    }

    /** Stores a finished row. The call's answer doesn't depend on it, so a failure here is the store's to report. */
    private record(event: AiEvent): void {
        void Promise.resolve()
            .then(() => this.context.onEvent(event))
            .catch(() => undefined);
    }

    private routeRequest(request: TaskRequest<AiTask>): RouteRequest {
        const parts = Object.values(request.vars);
        const text = parts.map((part) => part.text).join("\n");
        const language = LanguageDetector.detect(text);
        const category = SensitivityClassifier.classify(text);
        const origin = mostRestrictive(parts.map((part) => part.origin));
        const readable = textThatCouldLeave(request, origin, text).every((part) =>
            SensitivityClassifier.reads(part, LanguageDetector.detect(part).code),
        );
        const sensitivity = mostProtective(
            request.storedSensitivity ?? SensitivityLevel.PUBLIC,
            sensitivityLevel(category),
        );
        const remote = this.context.remote();
        return {
            task: request.task,
            origin,
            sensitivity,
            // A match is a known answer in any language, and totals are Munin's own labels and numbers. Otherwise a
            // clean result counts only where the lexicons can actually read the text.
            sensitivityKnown: category !== SensitivityCategory.NONE || origin === DataOrigin.USER_AGGREGATE || readable,
            language,
            estimatedTokens: TokenEstimator.estimate(`${TASK_SPECS[request.task].system}\n${text}`),
            device: this.context.device(),
            mode: this.context.mode(),
            cloud: this.context.cloud(),
            nanoTokenBudget: remote.nanoInputTokenBudget,
            gemmaTokenBudget: remote.gemmaInputTokenBudget,
        };
    }

    /** Routes the request; a `SCREEN_FIRST` decision runs the on-device screen and routes again with its verdict. */
    private async decide(request: TaskRequest<AiTask>, routeRequest: RouteRequest): Promise<RouteDecision> {
        const decision = PrivacyRouter.route(routeRequest);
        if (decision.route !== Route.SCREEN_FIRST) return decision;
        const text = Object.values(request.vars)
            .map((part) => part.text)
            .join("\n");
        // A screen that can't answer leaves the request on the device.
        const category = await this.screen(text, routeRequest.language);
        return PrivacyRouter.route({
            ...routeRequest,
            sensitivity: mostProtective(
                routeRequest.sensitivity,
                category === null ? SensitivityLevel.PERSONAL : sensitivityLevel(category),
            ),
            sensitivityKnown: true,
        });
    }

    private async screen(text: string, language: DetectedLanguage): Promise<SensitivityCategory | null> {
        const prompt = devicePrompt(AiTask.SENSITIVITY_SCREEN, { text: PrivateText.of(text) });
        const startedAt = this.context.now();
        const engine = this.context.onDeviceEngine();
        let category: SensitivityCategory | null = null;
        try {
            const handle = this.context.handles.onlyOnDevice(prompt, language.code);
            const parsed = await this.generateParsed(AiTask.SENSITIVITY_SCREEN, handle, prompt.user);
            category = parsed.value.category;
        } catch (error) {
            if (!isModelFailure(error)) throw error;
        }
        this.record({
            id: this.context.newId(),
            at: startedAt,
            task: AiTask.SENSITIVITY_SCREEN,
            route: Route.ON_DEVICE_ONLY,
            origin: DataOrigin.CREATOR_TEXT,
            payload: PayloadForm.FULL,
            engine: category === null || engine === null ? Engine.RULES : engine,
            modelId: category === null || engine === null ? MODEL_IDS.RULES : MODEL_IDS[engine],
            inferenceMode: "only_on_device",
            reasons: [ReasonCode.SCREENED_ON_DEVICE],
            latencyMs: this.context.now() - startedAt,
            estimatedTokens: TokenEstimator.estimate(prompt.user),
            status: category === null ? "rules" : "model",
            sends: [],
        });
        return category;
    }

    private async attempt<K extends AiTask>(
        request: TaskRequest<K>,
        decision: RouteDecision,
        language: DetectedLanguage,
        onText: ((text: string) => void) | null,
        onSend: (record: EgressRecord) => Promise<void>,
    ): Promise<Attempt<TaskOutputs[K]>> {
        const { handles } = this.context;
        if (decision.route === Route.ON_DEVICE_ONLY) {
            const prompt: DevicePrompt = devicePrompt(request.task, request.vars);
            const handle = handles.onlyOnDevice(prompt, language.code);
            const parsed = await this.call(request.task, handle, prompt.user, onText);
            return { ...parsed, handle, reasons: decision.reasons };
        }
        if (!mayUseCloud(decision.route)) throw new CallFailed(`unexpected route ${decision.route}`);

        const prompt = this.cloudPromptFor(request, decision);
        const permitted = <T>(call: () => Promise<T>): Promise<T> => this.context.guard.withPermit(onSend, call);

        if (decision.route === Route.ONLY_IN_CLOUD) {
            const handle = await handles.onlyInCloud(prompt, language.code);
            const parsed = await permitted(() => this.call(request.task, handle, prompt.user, onText));
            return { ...parsed, handle, reasons: decision.reasons };
        }

        let handle: ModelHandle;
        try {
            handle =
                decision.route === Route.PREFER_IN_CLOUD
                    ? await handles.preferInCloud(prompt, language.code)
                    : await handles.preferOnDevice(prompt, language.code);
        } catch (error) {
            // The cloud couldn't start (App Check, say). This public text may still run on the device.
            if (!isModelFailure(error)) throw error;
            const device = handles.onlyOnDevice(prompt, language.code);
            const parsed = await this.call(request.task, device, prompt.user, onText);
            return { ...parsed, handle: device, reasons: decision.reasons };
        }
        try {
            const parsed = await permitted(() => this.call(request.task, handle, prompt.user, onText));
            return { ...parsed, handle, reasons: decision.reasons };
        } catch (error) {
            // The SDK doesn't fall back when the on-device engine fails mid-call, so Munin does, for this public data.
            if (decision.route !== Route.PREFER_ON_DEVICE || !isModelFailure(error) || !this.cloudStillUsable()) {
                throw error;
            }
            const cloud = await handles.onlyInCloud(prompt, language.code);
            const parsed = await permitted(() => this.call(request.task, cloud, prompt.user, onText));
            return { ...parsed, handle: cloud, reasons: [ReasonCode.CLOUD_ON_DEVICE_FAILED] };
        }
    }

    private cloudStillUsable(): boolean {
        const cloud = this.context.cloud();
        return (
            !this.context.guard.sealed &&
            this.context.device().online &&
            cloud.configured &&
            cloud.enabled &&
            cloud.budgetLeft > 0
        );
    }

    private cloudPromptFor(request: TaskRequest<AiTask>, decision: RouteDecision): CloudPrompt {
        const vars: Readonly<Record<string, DeviceText>> =
            decision.payload === PayloadForm.MINIMIZED ? { ...request.vars, ...request.minimized } : request.vars;
        const safe: Readonly<Record<string, CloudText>> | null = asCloudVars(vars);
        if (safe === null) throw new EgressBlockedError(`${request.task}: private text can't go to the cloud`);
        return cloudPrompt(request.task, safe);
    }

    private async call<K extends AiTask>(
        task: K,
        handle: ModelHandle,
        input: string,
        onText: ((text: string) => void) | null,
    ): Promise<{ value: TaskOutputs[K]; reply: ModelReply }> {
        if (onText !== null && TASK_SPECS[task].schema === null) {
            const reply = await handle.stream(input, onText);
            const parsed = parseTaskOutput(task, reply.text);
            if (!parsed.ok) throw new CallFailed(parsed.error);
            return { value: parsed.value, reply };
        }
        return this.generateParsed(task, handle, input);
    }

    /** Generates and validates, with exactly one repair turn on the same handle. */
    private async generateParsed<K extends AiTask>(
        task: K,
        handle: ModelHandle,
        input: string,
    ): Promise<{ value: TaskOutputs[K]; reply: ModelReply }> {
        const reply = await handle.generate(input);
        const parsed = parseTaskOutput(task, reply.text);
        if (parsed.ok) return { value: parsed.value, reply };
        const repaired = await handle.generate(repairInput(task, input, reply.text, parsed.error));
        const reparsed = parseTaskOutput(task, repaired.text);
        if (!reparsed.ok) throw new CallFailed(`${task}: invalid output after repair: ${reparsed.error}`);
        return { value: reparsed.value, reply: repaired };
    }
}

/**
 * What the lexicons must be able to read before this request may be considered for the cloud. A creator's text goes
 * whole. A personal request can only ever go in its minimized form, so that is what's judged, with the person's own
 * words on their own: English card text beside a question in another language doesn't vouch for it.
 */
function textThatCouldLeave(request: TaskRequest<AiTask>, origin: DataOrigin, text: string): readonly string[] {
    if (origin === DataOrigin.CREATOR_TEXT) return [text];
    const minimized = Object.values(request.minimized ?? {});
    const own = minimized.filter((part) => part.origin === DataOrigin.USER_PRIVATE).map((part) => part.text);
    const creator = minimized
        .filter((part) => part.origin === DataOrigin.CREATOR_TEXT && part.text !== EMPTY_HISTORY)
        .map((part) => part.text)
        .join("\n");
    return creator === "" ? own : [...own, creator];
}

/** Anything a model or its SDK can throw counts as a failed call; only programming errors propagate. */
function isModelFailure(error: unknown): boolean {
    return !(error instanceof RangeError || error instanceof ReferenceError);
}
