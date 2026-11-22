// The pieces every screen shares: the raven and its perch, the engine chip, reel slips, links and the page states.

import { Engine, type CardKind } from "@munin/ai";
import { cardFor, isSensitive, type Provenance, type Reel } from "@munin/memory";
import type { AnchorHTMLAttributes, ComponentChildren, JSX, RefObject } from "preact";
import { useEffect, useLayoutEffect, useRef, useState } from "preact/hooks";
import type { AppModel } from "./model.ts";
import { arrivedByNavigation, linkHref, onLinkClick } from "./router.ts";

// The raven from the app's launcher icon, drawn on a 108 grid. The branch is separate so the bird can leave it.
const RAVEN_BODY =
    "M62,30 C71,29 81,33 86,40 C82,41.5 75,42 70,43.5 L69,46 L67.5,45.8 L68.5,48.5 L66.8,48.4 L67.6,51 C73,56 72,64 66,70 C61,75 54,77 47,77 L31,85.5 L25.5,82.5 L29,79 L38,70 C40,58 44,44 51,36 C54,30.5 57,29 62,30 Z M62.7,35.5 a1.8,1.8 0 1,0 3.6,0 a1.8,1.8 0 1,0 -3.6,0 Z M58,48 C60.5,59 54.5,68.5 42,74.5 C52.5,66.5 57,58.5 56.4,48.4 Z M54,76 h2.4 v9 h-2.4 Z M59.5,75 h2.4 v10 h-2.4 Z";
const RAVEN_BRANCH = "M38,85 h36 a1.4,1.4 0 0,1 0,2.8 h-36 a1.4,1.4 0 0,1 0,-2.8 Z";

export function RavenMark({ size = 32 }: { readonly size?: number }): JSX.Element {
    return (
        <svg class="raven-mark" viewBox="18 22 76 72" width={size} height={size} aria-hidden="true">
            <path fill="currentColor" fill-rule="evenodd" d={RAVEN_BODY} />
            <path fill="currentColor" d={RAVEN_BRANCH} />
        </svg>
    );
}

/**
 * The raven on its perch: the app's live privacy indicator. It sits still while everything stays on this device, and
 * takes off only while a request is actually in the air.
 */
export function Perch({ model }: { readonly model: AppModel }): JSX.Element {
    const { mode, cloud } = model.status;
    const inFlight = model.ai.inFlight;
    // A short request should still be visible, so the bird stays up for a moment after it lands.
    const [flying, setFlying] = useState(false);
    useEffect(() => {
        if (inFlight > 0) {
            setFlying(true);
            return undefined;
        }
        const timer = setTimeout(() => {
            setFlying(false);
        }, 1200);
        return () => {
            clearTimeout(timer);
        };
    }, [inFlight]);

    const flightCount = model.events.filter((event) => event.sends.length > 0).length;
    const sealed = mode === "SEALED";
    const state = flying ? "flying" : sealed ? "sealed" : "perched";
    const status = flying
        ? "Sending to Gemini"
        : sealed
          ? "Sealed: nothing leaves"
          : cloud.kind === "not-configured"
            ? "Cloud not configured"
            : flightCount === 0
              ? "No flights yet"
              : `${String(flightCount)} ${flightCount === 1 ? "flight" : "flights"}`;
    return (
        <AppLink class="perch" href="/privacy" data-state={state}>
            <svg class="perch-art" viewBox="0 0 132 60" aria-hidden="true">
                <path class="perch-trail" d="M46 40 C66 30 86 22 116 10" />
                <g transform="translate(-6 1) scale(0.64)">
                    <g class="perch-bird">
                        <path fill="currentColor" fill-rule="evenodd" d={RAVEN_BODY} />
                    </g>
                    <path class="perch-branch" d={RAVEN_BRANCH} />
                </g>
                <line class="perch-horizon" x1="0" y1="57" x2="132" y2="57" />
            </svg>
            <span class="perch-text">
                <span class="visually-hidden">Privacy: </span>
                <span class="perch-name">Munin</span>
                <span class="perch-status" role="status">
                    {status}
                </span>
            </span>
        </AppLink>
    );
}

type LinkProps = AnchorHTMLAttributes & { readonly href: string; readonly "data-state"?: string };

/** An in-app link: a real anchor that navigates without a page load. */
export function AppLink({ href, onClick, ...rest }: LinkProps): JSX.Element {
    return (
        <a
            href={linkHref(href)}
            onClick={(event) => {
                onClick?.(event);
                onLinkClick(event, href);
            }}
            {...rest}
        />
    );
}

type IconName =
    | "home"
    | "ask"
    | "cards"
    | "mirror"
    | "challenge"
    | "privacy"
    | "device"
    | "cloud"
    | "rules"
    | "lock"
    | "recipe"
    | "workout"
    | "product"
    | "place"
    | "tutorial"
    | "opinion"
    | "note";

const ICONS: Readonly<Record<IconName, string>> = {
    home: "M4 11l8-7 8 7v9a1 1 0 0 1-1 1h-4v-6h-6v6H5a1 1 0 0 1-1-1z",
    ask: "M11 4a7 7 0 1 0 4.3 12.5L20 21l1-1-4.5-4.7A7 7 0 0 0 11 4z",
    cards: "M5 4h11a2 2 0 0 1 2 2v14l-3-2-3 2-3-2-3 2-3-2V6a2 2 0 0 1 2-2zM8 9h7M8 13h7",
    mirror: "M12 3a7 8 0 0 1 0 16 7 8 0 0 1 0-16zM12 19v2.5M8.5 21.5h7M9 9.5c.6-1.4 1.6-2.2 3-2.5",
    challenge: "M7 4h10v5a5 5 0 0 1-10 0zM7 6H4v2a3 3 0 0 0 3 3M17 6h3v2a3 3 0 0 1-3 3M12 14v4M8.5 21h7M9.5 18h5",
    privacy: "M12 3l8 3v6c0 4.5-3.2 7.8-8 9-4.8-1.2-8-4.5-8-9V6zM9 12l2.2 2.2L15.5 10",
    device: "M7 3h10a1 1 0 0 1 1 1v16a1 1 0 0 1-1 1H7a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1zM11 18h2",
    cloud: "M7 18a4 4 0 0 1-.6-8A6 6 0 0 1 18 9.2 4.5 4.5 0 0 1 17.5 18z",
    rules: "M4 7h16M4 12h10M4 17h13",
    lock: "M7 11V8a5 5 0 0 1 10 0v3M6 11h12a1 1 0 0 1 1 1v8a1 1 0 0 1-1 1H6a1 1 0 0 1-1-1v-8a1 1 0 0 1 1-1z",
    recipe: "M6 3v7a2 2 0 0 0 2 2v9M10 3v7a2 2 0 0 1-2 2M8 3v5M17 3c-2 1-3 4-3 7 0 2 1 3 3 3v8z",
    workout: "M4 9v6M7 7v10M17 7v10M20 9v6M7 12h10",
    product: "M4 9l8-5 8 5v9l-8 4-8-4zM4 9l8 4 8-4M12 13v9",
    place: "M12 22s7-6.5 7-12a7 7 0 0 0-14 0c0 5.5 7 12 7 12zM12 12.5a2.5 2.5 0 1 0 0-5 2.5 2.5 0 0 0 0 5z",
    tutorial: "M14.5 5.5a4 4 0 0 0-5 5L4 16l4 4 5.5-5.5a4 4 0 0 0 5-5L16 12l-3-3z",
    opinion: "M4 5h16a1 1 0 0 1 1 1v10a1 1 0 0 1-1 1H9l-5 4V6a1 1 0 0 1 1-1z",
    note: "M6 3h9l4 4v13a1 1 0 0 1-1 1H6a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1zM9 12h6M9 16h6",
};

export function Icon({ name, size = 18 }: { readonly name: IconName; readonly size?: number }): JSX.Element {
    return (
        <svg class="icon" viewBox="0 0 24 24" width={size} height={size} aria-hidden="true">
            <path
                d={ICONS[name]}
                fill="none"
                stroke="currentColor"
                stroke-width="1.6"
                stroke-linejoin="round"
                stroke-linecap="round"
            />
        </svg>
    );
}

export const KIND_LABELS: Readonly<Record<CardKind, string>> = {
    RECIPE: "Recipe",
    WORKOUT: "Workout",
    PRODUCT: "Product",
    PLACE: "Place",
    TUTORIAL: "How-to",
    OPINION: "Opinion",
    GENERIC: "Note",
};

const KIND_ICONS: Readonly<Record<CardKind, IconName>> = {
    RECIPE: "recipe",
    WORKOUT: "workout",
    PRODUCT: "product",
    PLACE: "place",
    TUTORIAL: "tutorial",
    OPINION: "opinion",
    GENERIC: "note",
};

export function KindLabel({ kind }: { readonly kind: CardKind }): JSX.Element {
    return (
        <span class="kind">
            <Icon name={KIND_ICONS[kind]} size={15} />
            {KIND_LABELS[kind]}
        </span>
    );
}

/** What the engine chip says: which model, and whether it ran here or in the cloud. */
export function engineLabel(provenance: Provenance): { text: string; tone: "home" | "cloud" | "rules" } {
    switch (provenance.engine) {
        case Engine.NANO:
            return { text: "Gemini Nano, on this device", tone: "home" };
        case Engine.GEMMA:
            return { text: "Gemma 4, on this device", tone: "home" };
        case Engine.CLOUD:
            return { text: "Gemini, in the cloud", tone: "cloud" };
        case Engine.RULES:
            return { text: "Built-in rules, on this device", tone: "rules" };
    }
}

/** Says where a piece of AI output ran. Tapping it says why. */
export function EngineChip({
    provenance,
    model,
    why,
}: {
    readonly provenance: Provenance;
    readonly model: AppModel;
    /** Says why in its own words, where the routing reasons wouldn't fit. */
    readonly why?: string;
}): JSX.Element {
    const [open, setOpen] = useState(false);
    const { text, tone } = engineLabel(provenance);
    return (
        <span class="chip-wrap">
            <button
                type="button"
                class={`chip chip-${tone}`}
                aria-expanded={open}
                onClick={() => {
                    setOpen(!open);
                }}
            >
                <Icon name={tone === "cloud" ? "cloud" : tone === "rules" ? "rules" : "device"} size={14} />
                {text}
            </button>
            {open && <span class="chip-why">{why ?? `${model.explain(provenance)}.`}</span>}
        </span>
    );
}

/** The language of a reel's text, for the `lang` attribute: it picks the right glyphs and speech. */
export function htmlLang(code: string): string {
    return code === "und" ? "" : code;
}

/** A reel as a tall slip, the shape of the video it came from. The rule at its foot is how much of it you watched. */
export function ReelSlip({ reel }: { readonly reel: Reel }): JSX.Element {
    const { content } = cardFor(reel);
    const { places, items, ingredients, steps } = content.fields;
    const detail =
        [places, items, ingredients, steps]
            .find((values) => values.length > 0)
            ?.slice(0, 3)
            .map((value) => value.text)
            .join(", ") ?? "";
    const watched = reel.durationSeconds > 0 ? Math.min(1, reel.dwellSeconds / reel.durationSeconds) : 0;
    return (
        <AppLink class="slip" href={`/cards/${encodeURIComponent(reel.id)}`}>
            <KindLabel kind={content.kind} />
            <strong class="slip-title" lang={htmlLang(reel.language)}>
                {content.title}
            </strong>
            {detail !== "" && (
                <span class="slip-detail" lang={htmlLang(reel.language)}>
                    {detail}
                </span>
            )}
            <span class="slip-creator">{reel.creator}</span>
            {isSensitive(reel) && (
                <span class="slip-private">
                    <Icon name="lock" size={13} />
                    Stays on this device
                </span>
            )}
            <span class="slip-dwell" role="img" aria-label={`Watched ${String(Math.round(watched * 100))} percent`}>
                <span style={{ width: `${String(Math.round(watched * 100))}%` }} />
            </span>
        </AppLink>
    );
}

/** Moves focus to a new page's title, so keyboard and screen-reader users land on what changed. */
export function useFocusOnArrival(): RefObject<HTMLHeadingElement | null> {
    const heading = useRef<HTMLHeadingElement>(null);
    // Before the screen can take input, so focus can't be pulled away from a field someone has already moved to.
    useLayoutEffect(() => {
        // On a fresh page load the browser's own starting point is right, with the skip link first.
        if (arrivedByNavigation()) heading.current?.focus({ preventScroll: true });
    }, []);
    return heading;
}

export function PageTitle({
    children,
    lead,
}: {
    readonly children: ComponentChildren;
    readonly lead?: ComponentChildren;
}): JSX.Element {
    const heading = useFocusOnArrival();
    return (
        <header class="page-head">
            <h1 ref={heading} tabIndex={-1}>
                {children}
            </h1>
            {lead !== undefined && <p class="lead">{lead}</p>}
        </header>
    );
}

export function EmptyState({
    title,
    children,
    action,
}: {
    readonly title: string;
    readonly children: ComponentChildren;
    readonly action?: ComponentChildren;
}): JSX.Element {
    return (
        <div class="empty">
            <RavenMark size={44} />
            <h2>{title}</h2>
            <p>{children}</p>
            {action}
        </div>
    );
}

export function Working({ children }: { readonly children: ComponentChildren }): JSX.Element {
    return (
        <p class="working" role="status">
            <span class="working-dots" aria-hidden="true">
                <span />
                <span />
                <span />
            </span>
            {children}
        </p>
    );
}

export function Notice({
    tone = "plain",
    children,
}: {
    readonly tone?: "plain" | "ember" | "error";
    readonly children: ComponentChildren;
}): JSX.Element {
    return (
        <div class={`notice notice-${tone}`} role={tone === "error" ? "alert" : undefined}>
            {children}
        </div>
    );
}
