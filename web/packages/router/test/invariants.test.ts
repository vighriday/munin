import { expect, test } from "vitest";
import {
    AI_TASK_TRAITS,
    AiTask,
    DataOrigin,
    DetectedLanguage,
    EngineAvailability,
    PayloadForm,
    PrivacyMode,
    PrivacyRouter,
    Route,
    SensitivityLevel,
    explainsCloud,
    mayUseCloud,
    type RouteDecision,
    type RouteRequest,
} from "../src/index.ts";

// The privacy guarantees, checked over every combination of the policy's inputs rather than chosen examples. If any
// rule is ever reordered or loosened so that private data, pixels, sensitive text or Sealed mode can reach a cloud
// route, one of these checks fails with the exact request.

const NANO_BUDGET = 3_000;
const GEMMA_BUDGET = 3_500;
const MIN_COMBINATIONS = 1_000_000;

const FLAGS = [false, true];
const LANGUAGES = [DetectedLanguage.ENGLISH, DetectedLanguage.of("hi"), DetectedLanguage.UNDETERMINED];
const TOKENS = [100, 5_000];
const BUDGETS = [0, 10];
const TASKS = Object.values(AiTask);
const ORIGINS = Object.values(DataOrigin);
const SENSITIVITIES = Object.values(SensitivityLevel);
const ENGINES = Object.values(EngineAvailability);
const MODES = Object.values(PrivacyMode);

// The size of each input, in the order requestAt reads them.
const DIMENSIONS = [
    TASKS.length,
    ORIGINS.length,
    SENSITIVITIES.length,
    FLAGS.length,
    LANGUAGES.length,
    TOKENS.length,
    ENGINES.length,
    ENGINES.length,
    FLAGS.length,
    FLAGS.length,
    FLAGS.length,
    MODES.length,
    FLAGS.length,
    BUDGETS.length,
];

// Every combination, about 5.5 million of them, takes a few seconds; the timeout leaves room for slow CI machines.
test("no combination of inputs breaks a privacy guarantee", { timeout: 300_000 }, () => {
    const combinations = DIMENSIONS.reduce((product, size) => product * size, 1);
    for (let index = 0; index < combinations; index++) {
        const r = requestAt(index);
        check(r, PrivacyRouter.route(r));
    }
    expect(combinations).toBeGreaterThan(MIN_COMBINATIONS);
});

function check(r: RouteRequest, d: RouteDecision): void {
    ensure(d.reasons.length > 0, "every decision has a reason", r, d);
    const refused = d.route === Route.REFUSE;
    ensure(refused === (r.sensitivity === SensitivityLevel.EXCLUDED), "only excluded content is refused", r, d);
    if (d.route === Route.DEFER) ensure(!r.device.foreground, "only background work waits", r, d);
    if (d.payload === PayloadForm.NONE) {
        const runsAModel = mayUseCloud(d.route) || d.route === Route.ON_DEVICE_ONLY;
        ensure(!runsAModel, "a route that sends nothing runs no model", r, d);
    }
    if (mayUseCloud(d.route)) checkCloudRoute(r, d);
}

/** Everything that must hold for any route that may reach the cloud. */
function checkCloudRoute(r: RouteRequest, d: RouteDecision): void {
    const task = AI_TASK_TRAITS[r.task];
    ensure(r.origin !== DataOrigin.PIXELS, "pixels never reach the cloud", r, d);
    ensure(task.origin !== DataOrigin.PIXELS, "a pixel task never reaches the cloud", r, d);
    ensure(r.sensitivity === SensitivityLevel.PUBLIC, "only public content reaches the cloud", r, d);
    ensure(r.sensitivityKnown, "unscreened content never reaches the cloud", r, d);
    ensure(r.mode !== PrivacyMode.SEALED, "Sealed never reaches the cloud", r, d);
    ensure(!task.onDeviceOnly, "an on-device-only task never reaches the cloud", r, d);
    ensure(r.device.online && r.cloud.configured && r.cloud.enabled, "the cloud is reachable", r, d);
    ensure(r.cloud.budgetLeft > 0, "the cloud budget is not spent", r, d);
    if (r.origin === DataOrigin.USER_PRIVATE || r.origin === DataOrigin.USER_AGGREGATE) {
        ensure(r.mode === PrivacyMode.BOOST, "the user's data reaches the cloud only in Boost", r, d);
        ensure(d.payload === PayloadForm.MINIMIZED, "the user's data reaches the cloud only minimized", r, d);
        ensure(task.minimizable, "only a minimizable task sends the user's data", r, d);
    } else {
        ensure(d.payload === PayloadForm.FULL, "the creator's words go in full", r, d);
    }
    if (d.route !== Route.PREFER_ON_DEVICE) {
        ensure(d.reasons.some(explainsCloud), "a cloud route explains why", r, d);
    }
}

// Formats the request only when a check fails, so the sweep over every combination stays fast.
function ensure(holds: boolean, guarantee: string, r: RouteRequest, d: RouteDecision): void {
    if (!holds) throw new Error(`${guarantee}: ${JSON.stringify(r)} -> ${JSON.stringify(d)}`);
}

/** Decodes `index` into one combination: each input is one digit of a mixed-radix number. */
function requestAt(index: number): RouteRequest {
    const digits = new Digits(index);
    return {
        task: digits.of(TASKS),
        origin: digits.of(ORIGINS),
        sensitivity: digits.of(SENSITIVITIES),
        sensitivityKnown: digits.of(FLAGS),
        language: digits.of(LANGUAGES),
        estimatedTokens: digits.of(TOKENS),
        device: {
            nano: digits.of(ENGINES),
            gemma: digits.of(ENGINES),
            foreground: digits.of(FLAGS),
            online: digits.of(FLAGS),
            metered: digits.of(FLAGS),
        },
        mode: digits.of(MODES),
        cloud: { configured: digits.of(FLAGS), enabled: true, budgetLeft: digits.of(BUDGETS) },
        nanoTokenBudget: NANO_BUDGET,
        gemmaTokenBudget: GEMMA_BUDGET,
    };
}

class Digits {
    #rest: number;

    constructor(index: number) {
        this.#rest = index;
    }

    of<T>(values: readonly T[]): T {
        const value = values[this.#rest % values.length];
        this.#rest = Math.floor(this.#rest / values.length);
        if (value === undefined) throw new RangeError("every input has at least one value");
        return value;
    }
}
