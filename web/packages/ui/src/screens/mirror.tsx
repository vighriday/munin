import type { Tally, WeekTotals } from "@munin/memory";
import type { JSX } from "preact";
import { useEffect, useState } from "preact/hooks";
import { EmptyState, EngineChip, Notice, PageTitle, Working } from "../components.tsx";
import type { AppModel, Narratives } from "../model.ts";

const LANGUAGE_NAMES: Readonly<Record<string, string>> = {
    en: "English",
    hi: "Hindi",
    "hi-Latn": "Hinglish",
    es: "Spanish",
};

function Bars({ title, items }: { readonly title: string; readonly items: readonly Tally[] }): JSX.Element {
    const top = Math.max(1, ...items.map((item) => item.count));
    return (
        <section class="bars-block">
            <h2>{title}</h2>
            {items.length === 0 ? (
                <p class="section-note">Nothing yet.</p>
            ) : (
                <ul class="bars">
                    {items.slice(0, 6).map((item) => (
                        <li key={item.label}>
                            <span class="bar-label">{item.label}</span>
                            <span class="bar-track" aria-hidden="true">
                                <span class="bar-fill" style={{ width: `${String((item.count / top) * 100)}%` }} />
                            </span>
                            <span class="bar-count">{item.count}</span>
                        </li>
                    ))}
                </ul>
            )}
        </section>
    );
}

function Days({ week }: { readonly week: WeekTotals }): JSX.Element {
    const top = Math.max(1, ...week.byDay);
    const summary = week.byDay.map((count, index) => `${String(7 - index)} days ago: ${String(count)}`).join(", ");
    return (
        <section class="days-block">
            <h2>Reels per day</h2>
            <div class="days" role="img" aria-label={summary}>
                {week.byDay.map((count, index) => (
                    <span key={String(index)} class="day">
                        <span class="day-bar" style={{ height: `${String(Math.max(4, (count / top) * 100))}%` }} />
                        <span class="day-count">{count}</span>
                    </span>
                ))}
            </div>
            <p class="section-note">Oldest on the left, today on the right.</p>
        </section>
    );
}

export function MirrorScreen({ model }: { readonly model: AppModel }): JSX.Element {
    const [narratives, setNarratives] = useState<Narratives | null>(model.narratives);
    const [failed, setFailed] = useState(false);

    useEffect(() => {
        let current = true;
        if (model.reels.length === 0) return undefined;
        setFailed(false);
        model
            .writeNarratives()
            .then((written) => {
                if (current) setNarratives(written);
            })
            .catch(() => {
                if (current) setFailed(true);
            });
        return () => {
            current = false;
        };
    }, [model, model.reels.length]);

    if (model.reels.length === 0) {
        return (
            <main id="main" class="page">
                <PageTitle>Mirror</PageTitle>
                <EmptyState title="Nothing to reflect yet">
                    Once there are reels in your memory, your week shows up here.
                </EmptyState>
            </main>
        );
    }

    const { thisWeek, lastWeek } = model.mirror;
    const languages = thisWeek.languages.map((item) => ({
        ...item,
        label: LANGUAGE_NAMES[item.label] ?? item.label,
    }));

    return (
        <main id="main" class="page">
            <PageTitle lead="What your last seven days of watching added up to. Only totals are used here.">
                Mirror
            </PageTitle>
            <section class="narrative" aria-label="This week">
                {narratives === null ? (
                    failed ? (
                        <Notice tone="error">This week's summary couldn't be written.</Notice>
                    ) : (
                        <Working>Writing your week…</Working>
                    )
                ) : (
                    <>
                        <p class="narrative-text">{narratives.mirror.value}</p>
                        <EngineChip provenance={narratives.mirror.provenance} model={model} />
                    </>
                )}
            </section>
            <dl class="stats">
                <div>
                    <dt>Reels</dt>
                    <dd>{thisWeek.reels}</dd>
                </div>
                <div>
                    <dt>Minutes</dt>
                    <dd>{thisWeek.minutes}</dd>
                </div>
                <div>
                    <dt>Watched twice</dt>
                    <dd>{thisWeek.rewatched}</dd>
                </div>
                <div>
                    <dt>Saved</dt>
                    <dd>{thisWeek.saved}</dd>
                </div>
            </dl>
            <div class="mirror-grid">
                <Days week={thisWeek} />
                <Bars title="Topics" items={thisWeek.topics} />
                <Bars title="Creators" items={thisWeek.creators} />
                <Bars title="Languages" items={languages} />
            </div>
            {thisWeek.sensitive > 0 && (
                <p class="section-note">
                    {thisWeek.sensitive} {thisWeek.sensitive === 1 ? "reel" : "reels"} on sensitive topics counted in
                    the totals and left out of the lists.
                </p>
            )}
            <section class="narrative" aria-labelledby="changed-heading">
                <h2 id="changed-heading">What changed</h2>
                {narratives !== null && (
                    <>
                        <p>{narratives.weekly.value}</p>
                        <EngineChip provenance={narratives.weekly.provenance} model={model} />
                    </>
                )}
                <p class="section-note">
                    Last week: {lastWeek.reels} reels, {lastWeek.minutes} minutes.
                </p>
            </section>
        </main>
    );
}
