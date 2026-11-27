// Cards. The rules read a caption's structure in English, Hindi, Hinglish and Spanish, so every reel has a card with no
// model at all. An AI draft replaces them only where its values are grounded in the caption's own words.

import { CardKind, type CardDraft } from "@munin/ai/outputs";
import { expansions, foldText, keywords, words } from "./text.ts";
import type { CardContent, CardFieldKey, CardValue, Provenance, Reel } from "./types.ts";

/** The Android app's confidence ladder. */
export const CONFIDENCE = Object.freeze({
    /** Asserted as fact. */
    HIGH: 0.85,
    /** Shown soft, as inferred. */
    MEDIUM: 0.6,
    /** Held back behind a disclosure. */
    LOW: 0.4,
});

// A value the rules read from a labelled section: confident, but under the HIGH band, as on Android.
const RULE_CONFIDENCE = 0.8;
const VERBATIM_CONFIDENCE = 0.9;
const GROUNDED_CONFIDENCE = 0.75;
// A card value is a short phrase, so it needs a stronger match than a free-form summary does.
const MIN_CONTENT_OVERLAP = 0.5;
const MAX_TITLE = 90;

const NUMBERED = /^\s*\d{1,2}[.)]\s+(.+)$/u;
const BULLET = /^\s*[-•*]\s+(.+)$/u;
const PIN = /^\s*📍\s*(.+)$/u;
const INGREDIENTS =
    /^\s*(?:ingredients?|you need|what you need|सामग्री|saman|samaan|samagri|ingredientes|necesitas)\s*:\s*(.*)$/iu;
const STEP_HEADER = /^\s*(?:steps?|method|directions|विधि|tarika|pasos|preparaci[oó]n)\s*:\s*(.*)$/iu;
const TOOLS = /^\s*(?:tools?|herramientas|औज़ार|औजार)\s*:\s*(.*)$/iu;
const PRICE = /(?:[₹$€]\s?\d[\d,.]*|\d[\d,.]*\s?€|\brs\.?\s?\d[\d,.]*)/iu;
const OPINION = /(?:unpopular opinion|hot take|opinión impopular|opinion impopular|seedhi baat)/iu;
// A counted round or set: "set" alone is too common a word, in Hinglish especially.
const WORKOUT = /\d+\s*(?:sets?\b|reps?\b|rounds?\b|rondas?\b|राउंड)/iu;

function splitList(text: string): string[] {
    return text
        .split(/[,،、]/u)
        .map((part) => part.trim())
        .filter((part) => part !== "");
}

function cleanTitle(line: string): string {
    const text = line.replace(/#\S+/gu, "").replace(/\s+/gu, " ").trim();
    return text.length <= MAX_TITLE ? text : `${text.slice(0, MAX_TITLE - 1).trimEnd()}…`;
}

const ruleValue = (text: string): CardValue => ({ text, confidence: RULE_CONFIDENCE });

/** Decides what a caption is from its structure. */
export function classifyKind(caption: string): CardKind {
    const lines = caption.split(/\r?\n/u);
    if (OPINION.test(caption)) return CardKind.OPINION;
    if (lines.some((line) => INGREDIENTS.test(line))) return CardKind.RECIPE;
    if (lines.some((line) => PIN.test(line))) return CardKind.PLACE;
    if (WORKOUT.test(caption) && lines.some((line) => BULLET.test(line))) return CardKind.WORKOUT;
    if (PRICE.test(caption)) return CardKind.PRODUCT;
    if (lines.some((line) => NUMBERED.test(line))) return CardKind.TUTORIAL;
    return CardKind.GENERIC;
}

/** The card the rules read from a caption. */
export function ruleCard(caption: string): CardContent {
    const lines = caption
        .split(/\r?\n/u)
        .map((line) => line.trim())
        .filter((line) => line !== "");
    const kind = classifyKind(caption);
    const ingredients: string[] = [];
    const steps: string[] = [];
    const items: string[] = [];
    const places: string[] = [];

    for (const line of lines.slice(1)) {
        const ingredient = INGREDIENTS.exec(line);
        const tools = TOOLS.exec(line);
        const pin = PIN.exec(line);
        const numbered = NUMBERED.exec(line);
        const bullet = BULLET.exec(line);
        if (ingredient !== null) ingredients.push(...splitList(ingredient[1] ?? ""));
        else if (tools !== null) items.push(...splitList(tools[1] ?? ""));
        else if (pin !== null) places.push((pin[1] ?? "").trim());
        else if (numbered !== null) steps.push((numbered[1] ?? "").trim());
        else if (bullet !== null) items.push((bullet[1] ?? "").trim());
        else if (STEP_HEADER.test(line)) continue;
    }
    if (kind === CardKind.PRODUCT) {
        const price = PRICE.exec(caption)?.[0];
        if (price !== undefined) items.unshift(price.trim());
    }
    const firstPin = PIN.exec(lines[0] ?? "");
    if (firstPin !== null) places.unshift((firstPin[1] ?? "").trim());
    return {
        kind,
        title: cleanTitle(lines[0] ?? ""),
        fields: {
            ingredients: ingredients.map(ruleValue),
            steps: steps.map(ruleValue),
            items: items.map(ruleValue),
            places: places.map(ruleValue),
        },
    };
}

// Devanagari digits read as the same numbers as Latin ones, so a translation that changes the script keeps them.
function latinDigits(text: string): string {
    return text.replace(/[०-९]/gu, (digit) => String(digit.charCodeAt(0) - 0x0966));
}

function numbersIn(text: string): string[] {
    return latinDigits(text).match(/\p{N}+(?:[.,]\p{N}+)?/gu) ?? [];
}

const MIN_SUMMARY_OVERLAP = 0.3;

// A capitalized word that doesn't open a sentence: a name, as far as plain text can tell.
function namesIn(text: string): string[] {
    return Array.from(text.matchAll(/(?<=[\p{L}\p{N},;:] )\p{Lu}[\p{L}\p{M}'’-]*/gu), (match) => match[0]);
}

/**
 * Whether a model's summary says only what the caption says: every number and name must be in it, and for an English
 * caption, 30% of the summary's words too. A summary of a caption in another language is in English, so its words
 * can't be compared.
 */
export function groundSummary(summary: string, caption: string, language: string): boolean {
    const captionNumbers = new Set(numbersIn(foldText(caption)));
    if (numbersIn(summary).some((number) => !captionNumbers.has(number))) return false;
    if (language !== "en") return true;
    const captionWords = new Set(words(caption));
    if (namesIn(summary).some((name) => words(name).some((word) => !captionWords.has(word)))) return false;
    const content = keywords(summary).filter((word) => !/^\p{N}+$/u.test(word));
    if (content.length === 0) return false;
    const shared = content.filter((word) => captionWords.has(word)).length;
    return shared / content.length >= MIN_SUMMARY_OVERLAP;
}

/**
 * Whether a translation kept the same numeric tokens in order, including signs, fractions and repeated values.
 * An extra quantity is as untrustworthy as a missing one. This guard does not establish semantic equivalence.
 */
export function translationKeepsNumbers(source: string, translated: string): boolean {
    const sequence = (text: string): string[] =>
        (
            latinDigits(text)
                .replace(/−/gu, "-")
                .match(/[+-]?(?:\p{N}+(?:[.,]\p{N}+)?(?:\s*\/\s*\p{N}+)?|[.,]\p{N}+)/gu) ?? []
        ).map((number) => number.replace(/\s+/gu, ""));
    const original = sequence(source);
    const result = sequence(translated);
    return original.length === result.length && original.every((number, index) => number === result[index]);
}

/** Whether every `[n]` an answer cites is one of the `sources` it was given. */
export function citationsValid(answer: string, sources: number): boolean {
    return Array.from(answer.matchAll(/\[(\d+)\]/g)).every((match) => {
        const cited = Number(match[1]);
        return cited >= 1 && cited <= sources;
    });
}

/**
 * Whether an answer says only what its sources say, sentence by sentence. A valid `[n]` alone proves nothing, so a
 * sentence that cites sources must share a meaningful word with them, in any of Munin's languages ("dal" matches
 * "दाल"), and every number it states must appear in them. A sentence that cites nothing may state only numbers found
 * in some source. When in doubt, not grounded: the caller then shows the plain list of matches instead.
 */
export function answerGrounded(answer: string, sources: readonly string[]): boolean {
    const folded = sources.map((source) => foldText(source));
    const sentences = answer.split(/(?<=[.!?।])\s+|\n+/u).filter((sentence) => sentence.trim() !== "");
    return sentences.every((sentence) => {
        const cited = Array.from(sentence.matchAll(/\[(\d+)\]/gu), (match) => Number(match[1]));
        const evidence = (cited.length > 0 ? cited.map((index) => folded[index - 1] ?? "") : folded).join("\n");
        const claim = foldText(sentence.replace(/\[\d+\]/gu, " "));
        const evidenceNumbers = new Set(numbersIn(evidence));
        if (numbersIn(claim).some((number) => !evidenceNumbers.has(number))) return false;
        if (cited.length === 0) return true;
        const content = keywords(claim);
        const evidenceWords = new Set(words(evidence));
        const supported = (word: string): boolean =>
            evidenceWords.has(word) ||
            expansions(word).some((term) => (term.includes(" ") ? evidence.includes(term) : evidenceWords.has(term)));
        return content.length === 0 || content.some(supported);
    });
}

/**
 * How well a value is supported by the caption: verbatim scores 0.90, one whose numbers all appear and whose words
 * mostly come from the caption scores 0.75, and anything else is not grounded (null).
 */
export function groundValue(value: string, caption: string): number | null {
    const text = value.trim();
    if (text === "") return null;
    const foldedCaption = foldText(caption);
    if (foldedCaption.includes(foldText(text))) return VERBATIM_CONFIDENCE;
    const captionNumbers = new Set(numbersIn(foldedCaption));
    const numbers = numbersIn(text);
    if (numbers.some((number) => !captionNumbers.has(number))) return null;
    const content = keywords(text).filter((word) => !/^\p{N}+$/u.test(word));
    if (content.length === 0) return numbers.length > 0 ? GROUNDED_CONFIDENCE : null;
    const captionWords = new Set(words(caption));
    const shared = content.filter((word) => captionWords.has(word)).length;
    return shared / content.length >= MIN_CONTENT_OVERLAP ? GROUNDED_CONFIDENCE : null;
}

function groundedList(values: readonly string[], caption: string): CardValue[] {
    return values.flatMap((text) => {
        const confidence = groundValue(text, caption);
        return confidence === null ? [] : [{ text: text.trim(), confidence }];
    });
}

/**
 * An AI draft with every value checked against the caption. Returns null when nothing survives, so the rules' card
 * stays rather than an empty one.
 */
export function groundDraft(draft: CardDraft, caption: string): CardContent | null {
    const fields = {
        ingredients: groundedList(draft.ingredients, caption),
        steps: groundedList(draft.steps, caption),
        items: groundedList(draft.items, caption),
        places: groundedList(draft.places, caption),
    };
    if (Object.values(fields).every((values) => values.length === 0)) return null;
    const titleScore = groundValue(draft.title, caption);
    return {
        kind: draft.kind,
        title: titleScore === null ? ruleCard(caption).title : cleanTitle(draft.title),
        fields,
    };
}

export interface CardView {
    readonly reel: Reel;
    readonly content: CardContent;
    /** Null when the card comes from the rules. */
    readonly provenance: Provenance | null;
}

/** The card a reel shows: an engine's grounded card if it has one, otherwise the rules'. */
export function cardFor(reel: Reel): CardView {
    const ai = reel.ai.card;
    return ai === undefined
        ? { reel, content: ruleCard(reel.caption), provenance: null }
        : { reel, content: ai.value, provenance: ai.provenance };
}

/** A field's values that may be shown, hiding what falls below the medium band unless asked for. */
export function visibleValues(values: readonly CardValue[], includeLow = false): readonly CardValue[] {
    const floor = includeLow ? CONFIDENCE.LOW : CONFIDENCE.MEDIUM;
    return values.filter((value) => value.confidence >= floor);
}

export const CARD_FIELDS: readonly CardFieldKey[] = ["ingredients", "steps", "items", "places"];

/** The card's fields as plain text, for prompts and for sharing with a model. */
export function cardText(content: CardContent): string {
    const lines = [`${content.kind}: ${content.title}`];
    for (const key of CARD_FIELDS) {
        const values = content.fields[key];
        if (values.length > 0) lines.push(`${key}: ${values.map((value) => value.text).join("; ")}`);
    }
    return lines.join("\n");
}
