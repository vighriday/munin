import { CardKind, type CardKind as CardKindType } from "@munin/ai";
import {
    cardFor,
    CONFIDENCE,
    isSensitive,
    sourceLabel,
    visibleValues,
    type CardFieldKey,
    type CardValue,
    type Reel,
} from "@munin/memory";
import type { JSX } from "preact";
import { useState } from "preact/hooks";
import {
    AppLink,
    EmptyState,
    EngineChip,
    htmlLang,
    Icon,
    KindLabel,
    Notice,
    PageTitle,
    Working,
} from "../components.tsx";
import { rulesProvenance, suggestedQuestions, type AppModel, type ChatTurn } from "../model.ts";

const LANGUAGE_NAMES: Readonly<Record<string, string>> = {
    en: "English",
    hi: "Hindi",
    "hi-Latn": "Hinglish",
    es: "Spanish",
};

function fieldHeading(key: CardFieldKey, kind: CardKindType): string {
    switch (key) {
        case "ingredients":
            return "Ingredients";
        case "steps":
            return kind === CardKind.WORKOUT ? "Sequence" : "Steps";
        case "places":
            return "Where";
        case "items":
            switch (kind) {
                case CardKind.WORKOUT:
                    return "Exercises";
                case CardKind.PRODUCT:
                    return "Details";
                case CardKind.TUTORIAL:
                    return "You'll need";
                case CardKind.OPINION:
                    return "The argument";
                default:
                    return "Key points";
            }
    }
}

function ValueText({
    value,
    language,
    fromModel,
}: {
    readonly value: CardValue;
    readonly language: string;
    readonly fromModel: boolean;
}): JSX.Element {
    return (
        <>
            <span lang={htmlLang(language)}>{value.text}</span>
            {/* The rules copy a caption's own words; only a model's paraphrase counts as inferred. */}
            {fromModel && value.confidence < CONFIDENCE.HIGH && <span class="inferred">inferred</span>}
        </>
    );
}

function Field({
    heading,
    values,
    ordered,
    language,
    fromModel,
}: {
    readonly heading: string;
    readonly values: readonly CardValue[];
    readonly ordered: boolean;
    readonly language: string;
    readonly fromModel: boolean;
}): JSX.Element | null {
    const shown = visibleValues(values);
    const held = values.length - shown.length;
    const [reveal, setReveal] = useState(false);
    const list = reveal ? visibleValues(values, true) : shown;
    if (values.length === 0) return null;
    const items = list.map((value) => (
        <li key={value.text}>
            <ValueText value={value} language={language} fromModel={fromModel} />
        </li>
    ));
    return (
        <section class="field">
            <h2>{heading}</h2>
            {ordered ? <ol>{items}</ol> : <ul>{items}</ul>}
            {held > 0 && !reveal && (
                <button
                    type="button"
                    class="link-button"
                    onClick={() => {
                        setReveal(true);
                    }}
                >
                    Show {held} less certain {held === 1 ? "detail" : "details"}
                </button>
            )}
        </section>
    );
}

function Translate({ model, reel }: { readonly model: AppModel; readonly reel: Reel }): JSX.Element | null {
    const [busy, setBusy] = useState(false);
    const [unavailable, setUnavailable] = useState(false);
    const translation = reel.ai.translation;
    if (reel.language === "en") return null;
    const name = LANGUAGE_NAMES[reel.language] ?? "another language";

    if (translation !== undefined) {
        return (
            <section class="translation">
                <h2>Translated from {name}</h2>
                <p class="caption-text">{translation.value.englishText}</p>
                {translation.value.notes !== null && <p class="fine">{translation.value.notes}</p>}
                <EngineChip provenance={translation.provenance} model={model} />
            </section>
        );
    }
    const run = async (): Promise<void> => {
        setBusy(true);
        setUnavailable(false);
        const result = await model.translate(reel.id).catch(() => "unavailable" as const);
        setBusy(false);
        setUnavailable(result === "unavailable");
    };
    return (
        <section class="translation">
            {busy ? (
                <Working>Translating…</Working>
            ) : (
                <button type="button" class="button" onClick={() => void run()}>
                    Translate from {name}
                </button>
            )}
            {unavailable && (
                <p class="fine" role="status">
                    {isSensitive(reel)
                        ? "This reel stays on this device, and no on-device engine can translate it right now."
                        : "No AI engine can translate this right now."}{" "}
                    <AppLink href="/privacy/engines">Check your engines</AppLink>.
                </p>
            )}
        </section>
    );
}

function Chat({
    model,
    reel,
    kind,
}: {
    readonly model: AppModel;
    readonly reel: Reel;
    readonly kind: string;
}): JSX.Element {
    const [turns, setTurns] = useState<readonly ChatTurn[]>([]);
    const [draft, setDraft] = useState("");
    const [partial, setPartial] = useState("");
    const [busy, setBusy] = useState(false);
    const [pendingSend, setPendingSend] = useState<string | null>(null);

    const send = async (question: string, suggested: boolean): Promise<void> => {
        const asked: ChatTurn = { role: "you", text: question, suggested };
        const history = turns;
        setTurns([...history, asked]);
        setDraft("");
        setPendingSend(null);
        setBusy(true);
        setPartial("");
        try {
            const reply = await model.chat(reel.id, question, suggested, history, setPartial);
            setTurns([...history, asked, reply]);
        } catch {
            setTurns([
                ...history,
                asked,
                { role: "munin", text: "That didn't go through. Try again.", suggested: false },
            ]);
        } finally {
            setPartial("");
            setBusy(false);
        }
    };

    const submit = (event: Event): void => {
        event.preventDefault();
        const question = draft.trim();
        if (question === "" || busy) return;
        // In Boost a typed question can leave the device, so the person is told first and has to agree.
        if (model.typedQuestionWouldSend(reel, question, turns)) setPendingSend(question);
        else void send(question, false);
    };

    return (
        <section class="chat" aria-labelledby="chat-heading">
            <h2 id="chat-heading">Ask about this card</h2>
            {turns.length > 0 && (
                <ul class="chat-log" aria-live="polite">
                    {turns.map((turn, index) => (
                        <li key={String(index)} class={`turn turn-${turn.role}`}>
                            <p>{turn.text}</p>
                            {turn.provenance !== undefined && <EngineChip provenance={turn.provenance} model={model} />}
                        </li>
                    ))}
                    {partial !== "" && (
                        <li class="turn turn-munin">
                            <p>{partial}</p>
                        </li>
                    )}
                </ul>
            )}
            {busy && partial === "" && <Working>Thinking…</Working>}
            <div class="suggestions">
                {suggestedQuestions(kind).map((question) => (
                    <button
                        key={question}
                        type="button"
                        class="pill"
                        disabled={busy}
                        onClick={() => void send(question, true)}
                    >
                        {question}
                    </button>
                ))}
            </div>
            {pendingSend !== null && (
                <Notice tone="ember">
                    <p>Your question will be sent to Gemini, with this card's fields and nothing from your history.</p>
                    <div class="row">
                        <button type="button" class="button button-ember" onClick={() => void send(pendingSend, false)}>
                            Send it
                        </button>
                        <button
                            type="button"
                            class="button"
                            onClick={() => {
                                setPendingSend(null);
                            }}
                        >
                            Keep it here
                        </button>
                    </div>
                </Notice>
            )}
            <form class="chat-form" onSubmit={submit}>
                <label class="visually-hidden" htmlFor="chat-input">
                    Your question about this card
                </label>
                <input
                    id="chat-input"
                    type="text"
                    placeholder="Ask your own question"
                    value={draft}
                    onInput={(event) => {
                        setDraft(event.currentTarget.value);
                    }}
                />
                <button type="submit" class="button" disabled={busy || draft.trim() === ""}>
                    Ask
                </button>
            </form>
        </section>
    );
}

export function CardScreen({ model, id }: { readonly model: AppModel; readonly id: string }): JSX.Element {
    const reel = model.store.reel(id);
    const [reading, setReading] = useState(false);
    if (reel === null) {
        return (
            <main id="main" class="page page-narrow">
                <EmptyState
                    title="This card is gone"
                    action={
                        <AppLink class="button" href="/cards">
                            Back to cards
                        </AppLink>
                    }
                >
                    The reel it came from isn't in your memory any more.
                </EmptyState>
            </main>
        );
    }
    const { content, provenance } = cardFor(reel);
    const summary = reel.ai.summary;
    const canRead = model.unreadReels.some((candidate) => candidate.id === reel.id) && model.hasEngine;

    const read = async (): Promise<void> => {
        setReading(true);
        await model.readReel(reel.id).catch(() => undefined);
        setReading(false);
    };

    const fields: readonly CardFieldKey[] = ["places", "ingredients", "items", "steps"];
    return (
        <main id="main" class="page page-narrow">
            <p class="breadcrumb">
                <AppLink href="/cards">Cards</AppLink>
            </p>
            <div class="card-head">
                <KindLabel kind={content.kind} />
                <PageTitle>
                    <span lang={htmlLang(reel.language)}>{content.title}</span>
                </PageTitle>
                <p class="card-meta">
                    {reel.creator}
                    {reel.saved && <span class="tag">Saved</span>}
                    {reel.rewatched && <span class="tag">Watched twice</span>}
                    <span class="tag">{sourceLabel(reel.source)}</span>
                    {reel.music !== undefined && <span class="tag">Music: {reel.music}</span>}
                </p>
            </div>
            {isSensitive(reel) && (
                <Notice>
                    <p class="with-icon">
                        <Icon name="lock" />
                        This reel touches a sensitive topic, so every AI task on it stays on this device.
                    </p>
                </Notice>
            )}
            {summary !== undefined && (
                <section class="summary">
                    <p>{summary.value.summary}</p>
                    <EngineChip provenance={summary.provenance} model={model} />
                </section>
            )}
            <div class="card-fields">
                {fields.map((key) => (
                    <Field
                        key={key}
                        heading={fieldHeading(key, content.kind)}
                        values={content.fields[key]}
                        ordered={key === "steps"}
                        language={reel.language}
                        fromModel={provenance !== null}
                    />
                ))}
            </div>
            <p class="card-source">
                {provenance === null ? (
                    <EngineChip
                        provenance={rulesProvenance(reel.watchedAt)}
                        model={model}
                        why="Munin's built-in rules read this card straight from the caption's own words."
                    />
                ) : (
                    <EngineChip provenance={provenance} model={model} />
                )}
                {canRead &&
                    (reading ? (
                        <Working>Reading this reel…</Working>
                    ) : (
                        <button type="button" class="button" onClick={() => void read()}>
                            Read with AI
                        </button>
                    ))}
            </p>
            <details class="caption">
                <summary>The creator's caption</summary>
                <p class="caption-text" lang={htmlLang(reel.language)}>
                    {reel.caption}
                </p>
            </details>
            <Translate model={model} reel={reel} />
            <Chat key={reel.id} model={model} reel={reel} kind={content.kind} />
        </main>
    );
}
