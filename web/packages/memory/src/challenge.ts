// The Recall Challenge. Every question is built from a real fact on a real card, and an AI-written question is only
// accepted if its correct option is that fact.

import { CardKind, type QuizItem } from "@munin/ai/outputs";
import { cardFor } from "./cards.ts";
import { isSensitive } from "./sample.ts";
import { foldText } from "./text.ts";
import type { CardValue, Reel } from "./types.ts";

const OPTION_COUNT = 4;
const MIN_FACT_CONFIDENCE = 0.6;

/** One thing a person could remember from a reel. */
export interface QuizFact {
    readonly reelId: string;
    readonly source: string;
    /** The sentence given to the model. */
    readonly fact: string;
    /** The right answer, in the creator's words. */
    readonly answer: string;
    readonly question: string;
    readonly kind: CardKind;
    readonly language: string;
}

function usable(values: readonly CardValue[]): string[] {
    return values.filter((value) => value.confidence >= MIN_FACT_CONFIDENCE).map((value) => value.text);
}

function factsFor(reel: Reel): QuizFact[] {
    const { content } = cardFor(reel);
    const { kind, title, fields } = content;
    const base = { reelId: reel.id, source: reel.creator, kind, language: reel.language };
    const items = usable(fields.items);
    const ingredients = usable(fields.ingredients);
    const places = usable(fields.places);
    const steps = usable(fields.steps);
    switch (kind) {
        case CardKind.RECIPE: {
            const answer = ingredients.find((value) => /\p{N}/u.test(value)) ?? ingredients[0];
            if (answer === undefined) return [];
            return [
                {
                    ...base,
                    answer,
                    question: `Which of these goes into “${title}”?`,
                    fact: `${title}. Ingredients: ${ingredients.join(", ")}.`,
                },
            ];
        }
        case CardKind.PRODUCT: {
            const answer = items[0];
            if (answer === undefined) return [];
            return [
                {
                    ...base,
                    answer,
                    question: `What did ${reel.creator} say this costs: “${title}”?`,
                    fact: `${title}. Price: ${answer}.`,
                },
            ];
        }
        case CardKind.PLACE: {
            const answer = places[0];
            if (answer === undefined) return [];
            return [
                {
                    ...base,
                    answer,
                    question: `Where did ${reel.creator} point you for “${title}”?`,
                    fact: `${title}. Place: ${answer}.`,
                },
            ];
        }
        case CardKind.WORKOUT: {
            const answer = items[0];
            if (answer === undefined) return [];
            return [
                {
                    ...base,
                    answer,
                    question: `Which exercise is in “${title}”?`,
                    fact: `${title}. Exercises: ${items.join(", ")}.`,
                },
            ];
        }
        case CardKind.TUTORIAL: {
            const answer = steps[0];
            if (answer === undefined) return [];
            return [
                {
                    ...base,
                    answer,
                    question: `What's the first step of “${title}”?`,
                    fact: `${title}. Steps: ${steps.join("; ")}.`,
                },
            ];
        }
        case CardKind.OPINION: {
            const answer = items[0];
            if (answer === undefined) return [];
            return [
                {
                    ...base,
                    answer,
                    question: `Which reason did ${reel.creator} give for “${title}”?`,
                    fact: `${title}. Reasons: ${items.join("; ")}.`,
                },
            ];
        }
        case CardKind.GENERIC:
            return [];
    }
}

/** Every fact the challenge can ask about. Sensitive reels are never quizzed. */
export function quizFacts(reels: readonly Reel[]): QuizFact[] {
    return reels.filter((reel) => !isSensitive(reel)).flatMap(factsFor);
}

/** A small deterministic generator, so a round can be replayed and tested. */
function random(seed: number): () => number {
    let state = seed >>> 0;
    return () => {
        state = (state + 0x6d2b79f5) >>> 0;
        let t = state;
        t = Math.imul(t ^ (t >>> 15), t | 1);
        t ^= t + Math.imul(t ^ (t >>> 7), t | 61);
        return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
    };
}

function shuffled<T>(values: readonly T[], next: () => number): T[] {
    const result = [...values];
    for (let i = result.length - 1; i > 0; i--) {
        const j = Math.floor(next() * (i + 1));
        const swap = result[i] as T;
        result[i] = result[j] as T;
        result[j] = swap;
    }
    return result;
}

export interface ChallengeQuestion extends QuizItem {
    readonly fact: QuizFact;
}

/** A question from the rules: the real answer against answers from other reels of the same kind. */
export function ruleQuestion(fact: QuizFact, allFacts: readonly QuizFact[], seed: number): ChallengeQuestion | null {
    const next = random(seed);
    const answer = foldText(fact.answer);
    const sameKind = allFacts.filter((other) => other.kind === fact.kind && other.reelId !== fact.reelId);
    // Wrong answers in the question's own language first, so the language alone doesn't give the right one away.
    const sameLanguage = sameKind.filter((other) => other.language === fact.language);
    const otherLanguage = sameKind.filter((other) => other.language !== fact.language);
    const others = allFacts.filter((other) => other.kind !== fact.kind);
    const seen = new Set([answer]);
    const distractors: string[] = [];
    for (const other of [
        ...shuffled(sameLanguage, next),
        ...shuffled(otherLanguage, next),
        ...shuffled(others, next),
    ]) {
        const folded = foldText(other.answer);
        if (seen.has(folded)) continue;
        seen.add(folded);
        distractors.push(other.answer);
        if (distractors.length === OPTION_COUNT - 1) break;
    }
    if (distractors.length < OPTION_COUNT - 1) return null;
    const options = shuffled([fact.answer, ...distractors], next);
    return { question: fact.question, options, answerIndex: options.indexOf(fact.answer), fact };
}

/**
 * Accepts a model's question only if its marked option reproduces the stored answer. Word overlap cannot establish
 * that quantities, units or names are unchanged. Returns null otherwise and the rules' question is used.
 */
export function acceptQuiz(item: QuizItem, fact: QuizFact): ChallengeQuestion | null {
    const marked = item.options[item.answerIndex];
    if (marked === undefined) return null;
    const normalize = (value: string): string => value.normalize("NFC").trim().replace(/\s+/gu, " ");
    const expected = normalize(fact.answer);
    if (expected === "" || normalize(marked) !== expected) return null;
    // Two copies of the right answer make the round ambiguous, even if the marked one is correct.
    if (item.options.filter((option) => normalize(option) === expected).length !== 1) return null;
    return { ...item, fact };
}

/** Picks a round's facts: varied kinds, in a stable order for a given seed. */
export function pickRound(facts: readonly QuizFact[], size: number, seed: number): QuizFact[] {
    const next = random(seed);
    const byKind = new Map<CardKind, QuizFact[]>();
    for (const fact of shuffled(facts, next)) {
        const group = byKind.get(fact.kind);
        if (group === undefined) byKind.set(fact.kind, [fact]);
        else group.push(fact);
    }
    const round: QuizFact[] = [];
    while (round.length < size && [...byKind.values()].some((group) => group.length > 0)) {
        for (const group of byKind.values()) {
            const fact = group.shift();
            if (fact !== undefined && round.length < size) round.push(fact);
        }
    }
    return round;
}
