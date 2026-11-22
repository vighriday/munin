import type { CloudStatus } from "@munin/ai";
import { PrivacyMode } from "@munin/router";
import type { JSX } from "preact";

const MODES: readonly { readonly mode: PrivacyMode; readonly name: string; readonly body: string }[] = [
    {
        mode: PrivacyMode.SEALED,
        name: "Sealed",
        body: "Nothing you watch, search or save leaves this device. AI runs here, or Munin answers with its built-in rules.",
    },
    {
        mode: PrivacyMode.BALANCED,
        name: "Balanced (recommended)",
        body: "Public captions of reels you watched may go to Gemini when it does the job better, so Gemini can see those reels. Your searches, watch times and images stay here.",
    },
    {
        mode: PrivacyMode.BOOST,
        name: "Boost",
        body: "Balanced, plus: when this device has no AI model, a reduced form of a personal request may go to Gemini: totals only, or the question you typed with the public card it's about, and nothing else from your history.",
    },
];

export function cloudSentence(cloud: CloudStatus): string {
    switch (cloud.kind) {
        case "ready":
            return `Cloud: ready, using ${cloud.model}`;
        case "not-configured":
            return "Cloud: not configured in this build";
        case "no-app-check":
            return "Cloud: this build has no App Check key, so it can't be used";
        case "sealed":
            return "Cloud: off in Sealed mode";
        case "switched-off":
            return "Cloud: switched off remotely";
        case "offline":
            return "Cloud: you're offline";
        case "over-budget":
            return `Cloud: today's limit of ${String(cloud.limit)} requests is used up`;
    }
}

export function ModePicker({
    mode,
    cloud,
    onChange,
    disabled = false,
}: {
    readonly mode: PrivacyMode;
    readonly cloud: CloudStatus;
    readonly onChange: (mode: PrivacyMode) => void;
    readonly disabled?: boolean;
}): JSX.Element {
    return (
        <fieldset class="modes" disabled={disabled}>
            <legend class="visually-hidden">Privacy mode</legend>
            {MODES.map((option) => (
                <label key={option.mode} class="mode" data-selected={mode === option.mode}>
                    <input
                        type="radio"
                        name="privacy-mode"
                        value={option.mode}
                        checked={mode === option.mode}
                        onChange={() => {
                            onChange(option.mode);
                        }}
                    />
                    <span class="mode-name">{option.name}</span>
                    <span class="mode-body">{option.body}</span>
                </label>
            ))}
            {cloud.kind === "not-configured" && (
                <p class="fine">
                    This build has no cloud connected, so Balanced and Boost currently behave like Sealed.
                </p>
            )}
        </fieldset>
    );
}
