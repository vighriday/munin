// Typed prompt inputs. Whose words a value is decides where it may go, and the types carry that: a cloud-capable model
// accepts only PublicText and MinimizedText, so handing it private text is a compile error.

import { DataOrigin } from "@munin/router";

/** What a creator published: a caption, on-screen text, a handle. It may use the cloud when the router allows. */
export class PublicText {
    declare private readonly brand: "public";
    readonly text: string;
    readonly origin: DataOrigin = DataOrigin.CREATOR_TEXT;

    constructor(text: string) {
        this.text = text;
    }
}

/** The user's own words, history or habits. It never goes to a cloud-capable model. */
export class PrivateText {
    declare private readonly brand: "private";
    readonly text: string;
    readonly origin: DataOrigin;

    private constructor(text: string, origin: DataOrigin) {
        this.text = text;
        this.origin = origin;
    }

    /** A search, a typed question, or text from the user's history. */
    static of(text: string): PrivateText {
        return new PrivateText(text, DataOrigin.USER_PRIVATE);
    }

    /** Numbers and category labels about the user's own viewing. */
    static aggregate(text: string): PrivateText {
        return new PrivateText(text, DataOrigin.USER_AGGREGATE);
    }
}

/**
 * The reduced form of a personal request that Boost may send when no on-device engine can serve it. Only the
 * minimizers below can make one, so nothing else can become cloud-safe by accident.
 */
export class MinimizedText {
    declare private readonly brand: "minimized";
    readonly text: string;
    readonly origin: DataOrigin;

    private constructor(text: string, origin: DataOrigin) {
        this.text = text;
        this.origin = origin;
    }

    /** Totals only: `name: count` lines, with no item text. Anything else in a label is rejected. */
    static totals(totals: Readonly<Record<string, number>>): MinimizedText {
        const lines = Object.entries(totals).map(([label, count]) => {
            if (!/^[\p{L}\p{N} _-]{1,40}$/u.test(label)) throw new RangeError(`not a category label: ${label}`);
            if (!Number.isFinite(count)) throw new RangeError(`not a number: ${label}`);
            return `${label}: ${String(Math.round(count))}`;
        });
        return new MinimizedText(lines.join("\n"), DataOrigin.USER_AGGREGATE);
    }

    /** Only the question the user typed, with nothing from their history. */
    static question(question: PrivateText): MinimizedText {
        return new MinimizedText(question.text, DataOrigin.USER_PRIVATE);
    }

    /** A public card's own fields, which may travel with the question typed about it. */
    static cardFields(card: PublicText): MinimizedText {
        return new MinimizedText(card.text, DataOrigin.CREATOR_TEXT);
    }

    /** A fixed value a template needs, such as "(none)" for an empty conversation. */
    static literal(text: "(none)"): MinimizedText {
        return new MinimizedText(text, DataOrigin.CREATOR_TEXT);
    }
}

/** Any prompt input an on-device model may read. */
export type DeviceText = PublicText | PrivateText | MinimizedText;

/** The prompt inputs a cloud-capable model may read. */
export type CloudText = PublicText | MinimizedText;

/** The cloud-safe view of `vars`, or null when any value is private. */
export function asCloudVars(vars: Readonly<Record<string, DeviceText>>): Readonly<Record<string, CloudText>> | null {
    const safe: Record<string, CloudText> = {};
    for (const [name, value] of Object.entries(vars)) {
        if (value instanceof PrivateText) return null;
        safe[name] = value;
    }
    return safe;
}
