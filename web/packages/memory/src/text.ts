// Text helpers that work in every script Munin sees: Latin with accents, Devanagari with its vowel signs, and the rest.

const LATIN_ACCENTS = /[̀-ͯ]/g;
const WORD = /[\p{L}\p{M}\p{N}]+/gu;

/** Lower case with Latin accents removed, so "fácil" and "facil" compare equal. Devanagari marks are kept. */
export function foldText(text: string): string {
    return text.toLowerCase().normalize("NFD").replace(LATIN_ACCENTS, "").normalize("NFC");
}

/** The folded words of a text, in any script. */
export function words(text: string): string[] {
    return foldText(text).match(WORD) ?? [];
}

// Words that say nothing about what someone is looking for, in the languages Munin reads.
// prettier-ignore
const STOPWORDS: ReadonlySet<string> = new Set([
    // English
    "a", "an", "the", "and", "or", "but", "of", "to", "in", "on", "at", "for", "with", "from", "by", "about",
    "is", "are", "was", "were", "be", "been", "do", "did", "does", "have", "has", "had", "it", "its", "this",
    "that", "these", "those", "there", "here", "what", "which", "who", "whom", "where", "when", "why", "how",
    "i", "me", "my", "we", "our", "you", "your", "he", "she", "they", "them", "his", "her", "their", "can",
    "could", "should", "would", "will", "again", "any", "some", "one", "saw", "seen", "watch", "watched",
    "video", "videos", "reel", "reels", "remember", "find", "show", "tell", "said", "say", "mentioned",
    "thing", "things", "like", "get", "got", "need", "want",
    // Spanish
    "el", "la", "los", "las", "un", "una", "unos", "unas", "de", "del", "al", "y", "o", "que", "en", "con",
    "por", "para", "como", "cual", "cuando", "donde", "mi", "mis", "tu", "tus", "su", "sus", "es", "son",
    "era", "fue", "ese", "esa", "este", "esta", "lo", "le", "se", "vi", "ver",
    // Romanized Hindi
    "ka", "ki", "ke", "ko", "se", "mein", "hai", "hain", "tha", "thi", "wo", "woh", "ye", "yeh", "kya", "kaun",
    "kahan", "kab", "aur", "bhi", "tha", "dekha", "dekhi", "wala", "wali", "wale", "mera", "meri", "mere",
    // Hindi
    "का", "की", "के", "को", "से", "में", "है", "हैं", "था", "थी", "वह", "यह", "क्या", "कौन", "कहाँ", "कब", "और",
    "भी", "मैंने", "देखा", "देखी", "वाला", "वाली", "मेरा", "मेरी", "मेरे",
]);

/** The words of a question that carry meaning. */
export function keywords(text: string): string[] {
    return [...new Set(words(text).filter((word) => !STOPWORDS.has(word)))];
}

// The same idea in the languages of Munin's captions, so a search in one finds a reel in another without a model.
// prettier-ignore
const CONCEPTS: readonly (readonly string[])[] = [
    ["dal", "daal", "दाल", "lentil", "lentils", "lentejas", "arhar", "अरहर"],
    ["chicken", "pollo", "chicken", "मुर्गा", "murgi"],
    ["rice", "arroz", "चावल", "chawal"],
    ["tea", "chai", "चाय", "te"],
    ["garlic", "ajo", "लहसुन", "lahsun"],
    ["onion", "cebolla", "प्याज", "pyaaz"],
    ["tomato", "tomate", "टमाटर", "tamatar"],
    ["potato", "potatoes", "patata", "patatas", "aloo", "आलू"],
    ["egg", "eggs", "huevo", "huevos", "अंडा"],
    ["bread", "pan", "रोटी", "roti"],
    ["breakfast", "desayuno", "नाश्ता", "nashta"],
    ["dinner", "cena", "रात", "khana"],
    ["recipe", "recipes", "receta", "recetas", "रेसिपी", "cook", "cooking", "cocina"],
    ["workout", "workouts", "exercise", "rutina", "ejercicio", "कसरत", "fitness"],
    ["core", "abs", "plank", "crunches"],
    ["legs", "piernas", "squats", "sentadillas"],
    ["stretch", "stretches", "stretching", "स्ट्रेचिंग", "yoga", "योग"],
    ["cheap", "budget", "barato", "sasta", "सस्ता"],
    ["backpack", "bag", "mochila"],
    ["bottle", "botella", "बोतल"],
    ["lamp", "lampara", "light"],
    ["keyboard", "teclado"],
    ["phone", "telefono", "फोन", "mobile"],
    ["place", "places", "lugar", "जगह", "jagah", "spot"],
    ["sunset", "atardecer", "सूर्यास्त"],
    ["waterfall", "jharna", "झरना", "cascada"],
    ["tap", "faucet", "grifo", "नल"],
    ["paint", "painting", "pintar", "pintura"],
    ["chair", "silla", "कुर्सी"],
    ["storage", "almacenamiento", "स्टोरेज"],
    ["trip", "travel", "viaje", "viajes", "safar", "यात्रा"],
    ["money", "dinero", "paisa", "पैसा"],
    ["health", "salud", "sehat", "सेहत"],
    ["blood", "sangre", "खून"],
    ["diabetes", "मधुमेह"],
];

const CONCEPT_INDEX: ReadonlyMap<string, readonly string[]> = new Map(
    CONCEPTS.flatMap((group) => group.map((term) => [foldText(term), group.map(foldText)] as const)),
);

/** The same concept in Munin's other languages. */
export function expansions(word: string): string[] {
    const folded = foldText(word);
    return (CONCEPT_INDEX.get(folded) ?? []).filter((term) => term !== folded);
}
