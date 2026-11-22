import { CardKind } from "@munin/ai";
import { cardFor, type Reel } from "@munin/memory";
import type { JSX } from "preact";
import { useState } from "preact/hooks";
import { AppLink, EmptyState, KIND_LABELS, PageTitle, ReelSlip } from "../components.tsx";
import type { AppModel } from "../model.ts";

const KINDS = Object.values(CardKind);

function isKind(value: string | null): value is CardKind {
    return value !== null && (KINDS as readonly string[]).includes(value);
}

function countByKind(reels: readonly Reel[]): Map<CardKind, number> {
    const counts = new Map<CardKind, number>();
    for (const reel of reels) {
        const { kind } = cardFor(reel).content;
        counts.set(kind, (counts.get(kind) ?? 0) + 1);
    }
    return counts;
}

export function Cards({ model, kind }: { readonly model: AppModel; readonly kind: string | null }): JSX.Element {
    const [showPrivate, setShowPrivate] = useState(false);
    const selected = isKind(kind) ? kind : null;
    const open = model.openReels;
    const hidden = model.sensitiveReels;
    // Sensitive reels stay off this list unless the person asks to see them here: the one deliberate exception, since
    // it is their own explicit choice on their own screen, and nothing about them is sent anywhere by showing them.
    const pool = showPrivate ? [...open, ...hidden] : open;
    const counts = countByKind(pool);
    const shown = selected === null ? pool : pool.filter((reel) => cardFor(reel).content.kind === selected);

    return (
        <main id="main" class="page">
            <PageTitle lead="Everything Munin pulled out of what you watched: ingredients, steps, prices, places.">
                Cards
            </PageTitle>
            <nav class="filters" aria-label="Filter cards by kind">
                <AppLink class="pill" href="/cards" aria-current={selected === null ? "true" : undefined}>
                    All {pool.length}
                </AppLink>
                {KINDS.filter((option) => (counts.get(option) ?? 0) > 0).map((option) => (
                    <AppLink
                        key={option}
                        class="pill"
                        href={`/cards?kind=${option}`}
                        aria-current={selected === option ? "true" : undefined}
                    >
                        {KIND_LABELS[option]} {counts.get(option)}
                    </AppLink>
                ))}
            </nav>
            {shown.length === 0 ? (
                <EmptyState
                    title="No cards here"
                    action={
                        <AppLink class="button" href="/cards">
                            Show all cards
                        </AppLink>
                    }
                >
                    Nothing of this kind is in your memory yet.
                </EmptyState>
            ) : (
                <div class="slip-grid">
                    {shown.map((reel) => (
                        <ReelSlip key={reel.id} reel={reel} />
                    ))}
                </div>
            )}
            {hidden.length > 0 && (
                <p class="section-note private-toggle">
                    {showPrivate
                        ? "Reels about health and money are showing. They still never leave this device."
                        : `${String(hidden.length)} reels about health or money are hidden here. They never leave this device.`}{" "}
                    <button
                        type="button"
                        class="link-button"
                        aria-pressed={showPrivate}
                        onClick={() => {
                            setShowPrivate(!showPrivate);
                        }}
                    >
                        {showPrivate ? "Hide them" : "Show them"}
                    </button>
                </p>
            )}
        </main>
    );
}
