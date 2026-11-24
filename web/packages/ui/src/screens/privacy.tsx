import { reasonText, type AiEvent, type EngineSnapshot, type ServicePurpose } from "@munin/ai";
import {
    exportFlights,
    flights,
    flightTotals,
    formatBytes,
    summarizeServices,
    type Flight,
    type ServiceSummary,
} from "@munin/memory";
import type { PrivacyMode } from "@munin/router";
import type { JSX } from "preact";
import { useEffect, useState } from "preact/hooks";
import { Icon, Notice, PageTitle } from "../components.tsx";
import type { AppModel } from "../model.ts";
import { appRoot } from "../router.ts";
import { cloudSentence, ModePicker } from "./mode-picker.tsx";

const TASK_NAMES: Readonly<Record<string, string>> = {
    CARD_EXTRACT: "Reading a caption into a card",
    REEL_SUMMARY: "Summarizing a caption",
    TRANSLATE: "Translating a caption",
    SENSITIVITY_SCREEN: "Checking for sensitive topics",
    CARD_CHAT: "A question about a card",
    QUERY_PLAN: "Planning a search",
    ANSWER: "Answering a question",
    QUIZ: "Writing a quiz question",
    TOPIC_DIGEST: "Digesting a topic",
    MIRROR_NARRATIVE: "Writing your week",
    WEEKLY_NARRATIVE: "Comparing two weeks",
    FRAME_DESCRIBE: "Describing a frame",
};

const SERVICE_NAMES: Readonly<Record<ServicePurpose, string>> = {
    "remote-config": "Checking for new AI settings",
    "app-check": "Proving this is the real Munin (App Check)",
    installation: "A random install ID for those checks",
    "model-download": "Downloading the Gemma model",
    "model-runtime": "Downloading the Gemma runtime",
    "chrome-model": "Chrome downloading its on-device model",
    other: "Another service",
};

function Connections({
    services,
    recaptcha,
}: {
    readonly services: readonly ServiceSummary[];
    readonly recaptcha: boolean;
}): JSX.Element | null {
    if (services.length === 0 && !recaptcha) return null;
    return (
        <details class="connections">
            <summary>Other connections ({services.length})</summary>
            <p class="fine">
                Munin also talks to these services to run. These requests carry none of your memory, searches or
                captions.
            </p>
            {services.length > 0 && (
                <ul>
                    {services.map((service) => (
                        <li key={`${service.purpose} ${service.host}`}>
                            <strong>{SERVICE_NAMES[service.purpose]}</strong>
                            <span class="fine">
                                {service.host}, {service.count} {service.count === 1 ? "time" : "times"}, last on{" "}
                                {new Date(service.lastAt).toLocaleString(undefined, {
                                    dateStyle: "medium",
                                    timeStyle: "short",
                                })}
                            </span>
                        </li>
                    ))}
                </ul>
            )}
            {recaptcha && (
                <p class="fine">
                    The first time the cloud is used, Google's reCAPTCHA loads in this page so App Check can confirm the
                    request comes from Munin.
                </p>
            )}
        </details>
    );
}

function saveText(fileName: string, text: string): void {
    const url = URL.createObjectURL(new Blob([text], { type: "application/json" }));
    const anchor = document.createElement("a");
    anchor.href = url;
    anchor.download = fileName;
    anchor.click();
    URL.revokeObjectURL(url);
}

function flightOutcome(event: AiEvent): string {
    if (event.status === "sending") return "No reply on record: it's on its way, or the page closed first.";
    if (event.engine === "CLOUD") return "Answered by the cloud.";
    if (event.engine === "RULES") return "The cloud didn't answer, so Munin's rules did.";
    return "The cloud didn't answer, so this device did.";
}

function FlightRow({ flight }: { readonly flight: Flight }): JSX.Element {
    const { event, bytes } = flight;
    const when = new Date(event.at).toLocaleString(undefined, { dateStyle: "medium", timeStyle: "short" });
    return (
        <li class="flight">
            <div class="flight-head">
                <strong>{TASK_NAMES[event.task] ?? event.task}</strong>
                <span class="flight-bytes">{formatBytes(bytes)}</span>
            </div>
            <p class="flight-meta">
                {when}. To {event.sends[0]?.host ?? "the cloud"}, {event.modelId}. {flightOutcome(event)}
            </p>
            <p class="flight-why">{event.reasons.map((code) => reasonText(code)).join(". ")}.</p>
            <details>
                <summary>
                    See exactly what was sent ({event.sends.length} {event.sends.length === 1 ? "request" : "requests"})
                </summary>
                {event.sends.map((send) => (
                    <div key={send.sha256 + String(send.at)} class="payload">
                        <p class="fine">
                            {String(send.bytes)} bytes, SHA-256 <code>{send.sha256}</code>
                        </p>
                        <pre tabIndex={0}>{prettyPayload(send.payload)}</pre>
                    </div>
                ))}
            </details>
        </li>
    );
}

function prettyPayload(payload: string): string {
    try {
        return JSON.stringify(JSON.parse(payload), null, 2);
    } catch {
        return payload;
    }
}

function BuiltInPanel({ model }: { readonly model: AppModel }): JSX.Element {
    const { engines, builtInProgress, mode } = model.status;
    const [error, setError] = useState<string | null>(null);

    const download = async (): Promise<void> => {
        setError(null);
        try {
            await model.ai.downloadBuiltInModel();
        } catch {
            setError("Chrome couldn't download its model. Try again later.");
        }
    };

    if (builtInProgress !== null) {
        const percent = Math.floor(builtInProgress * 100);
        return (
            <>
                <p>Chrome is downloading its model: {percent}%</p>
                <progress max={100} value={percent} aria-label="Chrome's model download" />
            </>
        );
    }
    switch (engines.builtIn) {
        case "available":
            return <p>Ready. Munin uses it for on-device AI.</p>;
        case "downloading":
            return <p>Chrome is downloading it. Munin will use it as soon as it's ready.</p>;
        case "unavailable":
            return <p>Not available on this device.</p>;
        case "absent":
            return <p>This browser doesn't have it.</p>;
        case "downloadable":
            return (
                <>
                    <p>Chrome can download this model and keep it on this device. Chrome manages the file.</p>
                    {error !== null && <Notice tone="error">{error}</Notice>}
                    {mode === "SEALED" ? (
                        <p class="fine">Sealed mode blocks downloads. Switch to Balanced to get it.</p>
                    ) : (
                        <button type="button" class="button" onClick={() => void download()}>
                            Download with Chrome
                        </button>
                    )}
                </>
            );
    }
}

function GemmaPanel({ model, engines }: { readonly model: AppModel; readonly engines: EngineSnapshot }): JSX.Element {
    const [consent, setConsent] = useState(false);
    const [error, setError] = useState<string | null>(null);
    const sealed = model.status.mode === "SEALED";
    const downloadBytes = model.ai.bridge.downloadBytes;
    const size = formatBytes(downloadBytes);

    const install = async (): Promise<void> => {
        setError(null);
        try {
            await model.ai.bridge.installWithConsent({ acceptedDownloadBytes: downloadBytes });
        } catch (failure) {
            setError(failure instanceof Error ? failure.message : "The download failed.");
        }
    };

    const progress = engines.gemmaProgress;
    const percent = progress === null ? 0 : Math.floor((progress.loaded / progress.total) * 100);

    switch (engines.gemma) {
        case "not-packaged":
            return <p>Not part of the Chrome extension. Chrome's built-in model is its on-device engine.</p>;
        case "not-needed":
            return (
                <p>
                    Not needed: Chrome has its own on-device model for this browser.
                    {engines.gemmaStored && (
                        <>
                            {" "}
                            A copy of Gemma is still stored here.{" "}
                            <button type="button" class="link-button" onClick={() => void model.ai.bridge.remove()}>
                                Remove it
                            </button>
                        </>
                    )}
                </p>
            );
        case "unsupported":
            return <p>This device has no WebGPU, which Gemma needs in the browser.</p>;
        case "ready":
            return (
                <>
                    <p>Installed and verified. Firebase AI Logic runs it on this device.</p>
                    <button type="button" class="button" onClick={() => void model.ai.bridge.remove()}>
                        Remove Gemma ({size})
                    </button>
                </>
            );
        case "downloading":
            return (
                <>
                    <p>
                        {progress?.phase === "verifying" ? "Verifying" : "Downloading"}: {percent}% of {size}
                    </p>
                    <progress max={100} value={percent} aria-label="Gemma download" />
                    <button
                        type="button"
                        class="button"
                        onClick={() => {
                            model.ai.bridge.cancelDownload();
                        }}
                    >
                        Pause
                    </button>
                </>
            );
        case "preparing":
            return <p>Loading the model onto your GPU…</p>;
        case "failed":
        case "absent":
        case "partial":
            return (
                <>
                    <p>
                        Gemma 4 runs entirely in this browser, on your GPU. It's a {size} download: the model from
                        Hugging Face and its runtime from jsDelivr, each checked against its SHA-256 and stored here.
                        {engines.gemma === "partial" && " Part of it is already downloaded."}
                    </p>
                    {engines.gemma === "failed" && engines.gemmaError !== null && (
                        <Notice tone="error">{engines.gemmaError}</Notice>
                    )}
                    {error !== null && engines.gemma !== "failed" && <Notice tone="error">{error}</Notice>}
                    {engines.gemmaStored ? (
                        <button type="button" class="button" onClick={() => void install()}>
                            Try loading Gemma again
                        </button>
                    ) : sealed ? (
                        <p class="fine">Sealed mode blocks downloads. Switch to Balanced to get Gemma.</p>
                    ) : (
                        <>
                            <label class="consent">
                                <input
                                    type="checkbox"
                                    checked={consent}
                                    onChange={(event) => {
                                        setConsent(event.currentTarget.checked);
                                    }}
                                />
                                I agree to download {size} to this browser
                            </label>
                            <button type="button" class="button" disabled={!consent} onClick={() => void install()}>
                                {engines.gemma === "partial" ? "Resume download" : "Download Gemma 4"}
                            </button>
                        </>
                    )}
                </>
            );
    }
}

function Engines({ model }: { readonly model: AppModel }): JSX.Element {
    const { engines, cloud, budgetLeft, remote, mode } = model.status;
    return (
        <section id="engines" class="panel" aria-labelledby="engines-heading">
            <h2 id="engines-heading">Engines</h2>
            <p class="section-note">
                Running now:{" "}
                <strong>
                    {engines.active === "NANO"
                        ? "Gemini Nano, on this device"
                        : engines.active === "GEMMA"
                          ? "Gemma 4, on this device"
                          : cloud.kind === "ready"
                            ? mode === "BOOST"
                                ? "Gemini in the cloud, for creators' words and reduced personal requests"
                                : "Gemini in the cloud, for creators' words only"
                            : "Built-in rules"}
                </strong>
            </p>
            <div class="engine-grid">
                <article class="engine">
                    <h3>
                        <Icon name="device" /> Gemini Nano in Chrome
                    </h3>
                    <BuiltInPanel model={model} />
                </article>
                <article class="engine">
                    <h3>
                        <Icon name="device" /> Gemma 4 in this browser
                    </h3>
                    <GemmaPanel model={model} engines={engines} />
                </article>
                <article class="engine engine-cloud">
                    <h3>
                        <Icon name="cloud" /> Gemini in the cloud
                    </h3>
                    <p>{cloudSentence(cloud)}</p>
                    {cloud.kind === "ready" && (
                        <p class="fine">
                            {String(budgetLeft)} of {String(remote.dailyBudget)} requests left today.
                        </p>
                    )}
                </article>
            </div>
        </section>
    );
}

export function Privacy({
    model,
    section,
}: {
    readonly model: AppModel;
    readonly section: "engines" | null;
}): JSX.Element {
    const { mode, cloud, appCheck } = model.status;
    const [confirmErase, setConfirmErase] = useState(false);
    const [saving, setSaving] = useState(false);
    const now = model.now();
    const totals = flightTotals(model.events, now);
    const list = flights(model.events);
    const cleared = model.ledgerClearedAt;
    const clearedOn =
        cleared === null
            ? null
            : new Date(cleared).toLocaleString(undefined, { dateStyle: "medium", timeStyle: "short" });

    useEffect(() => {
        if (section === "engines") document.getElementById("engines")?.scrollIntoView();
    }, [section]);

    const changeMode = async (next: PrivacyMode): Promise<void> => {
        setSaving(true);
        await model.setMode(next).catch(() => undefined);
        setSaving(false);
    };

    return (
        <main id="main" class="page">
            <PageTitle lead="What Munin may send, what it has sent, and what runs its AI.">Privacy</PageTitle>

            <section class="panel" aria-labelledby="mode-heading">
                <h2 id="mode-heading">How far Munin's AI may reach</h2>
                <ModePicker mode={mode} cloud={cloud} disabled={saving} onChange={(next) => void changeMode(next)} />
                <p class="fine">
                    {cloudSentence(cloud)}. Cloud AI uses the free tier of the Gemini Developer API. Under its terms,
                    Google may use what is sent, and the answers, to improve its products, and people may review it.
                    That is why Balanced sends only creators' public words, and Boost adds only your typed question or
                    plain totals.
                </p>
            </section>

            <section class="panel" aria-labelledby="flights-heading">
                <h2 id="flights-heading">Flights</h2>
                <p class="section-note">
                    Every AI request that left this device, with exactly what it carried.
                    {clearedOn !== null && ` These totals count from ${clearedOn}, when you cleared the list.`}
                </p>
                <dl class="stats">
                    <div>
                        <dt>Of your searches and viewing data sent</dt>
                        <dd>{formatBytes(totals.historyBytes)}</dd>
                    </div>
                    <div>
                        <dt>Images sent</dt>
                        <dd>{totals.imagesSent}</dd>
                    </div>
                    <div>
                        <dt>Captions sent this week</dt>
                        <dd>{totals.captionsThisWeek}</dd>
                    </div>
                    <div>
                        <dt>Reduced requests (Boost)</dt>
                        <dd>{totals.minimizedRequests}</dd>
                    </div>
                </dl>
                {list.length === 0 ? (
                    <p class="flights-empty">
                        {clearedOn === null
                            ? "No flights yet. No AI request has left this device."
                            : `No flights since you cleared this list on ${clearedOn}.`}
                    </p>
                ) : (
                    <>
                        <ul class="flights">
                            {list.slice(0, 50).map((flight) => (
                                <FlightRow key={flight.event.id} flight={flight} />
                            ))}
                        </ul>
                        <div class="row">
                            <button
                                type="button"
                                class="button"
                                onClick={() => {
                                    saveText(
                                        "munin-flights.json",
                                        exportFlights(model.events, model.store.services, model.now()),
                                    );
                                }}
                            >
                                Export as JSON
                            </button>
                            <button type="button" class="button" onClick={() => void model.clearLedger()}>
                                Clear this list
                            </button>
                        </div>
                    </>
                )}
                <Connections
                    services={summarizeServices(model.store.services)}
                    recaptcha={appCheck === "recaptcha" && mode !== "SEALED"}
                />
            </section>

            <Engines model={model} />

            <section class="panel" aria-labelledby="data-heading">
                <h2 id="data-heading">Your data</h2>
                <p>
                    Your memory is encrypted in this browser with a key that page scripts can't read.{" "}
                    {String(model.reels.length)} reels are stored.
                </p>
                {model.store.unreadableCount > 0 && (
                    <Notice tone="error">
                        {String(model.store.unreadableCount)} stored records couldn't be decrypted and are not shown.
                    </Notice>
                )}
                <div class="row">
                    {model.reels.length > 0 ? (
                        <button type="button" class="button" onClick={() => void model.removeSample()}>
                            Remove sample reels
                        </button>
                    ) : (
                        <button type="button" class="button" onClick={() => void model.loadSample()}>
                            Load sample reels
                        </button>
                    )}
                    {!confirmErase && (
                        <button
                            type="button"
                            class="button button-danger"
                            onClick={() => {
                                setConfirmErase(true);
                            }}
                        >
                            Erase everything
                        </button>
                    )}
                </div>
                {confirmErase && (
                    <Notice tone="error">
                        <p>
                            This deletes your memory, the ledger, the encryption key and any downloaded model from this
                            browser. It can't be undone.
                        </p>
                        <div class="row">
                            <button
                                type="button"
                                class="button button-danger"
                                onClick={() => {
                                    void model.eraseEverything().then(() => {
                                        // A fragment change alone wouldn't reload the page.
                                        history.replaceState(null, "", appRoot());
                                        location.reload();
                                    });
                                }}
                            >
                                Erase it all
                            </button>
                            <button
                                type="button"
                                class="button"
                                onClick={() => {
                                    setConfirmErase(false);
                                }}
                            >
                                Keep my data
                            </button>
                        </div>
                    </Notice>
                )}
            </section>
        </main>
    );
}
