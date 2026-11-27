// The app's state and actions. Screens read from here and call these; every AI call goes through the inference service,
// so the router decides each one and the ledger records it.

import {
    Engine,
    MinimizedText,
    PrivateText,
    PublicText,
    reasonText,
    sensitivityLevel,
    type AiEvent,
    type AiOutcome,
    type AiStatus,
    type CardDraft,
    type MuninAi,
    type QueryPlan,
    type ServiceRequest,
    type TaskRequest,
} from "@munin/ai";
import {
    acceptQuiz,
    answerGrounded,
    buildMirror,
    cardFor,
    cardText,
    citationsValid,
    groundDraft,
    groundSummary,
    isSensitive,
    memoriesForPrompt,
    pickRound,
    planQuery,
    PROMPT_SOURCES,
    quizFacts,
    reelsFromSample,
    ruleAnswer,
    ruleMirrorNarrative,
    ruleQuestion,
    ruleWeeklyNarrative,
    SAMPLE_SOURCE,
    searchReels,
    totalsRecord,
    totalsText,
    translationKeepsNumbers,
    words,
    type ChallengeQuestion,
    type MemoryStore,
    type Mirror,
    type Provenance,
    type QuizFact,
    type Reel,
    type SampleFile,
    type SearchHit,
} from "@munin/memory";
import { AiTask, mayUseCloud, PrivacyMode, Route } from "@munin/router";

const SETTING_ONBOARDED = "onboarded";
const SETTING_MODE = "privacyMode";
const SETTING_NARRATIVES = "narratives";
const SETTING_LEDGER_CLEARED = "ledgerClearedAt";
const ROUND_SIZE = 5;

// Reels in a row with no model answer before a catch-up stops, rather than spending the cloud budget on failures.
const MAX_CATCH_UP_MISSES = 3;
const REFUSED_ANSWER = "Munin doesn't process anything about children, so this question was not run.";

/** An AI answer with what the chip needs to say. */
export interface Attributed<T> {
    readonly value: T;
    readonly provenance: Provenance;
}

export interface AskResult {
    readonly question: string;
    readonly status: "answered" | "no-match" | "refused";
    readonly answer: Attributed<string>;
    readonly hits: readonly SearchHit[];
    readonly plan: QueryPlan;
}

export interface ChatTurn {
    readonly role: "you" | "munin";
    readonly text: string;
    /** A suggested question is template text, so unlike a typed one it isn't the user's own words. */
    readonly suggested: boolean;
    readonly provenance?: Provenance;
}

export interface CatchUpProgress {
    readonly done: number;
    readonly total: number;
}

export interface Narratives {
    readonly key: string;
    readonly mirror: Attributed<string>;
    readonly weekly: Attributed<string>;
}

/** How open tabs tell each other about a change of mode or an erase: a `BroadcastChannel` in the browser. */
export interface AppChannel {
    postMessage(message: unknown): void;
    addEventListener(type: "message", listener: (event: MessageEvent<unknown>) => void): void;
}

export interface AppDeps {
    readonly ai: MuninAi;
    readonly store: MemoryStore;
    readonly loadSample: () => Promise<SampleFile>;
    readonly now?: () => number;
    readonly channel?: AppChannel;
    /** What this tab does when another tab has erased everything. */
    readonly reload?: () => void;
    /** Runs before an erase, so that nothing writes to the memory while it goes: the extension stops capturing. */
    readonly beforeErase?: () => Promise<void>;
}

/**
 * The order to read reels in. On the device, what the person saved or rewatched goes first. When captions may go to the
 * cloud, that order would itself tell the cloud which reels mattered, so it is shuffled.
 */
export function catchUpOrder(
    reels: readonly Reel[],
    cloudMayRun: boolean,
    random: () => number = Math.random,
): readonly Reel[] {
    const queue = [...reels];
    if (!cloudMayRun) {
        return queue.sort(
            (a, b) => Number(b.saved || b.rewatched) - Number(a.saved || a.rewatched) || b.watchedAt - a.watchedAt,
        );
    }
    return queue
        .map((reel) => ({ reel, key: random() }))
        .sort((a, b) => a.key - b.key)
        .map(({ reel }) => reel);
}

function provenanceOf(event: AiEvent): Provenance {
    return { engine: event.engine, modelId: event.modelId, route: event.route, reasons: event.reasons, at: event.at };
}

/** The suggested questions for a card, by kind. Each is fixed text about the creator's own card. */
export function suggestedQuestions(kind: string): readonly string[] {
    switch (kind) {
        case "RECIPE":
            return ["Make it vegetarian", "Scale to four servings", "What can replace this ingredient?"];
        case "WORKOUT":
            return ["Make this easier", "How long does this take?", "What muscles does this work?"];
        case "PRODUCT":
            return ["What should I check before buying?", "What is it best for?"];
        case "PLACE":
            return ["Is this place open late?", "What should I order or see?"];
        case "TUTORIAL":
            return ["What tools do I need?", "What's the trickiest step?"];
        case "OPINION":
            return ["What's the main argument?", "What's the other side?"];
        default:
            return ["Summarize this in one line"];
    }
}

export class AppModel {
    readonly ai: MuninAi;
    readonly store: MemoryStore;
    private readonly loadSampleFile: () => Promise<SampleFile>;
    private readonly clock: () => number;
    private readonly listeners = new Set<() => void>();
    private catchUpAbort: AbortController | null = null;
    private progress: CatchUpProgress | null = null;
    private lastError: string | null = null;
    private readonly channel: AppChannel | undefined;
    private readonly beforeErase: (() => Promise<void>) | undefined;
    private readonly readable = new Map<string, boolean>();
    private readableKey = "";

    constructor(deps: AppDeps) {
        this.ai = deps.ai;
        this.store = deps.store;
        this.loadSampleFile = deps.loadSample;
        this.clock = deps.now ?? Date.now;
        this.channel = deps.channel;
        this.beforeErase = deps.beforeErase;
        const reload =
            deps.reload ??
            ((): void => {
                location.reload();
            });
        this.ai.subscribe(() => {
            this.notify();
        });
        this.channel?.addEventListener("message", ({ data }) => {
            if (typeof data !== "object" || data === null) return;
            const { type, mode, id } = data as { type?: unknown; mode?: unknown; id?: unknown };
            if (type === "erased") reload();
            // The extension's service worker changed a reel in the shared store.
            if (type === "reel-changed" && typeof id === "string") {
                void this.store.refreshReel(id).then(
                    () => {
                        this.notify();
                    },
                    () => undefined,
                );
            }
            // Sealed in one tab has to mean Sealed in all of them.
            if (type === "mode" && Object.values(PrivacyMode).includes(mode as PrivacyMode)) {
                void this.ai.setMode(mode as PrivacyMode).then(() => {
                    this.notify();
                });
            }
        });
    }

    subscribe(listener: () => void): () => void {
        this.listeners.add(listener);
        return () => {
            this.listeners.delete(listener);
        };
    }

    private notify(): void {
        for (const listener of this.listeners) listener();
    }

    /** Records a ledger row. If it can't be stored this rejects, and a request waiting on it isn't sent. */
    async record(event: AiEvent): Promise<void> {
        try {
            await this.store.appendEvent(event);
        } catch (error) {
            this.lastError = "A ledger entry could not be saved.";
            this.notify();
            throw error;
        }
        this.notify();
    }

    /** Records a request to a service other than the AI endpoint. */
    async recordService(request: ServiceRequest): Promise<void> {
        try {
            await this.store.appendService(request);
        } catch {
            this.lastError = "A ledger entry could not be saved.";
        }
        this.notify();
    }

    now(): number {
        return this.clock();
    }

    get status(): AiStatus {
        return this.ai.status;
    }

    get reels(): readonly Reel[] {
        return this.store.reels;
    }

    /** Reels safe to show on general surfaces. Sensitive ones appear only for a typed search or when asked for. */
    get openReels(): readonly Reel[] {
        return this.reels.filter((reel) => !isSensitive(reel));
    }

    get sensitiveReels(): readonly Reel[] {
        return this.reels.filter(isSensitive);
    }

    get events(): readonly AiEvent[] {
        return this.store.events;
    }

    get onboarded(): boolean {
        return this.store.setting(SETTING_ONBOARDED) === true;
    }

    get error(): string | null {
        return this.lastError;
    }

    clearError(): void {
        this.lastError = null;
        this.notify();
    }

    get catchUpProgress(): CatchUpProgress | null {
        return this.progress;
    }

    /** True when some AI engine could run right now, on the device or in the cloud. */
    get hasEngine(): boolean {
        const { engines, cloud } = this.status;
        return engines.active !== null || cloud.kind === "ready";
    }

    /**
     * The mode to start in. Until the person has made their choice in first run it is Sealed, so that nothing at all
     * leaves before they've been asked.
     */
    static savedMode(store: MemoryStore): PrivacyMode {
        if (store.setting(SETTING_ONBOARDED) !== true) return PrivacyMode.SEALED;
        const saved = store.setting(SETTING_MODE);
        return saved === PrivacyMode.SEALED || saved === PrivacyMode.BOOST ? saved : PrivacyMode.BALANCED;
    }

    async setMode(mode: PrivacyMode): Promise<void> {
        await this.ai.setMode(mode);
        this.channel?.postMessage({ type: "mode", mode });
        await this.store.setSetting(SETTING_MODE, mode);
        this.notify();
    }

    /** Finishes first run: the mode the user chose, then the sample memory unless they start with an empty one. */
    async completeFirstRun(mode: PrivacyMode, withSample = true): Promise<void> {
        await this.setMode(mode);
        if (withSample) await this.loadSample();
        await this.store.setSetting(SETTING_ONBOARDED, true);
        this.notify();
    }

    async loadSample(): Promise<void> {
        const file = await this.loadSampleFile();
        await this.store.putReels(reelsFromSample(file, this.clock()));
        this.notify();
    }

    async removeSample(): Promise<void> {
        await this.store.deleteReels(this.reels.filter((reel) => reel.source === SAMPLE_SOURCE).map((reel) => reel.id));
        await this.store.setSetting(SETTING_NARRATIVES, null);
        this.notify();
    }

    async clearLedger(): Promise<void> {
        await this.store.clearEvents();
        await this.store.setSetting(SETTING_LEDGER_CLEARED, this.clock());
        this.notify();
    }

    /** When the person last cleared the ledger, since the totals only count from then. */
    get ledgerClearedAt(): number | null {
        const cleared = this.store.setting(SETTING_LEDGER_CLEARED);
        return typeof cleared === "number" ? cleared : null;
    }

    /** Erases everything Munin stores in this browser, including the encryption key and any downloaded model. */
    async eraseEverything(): Promise<void> {
        this.cancelCatchUp();
        await this.beforeErase?.();
        await this.ai.bridge.remove().catch(() => undefined);
        await this.store.eraseEverything();
        this.channel?.postMessage({ type: "erased" });
    }

    // Ask Munin

    async ask(question: string, onText: (text: string) => void): Promise<AskResult> {
        const typed = PrivateText.of(question);
        const rulesPlan = planQuery(question);
        const planned = await this.ai.inference.run({
            task: AiTask.QUERY_PLAN,
            vars: { question: typed },
            minimized: { question: MinimizedText.question(typed) },
            fallback: () => rulesPlan,
        });
        if (planned.status === "refused") {
            return {
                question,
                status: "refused",
                answer: { value: REFUSED_ANSWER, provenance: provenanceOf(planned.event) },
                hits: [],
                plan: rulesPlan,
            };
        }
        // The rules' terms stay in the plan, so a thin model plan can't lose what the question plainly says. A model's
        // keywords must be words the person used: only its expansions may add to them, and those count for less.
        const said = new Set(words(question));
        const modelKeywords = planned.value.keywords.filter((keyword) =>
            words(keyword).every((word) => said.has(word)),
        );
        const plan: QueryPlan = {
            ...planned.value,
            keywords: [...new Set([...modelKeywords, ...rulesPlan.keywords])],
            expansions: [...new Set([...planned.value.expansions, ...rulesPlan.expansions])],
            creators: [...new Set([...planned.value.creators, ...rulesPlan.creators])],
        };
        const hits = searchReels(this.reels, plan, this.clock());
        if (hits.length === 0) {
            return {
                question,
                status: "no-match",
                answer: { value: ruleAnswer(hits), provenance: rulesProvenance(this.clock()) },
                hits,
                plan,
            };
        }
        const outcome = await this.ai.inference.stream(
            {
                task: AiTask.ANSWER,
                vars: { question: typed, memories: PrivateText.of(memoriesForPrompt(hits)) },
                fallback: () => ruleAnswer(hits),
            },
            onText,
        );
        if (outcome.status === "refused") {
            return {
                question,
                status: "refused",
                answer: { value: REFUSED_ANSWER, provenance: provenanceOf(outcome.event) },
                hits: [],
                plan,
            };
        }
        // An answer that cites a source it wasn't given, or says what its sources don't, can't be trusted, so the plain
        // list of matches replaces it. The sources are the same text the model was shown.
        const sources = hits.slice(0, PROMPT_SOURCES).map(({ reel }) => `${reel.creator}: ${reel.caption}`);
        const cited = citationsValid(outcome.value, sources.length) && answerGrounded(outcome.value, sources);
        return {
            question,
            status: "answered",
            answer: cited
                ? { value: outcome.value, provenance: provenanceOf(outcome.event) }
                : { value: ruleAnswer(hits), provenance: rulesProvenance(this.clock()) },
            hits,
            plan,
        };
    }

    // Reading reels

    /**
     * Reels an engine could read now and hasn't. The router decides: a sensitive reel, or one in a language the lexicons
     * can't check, may only be read on this device, so without an on-device engine it isn't waiting for anything.
     */
    get unreadReels(): readonly Reel[] {
        return this.reels.filter((reel) => reel.ai.readAt === undefined && this.canReadNow(reel));
    }

    // The answer depends only on the reel and these three states, and Home asks on every render.
    private canReadNow(reel: Reel): boolean {
        const { mode, cloud, engines } = this.status;
        const key = `${mode}|${cloud.kind}|${String(engines.active)}`;
        if (key !== this.readableKey) {
            this.readableKey = key;
            this.readable.clear();
        }
        let can = this.readable.get(reel.id);
        if (can === undefined) {
            const { route } = this.ai.inference.preview({
                task: AiTask.REEL_SUMMARY,
                vars: { caption: new PublicText(reel.caption) },
                storedSensitivity: sensitivityLevel(reel.sensitivity),
                fallback: () => ({ summary: "", topics: [] }),
            });
            can = route !== Route.RULES && route !== Route.DEFER && route !== Route.REFUSE;
            this.readable.set(reel.id, can);
        }
        return can;
    }

    private publicVars(reel: Reel): { caption: PublicText; creator: PublicText } {
        return { caption: new PublicText(reel.caption), creator: new PublicText(reel.creator) };
    }

    /**
     * Runs summary and card extraction on one reel, keeping only grounded model output. Returns whether a model
     * answered at all.
     */
    async readReel(reelId: string): Promise<boolean> {
        const reel = this.store.reel(reelId);
        if (reel === null) return false;
        const storedSensitivity = sensitivityLevel(reel.sensitivity);
        const { caption, creator } = this.publicVars(reel);
        const rules = cardFor({ ...reel, ai: {} }).content;

        const summary = await this.ai.inference.run({
            task: AiTask.REEL_SUMMARY,
            vars: { caption },
            storedSensitivity,
            fallback: () => ({ summary: rules.title, topics: [...reel.topics] }),
        });
        const draftFromRules = (): CardDraft => ({
            kind: rules.kind,
            title: rules.title,
            ingredients: rules.fields.ingredients.map((value) => value.text),
            steps: rules.fields.steps.map((value) => value.text),
            items: rules.fields.items.map((value) => value.text),
            places: rules.fields.places.map((value) => value.text),
            confidence: 0.8,
        });
        const card = await this.ai.inference.run({
            task: AiTask.CARD_EXTRACT,
            vars: { creator, caption },
            storedSensitivity,
            fallback: draftFromRules,
        });

        const answered = summary.status === "model" || card.status === "model";
        const current = this.store.reel(reelId);
        if (current === null) return answered;
        let ai = answered ? { ...current.ai, readAt: this.clock() } : current.ai;
        if (summary.status === "model" && groundSummary(summary.value.summary, reel.caption, reel.language)) {
            ai = { ...ai, summary: { value: summary.value, provenance: provenanceOf(summary.event) } };
        }
        if (card.status === "model") {
            const grounded = groundDraft(card.value, reel.caption);
            if (grounded !== null) ai = { ...ai, card: { value: grounded, provenance: provenanceOf(card.event) } };
        }
        if (ai !== current.ai) {
            // Onto the latest copy: capture may have added watch time while the model was thinking.
            await this.store.updateReel(reelId, (latest) =>
                latest === null ? null : { ...latest, ai: { ...latest.ai, ...ai } },
            );
        }
        this.notify();
        return answered;
    }

    /** Reads every unread reel, one at a time, until done, cancelled, or no engine is answering. */
    async catchUp(): Promise<void> {
        if (this.catchUpAbort !== null || !this.hasEngine) return;
        const abort = new AbortController();
        this.catchUpAbort = abort;
        const queue = catchUpOrder(this.unreadReels, this.status.cloud.kind === "ready");
        this.progress = { done: 0, total: queue.length };
        this.notify();
        // A getter the compiler would otherwise take as still true from the check above; it can change at any await.
        const engineGone = (): boolean => !this.hasEngine;
        let misses = 0;
        try {
            for (const [index, reel] of queue.entries()) {
                if (abort.signal.aborted || engineGone()) break;
                misses = (await this.readReel(reel.id)) ? 0 : misses + 1;
                this.progress = { done: index + 1, total: queue.length };
                this.notify();
                if (misses >= MAX_CATCH_UP_MISSES) {
                    this.lastError = "Munin stopped reading because no AI engine is answering. Try again later.";
                    break;
                }
            }
        } finally {
            this.catchUpAbort = null;
            this.progress = null;
            this.notify();
        }
    }

    cancelCatchUp(): void {
        this.catchUpAbort?.abort();
    }

    async translate(reelId: string): Promise<"translated" | "unavailable"> {
        const reel = this.store.reel(reelId);
        if (reel === null) return "unavailable";
        const outcome = await this.ai.inference.run({
            task: AiTask.TRANSLATE,
            vars: { caption: new PublicText(reel.caption) },
            storedSensitivity: sensitivityLevel(reel.sensitivity),
            fallback: () => ({ sourceLanguage: reel.language, englishText: "", notes: null }),
        });
        // Added, missing or changed numeric tokens can misreport the caption, so that draft isn't kept.
        if (outcome.status !== "model" || !translationKeepsNumbers(reel.caption, outcome.value.englishText)) {
            this.notify();
            return "unavailable";
        }
        const translation = { value: outcome.value, provenance: provenanceOf(outcome.event) };
        await this.store.updateReel(reelId, (latest) =>
            latest === null ? null : { ...latest, ai: { ...latest.ai, translation } },
        );
        this.notify();
        return "translated";
    }

    // Card chat

    private chatRequest(
        reel: Reel,
        question: string,
        suggested: boolean,
        history: readonly ChatTurn[],
    ): TaskRequest<"CARD_CHAT"> {
        const card = new PublicText(cardText(cardFor(reel).content));
        const past = history.map((turn) => `${turn.role === "you" ? "Person" : "Munin"}: ${turn.text}`).join("\n");
        const anyTyped = history.some((turn) => !turn.suggested);
        const historyText =
            history.length === 0 ? new PublicText("(none)") : anyTyped ? PrivateText.of(past) : new PublicText(past);
        const fallback = (): string =>
            "No AI engine can answer this right now. The card above has everything Munin knows about this reel.";
        if (suggested) {
            return {
                task: AiTask.CARD_CHAT,
                vars: { card, history: historyText, question: new PublicText(question) },
                minimized: {
                    card: MinimizedText.cardFields(card),
                    history: MinimizedText.literal("(none)"),
                    question: MinimizedText.question(PrivateText.of(question)),
                },
                storedSensitivity: sensitivityLevel(reel.sensitivity),
                fallback,
            };
        }
        const typed = PrivateText.of(question);
        return {
            task: AiTask.CARD_CHAT,
            vars: { card, history: historyText, question: typed },
            minimized: {
                card: MinimizedText.cardFields(card),
                history: MinimizedText.literal("(none)"),
                question: MinimizedText.question(typed),
            },
            storedSensitivity: sensitivityLevel(reel.sensitivity),
            fallback,
        };
    }

    /** True when this typed question would leave the device, so the user must be told first. */
    typedQuestionWouldSend(reel: Reel, question: string, history: readonly ChatTurn[]): boolean {
        const decision = this.ai.inference.preview(this.chatRequest(reel, question, false, history));
        return mayUseCloud(decision.route);
    }

    async chat(
        reelId: string,
        question: string,
        suggested: boolean,
        history: readonly ChatTurn[],
        onText: (text: string) => void,
    ): Promise<ChatTurn> {
        const reel = this.store.reel(reelId);
        if (reel === null) {
            return { role: "munin", text: "This reel is no longer in your memory.", suggested: false };
        }
        const outcome = await this.ai.inference.stream(this.chatRequest(reel, question, suggested, history), onText);
        return {
            role: "munin",
            text: outcome.status === "refused" ? REFUSED_ANSWER : outcome.value,
            suggested: false,
            provenance: provenanceOf(outcome.event),
        };
    }

    // Mirror

    get mirror(): Mirror {
        return buildMirror(this.reels, this.clock());
    }

    /** The saved narratives for the current totals, if any. */
    get narratives(): Narratives | null {
        const saved = (this.store.setting(SETTING_NARRATIVES) ?? null) as Narratives | null;
        return saved?.key === narrativeKey(this.mirror) ? saved : null;
    }

    /** Writes the two Mirror narratives. They run on totals only, and only once for the same totals. */
    async writeNarratives(): Promise<Narratives> {
        const existing = this.narratives;
        if (existing !== null) return existing;
        const mirror = this.mirror;
        const narrate = async (
            task: "MIRROR_NARRATIVE" | "WEEKLY_NARRATIVE",
            vars: TaskRequest<typeof task>["vars"],
            minimized: TaskRequest<typeof task>["minimized"],
            fallback: () => string,
        ): Promise<Attributed<string>> => {
            const outcome: AiOutcome<string> = await this.ai.inference.run({
                task,
                vars,
                ...(minimized === undefined ? {} : { minimized }),
                fallback,
            });
            return { value: outcome.value ?? fallback(), provenance: provenanceOf(outcome.event) };
        };
        const mirrorText = await narrate(
            AiTask.MIRROR_NARRATIVE,
            { totals: PrivateText.aggregate(totalsText(mirror.thisWeek)) },
            { totals: MinimizedText.totals(totalsRecord(mirror.thisWeek)) },
            () => ruleMirrorNarrative(mirror),
        );
        const weekly = await narrate(
            AiTask.WEEKLY_NARRATIVE,
            {
                thisWeek: PrivateText.aggregate(totalsText(mirror.thisWeek)),
                lastWeek: PrivateText.aggregate(totalsText(mirror.lastWeek)),
            },
            {
                thisWeek: MinimizedText.totals(totalsRecord(mirror.thisWeek)),
                lastWeek: MinimizedText.totals(totalsRecord(mirror.lastWeek)),
            },
            () => ruleWeeklyNarrative(mirror),
        );
        const narratives: Narratives = { key: narrativeKey(mirror), mirror: mirrorText, weekly };
        await this.store.setSetting(SETTING_NARRATIVES, narratives);
        this.notify();
        return narratives;
    }

    // Recall Challenge

    /** The facts for one round, or an empty list if the memory is too small to quiz. */
    startRound(seed: number): QuizFact[] {
        return pickRound(quizFacts(this.reels), ROUND_SIZE, seed);
    }

    /** One question: written by the on-device model if it stays true to the fact, otherwise by the rules. */
    async question(fact: QuizFact, seed: number): Promise<Attributed<ChallengeQuestion> | null> {
        const facts = quizFacts(this.reels);
        const rules = ruleQuestion(fact, facts, seed);
        if (rules === null) return null;
        const outcome = await this.ai.inference.run({
            task: AiTask.QUIZ,
            vars: { source: PrivateText.of(fact.source), fact: PrivateText.of(fact.fact) },
            fallback: () => rules,
        });
        if (outcome.status === "model") {
            const accepted = acceptQuiz(outcome.value, fact);
            if (accepted !== null) return { value: accepted, provenance: provenanceOf(outcome.event) };
        }
        return { value: rules, provenance: rulesProvenance(this.clock()) };
    }

    /** The sentence behind a chip's "why". */
    explain(provenance: Provenance): string {
        return provenance.reasons.map((code) => reasonText(code)).join(". ");
    }
}

function narrativeKey(mirror: Mirror): string {
    return [mirror.thisWeek.reels, mirror.thisWeek.minutes, mirror.lastWeek.reels].join(":");
}

/** The provenance of an answer that used no model at all. */
export function rulesProvenance(at: number): Provenance {
    return { engine: Engine.RULES, modelId: "rules", route: Route.RULES, reasons: ["RULES_NO_MODEL"], at };
}
