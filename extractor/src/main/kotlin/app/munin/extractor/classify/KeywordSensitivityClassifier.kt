package app.munin.extractor.classify

import app.munin.core.model.SensitivityCategory
import java.text.Normalizer
import javax.inject.Inject

/**
 * Deterministic keyword/pattern [SensitivityClassifier] for English, Hindi (Devanagari), romanized Hindi
 * (Hinglish) and Spanish. Scans the text for signal matches per category, in every covered language at
 * once (captions mix languages freely), and returns the HIGHEST-severity category that matches
 * (MINOR > SEXUAL > FINANCIAL > HEALTH > PERSONAL > NONE) — fail-safe toward more protection. Pure +
 * on-device; no network, no model.
 *
 * Text in any other language is reported as not covered: the privacy router then screens it with the
 * on-device model before it may reach the cloud, or keeps it on the device.
 */
class KeywordSensitivityClassifier
    @Inject
    constructor() : SensitivityClassifier {
        override fun classify(text: String): SensitivityCategory {
            if (text.isBlank()) return SensitivityCategory.NONE
            val folded = fold(text)
            // Highest severity first — the first category whose signal set matches wins.
            return when {
                matches(folded, MINOR_SIGNALS) -> SensitivityCategory.MINOR
                matches(folded, SEXUAL_SIGNALS) -> SensitivityCategory.SEXUAL
                matches(folded, FINANCIAL_SIGNALS) -> SensitivityCategory.FINANCIAL
                matches(folded, HEALTH_SIGNALS) -> SensitivityCategory.HEALTH
                matches(folded, PERSONAL_SIGNALS) -> SensitivityCategory.PERSONAL
                else -> SensitivityCategory.NONE
            }
        }

        override fun covers(languageCode: String): Boolean = languageCode in COVERED_LANGUAGES

        /**
         * Hindi, Hinglish and Spanish are detected from evidence in the text. English is the detector's
         * default for any Latin script, so it must show evidence here, or German or French would pass as
         * screened.
         */
        override fun reads(
            text: String,
            languageCode: String,
        ): Boolean = covers(languageCode) && (languageCode != ENGLISH || looksEnglish(text))

        private fun looksEnglish(text: String): Boolean {
            val words = LETTERS.findAll(text.lowercase()).map { it.value }.toList()
            val evidence = words.count { it in ENGLISH_EVIDENCE }
            return evidence > 0 && evidence * WORDS_PER_EVIDENCE >= words.size
        }

        private fun matches(
            folded: String,
            signals: List<Regex>,
        ): Boolean = signals.any { it.containsMatchIn(folded) }

        private companion object {
            const val ENGLISH = "en"
            const val WORDS_PER_EVIDENCE = 8
            val COVERED_LANGUAGES = setOf(ENGLISH, "hi", "hi-Latn", "es")
            val LETTERS = Regex("\\p{L}+")

            // Everyday English words that aren't also everyday words in other Latin-script languages. The
            // language detector calls any Latin text English unless it looks Hinglish or Spanish, so these
            // are what shows the English lexicon can judge it. The same list as the web app's.
            val ENGLISH_EVIDENCE =
                setOf(
                    "the", "and", "with", "that", "this", "these", "those", "you", "your", "they", "them", "their",
                    "there", "what", "when", "where", "which", "who", "why", "how", "has", "are", "been", "from",
                    "about", "would", "could", "should", "can", "just", "like", "than", "then", "some", "because",
                    "after", "before", "first", "most", "very", "much", "many", "only", "good", "need", "make", "get",
                    "take", "know", "think", "look", "work", "time", "people", "way", "our", "out", "into", "each",
                    "every", "here", "does", "did",
                )

            // The Combining Diacritical Marks block: the accents of Latin letters after decomposition.
            // Devanagari's vowel signs and nukta live in their own block and are kept.
            val LATIN_ACCENTS = Regex("[\\u0300-\\u036F]")

            /**
             * Lower case, Latin accents removed, so "diagnóstico" and "diagnostico" read the same, and
             * Devanagari in one normalization form. Applied to the text and to every phrase alike.
             */
            fun fold(text: String): String {
                val decomposed = Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD)
                return Normalizer.normalize(LATIN_ACCENTS.replace(decomposed, ""), Normalizer.Form.NFC)
            }

            /** English phrases on Java word boundaries; unchanged since the classifier was English only. */
            fun words(vararg phrases: String): List<Regex> = phrases.map { Regex("\\b" + Regex.escape(it) + "\\b") }

            /**
             * Phrases that must stand alone: no letter, combining mark or digit on either side. `\b` can't
             * be used for Devanagari, where a vowel sign is a mark, not a letter, and `\b` would see a word
             * boundary in the middle of a word.
             */
            fun tokens(vararg phrases: String): List<Regex> =
                phrases.map { Regex(NO_WORD_BEFORE + Regex.escape(fold(it)) + NO_WORD_AFTER) }

            const val NO_WORD_BEFORE = "(?<![\\p{L}\\p{M}\\p{N}])"
            const val NO_WORD_AFTER = "(?![\\p{L}\\p{M}\\p{N}])"

            val HEALTH_SIGNALS =
                words(
                    "blood pressure", "diagnosis", "diagnosed", "prescription", "prescribed", "symptoms",
                    "chemotherapy", "depression", "anxiety disorder", "medication", "insulin", "chronic illness",
                    "mental health", "therapy session", "std", "hiv", "pregnancy test",
                    "pregnant", "pregnancy", "miscarriage", "abortion", "infertility", "ivf", "cancer", "tumor",
                    "tumour", "biopsy", "chemo", "surgery", "diabetes", "diabetic", "depressed", "anxiety",
                    "antidepressant", "antidepressants", "panic attack", "panic attacks", "bipolar", "schizophrenia",
                    "ptsd", "suicide", "suicidal", "self harm", "self-harm", "eating disorder", "anorexia", "bulimia",
                    "overdose", "addiction", "rehab", "my doctor", "my therapist", "my psychiatrist",
                ) +
                    tokens(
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
                    )

            val FINANCIAL_SIGNALS =
                words(
                    "bank account", "credit card", "debit card", "routing number", "salary", "net worth",
                    "credit score", "loan balance", "mortgage payment", "social security number", "tax return",
                    "investment portfolio", "crypto wallet", "seed phrase",
                    "my debt", "my debts", "in debt", "bankrupt", "bankruptcy", "foreclosure", "overdraft",
                    "my loan", "student loan", "student loans", "my savings", "my salary", "pay stub", "payslip",
                    "account number", "pin number", "cvv",
                ) +
                    tokens(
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
                    )

            val SEXUAL_SIGNALS =
                words(
                    "explicit", "nsfw", "nude", "nudes", "onlyfans", "porn", "sexual", "fetish", "escort",
                    "erotic", "sexting", "xxx", "strip club",
                ) +
                    tokens(
                        // Hindi
                        "सेक्स", "अश्लील", "नग्न", "पोर्न", "न्यूड",
                        // Hinglish
                        "sex", "nanga", "nangi", "ashleel",
                        // Spanish
                        "sexo", "desnudo", "desnuda", "desnudos", "desnudas", "pornografía", "porno", "erótico",
                        "erótica", "contenido explícito", "fetiche",
                    )

            val MINOR_SIGNALS =
                words(
                    "my child", "my kid", "my son", "my daughter", "my toddler", "my baby",
                    "her homework", "his homework", "kindergarten", "elementary school", "middle schooler",
                    "my kids", "my children", "my newborn", "my infant", "my teen", "my teenager", "my grandson",
                    "my granddaughter", "my grandchild", "underage", "year old son", "year old daughter",
                    "year-old son", "year-old daughter",
                ) +
                    tokens(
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
                    )

            val PERSONAL_SIGNALS =
                words(
                    "my home address",
                    "my phone number",
                    "my email address",
                    "my full name",
                    "my password",
                    "my location",
                    "where i live",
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
                ) +
                    tokens(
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
                    )
        }
    }
