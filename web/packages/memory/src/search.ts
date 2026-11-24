// Search over the memory, on the device. A question becomes a plan (by the on-device model when there is one, by these
// rules otherwise), and the plan is scored against every reel. It also writes the deterministic answer.

import { CardKind, TimeWindow, type QueryPlan } from "@munin/ai/outputs";
import { LanguageDetector } from "@munin/router";
import { cardFor, CARD_FIELDS } from "./cards.ts";
import { expansions, foldText, keywords, words } from "./text.ts";
import type { Reel } from "./types.ts";

const DAY_MS = 86_400_000;
const MAX_RESULTS = 8;
const MAX_ANSWER_SOURCES = 3;

/** How many reels an answer prompt carries, and so the highest number it may cite. */
export const PROMPT_SOURCES = 5;

const FIELD_WEIGHTS = { title: 4, topics: 3, creator: 3, hashtags: 2, values: 2, caption: 1 } as const;
const EXPANSION_WEIGHT = 0.6;
const KIND_BOOST = 1.5;
const CREATOR_BOOST = 6;

// A result must score at least this share of the best one, so a passing word doesn't pad the list.
const MIN_RELATIVE_SCORE = 0.4;

const KIND_WORDS: readonly (readonly [RegExp, CardKind])[] = [
    [/\b(recipes?|recetas?|cook|cooking)\b|रेसिपी/iu, CardKind.RECIPE],
    [/\b(workouts?|exercises?|rutina|ejercicios?)\b|कसरत/iu, CardKind.WORKOUT],
    [/\b(products?|buy|bought|price|producto|comprar)\b/iu, CardKind.PRODUCT],
    [/\b(places?|cafe|restaurant|stall|lugar)\b|जगह/iu, CardKind.PLACE],
    [/\b(how to|tutorial|fix|repair|tarika)\b|तरीका/iu, CardKind.TUTORIAL],
    [/\b(opinion|take|opinión)\b/iu, CardKind.OPINION],
];

const TIME_WORDS: readonly (readonly [RegExp, TimeWindow])[] = [
    [/\b(today|hoy|aaj)\b|आज/iu, TimeWindow.TODAY],
    [/\b(last week|la semana pasada|pichhle hafte)\b|पिछले हफ्ते/iu, TimeWindow.LAST_WEEK],
    [/\b(this week|esta semana|is hafte)\b|इस हफ्ते/iu, TimeWindow.THIS_WEEK],
    [/\b(this month|este mes|is mahine)\b|इस महीने/iu, TimeWindow.THIS_MONTH],
];

/** The search plan the rules make from a question, used whenever no model can. */
export function planQuery(question: string): QueryPlan {
    const terms = keywords(question.replace(/@[\w.]+/gu, " "));
    const creators = (question.match(/@[\w.]+/gu) ?? []).map((handle) => handle.toLowerCase());
    const kinds = KIND_WORDS.filter(([pattern]) => pattern.test(question)).map(([, kind]) => kind);
    const timeWindow = TIME_WORDS.find(([pattern]) => pattern.test(question))?.[1] ?? TimeWindow.ANY;
    return {
        keywords: terms,
        expansions: [...new Set(terms.flatMap(expansions))],
        creators,
        topics: [],
        kinds,
        timeWindow,
        language: LanguageDetector.detect(question).code,
    };
}

function inWindow(reel: Reel, window: TimeWindow, now: number): boolean {
    const age = now - reel.watchedAt;
    switch (window) {
        case TimeWindow.ANY:
            return true;
        case TimeWindow.TODAY:
            return age < DAY_MS;
        case TimeWindow.THIS_WEEK:
            return age < 7 * DAY_MS;
        case TimeWindow.LAST_WEEK:
            return age >= 7 * DAY_MS && age < 14 * DAY_MS;
        case TimeWindow.THIS_MONTH:
            return age < 30 * DAY_MS;
    }
}

interface IndexedReel {
    readonly reel: Reel;
    readonly fields: readonly (readonly [number, ReadonlySet<string>])[];
    readonly length: number;
}

function indexReel(reel: Reel): IndexedReel {
    const { content } = cardFor(reel);
    const values = CARD_FIELDS.flatMap((key) => content.fields[key].map((value) => value.text)).join(" ");
    const summary = reel.ai.summary?.value.summary ?? "";
    const translation = reel.ai.translation?.value.englishText ?? "";
    const fields: (readonly [number, ReadonlySet<string>])[] = [
        [FIELD_WEIGHTS.title, new Set(words(content.title))],
        [FIELD_WEIGHTS.topics, new Set(reel.topics.flatMap(words))],
        [FIELD_WEIGHTS.creator, new Set(words(reel.creator))],
        [FIELD_WEIGHTS.hashtags, new Set([...reel.hashtags, reel.music ?? ""].flatMap(words))],
        [FIELD_WEIGHTS.values, new Set(words(values))],
        [FIELD_WEIGHTS.caption, new Set(words(`${reel.caption} ${summary} ${translation}`))],
    ];
    return { reel, fields, length: words(reel.caption).length };
}

function termScore(indexed: IndexedReel, term: string): number {
    return indexed.fields.reduce((sum, [weight, field]) => sum + (field.has(term) ? weight : 0), 0);
}

export interface SearchHit {
    readonly reel: Reel;
    readonly score: number;
    /** The plan's words this reel matched. */
    readonly matched: readonly string[];
}

/**
 * Scores every reel against the plan. Attention re-ranks results but never makes one: a reel with no matching term is
 * not a result, however often it was rewatched.
 */
export function searchReels(reels: readonly Reel[], plan: QueryPlan, now: number): SearchHit[] {
    const candidates = reels.filter((reel) => inWindow(reel, plan.timeWindow, now)).map(indexReel);
    const terms = [...new Set(plan.keywords.flatMap(words))];
    const extra = [...new Set(plan.expansions.flatMap(words))].filter((term) => !terms.includes(term));
    const topics = new Set(plan.topics.flatMap(words));
    const creators = plan.creators.map((handle) => foldText(handle).replace(/^@/u, ""));

    // Rarer terms count for more.
    const documentFrequency = (term: string): number =>
        candidates.filter((indexed) => indexed.fields.some(([, field]) => field.has(term))).length;
    const weightOf = (term: string): number => Math.log(1 + (candidates.length + 1) / (documentFrequency(term) + 0.5));

    const hits: SearchHit[] = [];
    for (const indexed of candidates) {
        let score = 0;
        const matched: string[] = [];
        for (const term of terms) {
            const value = termScore(indexed, term);
            if (value > 0) {
                score += value * weightOf(term);
                matched.push(term);
            }
        }
        for (const term of extra) {
            const value = termScore(indexed, term);
            if (value > 0) {
                score += value * weightOf(term) * EXPANSION_WEIGHT;
                matched.push(term);
            }
        }
        for (const topic of topics) {
            if (termScore(indexed, topic) > 0) score += FIELD_WEIGHTS.topics;
        }
        const creatorMatch = creators.some((creator) => foldText(indexed.reel.creator).includes(creator));
        if (creatorMatch) score += CREATOR_BOOST;
        if (score === 0) continue;
        if (plan.kinds.includes(cardFor(indexed.reel).content.kind)) score *= KIND_BOOST;
        const attention =
            indexed.reel.durationSeconds > 0 ? indexed.reel.dwellSeconds / indexed.reel.durationSeconds : 0;
        score *=
            1 + 0.15 * Math.min(1, attention) + (indexed.reel.rewatched ? 0.1 : 0) + (indexed.reel.saved ? 0.1 : 0);
        hits.push({ reel: indexed.reel, score, matched });
    }
    hits.sort((a, b) => b.score - a.score);
    const floor = (hits[0]?.score ?? 0) * MIN_RELATIVE_SCORE;
    return hits.filter((hit) => hit.score >= floor).slice(0, MAX_RESULTS);
}

/** The numbered memories an on-device model answers from. */
export function memoriesForPrompt(hits: readonly SearchHit[]): string {
    return hits
        .slice(0, PROMPT_SOURCES)
        .map(
            ({ reel }, index) => `[${String(index + 1)}] ${reel.creator}: ${reel.caption.replace(/\s*\n\s*/gu, " / ")}`,
        )
        .join("\n");
}

/** The answer when no model can write one: the matching reels, said plainly and cited. */
export function ruleAnswer(hits: readonly SearchHit[]): string {
    if (hits.length === 0) return "Nothing in your memory matches that yet.";
    const parts = hits.slice(0, MAX_ANSWER_SOURCES).map(({ reel }, index) => {
        const { title } = cardFor(reel).content;
        return `[${String(index + 1)}] “${title}” from ${reel.creator}`;
    });
    const count = hits.length === 1 ? "one reel" : `${String(hits.length)} reels`;
    return `Found ${count} that match. Closest: ${parts.join(", ")}.`;
}
