// The prompts both platforms share, from shared/prompts/tasks.json, and how they are filled in.

import type { AiTask } from "@munin/router";
import rawTasks from "../../../../shared/prompts/tasks.json";
import type { CloudText, DeviceText } from "./payload.ts";
import type { TaskSchema } from "./schema.ts";

export interface TaskSpec {
    readonly system: string;
    readonly user: string;
    readonly schema: TaskSchema | null;
    readonly maxOutputTokens: number;
    readonly temperature: number;
}

interface TaskFile {
    readonly version: number;
    readonly tasks: Readonly<Record<AiTask, TaskSpec>>;
}

const taskFile = rawTasks as unknown as TaskFile;

export const PROMPTS_VERSION: number = taskFile.version;

/** The prompt, schema and limits of every task. */
export const TASK_SPECS: Readonly<Record<AiTask, TaskSpec>> = taskFile.tasks;

const PLACEHOLDER = /\{\{(\w+)\}\}/g;

// The tags the templates fence data with. A caption that contains one can't close its fence and speak as the prompt.
const FENCE = /<(\/?)(caption|text|card|question|memories|fact|totals|thisWeek|lastWeek)\b/gi;

function neutralize(text: string): string {
    return text.replace(FENCE, "‹$1$2");
}

/** The names of the placeholders a template asks for. */
export function placeholders(template: string): string[] {
    return Array.from(template.matchAll(PLACEHOLDER), (match) => match[1] ?? "");
}

function fill(task: AiTask, vars: Readonly<Record<string, DeviceText>>): string {
    return TASK_SPECS[task].user.replace(PLACEHOLDER, (_match, name: string) => {
        const value = Object.hasOwn(vars, name) ? vars[name] : undefined;
        if (value === undefined) throw new RangeError(`${task}: missing prompt input "${name}"`);
        return neutralize(value.text);
    });
}

/** A filled-in prompt that may only run on the device, because it may hold private text. */
export interface DevicePrompt {
    readonly reach: "device";
    readonly task: AiTask;
    readonly spec: TaskSpec;
    readonly user: string;
}

/** A filled-in prompt that a cloud-capable model may read: it was built only from public or minimized text. */
export interface CloudPrompt {
    readonly reach: "cloud";
    readonly task: AiTask;
    readonly spec: TaskSpec;
    readonly user: string;
}

export function devicePrompt(task: AiTask, vars: Readonly<Record<string, DeviceText>>): DevicePrompt {
    return { reach: "device", task, spec: TASK_SPECS[task], user: fill(task, vars) };
}

export function cloudPrompt(task: AiTask, vars: Readonly<Record<string, CloudText>>): CloudPrompt {
    return { reach: "cloud", task, spec: TASK_SPECS[task], user: fill(task, vars) };
}
