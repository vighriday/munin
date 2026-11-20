import { describe, expect, test } from "vitest";
import { DetectedLanguage, LanguageDetector, TokenEstimator } from "../src/index.ts";

describe("LanguageDetector", () => {
    test("Devanagari text is Hindi and not validated for Gemini Nano", () => {
        const detected = LanguageDetector.detect("दाल मखनी बनाने का आसान तरीका");

        expect(detected).toStrictEqual({ code: "hi", nanoValidated: false });
    });

    test("romanized Hindi is recognised", () => {
        expect(LanguageDetector.detect("ghar pe banao ye dal makhani bilkul aasan hai").code).toBe("hi-Latn");
    });

    test("Spanish is recognised", () => {
        expect(LanguageDetector.detect("receta fácil de arroz con pollo para la cena").code).toBe("es");
    });

    test("English is validated for Gemini Nano", () => {
        expect(LanguageDetector.detect("the easiest weeknight pasta")).toStrictEqual(DetectedLanguage.ENGLISH);
    });

    test("an English caption with one Hindi word stays English", () => {
        expect(LanguageDetector.detect("my favourite chai spot in the city, open late").code).toBe("en");
    });

    test("Korean is validated for Gemini Nano", () => {
        expect(LanguageDetector.detect("오늘의 간단한 저녁 요리")).toStrictEqual({ code: "ko", nanoValidated: true });
    });

    test("the majority script decides mixed text", () => {
        expect(LanguageDetector.detect("Recipe: दाल मखनी बनाने का आसान तरीका").code).toBe("hi");
    });

    test("empty and letterless text is undetermined", () => {
        expect(LanguageDetector.detect("")).toStrictEqual(DetectedLanguage.UNDETERMINED);
        expect(LanguageDetector.detect("123 !!! 🙂")).toStrictEqual(DetectedLanguage.UNDETERMINED);
    });

    test("scripts Munin does not name are undetermined", () => {
        expect(LanguageDetector.detect("рецепт простого ужина").code).toBe("und");
    });

    // Kotlin reads text one UTF-16 code unit at a time, and neither half of a surrogate pair is a letter. These
    // mathematical letters lie outside the Basic Multilingual Plane, so only "ab" counts, and the text is English.
    test("letters outside the Basic Multilingual Plane are not counted", () => {
        expect(LanguageDetector.detect("𝐚𝐛𝐜𝐝 ab")).toStrictEqual(DetectedLanguage.ENGLISH);
    });

    // Lower-casing ignores the locale, as Kotlin's lowercase() does. In a Turkish locale a capital I would become a
    // dotless ı, and none of these words would match.
    test("capitalised stopwords still vote", () => {
        expect(LanguageDetector.detect("BILKUL AASAN HAI").code).toBe("hi-Latn");
    });
});

describe("TokenEstimator", () => {
    test("four Latin characters make a token", () => {
        expect(TokenEstimator.estimate("a".repeat(400))).toBe(100);
    });

    test("two and a half characters of other scripts make a token", () => {
        expect(TokenEstimator.estimate("द".repeat(250))).toBe(100);
    });

    test("partial tokens round up and empty text is free", () => {
        expect(TokenEstimator.estimate("abc")).toBe(1);
        expect(TokenEstimator.estimate("")).toBe(0);
    });

    // Each emoji is a surrogate pair: two UTF-16 code units, each costing two fifths of a token, as in Kotlin.
    test("a character outside the Basic Multilingual Plane costs two code units", () => {
        expect(TokenEstimator.estimate("🙂🙂🙂")).toBe(3);
    });
});
