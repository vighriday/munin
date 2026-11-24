// The capture controls at the top of the panel: off until the person turns a site on, with a pause, and a plain account
// of what capture is doing right now.

import type { JSX } from "preact";
import { useEffect, useState } from "preact/hooks";
import type { Platform } from "../capture/address.ts";
import type { Refusal, TabStatus } from "../messages.ts";
import { anySiteOn, type CaptureSettings } from "../settings.ts";
import type { CaptureClient } from "./capture-client.ts";

const SITES: readonly { readonly platform: Platform; readonly name: string }[] = [
    { platform: "youtube", name: "YouTube Shorts" },
    { platform: "instagram", name: "Instagram Reels" },
];

const HELD: Readonly<Record<Refusal, string>> = {
    comments: "Comments are open, so nothing is being read.",
    messages: "Messages are open, so nothing is being read.",
    "text-entry": "You're typing, so nothing is being read.",
    dialog: "A dialog is open, so nothing is being read.",
    "item-changed": "This isn't the video in the address bar, so nothing is being read.",
};

export const SITE_CHANGED = "This site changed, capture is paused.";

/** The one line that says what capture is doing. */
export function captureLine(settings: CaptureSettings, status: TabStatus | null): string {
    if (!anySiteOn(settings)) return "Off. Nothing is read until you turn a site on.";
    if (settings.paused) return "Paused. Nothing is being read.";
    const video = status?.platform === "instagram" ? "reel" : "Short";
    switch (status?.state) {
        case "watching":
            return `Capturing this ${video}.`;
        case "waiting":
            return `On this ${video}. Time counts only while it plays.`;
        case "held":
            return status.refusal === null ? "Holding off for now." : HELD[status.refusal];
        case "ad":
            return "This is an ad. Ads are never stored.";
        case "changed":
            return SITE_CHANGED;
        case "idle":
        case undefined:
            return "On. Open a Short or a reel to capture it.";
    }
}

export function CaptureCard({ client }: { readonly client: CaptureClient }): JSX.Element {
    const [, setTick] = useState(0);
    const [expanded, setExpanded] = useState(!anySiteOn(client.settings));
    const [declined, setDeclined] = useState<Platform | null>(null);
    useEffect(
        () =>
            client.subscribe(() => {
                setTick((tick) => tick + 1);
            }),
        [client],
    );

    const { settings, status } = client;
    const active = anySiteOn(settings) && !settings.paused;
    const changed = active && status?.state === "changed";
    const live = active && status?.state === "watching";

    const toggleSite = (platform: Platform, on: boolean): void => {
        setDeclined(null);
        void client.setSite(platform, on).then((done) => {
            if (!done) setDeclined(platform);
        });
    };

    return (
        <section class="capture" aria-label="Capture">
            <div class="capture-head">
                <span class={`capture-dot${live ? " capture-dot-live" : ""}`} aria-hidden="true" />
                <p class="capture-line" role="status">
                    {captureLine(settings, status)}
                </p>
                <button
                    type="button"
                    class="button capture-toggle"
                    aria-expanded={expanded}
                    aria-controls="capture-controls"
                    onClick={() => {
                        setExpanded(!expanded);
                    }}
                >
                    {expanded ? "Hide" : "Capture"}
                </button>
            </div>
            {changed && (
                <p class="capture-changed">
                    The page no longer looks the way Munin expects, so it isn't reading anything. Your memory is safe.
                </p>
            )}
            {expanded && (
                <div id="capture-controls" class="capture-controls">
                    <ul class="capture-sites">
                        {SITES.map(({ platform, name }) => (
                            <li key={platform}>
                                <label class="capture-switch">
                                    <input
                                        type="checkbox"
                                        role="switch"
                                        checked={settings.sites[platform]}
                                        onChange={(event) => {
                                            toggleSite(platform, event.currentTarget.checked);
                                        }}
                                    />
                                    <span>{name}</span>
                                </label>
                                {declined === platform && (
                                    <p class="capture-note">Chrome didn't get access to this site, so it stays off.</p>
                                )}
                            </li>
                        ))}
                    </ul>
                    {anySiteOn(settings) && (
                        <button type="button" class="button" onClick={() => void client.setPaused(!settings.paused)}>
                            {settings.paused ? "Resume capture" : "Pause capture"}
                        </button>
                    )}
                    <p class="capture-note">
                        Munin reads the creator, caption, hashtags and music of the video you're watching, and how long
                        you really watched. It never reads comments or messages, never stores ads, and doesn't touch the
                        page.
                    </p>
                </div>
            )}
        </section>
    );
}
