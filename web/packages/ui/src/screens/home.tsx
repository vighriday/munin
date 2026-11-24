import { flightTotals, formatBytes } from "@munin/memory";
import type { JSX } from "preact";
import { useState } from "preact/hooks";
import { AppLink, EmptyState, Notice, ReelSlip, useFocusOnArrival, Working } from "../components.tsx";
import type { AppModel } from "../model.ts";
import { navigate } from "../router.ts";

const RECENT = 12;

export function Home({
    model,
    captures = false,
}: {
    readonly model: AppModel;
    /** This surface fills the memory by capturing, so an empty one says how to start. */
    readonly captures?: boolean;
}): JSX.Element {
    const [query, setQuery] = useState("");
    const heading = useFocusOnArrival();
    const reels = model.openReels;

    if (model.reels.length === 0) {
        return (
            <main id="main" class="page">
                <EmptyState
                    title="Your memory is empty"
                    action={
                        <button type="button" class="button button-primary" onClick={() => void model.loadSample()}>
                            Load sample reels
                        </button>
                    }
                >
                    {captures
                        ? "Turn on a site above and watch a Short or a reel, or load the sample reels to try every part of Munin."
                        : "Load the sample reels to try every part of Munin."}
                </EmptyState>
            </main>
        );
    }

    const recent = reels.slice(0, RECENT);
    // The shelf below shows what the first one can't, so no reel appears twice on the page.
    const revisit = reels
        .slice(RECENT)
        .filter((reel) => reel.rewatched || reel.saved)
        .slice(0, RECENT);
    const totals = flightTotals(model.events, model.now());
    const unread = model.unreadReels.length;
    const progress = model.catchUpProgress;

    const submit = (event: Event): void => {
        event.preventDefault();
        const question = query.trim();
        // The question travels in the history entry: a URL would hand it to the server on the next reload.
        navigate("/ask", question === "" ? undefined : question);
    };

    return (
        <main id="main" class="page">
            <section class="hero">
                <h1 ref={heading} tabIndex={-1}>
                    Your scroll, <em class="title-word">remembered.</em>
                </h1>
                <form class="ask-box" role="search" onSubmit={submit}>
                    <label class="visually-hidden" htmlFor="home-question">
                        Ask Munin about something you watched
                    </label>
                    <input
                        id="home-question"
                        type="search"
                        placeholder="What was that dal recipe?"
                        value={query}
                        onInput={(event) => {
                            setQuery(event.currentTarget.value);
                        }}
                    />
                    <button type="submit" class="button button-primary">
                        Ask
                    </button>
                </form>
                <p class="hero-note">
                    {String(model.reels.length)} reels in this browser, encrypted.{" "}
                    <AppLink href="/privacy">
                        {formatBytes(totals.historyBytes)} of your searches and viewing data sent,{" "}
                        {String(totals.imagesSent)} images sent
                        {model.ledgerClearedAt !== null && " since you last cleared the list"}
                    </AppLink>
                    .
                </p>
            </section>

            {progress !== null ? (
                <Notice>
                    <Working>
                        Reading reel {String(Math.min(progress.done + 1, progress.total))} of {String(progress.total)}
                    </Working>
                    <button
                        type="button"
                        class="button"
                        onClick={() => {
                            model.cancelCatchUp();
                        }}
                    >
                        Stop
                    </button>
                </Notice>
            ) : unread > 0 && model.hasEngine ? (
                <Notice>
                    <p>
                        {String(unread)} {unread === 1 ? "reel hasn't" : "reels haven't"} been read by an AI engine yet.
                        The router picks where each one runs.
                    </p>
                    <button type="button" class="button" onClick={() => void model.catchUp()}>
                        Read {String(unread)} {unread === 1 ? "reel" : "reels"}
                    </button>
                </Notice>
            ) : !model.hasEngine ? (
                <Notice>
                    <p>Cards are built with Munin's rules for now. An AI engine would read the reels more closely.</p>
                    <AppLink class="button" href="/privacy/engines">
                        Set up an engine
                    </AppLink>
                </Notice>
            ) : null}

            <section aria-labelledby="recent-heading">
                <h2 id="recent-heading">Recently watched</h2>
                <div class="slips" tabIndex={0} role="group" aria-labelledby="recent-heading">
                    {recent.map((reel) => (
                        <ReelSlip key={reel.id} reel={reel} />
                    ))}
                </div>
            </section>

            {revisit.length > 0 && (
                <section aria-labelledby="revisit-heading">
                    <h2 id="revisit-heading">Worth going back to</h2>
                    <p class="section-note">The ones you saved or watched twice.</p>
                    <div class="slips" tabIndex={0} role="group" aria-labelledby="revisit-heading">
                        {revisit.map((reel) => (
                            <ReelSlip key={reel.id} reel={reel} />
                        ))}
                    </div>
                </section>
            )}
        </main>
    );
}
