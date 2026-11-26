import { PrivacyMode } from "@munin/router";
import type { JSX } from "preact";
import { useState } from "preact/hooks";
import { Notice, RavenMark } from "../components.tsx";
import type { AppModel } from "../model.ts";
import { ModePicker } from "./mode-picker.tsx";

/** The first visit: what Munin is, how far its AI may reach, and a memory to try it with. */
export function FirstRun({
    model,
    startsEmpty = false,
}: {
    readonly model: AppModel;
    /** Offer an empty memory first, for a surface that fills it by capturing. */
    readonly startsEmpty?: boolean;
}): JSX.Element {
    const [mode, setMode] = useState<PrivacyMode>(PrivacyMode.BALANCED);
    const [busy, setBusy] = useState(false);
    const [failed, setFailed] = useState(false);

    const start = async (withSample: boolean): Promise<void> => {
        setBusy(true);
        setFailed(false);
        try {
            await model.completeFirstRun(mode, withSample);
        } catch {
            setFailed(true);
            setBusy(false);
        }
    };

    return (
        <main class="first-run">
            <div class="first-run-brand">
                <span class="first-run-mark">
                    <RavenMark size={72} />
                </span>
                <h1>
                    Your scroll, <em class="title-word">remembered.</em>
                </h1>
                <p class="lead">
                    Munin keeps the short videos you watch as a private memory you can search, quiz yourself on and read
                    back. Each AI request goes only where its data is allowed to go, and every one that leaves this
                    device is listed for you.
                </p>
            </div>
            <section class="first-run-choice" aria-labelledby="first-run-choice">
                <h2 id="first-run-choice">How far may Munin's AI reach?</h2>
                <ModePicker mode={mode} cloud={model.status.cloud} onChange={setMode} />
                <p class="fine">
                    You can change this any time in Privacy. Cloud AI uses the free tier of the Gemini Developer API.
                    Under its terms, Google may use what is sent, and the answers, to improve its products, and people
                    may review it. That is why Balanced sends only creators' public words, and Boost adds only your
                    typed question or plain totals.
                </p>
                {failed && (
                    <Notice tone="error">
                        {startsEmpty
                            ? "Munin couldn't start. Try again."
                            : "The sample reels couldn't be loaded. Try again."}
                    </Notice>
                )}
                {startsEmpty ? (
                    <>
                        <button
                            type="button"
                            class="button button-primary button-large"
                            disabled={busy}
                            onClick={() => void start(false)}
                        >
                            {busy ? "Opening your memory…" : "Start with an empty memory"}
                        </button>
                        <button type="button" class="button" disabled={busy} onClick={() => void start(true)}>
                            Try the sample reels instead
                        </button>
                        <p class="fine">
                            Nothing is captured until you turn a site on in the panel. The sample reels are invented for
                            this demo and stored encrypted in this browser.
                        </p>
                    </>
                ) : (
                    <>
                        <button
                            type="button"
                            class="button button-primary button-large"
                            disabled={busy}
                            onClick={() => void start(true)}
                        >
                            {busy ? "Loading the sample reels…" : "Start with the sample reels"}
                        </button>
                        <p class="fine">
                            The sample reels are invented for this demo, in English, Hindi, Hinglish and Spanish, and
                            stored encrypted in this browser.
                        </p>
                    </>
                )}
            </section>
        </main>
    );
}
