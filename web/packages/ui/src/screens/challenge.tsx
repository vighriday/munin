import type { ChallengeQuestion, QuizFact } from "@munin/memory";
import type { JSX } from "preact";
import { useEffect, useMemo, useState } from "preact/hooks";
import { AppLink, EmptyState, EngineChip, htmlLang, Notice, PageTitle, Working } from "../components.tsx";
import type { AppModel, Attributed } from "../model.ts";

export function Challenge({ model }: { readonly model: AppModel }): JSX.Element {
    const [seed, setSeed] = useState(() => model.now() % 100_000);
    const facts = useMemo<readonly QuizFact[]>(() => model.startRound(seed), [model, seed]);
    const [index, setIndex] = useState(0);
    const [score, setScore] = useState(0);
    const [question, setQuestion] = useState<Attributed<ChallengeQuestion> | null>(null);
    const [chosen, setChosen] = useState<number | null>(null);
    const [failed, setFailed] = useState(false);

    const fact = facts[index];

    useEffect(() => {
        let current = true;
        setQuestion(null);
        setChosen(null);
        setFailed(false);
        if (fact === undefined) return undefined;
        model
            .question(fact, seed + index)
            .then((next) => {
                if (!current) return;
                if (next === null) setFailed(true);
                else setQuestion(next);
            })
            .catch(() => {
                if (current) setFailed(true);
            });
        return () => {
            current = false;
        };
    }, [model, fact, seed, index]);

    const restart = (): void => {
        setSeed(seed + 1);
        setIndex(0);
        setScore(0);
    };

    if (facts.length === 0) {
        return (
            <main id="main" class="page page-narrow">
                <PageTitle>Recall Challenge</PageTitle>
                <EmptyState
                    title="Nothing to quiz yet"
                    action={
                        <AppLink class="button" href="/">
                            Go to Home
                        </AppLink>
                    }
                >
                    The challenge asks about facts from your cards. Add some reels to your memory first.
                </EmptyState>
            </main>
        );
    }

    if (fact === undefined) {
        return (
            <main id="main" class="page page-narrow">
                <PageTitle>Recall Challenge</PageTitle>
                <section class="score">
                    <p class="score-number">
                        {score}
                        <span> of {facts.length}</span>
                    </p>
                    <p>
                        {score === facts.length
                            ? "A clean sweep. You really did watch those."
                            : score === 0
                              ? "None stuck this time. That's what going back is for."
                              : "Some stuck. The rest are one tap away in your cards."}
                    </p>
                    <div class="row">
                        <button type="button" class="button button-primary" onClick={restart}>
                            Play another round
                        </button>
                        <AppLink class="button" href="/cards">
                            Review cards
                        </AppLink>
                    </div>
                </section>
            </main>
        );
    }

    const answered = chosen !== null;
    const correctIndex = question?.value.answerIndex ?? -1;

    return (
        <main id="main" class="page page-narrow">
            <PageTitle lead="Five questions, built from what you actually watched.">Recall Challenge</PageTitle>
            <div
                class="progress"
                role="progressbar"
                aria-label="Challenge progress"
                aria-valuemin={1}
                aria-valuemax={facts.length}
                aria-valuenow={index + 1}
                aria-valuetext={`Question ${String(index + 1)} of ${String(facts.length)}`}
            >
                {facts.map((item, position) => (
                    <span
                        key={item.reelId}
                        class="progress-step"
                        data-state={position < index ? "done" : position === index ? "current" : "next"}
                    />
                ))}
            </div>
            {failed && (
                <Notice tone="error">
                    <p>This question couldn't be written.</p>
                    <button
                        type="button"
                        class="button"
                        onClick={() => {
                            setIndex(index + 1);
                        }}
                    >
                        Skip it
                    </button>
                </Notice>
            )}
            {question === null && !failed && <Working>Writing a question…</Working>}
            {question !== null && (
                <section class="quiz">
                    <h2>{question.value.question}</h2>
                    <div class="options" role="group" aria-label="Answers">
                        {question.value.options.map((option, position) => {
                            const state = !answered
                                ? "idle"
                                : position === correctIndex
                                  ? "right"
                                  : position === chosen
                                    ? "wrong"
                                    : "idle";
                            return (
                                <button
                                    key={option}
                                    type="button"
                                    class="option"
                                    data-state={state}
                                    disabled={answered}
                                    onClick={() => {
                                        setChosen(position);
                                        if (position === correctIndex) setScore(score + 1);
                                    }}
                                >
                                    <span lang={htmlLang("")}>{option}</span>
                                    {state === "right" && <span class="option-mark">Correct</span>}
                                    {state === "wrong" && <span class="option-mark">Your answer</span>}
                                </button>
                            );
                        })}
                    </div>
                    <p class="quiz-foot">
                        <EngineChip provenance={question.provenance} model={model} />
                        {answered && (
                            <>
                                <AppLink href={`/cards/${encodeURIComponent(question.value.fact.reelId)}`}>
                                    See the card
                                </AppLink>
                                <button
                                    type="button"
                                    class="button button-primary"
                                    onClick={() => {
                                        setIndex(index + 1);
                                    }}
                                >
                                    {index + 1 === facts.length ? "See my score" : "Next question"}
                                </button>
                            </>
                        )}
                    </p>
                </section>
            )}
        </main>
    );
}
