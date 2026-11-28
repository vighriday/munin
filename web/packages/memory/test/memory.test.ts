import { readFileSync } from "node:fs";
import { IDBFactory } from "fake-indexeddb";
import { afterEach, beforeEach, describe, expect, test } from "vitest";
import {
    CardKind,
    SensitivityCategory,
    SensitivityClassifier,
    TimeWindow,
    type AiEvent,
    type CardDraft,
} from "@munin/ai";
import { AiTask, DataOrigin, LanguageDetector, PayloadForm, ReasonCode, Route } from "@munin/router";
import {
    acceptQuiz,
    buildMirror,
    cardFor,
    cardText,
    CONFIDENCE,
    exportFlights,
    expansions,
    flights,
    flightTotals,
    foldText,
    formatBytes,
    groundDraft,
    groundValue,
    isSensitive,
    keywords,
    MemoryStore,
    memoriesForPrompt,
    pickRound,
    planQuery,
    quizFacts,
    reelsFromSample,
    ruleAnswer,
    ruleCard,
    answerGrounded,
    citationsValid,
    classifyKind,
    groundSummary,
    translationKeepsNumbers,
    ruleMirrorNarrative,
    ruleQuestion,
    ruleWeeklyNarrative,
    searchReels,
    summarizeServices,
    totalsRecord,
    visibleValues,
    type Reel,
    type SampleFile,
} from "../src/index.ts";

const SAMPLE = JSON.parse(
    readFileSync(new URL("../../../../shared/sample-memory.json", import.meta.url), "utf8"),
) as SampleFile;
const NOW = Date.UTC(2026, 10, 22, 12);
const reels = reelsFromSample(SAMPLE, NOW);
const HOUR = 3_600_000;

function event(overrides: Partial<AiEvent> = {}): AiEvent {
    return {
        id: crypto.randomUUID(),
        at: NOW - HOUR,
        task: AiTask.TRANSLATE,
        route: Route.PREFER_IN_CLOUD,
        origin: DataOrigin.CREATOR_TEXT,
        payload: PayloadForm.FULL,
        engine: "CLOUD",
        modelId: "gemini-3.5-flash-lite",
        inferenceMode: "prefer_in_cloud",
        reasons: [ReasonCode.CLOUD_TRANSLATION],
        latencyMs: 120,
        estimatedTokens: 90,
        status: "model",
        sends: [
            {
                at: NOW - HOUR,
                host: "firebasevertexai.googleapis.com",
                payload: "{}",
                bytes: 2,
                sha256: "a".repeat(64),
            },
        ],
        ...overrides,
    };
}

function reel(id: string): Reel {
    const found = reels.find((candidate) => candidate.id === id);
    if (found === undefined) throw new Error(`no ${id}`);
    return found;
}

describe("shared/sample-memory.json", () => {
    test("has about forty reels with unique ids", () => {
        expect(SAMPLE.reels.length).toBeGreaterThanOrEqual(40);
        expect(new Set(SAMPLE.reels.map((sample) => sample.id)).size).toBe(SAMPLE.reels.length);
    });

    test("covers every language and every kind", () => {
        expect(new Set(SAMPLE.reels.map((sample) => sample.language))).toEqual(new Set(["en", "hi", "hi-Latn", "es"]));
        expect(new Set(SAMPLE.reels.map((sample) => sample.kind))).toEqual(new Set(Object.values(CardKind)));
    });

    test.each(SAMPLE.reels.map((sample) => [sample.id, sample] as const))(
        "%s reads as the language it declares",
        (_id, sample) => {
            expect(LanguageDetector.detect(sample.caption).code).toBe(sample.language);
        },
    );

    test.each(SAMPLE.reels.map((sample) => [sample.id, sample] as const))(
        "%s is classified as the kind it declares",
        (_id, sample) => {
            expect(classifyKind(sample.caption)).toBe(sample.kind);
        },
    );

    test("only the reels about health and money are sensitive", () => {
        const sensitive = SAMPLE.reels.filter(
            (sample) => SensitivityClassifier.classify(sample.caption) !== SensitivityCategory.NONE,
        );
        expect(sensitive.map((sample) => sample.id)).toEqual(["sample-40", "sample-41", "sample-42", "sample-43"]);
        const categories = sensitive.map((sample) => SensitivityClassifier.classify(sample.caption));
        expect(new Set(categories)).toEqual(new Set([SensitivityCategory.HEALTH, SensitivityCategory.FINANCIAL]));
    });

    test("mentions no trademarked platform or brand", () => {
        const text = JSON.stringify(SAMPLE).toLowerCase();
        for (const name of [
            "instagram",
            "youtube",
            "tiktok",
            "whatsapp",
            "amazon",
            "flipkart",
            "ikea",
            "nike",
            "apple",
        ]) {
            expect(text).not.toContain(name);
        }
    });
});

describe("reelsFromSample", () => {
    test("turns relative times into timestamps", () => {
        expect(reel("sample-01").watchedAt).toBe(NOW - 3 * HOUR);
    });

    test("never stores a reel about a minor", () => {
        const file: SampleFile = {
            version: 1,
            reels: [{ ...SAMPLE.reels[0]!, id: "minor", caption: "Helping my daughter with homework" }],
        };
        expect(reelsFromSample(file, NOW)).toEqual([]);
    });
});

describe("rule cards", () => {
    test("reads a Hindi recipe", () => {
        const card = ruleCard(reel("sample-01").caption);
        expect(card.kind).toBe(CardKind.RECIPE);
        expect(card.title).toBe("दाल तड़का का आसान तरीका");
        expect(card.fields.ingredients.map((value) => value.text)).toContain("1 कप अरहर दाल");
        expect(card.fields.steps).toHaveLength(3);
    });

    test("reads a Spanish recipe", () => {
        const card = ruleCard(reel("sample-03").caption);
        expect(card.fields.ingredients.map((value) => value.text)).toContain("2 tazas de arroz");
        expect(card.fields.steps).toHaveLength(3);
    });

    test("reads a Hinglish recipe", () => {
        const card = ruleCard(reel("sample-04").caption);
        expect(card.kind).toBe(CardKind.RECIPE);
        expect(card.fields.ingredients.map((value) => value.text)).toContain("2 cup poha");
        expect(card.fields.steps).toHaveLength(4);
    });

    test("reads a workout's exercises", () => {
        const card = ruleCard(reel("sample-13").caption);
        expect(card.kind).toBe(CardKind.WORKOUT);
        expect(card.fields.items.map((value) => value.text)).toContain("12 dead bugs");
    });

    test("reads a product's price first", () => {
        expect(ruleCard(reel("sample-19").caption).fields.items[0]?.text).toBe("$24");
        expect(ruleCard(reel("sample-20").caption).fields.items[0]?.text).toBe("₹699");
        expect(ruleCard(reel("sample-21").caption).fields.items[0]?.text).toBe("45 €");
    });

    test("reads a place from its pin", () => {
        const card = ruleCard(reel("sample-25").caption);
        expect(card.kind).toBe(CardKind.PLACE);
        expect(card.fields.places[0]?.text).toBe("Lantern Alley Momos, Old Market, Shimla");
    });

    test("reads a tutorial's tools and steps", () => {
        const card = ruleCard(reel("sample-31").caption);
        expect(card.kind).toBe(CardKind.TUTORIAL);
        expect(card.fields.items.map((value) => value.text)).toContain("new washer");
        expect(card.fields.steps).toHaveLength(4);
    });

    test("an opinion's reasons are its items", () => {
        const card = ruleCard(reel("sample-36").caption);
        expect(card.kind).toBe(CardKind.OPINION);
        expect(card.fields.items).toHaveLength(3);
    });

    test("every sample reel gets a card with a title", () => {
        for (const candidate of reels) expect(cardFor(candidate).content.title).not.toBe("");
    });

    test("rule values sit below the HIGH band, as on Android", () => {
        const [value] = ruleCard(reel("sample-02").caption).fields.ingredients;
        expect(value?.confidence).toBeLessThan(CONFIDENCE.HIGH);
        expect(value?.confidence).toBeGreaterThanOrEqual(CONFIDENCE.MEDIUM);
    });

    test("an empty caption doesn't throw", () => {
        expect(ruleCard("").kind).toBe(CardKind.GENERIC);
    });
});

describe("grounding", () => {
    const caption = reel("sample-02").caption;

    test("a value found verbatim scores 0.90", () => {
        expect(groundValue("2 tbsp olive oil", caption)).toBe(0.9);
    });

    test("a paraphrase using the caption's words scores 0.75", () => {
        expect(groundValue("olive oil, 2 tbsp", caption)).toBe(0.75);
    });

    test("a number the caption doesn't have is rejected", () => {
        expect(groundValue("5 tbsp olive oil", caption)).toBeNull();
    });

    test("words from nowhere are rejected", () => {
        expect(groundValue("saffron and cardamom cream", caption)).toBeNull();
    });

    test("works in Devanagari", () => {
        expect(groundValue("1 कप अरहर दाल", reel("sample-01").caption)).toBe(0.9);
        expect(groundValue("5 कप अरहर दाल", reel("sample-01").caption)).toBeNull();
    });

    const draft: CardDraft = {
        kind: CardKind.RECIPE,
        title: "Crispy garlic chickpeas",
        ingredients: ["1 can chickpeas", "2 cups of cream"],
        steps: ["Pat the chickpeas completely dry"],
        items: [],
        places: [],
        confidence: 0.9,
    };

    test("a draft keeps only its grounded values", () => {
        const grounded = groundDraft(draft, caption);
        expect(grounded?.fields.ingredients.map((value) => value.text)).toEqual(["1 can chickpeas"]);
        expect(grounded?.fields.steps).toHaveLength(1);
    });

    test("an invented title falls back to the caption's own", () => {
        const grounded = groundDraft({ ...draft, title: "World's best mango lassi" }, caption);
        expect(grounded?.title).toBe("Crispy garlic chickpeas in 15 minutes");
    });

    test("a draft with nothing grounded is dropped", () => {
        const nothing = { ...draft, ingredients: ["caviar"], steps: ["fly to the moon"] };
        expect(groundDraft(nothing, caption)).toBeNull();
    });

    test("an engine's card replaces the rules' card", () => {
        const content = groundDraft(draft, caption);
        const provenance = {
            engine: "GEMMA" as const,
            modelId: "gemma-4-e2b-litertlm",
            route: Route.PREFER_ON_DEVICE,
            reasons: [ReasonCode.ON_DEVICE_PREFERRED],
            at: NOW,
        };
        const view = cardFor({ ...reel("sample-02"), ai: { card: { value: content!, provenance } } });
        expect(view.provenance?.engine).toBe("GEMMA");
    });

    test("a summary must stay within its caption", () => {
        expect(groundSummary("Crispy garlic chickpeas roasted for 12 minutes.", caption, "en")).toBe(true);
        expect(groundSummary("Crispy chickpeas roasted for 45 minutes.", caption, "en")).toBe(false);
        expect(groundSummary("A beloved dish from the kitchens of southern Portugal.", caption, "en")).toBe(false);
        expect(groundSummary("Crispy garlic chickpeas, a favourite of Gordon.", caption, "en")).toBe(false);
    });

    test("an English summary of another language is checked on its numbers", () => {
        const hindi = reel("sample-01").caption;
        expect(groundSummary("An easy dal tadka cooked for 3 whistles.", hindi, "hi")).toBe(true);
        expect(groundSummary("An easy dal tadka cooked for 9 whistles.", hindi, "hi")).toBe(false);
    });

    test("a translation must keep the numbers", () => {
        expect(translationKeepsNumbers("1 कप दाल, 3 सीटी", "1 cup of dal, 3 whistles")).toBe(true);
        expect(translationKeepsNumbers("१ कप दाल", "1 cup of dal")).toBe(true);
        expect(translationKeepsNumbers("1 कप दाल, 3 सीटी", "A cup of dal, 3 whistles")).toBe(false);
    });

    test("a translation cannot add, repeat or swap quantities", () => {
        expect(translationKeepsNumbers("Use 1 cup dal.", "Use 1 cup dal and 900 g salt.")).toBe(false);
        expect(translationKeepsNumbers("Salt to taste.", "Use 900 g salt.")).toBe(false);
        expect(translationKeepsNumbers("1 cup dal", "1 cup dal, 1 cup salt")).toBe(false);
        expect(translationKeepsNumbers("1 cup dal, 3 whistles", "3 cups dal, 1 whistle")).toBe(false);
        expect(translationKeepsNumbers("1 cup dal, 1 cup rice", "1 cup dal and rice")).toBe(false);
    });

    test("a translation preserves signs, decimals and fractions", () => {
        expect(translationKeepsNumbers("Keep at −5 degrees", "Keep at -5 degrees")).toBe(true);
        expect(translationKeepsNumbers("Keep at -5 degrees", "Keep at 5 degrees")).toBe(false);
        expect(translationKeepsNumbers("Use .5 cup", "Use 5 cups")).toBe(false);
        expect(translationKeepsNumbers("Use 1/2 cup", "Use 1 cup, then 2 cups")).toBe(false);
        expect(translationKeepsNumbers("Use 1 / 2 cup", "Use 1/2 cup")).toBe(true);
    });

    test("an answer may cite only the sources it was given", () => {
        expect(citationsValid("Use toor dal [1], then ghee [2].", 2)).toBe(true);
        expect(citationsValid("I don't have that.", 2)).toBe(true);
        expect(citationsValid("Use toor dal [3].", 2)).toBe(false);
        expect(citationsValid("Use toor dal [0].", 2)).toBe(false);
    });

    test("an answer must say what its cited sources say", () => {
        const sources = [
            "@saffron.sonal: Dal tadka: 1 cup toor dal, 2 tomatoes, ghee",
            "@fuerza.con.fer: 15 sentadillas",
        ];
        expect(answerGrounded("Use toor dal and ghee [1].", sources)).toBe(true);
        expect(answerGrounded("Use 1 cup toor dal [1], then 15 sentadillas [2].", sources)).toBe(true);
        expect(answerGrounded("I don't have that.", sources)).toBe(true);
        // A fabricated assertion with a valid index.
        expect(answerGrounded("The creator recommends skydiving every morning [1].", sources)).toBe(false);
        // A quantity the source never states, cited or not.
        expect(answerGrounded("Use 900 g toor dal [1].", sources)).toBe(false);
        expect(answerGrounded("You need 900 g of salt.", sources)).toBe(false);
        // A number taken from a source the sentence doesn't cite.
        expect(answerGrounded("Do 15 squats with dal [1].", sources)).toBe(false);
        // An English answer may cite a caption in another language through the same concept.
        expect(answerGrounded("Use toor dal [1].", ["@saffron.sonal: दाल तड़का: 1 कप अरहर दाल, 2 टमाटर"])).toBe(true);
        expect(answerGrounded("Use 3 cups of dal [1].", ["@saffron.sonal: दाल तड़का: 1 कप अरहर दाल, 2 टमाटर"])).toBe(
            false,
        );
    });

    test("low-confidence values are held back until asked for", () => {
        const values = [
            { text: "sure", confidence: 0.9 },
            { text: "soft", confidence: 0.7 },
            { text: "doubtful", confidence: 0.5 },
            { text: "dropped", confidence: 0.2 },
        ];
        expect(visibleValues(values).map((value) => value.text)).toEqual(["sure", "soft"]);
        expect(visibleValues(values, true).map((value) => value.text)).toEqual(["sure", "soft", "doubtful"]);
    });

    test("cardText writes the fields for a prompt", () => {
        const text = cardText(ruleCard(reel("sample-02").caption));
        expect(text).toContain("RECIPE: Crispy garlic chickpeas");
        expect(text).toContain("ingredients: 1 can chickpeas");
    });
});

describe("text helpers", () => {
    test("foldText removes Latin accents and keeps Devanagari marks", () => {
        expect(foldText("Fácil")).toBe("facil");
        expect(foldText("दाल")).toBe("दाल");
    });

    test("keywords drop filler in every language", () => {
        expect(keywords("What was that dal recipe?")).toEqual(["dal", "recipe"]);
        expect(keywords("la receta con pollo")).toEqual(["receta", "pollo"]);
        expect(keywords("woh poha ka tarika")).toEqual(["poha", "tarika"]);
    });

    test("a concept expands across languages", () => {
        expect(expansions("dal")).toContain("दाल");
        expect(expansions("दाल")).toContain("lentils");
        expect(expansions("Lentejas")).toContain("dal");
        expect(expansions("zzz")).toEqual([]);
    });
});

describe("search", () => {
    const search = (question: string) => searchReels(reels, planQuery(question), NOW);

    test("finds the dal recipe, in Hindi, from an English question", () => {
        expect(search("What was that dal recipe?")[0]?.reel.id).toBe("sample-01");
    });

    test("finds a Spanish reel from a Spanish question", () => {
        expect(search("receta con pollo")[0]?.reel.id).toBe("sample-03");
    });

    test("crosses languages through shared concepts", () => {
        const ids = search("lentil soup").map((hit) => hit.reel.id);
        expect(ids).toContain("sample-11");
    });

    test("finds a place by its name", () => {
        expect(search("momos in shimla")[0]?.reel.id).toBe("sample-25");
    });

    test("finds by creator handle", () => {
        const hits = search("@coreandcoffee");
        expect(hits.length).toBeGreaterThan(0);
        expect(hits.every((hit) => hit.reel.creator === "@coreandcoffee")).toBe(true);
    });

    test("a question matching nothing finds nothing", () => {
        expect(search("quantum chromodynamics lecture")).toEqual([]);
        expect(search("   ")).toEqual([]);
    });

    test("rewatching alone never makes a result", () => {
        const hits = search("zebra");
        expect(hits).toEqual([]);
    });

    test("keeps weak matches out of the results", () => {
        const hits = search("What was that dal recipe?");
        expect(hits.length).toBeLessThan(8);
    });

    test("a typed search can find a sensitive reel: the deliberate exception", () => {
        expect(search("blood pressure medication")[0]?.reel.id).toBe("sample-40");
    });

    test("a time window narrows the search", () => {
        const today = planQuery("recipe today");
        expect(today.timeWindow).toBe(TimeWindow.TODAY);
        const hits = searchReels(reels, today, NOW);
        expect(hits.length).toBeGreaterThan(0);
        expect(hits.every((hit) => NOW - hit.reel.watchedAt < 24 * HOUR)).toBe(true);
    });

    test("a plan reads kinds from the question", () => {
        expect(planQuery("a good workout").kinds).toContain(CardKind.WORKOUT);
        expect(planQuery("how to fix a chair").kinds).toContain(CardKind.TUTORIAL);
    });

    test("the rules' answer cites the reels and says when there's nothing", () => {
        const hits = search("What was that dal recipe?");
        expect(ruleAnswer(hits)).toContain("[1]");
        expect(ruleAnswer(hits)).toContain("@saffron.sonal");
        expect(ruleAnswer([])).toBe("Nothing in your memory matches that yet.");
    });

    test("the prompt's memories are numbered", () => {
        const text = memoriesForPrompt(search("dal recipe"));
        expect(text.startsWith("[1] @saffron.sonal:")).toBe(true);
        expect(text).not.toContain("\n1.");
    });
});

describe("the Mirror", () => {
    const mirror = buildMirror(reels, NOW);

    test("splits this week from last week", () => {
        expect(mirror.thisWeek.reels + mirror.lastWeek.reels).toBe(reels.length);
        expect(mirror.thisWeek.reels).toBe(
            reels.filter((candidate) => NOW - candidate.watchedAt < 7 * 24 * HOUR).length,
        );
    });

    test("counts sensitive reels without naming them", () => {
        expect(mirror.thisWeek.sensitive).toBeGreaterThan(0);
        const labels = [...mirror.thisWeek.topics, ...mirror.thisWeek.creators].map((tally) => tally.label);
        expect(labels).not.toContain("health");
        expect(labels).not.toContain("money");
        expect(labels).not.toContain("@steady.heart.stories");
    });

    test("a day's count adds up to the week", () => {
        expect(mirror.thisWeek.byDay).toHaveLength(7);
        expect(mirror.thisWeek.byDay.reduce((sum, count) => sum + count, 0)).toBe(mirror.thisWeek.reels);
    });

    test("the totals for a prompt are labels and numbers only", () => {
        const record = totalsRecord(mirror.thisWeek);
        for (const [label, count] of Object.entries(record)) {
            expect(label).toMatch(/^[\p{L}\p{N} _-]{1,40}$/u);
            expect(Number.isFinite(count)).toBe(true);
        }
        expect(JSON.stringify(record)).not.toContain("@");
    });

    test("the rules write a narrative", () => {
        expect(ruleMirrorNarrative(mirror)).toMatch(/This week you watched \d+ reels/);
        expect(ruleWeeklyNarrative(mirror)).toMatch(/last week/);
    });

    test("an empty week says so", () => {
        const empty = buildMirror([], NOW);
        expect(ruleMirrorNarrative(empty)).toBe("You haven't watched anything this week.");
        expect(ruleWeeklyNarrative(empty)).toBe("There's no earlier week to compare with yet.");
    });
});

describe("the Recall Challenge", () => {
    const facts = quizFacts(reels);

    test("never asks about a sensitive reel", () => {
        const sensitive = new Set(reels.filter(isSensitive).map((candidate) => candidate.id));
        expect(facts.length).toBeGreaterThan(20);
        expect(facts.every((fact) => !sensitive.has(fact.reelId))).toBe(true);
    });

    test("a rule question has four options with the real answer marked", () => {
        for (const fact of facts) {
            const question = ruleQuestion(fact, facts, 7);
            expect(question).not.toBeNull();
            expect(new Set(question!.options).size).toBe(4);
            expect(question!.options[question!.answerIndex]).toBe(fact.answer);
        }
    });

    test("prefers wrong answers in the question's language", () => {
        const fact = facts.find((candidate) => candidate.language === "es" && candidate.kind === CardKind.RECIPE)!;
        const question = ruleQuestion(fact, facts, 3)!;
        const spanishAnswers = new Set(facts.filter((other) => other.language === "es").map((other) => other.answer));
        expect(question.options.filter((option) => spanishAnswers.has(option)).length).toBeGreaterThanOrEqual(3);
    });

    test("the same seed gives the same round", () => {
        expect(pickRound(facts, 5, 42)).toEqual(pickRound(facts, 5, 42));
    });

    test("a round mixes kinds", () => {
        const round = pickRound(facts, 5, 11);
        expect(round).toHaveLength(5);
        expect(new Set(round.map((fact) => fact.kind)).size).toBeGreaterThanOrEqual(4);
    });

    test("a tiny memory has no round to play", () => {
        expect(pickRound([], 5, 1)).toEqual([]);
    });

    test("accepts a model's question whose answer is the real fact", () => {
        const fact = facts.find((candidate) => candidate.kind === CardKind.PLACE)!;
        const options = [fact.answer, "Somewhere else", "Another town", "A third place"];
        expect(acceptQuiz({ question: "Where?", options, answerIndex: 0 }, fact)).not.toBeNull();
    });

    test("refuses a model's question that marks a wrong answer", () => {
        const fact = facts.find((candidate) => candidate.kind === CardKind.PLACE)!;
        const options = [fact.answer, "Somewhere else", "Another town", "A third place"];
        expect(acceptQuiz({ question: "Where?", options, answerIndex: 2 }, fact)).toBeNull();
    });

    test("word overlap cannot replace the actual quiz answer", () => {
        const fact = { ...facts[0]!, answer: "200 g tofu", fact: "Ingredients: 200 g tofu and 900 g carrots." };
        for (const wrong of ["900 g tofu", "g tofu", "200 kg tofu", "200 g tofu and salt"]) {
            expect(
                acceptQuiz(
                    { question: "Which ingredient?", options: [wrong, "rice", "beans", "peas"], answerIndex: 0 },
                    fact,
                ),
            ).toBeNull();
        }
        expect(
            acceptQuiz(
                { question: "Which ingredient?", options: [" 200  g tofu ", "rice", "beans", "peas"], answerIndex: 0 },
                fact,
            ),
        ).not.toBeNull();
    });

    test("quiz answer matching preserves signs, currencies and decimal points", () => {
        for (const [answer, wrong] of [
            ["-5 degrees", "5 degrees"],
            ["₹499", "$499"],
            ["1.5 cups", "15 cups"],
            ["5 mW", "5 MW"],
            ["un año", "un ano"],
        ]) {
            const fact = { ...facts[0]!, answer: answer!, fact: answer! };
            expect(
                acceptQuiz(
                    { question: "Which?", options: [wrong!, "other", "another", "elsewhere"], answerIndex: 0 },
                    fact,
                ),
            ).toBeNull();
        }
    });

    test("a quiz cannot offer the same right answer twice", () => {
        const fact = facts[0]!;
        expect(
            acceptQuiz(
                {
                    question: "Which?",
                    options: [fact.answer, ` ${fact.answer} `, "rice", "peas"],
                    answerIndex: 0,
                },
                fact,
            ),
        ).toBeNull();
    });
});

describe("Flights", () => {
    test("lists only calls that sent something, newest first", () => {
        const older = event({ at: NOW - 5 * HOUR });
        const newer = event({ at: NOW - HOUR });
        const local = event({ engine: "GEMMA", sends: [] });
        expect(flights([older, local, newer]).map((flight) => flight.event.id)).toEqual([newer.id, older.id]);
    });

    test("totals are computed from the recorded requests", () => {
        const totals = flightTotals(
            [
                event(),
                event({ at: NOW - 9 * 24 * HOUR }),
                event({
                    origin: DataOrigin.USER_AGGREGATE,
                    payload: PayloadForm.MINIMIZED,
                    task: AiTask.MIRROR_NARRATIVE,
                }),
                event({ engine: "GEMMA", sends: [] }),
            ],
            NOW,
        );
        expect(totals).toEqual({
            historyBytes: 0,
            imagesSent: 0,
            captionsThisWeek: 1,
            minimizedRequests: 1,
            totalRequests: 3,
            totalBytes: 6,
        });
    });

    test("the history total would expose a full private send", () => {
        const leak = event({ origin: DataOrigin.USER_PRIVATE, payload: PayloadForm.FULL, task: AiTask.ANSWER });
        expect(flightTotals([leak], NOW).historyBytes).toBe(2);
    });

    test("the images total would expose a frame", () => {
        const leak = event({ origin: DataOrigin.PIXELS, task: AiTask.FRAME_DESCRIBE });
        expect(flightTotals([leak], NOW).imagesSent).toBe(1);
    });

    test("the export holds what was sent", () => {
        const exported = JSON.parse(
            exportFlights([event()], [{ at: NOW, host: "huggingface.co", purpose: "model-download" }], NOW),
        ) as {
            flights: { requests: { payload: string; sha256: string }[] }[];
            otherConnections: { host: string; count: number }[];
        };
        expect(exported.flights).toHaveLength(1);
        expect(exported.flights[0]?.requests[0]).toMatchObject({ payload: "{}", sha256: "a".repeat(64) });
        expect(exported.otherConnections).toMatchObject([{ host: "huggingface.co", count: 1 }]);
    });

    test("adds up the other services, most recent first", () => {
        const summary = summarizeServices([
            { at: 1, host: "firebaseremoteconfig.googleapis.com", purpose: "remote-config" },
            { at: 5, host: "huggingface.co", purpose: "model-download" },
            { at: 3, host: "firebaseremoteconfig.googleapis.com", purpose: "remote-config" },
        ]);
        expect(summary).toEqual([
            { purpose: "model-download", host: "huggingface.co", count: 1, lastAt: 5 },
            { purpose: "remote-config", host: "firebaseremoteconfig.googleapis.com", count: 2, lastAt: 3 },
        ]);
    });

    test("formats bytes for people", () => {
        expect(formatBytes(0)).toBe("0 B");
        expect(formatBytes(1500)).toBe("1.5 KB");
        expect(formatBytes(2_340_870_772)).toBe("2.3 GB");
    });
});

describe("the encrypted store", () => {
    let factory: IDBFactory;
    const open = () => MemoryStore.open({ indexedDB: factory, name: "test" });

    beforeEach(() => {
        factory = new IDBFactory();
    });

    afterEach(() => {
        factory = new IDBFactory();
    });

    async function rawRecords(store: string): Promise<{ id: string; iv: Uint8Array; data: ArrayBuffer }[]> {
        const db = await new Promise<IDBDatabase>((resolve, reject) => {
            const request = factory.open("test");
            request.onsuccess = () => {
                resolve(request.result);
            };
            request.onerror = () => {
                reject(new Error("open failed"));
            };
        });
        const records = await new Promise<{ id: string; iv: Uint8Array; data: ArrayBuffer }[]>((resolve) => {
            const request = db.transaction(store).objectStore(store).getAll();
            request.onsuccess = () => {
                resolve(request.result as { id: string; iv: Uint8Array; data: ArrayBuffer }[]);
            };
        });
        db.close();
        return records;
    }

    test("keeps reels across sessions", async () => {
        const first = await open();
        await first.putReels(reels.slice(0, 3));
        first.close();
        const second = await open();
        expect(second.reels).toHaveLength(3);
        expect(second.reel("sample-01")?.caption).toBe(reel("sample-01").caption);
        second.close();
    });

    test("sorts reels by most recent", async () => {
        const store = await open();
        await store.putReels(reels);
        const times = store.reels.map((candidate) => candidate.watchedAt);
        expect(times).toEqual([...times].sort((a, b) => b - a));
        store.close();
    });

    test("nothing readable is stored", async () => {
        const store = await open();
        await store.putReels([reel("sample-01")]);
        await store.setSetting("privacyMode", "BOOST");
        await store.appendEvent(event({ sends: [] }));
        store.close();
        for (const name of ["reels", "settings", "events"]) {
            const [record] = await rawRecords(name);
            const bytes = new Uint8Array(record!.data);
            const asText = new TextDecoder().decode(bytes);
            expect(asText).not.toContain("saffron");
            expect(asText).not.toContain("BOOST");
            expect(asText).not.toContain("TRANSLATE");
            expect(record!.iv).toHaveLength(12);
        }
    });

    test("the key can't be exported", async () => {
        const store = await open();
        store.close();
        const [record] = await rawRecords("vault");
        const { key } = record as unknown as { key: CryptoKey };
        expect(key.extractable).toBe(false);
        await expect(crypto.subtle.exportKey("raw", key)).rejects.toThrow();
    });

    test("every record has its own nonce", async () => {
        const store = await open();
        await store.putReels(reels.slice(0, 5));
        store.close();
        const records = await rawRecords("reels");
        const nonces = new Set(records.map((record) => Array.from(record.iv).join(",")));
        expect(nonces.size).toBe(5);
    });

    test("a ciphertext moved onto another record won't decrypt", async () => {
        const store = await open();
        await store.putReels(reels.slice(0, 2));
        store.close();
        const [first, second] = await rawRecords("reels");
        const db = await new Promise<IDBDatabase>((resolve) => {
            const request = factory.open("test");
            request.onsuccess = () => {
                resolve(request.result);
            };
        });
        await new Promise<void>((resolve) => {
            const transaction = db.transaction("reels", "readwrite");
            transaction.objectStore("reels").put({ ...second!, iv: first!.iv, data: first!.data });
            transaction.oncomplete = () => {
                resolve();
            };
        });
        db.close();
        const reopened = await open();
        expect(reopened.reels).toHaveLength(1);
        expect(reopened.unreadableCount).toBe(1);
        reopened.close();
    });

    test("updates and deletes reels", async () => {
        const store = await open();
        await store.putReels(reels.slice(0, 2));
        const updated = { ...reel("sample-01"), saved: false };
        await store.putReels([updated]);
        expect(store.reel("sample-01")?.saved).toBe(false);
        await store.deleteReels(["sample-01"]);
        expect(store.reel("sample-01")).toBeNull();
        store.close();
        const reopened = await open();
        expect(reopened.reels).toHaveLength(1);
        reopened.close();
    });

    test("keeps settings across sessions", async () => {
        const first = await open();
        await first.setSetting("privacyMode", "SEALED");
        first.close();
        const second = await open();
        expect(second.setting("privacyMode")).toBe("SEALED");
        expect(second.setting("missing")).toBeUndefined();
        second.close();
    });

    test("keeps the ledger in order and can clear it", async () => {
        const store = await open();
        const a = event({ at: 100 });
        const b = event({ at: 200 });
        await store.appendEvent(b);
        await store.appendEvent(a);
        store.close();
        const reopened = await open();
        expect(reopened.events.map((row) => row.at)).toEqual([100, 200]);
        await reopened.clearEvents();
        expect(reopened.events).toEqual([]);
        reopened.close();
    });

    test("keeps other-service rows across sessions and clears them with the ledger", async () => {
        const store = await open();
        await store.appendService({ at: 5, host: "huggingface.co", purpose: "model-download" });
        store.close();
        const reopened = await open();
        expect(reopened.services).toMatchObject([{ host: "huggingface.co" }]);
        await reopened.clearEvents();
        expect(reopened.services).toEqual([]);
        reopened.close();
    });

    test("a ledger row with the same id replaces the old one", async () => {
        const store = await open();
        const sending = event({ status: "sending" });
        await store.appendEvent(sending);
        await store.appendEvent({ ...sending, status: "model" });
        expect(store.events).toHaveLength(1);
        expect(store.events[0]?.status).toBe("model");
        store.close();
        const reopened = await open();
        expect(reopened.events).toHaveLength(1);
        expect(reopened.events[0]?.status).toBe("model");
        reopened.close();
    });

    test("an open connection in another tab doesn't block an erase", async () => {
        const first = await open();
        const second = await open();
        await first.eraseEverything();
        const reopened = await open();
        expect(reopened.reels).toEqual([]);
        reopened.close();
        second.close();
    });

    test("erasing removes everything, key included", async () => {
        const store = await open();
        await store.putReels(reels.slice(0, 2));
        const [before] = await rawRecords("vault");
        await store.eraseEverything();
        const reopened = await open();
        expect(reopened.reels).toEqual([]);
        reopened.close();
        const [after] = await rawRecords("vault");
        expect((after as unknown as { key: CryptoKey }).key).not.toBe((before as unknown as { key: CryptoKey }).key);
    });
});
