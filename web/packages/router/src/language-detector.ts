// Language detection and token estimates, ported from core-routing's LanguageDetector.kt.
//
// Kotlin walks a string one UTF-16 code unit at a time and does its sums in 32-bit Int arithmetic, and so does this
// port: a character outside the Basic Multilingual Plane is two units, neither of them a letter, and arithmetic that
// overflows an Int wraps as it does in Kotlin. Letter tests and lower-casing use each platform's Unicode tables, so
// the two can differ only on characters that one platform's Unicode version has and the other's lacks.

/**
 * The language of a piece of text, as routing needs it.
 *
 * `code` is `en`, `ko`, `hi` (Devanagari script), `hi-Latn` (Hindi written in Latin letters, often called
 * Hinglish), `es`, or `und` when the text is empty or in a script Munin doesn't name. `nanoValidated` says whether
 * Gemini Nano is validated for it: English and Korean only.
 */
export interface DetectedLanguage {
    readonly code: string;
    readonly nanoValidated: boolean;
}

const NANO_VALIDATED: ReadonlySet<string> = new Set(["en", "ko"]);

function language(code: string, nanoValidated: boolean): DetectedLanguage {
    return Object.freeze({ code, nanoValidated });
}

export const DetectedLanguage = Object.freeze({
    ENGLISH: language("en", true),
    UNDETERMINED: language("und", false),

    of(code: string): DetectedLanguage {
        return language(code, NANO_VALIDATED.has(code));
    },
});

/** An inclusive range of UTF-16 code units, like a Kotlin `IntRange`. */
interface UnitRange {
    readonly first: number;
    readonly last: number;
}

function contains(range: UnitRange, unit: number): boolean {
    return unit >= range.first && unit <= range.last;
}

const MIN_HITS = 3;
const MIN_SHARE_PERCENT = 20;
const PERCENT = 100;
const LATIN_EXTENDED_END = 0x024f;
const DEVANAGARI: UnitRange = { first: 0x0900, last: 0x097f };
const HANGUL_SYLLABLES: UnitRange = { first: 0xac00, last: 0xd7af };
const HANGUL_JAMO: UnitRange = { first: 0x1100, last: 0x11ff };
const HANGUL_COMPAT: UnitRange = { first: 0x3130, last: 0x318f };
const LETTER = /\p{L}/u;
const WORD = /[\p{L}]+/gu;

// Words that are common in romanized Hindi and are not English words, so an English caption that happens to contain
// one of them still reads as English. Laid out like the Kotlin list, so the two read side by side.
// prettier-ignore
const HINGLISH_WORDS: ReadonlySet<string> = new Set([
    "hai", "hain", "ka", "ki", "ke", "ko", "se", "mein", "nahi", "nahin", "kya", "kyun", "kyon",
    "kaise", "aur", "bhi", "yeh", "ye", "woh", "wo", "tha", "thi", "kar", "karo", "karna",
    "karein", "kare", "hoga", "hogi", "raha", "rahi", "rahe", "bahut", "bohot", "accha", "acha",
    "bilkul", "aaj", "abhi", "sab", "apna", "apne", "mera", "meri", "tera", "teri", "hamara",
    "aap", "tum", "hum", "ek", "ghar", "pe", "wala", "wali", "banao", "banaye", "banane", "khana",
    "dal", "roti", "chai", "paani", "jaldi", "aasan", "asaan", "tarika", "dekho", "suno", "chalo",
    "yaar", "bhai", "didi", "matlab", "lekin", "phir", "sirf", "zaroor", "jaise", "waise",
]);

// Words that are common in Spanish and are not English words.
// prettier-ignore
const SPANISH_WORDS: ReadonlySet<string> = new Set([
    "el", "la", "los", "las", "de", "del", "que", "y", "en", "un", "una", "es", "por", "para",
    "con", "se", "su", "sus", "al", "lo", "como", "más", "mas", "pero", "le", "ya", "este",
    "esta", "muy", "receta", "fácil", "facil", "cómo", "cena", "sin", "sobre", "también",
    "porque", "cuando", "hoy", "aquí", "donde", "hacer", "mejor", "tu", "mi", "nuestro", "aceite",
    "arroz", "pollo", "queso", "cocina", "rápido", "rapido", "mira", "sigue", "paso",
]);

/**
 * Kotlin's `Char.isLetter()` for one UTF-16 code unit: true for the Unicode letter categories. A surrogate half on
 * its own is never a letter.
 */
function isLetter(unit: number): boolean {
    return LETTER.test(String.fromCharCode(unit));
}

/**
 * Deterministic language detection: the majority script decides, and for Latin script a small stopword vote
 * separates English from Hinglish and Spanish. No model is involved, so the router can run it on every request, on
 * any device, with no network.
 */
export const LanguageDetector = Object.freeze({
    detect(text: string): DetectedLanguage {
        let latin = 0;
        let devanagari = 0;
        let hangul = 0;
        let other = 0;
        for (let i = 0; i < text.length; i++) {
            const unit = text.charCodeAt(i);
            if (!isLetter(unit)) continue;
            if (contains(DEVANAGARI, unit)) {
                devanagari++;
            } else if (
                contains(HANGUL_SYLLABLES, unit) ||
                contains(HANGUL_JAMO, unit) ||
                contains(HANGUL_COMPAT, unit)
            ) {
                hangul++;
            } else if (unit <= LATIN_EXTENDED_END) {
                latin++;
            } else {
                other++;
            }
        }
        const total = latin + devanagari + hangul + other;
        if (total === 0) return DetectedLanguage.UNDETERMINED;
        const most = Math.max(latin, devanagari, hangul, other);
        if (most === devanagari) return DetectedLanguage.of("hi");
        if (most === hangul) return DetectedLanguage.of("ko");
        if (most === latin) return latinLanguage(text);
        return DetectedLanguage.UNDETERMINED;
    },
});

function latinLanguage(text: string): DetectedLanguage {
    // Kotlin's lowercase() uses the invariant locale; toLowerCase() is locale-independent too.
    const tokens = text.toLowerCase().match(WORD) ?? [];
    if (tokens.length === 0) return DetectedLanguage.ENGLISH;
    const hinglish = tokens.filter((token) => HINGLISH_WORDS.has(token)).length;
    const spanish = tokens.filter((token) => SPANISH_WORDS.has(token)).length;
    const best = Math.max(hinglish, spanish);
    const decisive = best >= MIN_HITS && Math.imul(best, PERCENT) >= Math.imul(tokens.length, MIN_SHARE_PERCENT);
    if (!decisive) return DetectedLanguage.ENGLISH;
    return hinglish >= spanish ? DetectedLanguage.of("hi-Latn") : DetectedLanguage.of("es");
}

const HUNDREDTHS = 100;

// A quarter of a token per Latin character and two fifths per character of other scripts, kept in hundredths of a
// token so the sum stays an integer.
const HUNDREDTHS_PER_LATIN_CHAR = 25;
const HUNDREDTHS_PER_OTHER_CHAR = 40;

/**
 * A conservative token estimate for budgeting. Token counts differ between models, so this is not a count; it errs
 * high: four Latin characters per token, two and a half for other scripts.
 */
export const TokenEstimator = Object.freeze({
    estimate(text: string): number {
        let latin = 0;
        let other = 0;
        for (let i = 0; i < text.length; i++) {
            if (text.charCodeAt(i) <= LATIN_EXTENDED_END) latin++;
            else other++;
        }
        const hundredths =
            (Math.imul(latin, HUNDREDTHS_PER_LATIN_CHAR) + Math.imul(other, HUNDREDTHS_PER_OTHER_CHAR)) | 0;
        // Integer division that rounds up; `| 0` truncates toward zero, as Kotlin's Int division does.
        return (((hundredths + HUNDREDTHS - 1) | 0) / HUNDREDTHS) | 0;
    },
});
