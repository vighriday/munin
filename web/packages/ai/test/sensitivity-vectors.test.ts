// The same cases the Android classifier runs, so the two word lists can't drift apart without one suite failing.

import { describe, expect, it } from "vitest";
import vectors from "../../../../shared/sensitivity-vectors.json";
import { SensitivityClassifier } from "../src/sensitivity.ts";

describe("shared/sensitivity-vectors.json", () => {
    it("holds the cases", () => {
        expect(vectors.cases.length).toBeGreaterThanOrEqual(30);
    });

    it.each(vectors.cases)("$text is $category", ({ text, category }) => {
        expect(SensitivityClassifier.classify(text)).toBe(category);
    });
});
