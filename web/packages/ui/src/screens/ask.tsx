import { cardFor } from "@munin/memory";
import type { JSX } from "preact";
import { useEffect, useLayoutEffect, useRef, useState } from "preact/hooks";
import { AppLink, EngineChip, htmlLang, KindLabel, Notice, PageTitle, Working } from "../components.tsx";
import type { AppModel, AskResult } from "../model.ts";
import { navigate } from "../router.ts";

const EXAMPLES = ["What was that dal recipe?", "receta con pollo", "a good place for momos", "core workout"];

export function Ask({ model, query }: { readonly model: AppModel; readonly query: string }): JSX.Element {
    const [input, setInput] = useState(query);
    const [result, setResult] = useState<AskResult | null>(null);
    const [streamed, setStreamed] = useState("");
    const [busy, setBusy] = useState(false);
    const [failed, setFailed] = useState(false);
    const latest = useRef(0);

    // Before the screen can take input, so it can never overwrite what someone has started typing.
    useLayoutEffect(() => {
        setInput(query);
    }, [query]);

    useEffect(() => {
        const question = query.trim();
        setResult(null);
        setStreamed("");
        setFailed(false);
        if (question === "") return;
        const run = ++latest.current;
        setBusy(true);
        model
            .ask(question, (text) => {
                if (run === latest.current) setStreamed(text);
            })
            .then((answer) => {
                if (run === latest.current) setResult(answer);
            })
            .catch(() => {
                if (run === latest.current) setFailed(true);
            })
            .finally(() => {
                if (run === latest.current) setBusy(false);
            });
    }, [model, query]);

    const submit = (event: Event): void => {
        event.preventDefault();
        const question = input.trim();
        if (question === "") return;
        navigate("/ask", question);
    };

    const { mode, engines, cloud } = model.status;
    // In Boost with no on-device model the typed words may be sent, so the page can't promise otherwise.
    const mayLeave = mode === "BOOST" && engines.active === null && cloud.kind === "ready";
    const lead = mayLeave
        ? "Search everything you've watched. In Boost, with no AI model on this device, the words you type may go to Gemini to plan the search. Your history doesn't."
        : "Search everything you've watched, in any of its languages. Your question stays on this device.";

    return (
        <main id="main" class="page page-narrow">
            <PageTitle lead={lead}>Ask Munin</PageTitle>
            <form class="ask-box" role="search" onSubmit={submit}>
                <label class="visually-hidden" htmlFor="ask-question">
                    Your question
                </label>
                <input
                    id="ask-question"
                    type="search"
                    placeholder="What was that dal recipe?"
                    value={input}
                    onInput={(event) => {
                        setInput(event.currentTarget.value);
                    }}
                />
                <button type="submit" class="button button-primary" disabled={busy}>
                    Ask
                </button>
            </form>

            {query.trim() === "" && (
                <div class="examples">
                    <p class="section-note">Try one of these:</p>
                    {EXAMPLES.map((example) => (
                        <button
                            key={example}
                            type="button"
                            class="pill"
                            onClick={() => {
                                navigate("/ask", example);
                            }}
                        >
                            {example}
                        </button>
                    ))}
                </div>
            )}

            {busy && streamed === "" && <Working>Searching your memory on this device…</Working>}
            {failed && <Notice tone="error">The search couldn't finish. Try asking again.</Notice>}

            {(result !== null || streamed !== "") && (
                <section class="answer" aria-live="polite" aria-label="Answer">
                    <p class="answer-text">{result?.answer.value ?? streamed}</p>
                    {result !== null && <EngineChip provenance={result.answer.provenance} model={model} />}
                </section>
            )}

            {result?.status === "no-match" && (
                <p class="section-note">
                    Try different words, or <AppLink href="/cards">browse your cards</AppLink>.
                </p>
            )}

            {result !== null && result.hits.length > 0 && (
                <section aria-labelledby="sources-heading">
                    <h2 id="sources-heading">From these reels</h2>
                    <ol class="sources">
                        {result.hits.map(({ reel }, index) => {
                            const { content } = cardFor(reel);
                            return (
                                <li key={reel.id}>
                                    <AppLink class="source" href={`/cards/${encodeURIComponent(reel.id)}`}>
                                        <span class="source-number">{index + 1}</span>
                                        <span class="source-body">
                                            <strong lang={htmlLang(reel.language)}>{content.title}</strong>
                                            <span class="source-meta">
                                                <KindLabel kind={content.kind} />
                                                {reel.creator}
                                            </span>
                                        </span>
                                    </AppLink>
                                </li>
                            );
                        })}
                    </ol>
                </section>
            )}
        </main>
    );
}
