import { describe, expect, test } from "vitest";
import {
    DataOrigin,
    EngineAvailability,
    ReasonCode,
    Route,
    explainsCloud,
    mayUseCloud,
    mostRestrictive,
    usable,
} from "../src/index.ts";

describe("DataOrigin", () => {
    test("a request is as restricted as its most restrictive part", () => {
        expect(mostRestrictive([DataOrigin.CREATOR_TEXT])).toBe(DataOrigin.CREATOR_TEXT);
        expect(mostRestrictive([DataOrigin.USER_AGGREGATE, DataOrigin.CREATOR_TEXT])).toBe(DataOrigin.USER_AGGREGATE);
        expect(mostRestrictive([DataOrigin.CREATOR_TEXT, DataOrigin.USER_PRIVATE, DataOrigin.USER_AGGREGATE])).toBe(
            DataOrigin.USER_PRIVATE,
        );
        expect(mostRestrictive([DataOrigin.PIXELS, DataOrigin.USER_PRIVATE, DataOrigin.CREATOR_TEXT])).toBe(
            DataOrigin.PIXELS,
        );
    });

    test("a request carries at least one part", () => {
        expect(() => mostRestrictive([])).toThrow("a request carries at least one part");
    });
});

describe("Route", () => {
    test("only the routes that can run in the cloud may use it", () => {
        expect(Object.values(Route).filter(mayUseCloud)).toEqual([
            Route.PREFER_ON_DEVICE,
            Route.PREFER_IN_CLOUD,
            Route.ONLY_IN_CLOUD,
        ]);
    });
});

describe("ReasonCode", () => {
    test("every cloud code but CLOUD_UNAVAILABLE explains a cloud route", () => {
        expect(Object.values(ReasonCode).filter(explainsCloud)).toEqual([
            ReasonCode.CLOUD_TRANSLATION,
            ReasonCode.CLOUD_NANO_LANGUAGE,
            ReasonCode.CLOUD_TOO_LONG,
            ReasonCode.CLOUD_NO_ON_DEVICE_MODEL,
            ReasonCode.CLOUD_CHAT,
            ReasonCode.CLOUD_MINIMIZED_BOOST,
            ReasonCode.CLOUD_ON_DEVICE_FAILED,
        ]);
    });
});

describe("EngineAvailability", () => {
    test("a ready or busy engine is usable", () => {
        expect(Object.values(EngineAvailability).filter(usable)).toEqual([
            EngineAvailability.READY,
            EngineAvailability.BUSY,
        ]);
    });
});
