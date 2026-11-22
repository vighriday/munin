// Turning a model's reply into a task's typed output: find the JSON, validate it, apply each task's own rules, and
// describe what was wrong so the model gets one chance to repair it.

import type { AiTask } from "@munin/router";
import type { QuizItem, ReelSummary, TaskOutputs, TopicDigest } from "./outputs.ts";
import { TASK_SPECS } from "./prompts.ts";
import { conform } from "./schema.ts";

export type Parsed<T> = { readonly ok: true; readonly value: T } | { readonly ok: false; readonly error: string };

const MAX_TOPICS = 4;
const QUIZ_OPTIONS = 4;

/**
 * Finds the JSON value in a model's reply: a whole reply, a fenced block, or the first balanced object or array in the
 * surrounding prose. Throws `SyntaxError` when there is none.
 */
export function extractJson(reply: string): unknown {
    const trimmed = reply.trim();
    const fenced = /```(?:json)?\s*([\s\S]*?)```/i.exec(trimmed);
    const candidates = [fenced?.[1]?.trim(), trimmed, balancedValue(trimmed)];
    for (const candidate of candidates) {
        if (candidate === undefined || candidate === null || candidate === "") continue;
        try {
            return JSON.parse(candidate);
        } catch {
            // Try the next way of finding it.
        }
    }
    throw new SyntaxError("the reply holds no JSON value");
}

function balancedValue(text: string): string | null {
    const start = text.search(/[{[]/);
    if (start < 0) return null;
    const closers: string[] = [];
    let inString = false;
    for (let i = start; i < text.length; i++) {
        const c = text[i];
        if (inString) {
            if (c === "\\") i++;
            else if (c === '"') inString = false;
        } else if (c === '"') {
            inString = true;
        } else if (c === "{") {
            closers.push("}");
        } else if (c === "[") {
            closers.push("]");
        } else if (c === "}" || c === "]") {
            if (closers.pop() !== c) return null;
            if (closers.length === 0) return text.slice(start, i + 1);
        }
    }
    return null;
}

function inUnitRange(value: number): boolean {
    return value >= 0 && value <= 1;
}

// The rules a schema can't state. Each returns the output to use, or a string saying what's wrong.
const TASK_RULES: { readonly [K in AiTask]?: (value: TaskOutputs[K]) => TaskOutputs[K] | { problem: string } } = {
    CARD_EXTRACT: (card) => {
        if (card.title.trim() === "") return { problem: "$.title must not be empty" };
        return inUnitRange(card.confidence) ? card : { problem: "$.confidence must be between 0 and 1" };
    },
    REEL_SUMMARY: (summary): ReelSummary | { problem: string } => {
        if (summary.summary.trim() === "") return { problem: "$.summary must not be empty" };
        const topics = summary.topics.map((topic) => topic.trim().toLowerCase()).filter((topic) => topic !== "");
        return { summary: summary.summary.trim(), topics: topics.slice(0, MAX_TOPICS) };
    },
    TRANSLATE: (translation) =>
        translation.englishText.trim() === "" ? { problem: "$.englishText must not be empty" } : translation,
    SENSITIVITY_SCREEN: (verdict) =>
        inUnitRange(verdict.confidence) ? verdict : { problem: "$.confidence must be between 0 and 1" },
    QUIZ: (quiz): QuizItem | { problem: string } => {
        const problem = quizProblem(quiz);
        return problem === null ? quiz : { problem };
    },
    TOPIC_DIGEST: (digest): TopicDigest | { problem: string } => {
        const points = digest.points.filter((point) => point.text.trim() !== "");
        return points.length === 0 ? { problem: "$.points must not be empty" } : { points };
    },
};

function quizProblem(quiz: QuizItem): string | null {
    if (quiz.question.trim() === "") return "$.question must not be empty";
    if (quiz.options.length !== QUIZ_OPTIONS) return "$.options must have exactly 4 entries";
    const distinct = new Set(quiz.options.map((option) => option.trim().toLowerCase()));
    if (distinct.size !== QUIZ_OPTIONS || distinct.has("")) return "$.options must be 4 different, non-empty answers";
    if (quiz.answerIndex < 0 || quiz.answerIndex >= QUIZ_OPTIONS) return "$.answerIndex must be from 0 to 3";
    return null;
}

/** Parses a reply into `task`'s output. Free-text tasks only need a non-empty reply. */
export function parseTaskOutput<K extends AiTask>(task: K, reply: string): Parsed<TaskOutputs[K]> {
    const schema = TASK_SPECS[task].schema;
    if (schema === null) {
        const text = reply.trim();
        return text === "" ? { ok: false, error: "the reply is empty" } : { ok: true, value: text as TaskOutputs[K] };
    }
    let json: unknown;
    try {
        json = extractJson(reply);
    } catch (error) {
        return { ok: false, error: error instanceof Error ? error.message : "the reply is not JSON" };
    }
    const conformed = conform(json, schema);
    if (!conformed.ok) return conformed;
    const value = conformed.value as TaskOutputs[K];
    const rule = TASK_RULES[task] as ((output: TaskOutputs[K]) => TaskOutputs[K] | { problem: string }) | undefined;
    if (rule === undefined) return { ok: true, value };
    const checked = rule(value);
    if (typeof checked === "object" && "problem" in (checked as object)) {
        return { ok: false, error: (checked as { problem: string }).problem };
    }
    return { ok: true, value: checked as TaskOutputs[K] };
}

/** The one repair turn: the original input, the reply that failed, and exactly what was wrong with it. */
export function repairInput(task: AiTask, originalInput: string, badReply: string, error: string): string {
    const schema = TASK_SPECS[task].schema;
    return [
        originalInput,
        "",
        "Your previous reply could not be used.",
        `Problem: ${error}`,
        `Previous reply: ${badReply.slice(0, 600)}`,
        schema === null
            ? "Reply again, briefly."
            : `Reply again with only a JSON value matching this schema: ${JSON.stringify(schema)}`,
    ].join("\n");
}
