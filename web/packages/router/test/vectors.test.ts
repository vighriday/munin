import { readFileSync } from "node:fs";
import { describe, expect, test } from "vitest";
import {
    AiTask,
    DataOrigin,
    EngineAvailability,
    PayloadForm,
    PrivacyMode,
    PrivacyRouter,
    ReasonCode,
    Route,
    SensitivityLevel,
    type RouteDecision,
    type RouteRequest,
} from "../src/index.ts";

// Every case in shared/routing-vectors.json must get exactly its expected decision. The Kotlin router runs the same
// file, so the two platforms can't drift apart without one of the suites failing.

// The vectors live at the repository root, so both platforms read the same file.
const VECTORS = new URL("../../../../shared/routing-vectors.json", import.meta.url);
const MIN_CASES = 60;

interface VectorCase {
    readonly name: string;
    readonly request: RouteRequest;
    readonly expected: RouteDecision;
}

type JsonObject = Readonly<Record<string, unknown>>;

const cases = parseCases(JSON.parse(readFileSync(VECTORS, "utf8")) as unknown);

describe("the shared routing vectors", () => {
    test("the shared file holds the cases", () => {
        expect(cases.length).toBeGreaterThanOrEqual(MIN_CASES);
    });

    test("the shared cases use every route and every reason the router gives", () => {
        const routes = new Set(cases.map((c) => c.expected.route));
        const reasons = new Set(cases.flatMap((c) => c.expected.reasons));

        // CLOUD_ON_DEVICE_FAILED is added by the inference layer when an on-device attempt falls back to the cloud at
        // run time; the router never gives it.
        const routerReasons = Object.values(ReasonCode).filter((r) => r !== ReasonCode.CLOUD_ON_DEVICE_FAILED);

        expect(routes).toEqual(new Set(Object.values(Route)));
        expect(reasons).toEqual(new Set(routerReasons));
    });

    describe("every shared case gets exactly its expected decision", () => {
        test.for(cases)("$name", ({ request, expected }) => {
            expect(PrivacyRouter.route(request)).toStrictEqual(expected);
        });
    });
});

function parseCases(file: unknown): VectorCase[] {
    return list(field(object(file, "the file"), "cases"), "cases").map((element, index) => {
        const c = object(element, `case ${String(index + 1)}`);
        const name = string(c, "name");
        const r = object(field(c, "request"), `${name}: request`);
        const e = object(field(c, "expect"), `${name}: expect`);
        return {
            name,
            request: {
                task: member(AiTask, r, "task"),
                origin: member(DataOrigin, r, "origin"),
                sensitivity: member(SensitivityLevel, r, "sensitivity"),
                sensitivityKnown: bool(r, "sensitivityKnown"),
                language: { code: string(r, "language"), nanoValidated: bool(r, "nanoValidated") },
                estimatedTokens: int(r, "estimatedTokens"),
                device: {
                    nano: member(EngineAvailability, r, "nano"),
                    gemma: member(EngineAvailability, r, "gemma"),
                    foreground: bool(r, "foreground"),
                    online: bool(r, "online"),
                    metered: bool(r, "metered"),
                },
                mode: member(PrivacyMode, r, "mode"),
                cloud: {
                    configured: bool(r, "cloudConfigured"),
                    enabled: bool(r, "cloudEnabled"),
                    budgetLeft: int(r, "budgetLeft"),
                },
                nanoTokenBudget: int(r, "nanoTokenBudget"),
                gemmaTokenBudget: int(r, "gemmaTokenBudget"),
            },
            expected: {
                route: member(Route, e, "route"),
                payload: member(PayloadForm, e, "payload"),
                reasons: list(field(e, "reasons"), `${name}: reasons`).map((reason) =>
                    oneOf(ReasonCode, reason, `${name}: reasons`),
                ),
            },
        };
    });
}

function object(value: unknown, what: string): JsonObject {
    if (typeof value !== "object" || value === null || Array.isArray(value)) {
        throw new TypeError(`${what}: expected an object`);
    }
    return value as JsonObject;
}

function list(value: unknown, what: string): readonly unknown[] {
    if (!Array.isArray(value)) throw new TypeError(`${what}: expected an array`);
    return value;
}

function field(o: JsonObject, key: string): unknown {
    if (!Object.hasOwn(o, key)) throw new TypeError(`missing "${key}"`);
    return o[key];
}

function string(o: JsonObject, key: string): string {
    const value = field(o, key);
    if (typeof value !== "string") throw new TypeError(`"${key}": expected a string`);
    return value;
}

function bool(o: JsonObject, key: string): boolean {
    const value = field(o, key);
    if (typeof value !== "boolean") throw new TypeError(`"${key}": expected a boolean`);
    return value;
}

// A Kotlin Int: a whole number within 32 bits.
function int(o: JsonObject, key: string): number {
    const value = field(o, key);
    if (typeof value !== "number" || (value | 0) !== value) throw new TypeError(`"${key}": expected an Int`);
    return value;
}

// Like Kotlin's Enum.valueOf: the name of one of the enum's members, or an error.
function member<T extends string>(values: Readonly<Record<string, T>>, o: JsonObject, key: string): T {
    return oneOf(values, field(o, key), `"${key}"`);
}

function oneOf<T extends string>(values: Readonly<Record<string, T>>, value: unknown, what: string): T {
    const names: readonly unknown[] = Object.values(values);
    if (!names.includes(value)) throw new TypeError(`${what}: unknown value ${JSON.stringify(value)}`);
    return value as T;
}
