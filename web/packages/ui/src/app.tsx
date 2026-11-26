import type { ComponentChildren, JSX } from "preact";
import { useEffect, useState } from "preact/hooks";
import { AppLink, EmptyState, Icon, Notice, Perch, Working } from "./components.tsx";
import type { AppModel } from "./model.ts";
import { useScreen, type Screen } from "./router.ts";
import { Ask } from "./screens/ask.tsx";
import { CardScreen } from "./screens/card.tsx";
import { Cards } from "./screens/cards.tsx";
import { Challenge } from "./screens/challenge.tsx";
import { FirstRun } from "./screens/first-run.tsx";
import { Home } from "./screens/home.tsx";
import { MirrorScreen } from "./screens/mirror.tsx";
import { Privacy } from "./screens/privacy.tsx";

const NAV = [
    { href: "/", label: "Home", icon: "home", screens: ["home"] },
    { href: "/ask", label: "Ask", icon: "ask", screens: ["ask"] },
    { href: "/cards", label: "Cards", icon: "cards", screens: ["cards", "card"] },
    { href: "/mirror", label: "Mirror", icon: "mirror", screens: ["mirror"] },
    { href: "/challenge", label: "Challenge", icon: "challenge", screens: ["challenge"] },
    { href: "/privacy", label: "Privacy", icon: "privacy", screens: ["privacy"] },
] as const;

const TITLES: Readonly<Record<Screen["name"], string>> = {
    home: "Munin: your scroll, remembered",
    ask: "Ask Munin",
    cards: "Cards: Munin",
    card: "Card: Munin",
    mirror: "Mirror: Munin",
    challenge: "Recall Challenge: Munin",
    privacy: "Privacy: Munin",
    "not-found": "Not found: Munin",
};

function Current({
    model,
    screen,
    captures,
}: {
    readonly model: AppModel;
    readonly screen: Screen;
    readonly captures: boolean;
}): JSX.Element {
    switch (screen.name) {
        case "home":
            return <Home model={model} captures={captures} />;
        case "ask":
            return <Ask model={model} query={screen.query} />;
        case "cards":
            return <Cards model={model} kind={screen.kind} />;
        case "card":
            return <CardScreen key={screen.id} model={model} id={screen.id} />;
        case "mirror":
            return <MirrorScreen model={model} />;
        case "challenge":
            return <Challenge model={model} />;
        case "privacy":
            return <Privacy model={model} section={screen.section} />;
        case "not-found":
            return (
                <main id="main" class="page">
                    <EmptyState
                        title="There's nothing at this address"
                        action={
                            <AppLink class="button" href="/">
                                Go to Home
                            </AppLink>
                        }
                    >
                        The link may be old or mistyped.
                    </EmptyState>
                </main>
            );
    }
}

function Shell({
    model,
    screen,
    banner,
    children,
}: {
    readonly model: AppModel;
    readonly screen: Screen;
    readonly banner?: ComponentChildren;
    readonly children: ComponentChildren;
}): JSX.Element {
    const online = model.status.online;
    return (
        <div class="shell">
            <a
                class="skip-link"
                href="#main"
                onClick={(event) => {
                    // The fragment holds the screen, so the skip link moves focus itself.
                    event.preventDefault();
                    const main = document.getElementById("main");
                    main?.setAttribute("tabindex", "-1");
                    main?.focus();
                }}
            >
                Skip to content
            </a>
            <aside class="rail">
                <Perch model={model} />
                <nav class="nav" aria-label="Main">
                    {NAV.map((item) => (
                        <AppLink
                            key={item.href}
                            href={item.href}
                            class="nav-link"
                            aria-current={
                                (item.screens as readonly string[]).includes(screen.name) ? "page" : undefined
                            }
                        >
                            <Icon name={item.icon} size={20} />
                            <span>{item.label}</span>
                        </AppLink>
                    ))}
                </nav>
            </aside>
            <div class="content">
                {banner}
                {!online && (
                    <Notice>
                        You're offline. Your memory, search and on-device AI keep working; cloud AI waits until you're
                        back.
                    </Notice>
                )}
                {model.error !== null && (
                    <Notice tone="error">
                        <p>{model.error}</p>
                        <button
                            type="button"
                            class="button"
                            onClick={() => {
                                model.clearError();
                            }}
                        >
                            Dismiss
                        </button>
                    </Notice>
                )}
                {children}
            </div>
        </div>
    );
}

export interface AppProps {
    readonly model: AppModel;
    /** Shown above every screen: the extension's capture controls. */
    readonly banner?: ComponentChildren;
    /** First run offers an empty memory, for a surface that fills it by capturing. */
    readonly startsEmpty?: boolean;
}

export function App({ model, banner, startsEmpty = false }: AppProps): JSX.Element {
    const [, setTick] = useState(0);
    const screen = useScreen();
    useEffect(
        () =>
            model.subscribe(() => {
                setTick((tick) => tick + 1);
            }),
        [model],
    );
    useEffect(() => {
        // A link to a section scrolls itself there.
        if (screen.name !== "privacy" || screen.section === null) window.scrollTo(0, 0);
        document.title = TITLES[screen.name];
    }, [screen]);

    if (!model.onboarded) return <FirstRun model={model} startsEmpty={startsEmpty} />;
    return (
        <Shell model={model} screen={screen} banner={banner}>
            <Current model={model} screen={screen} captures={startsEmpty} />
        </Shell>
    );
}

/** What the page shows for the moment it takes to decrypt the memory. */
export function Opening(): JSX.Element {
    return (
        <main class="first-run">
            <Working>Opening your memory…</Working>
        </main>
    );
}

/** What the page shows when the store can't open at all. */
export function StorageBlocked(): JSX.Element {
    return (
        <main class="first-run">
            <EmptyState
                title="Munin can't store anything here"
                action={
                    <button
                        type="button"
                        class="button button-primary"
                        onClick={() => {
                            location.reload();
                        }}
                    >
                        Try again
                    </button>
                }
            >
                This browser is blocking storage for this page, which often happens in a private window. Open Munin in a
                regular window to keep a memory.
            </EmptyState>
        </main>
    );
}
