// The keyword sensitivity classifier, ported from the Android app's KeywordSensitivityClassifier, phrase for phrase.
// It runs on the device with no model, and it decides whether text may be considered for the cloud at all.

import { SensitivityLevel } from "@munin/router";
import { SensitivityCategory } from "./outputs.ts";

const COVERED_LANGUAGES: ReadonlySet<string> = new Set(["en", "hi", "hi-Latn", "es"]);

/** Lower case with Latin accents removed, so "diagnóstico" and "diagnostico" read the same. */
function fold(text: string): string {
    return text.toLowerCase().normalize("NFD").replace(/[̀-ͯ]/g, "").normalize("NFC");
}

function escapeRegExp(phrase: string): string {
    return phrase.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
}

function words(...phrases: readonly string[]): RegExp[] {
    return phrases.map((phrase) => new RegExp(`\\b${escapeRegExp(phrase)}\\b`, "u"));
}

// A phrase that stands alone: no letter, combining mark or digit on either side. `\b` can't be used for Devanagari,
// where a vowel sign is a mark and `\b` would see a word boundary in the middle of a word.
function tokens(...phrases: readonly string[]): RegExp[] {
    return phrases.map(
        (phrase) => new RegExp(`(?<![\\p{L}\\p{M}\\p{N}])${escapeRegExp(fold(phrase))}(?![\\p{L}\\p{M}\\p{N}])`, "u"),
    );
}

// prettier-ignore
const HEALTH_SIGNALS = [
    ...words(
        "blood pressure", "diagnosis", "diagnosed", "prescription", "prescribed", "symptoms",
        "chemotherapy", "depression", "anxiety disorder", "medication", "insulin", "chronic illness",
        "mental health", "therapy session", "std", "hiv", "pregnancy test",
        "pregnant", "pregnancy", "miscarriage", "abortion", "infertility", "ivf", "cancer", "tumor",
        "tumour", "biopsy", "chemo", "surgery", "diabetes", "diabetic", "depressed", "anxiety",
        "antidepressant", "antidepressants", "panic attack", "panic attacks", "bipolar", "schizophrenia",
        "ptsd", "suicide", "suicidal", "self harm", "self-harm", "eating disorder", "anorexia", "bulimia",
        "overdose", "addiction", "rehab", "my doctor", "my therapist", "my psychiatrist",
    ),
    ...tokens(
        // Hindi
        "बीमारी", "मधुमेह", "डायबिटीज", "डायबिटीज़", "शुगर की बीमारी", "दवाई", "दवा", "इलाज",
        "अस्पताल", "कैंसर", "डिप्रेशन", "अवसाद", "ब्लड प्रेशर", "रक्तचाप", "गर्भावस्था",
        "प्रेगनेंसी", "थेरेपी", "मानसिक स्वास्थ्य", "इंसुलिन", "लक्षण", "निदान", "एचआईवी",
        "कीमोथेरेपी", "थायराइड",
        "गर्भवती", "प्रेग्नेंट", "प्रेगनेंट", "गर्भपात", "आत्महत्या", "सर्जरी", "नशे की लत",
        // Hinglish
        "bimari", "bimaari", "beemari", "sugar ki bimari", "dawai", "davai", "dawa", "ilaj",
        "ilaaj", "bp ki dawai", "diabetes", "thyroid", "pcod", "pcos", "pregnancy", "garbhavastha",
        "garbhvati", "garbhpaat", "aatmahatya", "atmahatya", "nashe ki lat",
        // Spanish
        "tratamiento", "diagnóstico", "diagnosticado", "diagnosticada", "receta médica", "síntomas",
        "quimioterapia", "depresión", "ansiedad", "medicamento", "medicamentos", "medicación",
        "insulina", "enfermedad", "enfermedad crónica", "salud mental", "terapia", "vih", "sida",
        "prueba de embarazo", "embarazo", "presión arterial", "cáncer",
        "embarazada", "aborto", "infertilidad", "tumor", "biopsia", "cirugía", "diabetes", "diabético",
        "diabética", "deprimido", "deprimida", "antidepresivo", "antidepresivos", "ataque de pánico",
        "bipolar", "esquizofrenia", "suicidio", "autolesión", "trastorno alimenticio", "anorexia",
        "bulimia", "sobredosis", "adicción", "mi médico", "mi doctor", "mi psiquiatra", "mi terapeuta",
    ),
];

// prettier-ignore
const FINANCIAL_SIGNALS = [
    ...words(
        "bank account", "credit card", "debit card", "routing number", "salary", "net worth",
        "credit score", "loan balance", "mortgage payment", "social security number", "tax return",
        "investment portfolio", "crypto wallet", "seed phrase",
        "my debt", "my debts", "in debt", "bankrupt", "bankruptcy", "foreclosure", "overdraft",
        "my loan", "student loan", "student loans", "my savings", "my salary", "pay stub", "payslip",
        "account number", "pin number", "cvv",
    ),
    ...tokens(
        // Hindi
        "बैंक खाता", "बैंक अकाउंट", "क्रेडिट कार्ड", "डेबिट कार्ड", "लोन", "ईएमआई", "कर्ज",
        "कर्ज़", "उधार", "तनख्वाह", "सैलरी", "आयकर", "पैन कार्ड", "यूपीआई पिन", "सिबिल स्कोर",
        "दिवालिया", "मेरी बचत",
        // Hinglish
        "emi", "loan", "karza", "karz", "karj", "udhaar", "udhar", "tankhwah", "bank balance",
        "upi pin", "atm pin", "cibil score", "income tax", "itr", "pan card",
        "diwaliya", "meri bachat",
        // Spanish
        "cuenta bancaria", "tarjeta de crédito", "tarjeta de débito", "número de cuenta", "salario",
        "sueldo", "patrimonio", "puntaje de crédito", "historial crediticio", "préstamo", "hipoteca",
        "declaración de impuestos", "cartera de inversión", "billetera cripto", "frase semilla",
        "número de seguro social",
        "deuda", "deudas", "bancarrota", "mis ahorros", "nómina",
    ),
];

// prettier-ignore
const SEXUAL_SIGNALS = [
    ...words(
        "explicit", "nsfw", "nude", "nudes", "onlyfans", "porn", "sexual", "fetish", "escort",
        "erotic", "sexting", "xxx", "strip club",
    ),
    ...tokens(
        // Hindi
        "सेक्स", "अश्लील", "नग्न", "पोर्न", "न्यूड",
        // Hinglish
        "sex", "nanga", "nangi", "ashleel",
        // Spanish
        "sexo", "desnudo", "desnuda", "desnudos", "desnudas", "pornografía", "porno", "erótico",
        "erótica", "contenido explícito", "fetiche",
    ),
];

// prettier-ignore
const MINOR_SIGNALS = [
    ...words(
        "my child", "my kid", "my son", "my daughter", "my toddler", "my baby",
        "her homework", "his homework", "kindergarten", "elementary school", "middle schooler",
        "my kids", "my children", "my newborn", "my infant", "my teen", "my teenager", "my grandson",
        "my granddaughter", "my grandchild", "underage", "year old son", "year old daughter",
        "year-old son", "year-old daughter",
    ),
    ...tokens(
        // Hindi
        "मेरा बेटा", "मेरी बेटी", "मेरा बच्चा", "मेरे बच्चे", "मेरी बच्ची", "हमारा बच्चा", "नवजात",
        "मेरे बच्चों", "नाबालिग",
        // Hinglish
        "mera beta", "meri beti", "mera baccha", "mera bacha", "mere bacche", "mere bachche",
        "meri bachchi", "hamara baccha",
        "mere bachon", "mere bacchon", "nabalig",
        // Spanish
        "mi hijo", "mi hija", "mis hijos", "mis hijas", "mi bebé", "mi niño", "mi niña",
        "jardín de infantes", "jardín de niños", "escuela primaria", "kínder",
        "mis niños", "mis niñas", "mi recién nacido", "menor de edad",
    ),
];

// prettier-ignore
const PERSONAL_SIGNALS = [
    ...words(
        "my home address", "my phone number", "my email address", "my full name", "my password",
        "my location", "where i live",
        "my apartment number",
        "my address",
        "my phone",
        "my number is",
        "my email",
        "my ssn",
        "my passport",
        "i live at",
        "call me at",
        "text me at",
    ),
    ...tokens(
        // Hindi
        "मेरा पता", "मेरे घर का पता", "मेरा फोन नंबर", "मेरा फ़ोन नंबर", "मेरा मोबाइल नंबर",
        "मेरा ईमेल", "मेरा पासवर्ड", "मेरा आधार नंबर",
        "मेरा नंबर", "मेरा पासपोर्ट",
        // Hinglish
        "mera address", "mere ghar ka pata", "mera phone number", "mera mobile number",
        "mera email", "mera password", "mera aadhaar", "aadhaar number", "main kahan rehta",
        "main kahan rehti",
        "mera number", "mera pata", "mera passport",
        // Spanish
        "mi dirección", "mi domicilio", "mi número de teléfono", "mi teléfono", "mi correo",
        "mi contraseña", "mi ubicación", "donde vivo", "mi nombre completo",
        "mi número", "mi pasaporte", "vivo en la calle",
    ),
];

// Everyday English words that aren't also everyday words in other Latin-script languages. The language detector calls
// any Latin text English unless it looks Hinglish or Spanish, so these are what shows the English lexicon can judge it.
// prettier-ignore
const ENGLISH_EVIDENCE: ReadonlySet<string> = new Set([
    "the", "and", "with", "that", "this", "these", "those", "you", "your", "they", "them", "their", "there",
    "what", "when", "where", "which", "who", "why", "how", "has", "are", "been", "from", "about", "would",
    "could", "should", "can", "just", "like", "than", "then", "some", "because", "after", "before", "first",
    "most", "very", "much", "many", "only", "good", "need", "make", "get", "take", "know", "think", "look",
    "work", "time", "people", "way", "our", "out", "into", "each", "every", "here", "does", "did",
]);

// At least one evidence word for every eight words of text.
const WORDS_PER_EVIDENCE = 8;

function looksEnglish(text: string): boolean {
    const tokens = text.toLowerCase().match(/\p{L}+/gu) ?? [];
    const evidence = tokens.filter((token) => ENGLISH_EVIDENCE.has(token)).length;
    return evidence > 0 && evidence * WORDS_PER_EVIDENCE >= tokens.length;
}

function matches(folded: string, signals: readonly RegExp[]): boolean {
    return signals.some((signal) => signal.test(folded));
}

export const SensitivityClassifier = Object.freeze({
    /** The highest-severity category the text matches: MINOR > SEXUAL > FINANCIAL > HEALTH > PERSONAL > NONE. */
    classify(text: string): SensitivityCategory {
        if (text.trim() === "") return SensitivityCategory.NONE;
        const folded = fold(text);
        if (matches(folded, MINOR_SIGNALS)) return SensitivityCategory.MINOR;
        if (matches(folded, SEXUAL_SIGNALS)) return SensitivityCategory.SEXUAL;
        if (matches(folded, FINANCIAL_SIGNALS)) return SensitivityCategory.FINANCIAL;
        if (matches(folded, HEALTH_SIGNALS)) return SensitivityCategory.HEALTH;
        if (matches(folded, PERSONAL_SIGNALS)) return SensitivityCategory.PERSONAL;
        return SensitivityCategory.NONE;
    },

    /** Whether the lexicons cover this language, so that a NONE result counts as known. */
    covers(languageCode: string): boolean {
        return COVERED_LANGUAGES.has(languageCode);
    },

    /**
     * Whether a clean result on this text can be trusted. Hindi, Hinglish and Spanish are detected from evidence in the
     * text. English is the detector's default for any Latin script, so it must show evidence here, or German or French
     * would pass as screened.
     */
    reads(text: string, languageCode: string): boolean {
        if (!COVERED_LANGUAGES.has(languageCode)) return false;
        return languageCode !== "en" || looksEnglish(text);
    },
});

/** The gating level of a category: the single mapping the Android app keeps in `core-model`. */
export function sensitivityLevel(category: SensitivityCategory): SensitivityLevel {
    switch (category) {
        case SensitivityCategory.NONE:
            return SensitivityLevel.PUBLIC;
        case SensitivityCategory.PERSONAL:
            return SensitivityLevel.PERSONAL;
        case SensitivityCategory.HEALTH:
        case SensitivityCategory.FINANCIAL:
        case SensitivityCategory.SEXUAL:
            return SensitivityLevel.SENSITIVE;
        case SensitivityCategory.MINOR:
            return SensitivityLevel.EXCLUDED;
    }
}

const LEVEL_ORDER: readonly SensitivityLevel[] = Object.values(SensitivityLevel);

/** The more protective of two levels. */
export function mostProtective(a: SensitivityLevel, b: SensitivityLevel): SensitivityLevel {
    return LEVEL_ORDER.indexOf(a) >= LEVEL_ORDER.indexOf(b) ? a : b;
}
