package app.munin.vault.internal

import app.munin.core.model.Card
import app.munin.core.model.CreatorPage
import app.munin.core.model.MemoryId
import app.munin.core.model.TopicPage
import app.munin.vault.ContextFact
import app.munin.vault.ExportConsent
import app.munin.vault.KnowledgeRepository
import app.munin.vault.QuizFact
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test

class PersonalContextApiTest {
    /** Togglable consent gate. */
    private class FakeConsent(var granted: Boolean) : ExportConsent {
        var checks = 0

        override suspend fun isGranted(): Boolean {
            checks++
            return granted
        }
    }

    /**
     * A KnowledgeRepository whose ONLY populated read is the HIGH-band, sensitivity-gated fact pool —
     * exactly the source the API is allowed to draw from. The other reads throw: if the impl ever
     * reaches for a raw/ungated path the test fails loudly.
     */
    private class FakeKnowledge(private val pool: List<QuizFact>) : KnowledgeRepository {
        override suspend fun highConfidenceFacts(limit: Int): List<QuizFact> = pool

        override suspend fun card(memoryId: MemoryId): Card? = error("raw path used")

        override suspend fun redactField(
            memoryId: MemoryId,
            fieldKey: String,
            valueText: String,
        ) = error("raw path used")

        override suspend fun restoreRedactedFields(memoryId: MemoryId) = error("raw path used")

        override suspend fun redactedFieldCount(memoryId: MemoryId): Int = 0

        override suspend fun creatorPage(handle: String): CreatorPage = error("raw path used")

        override suspend fun topicPage(topic: String): TopicPage = error("raw path used")

        override suspend fun observeCreators(limit: Int): List<String> = error("raw path used")

        override suspend fun observeTopics(limit: Int): List<String> = error("raw path used")

        override suspend fun recentCards(limit: Int): List<Card> = error("raw path used")
    }

    private fun fact(
        kind: String,
        key: String,
        value: String,
    ) = QuizFact(
        sourceMemoryId = MemoryId.new(),
        cardKind = kind,
        fieldKey = key,
        value = value,
        siblingValues = listOf("decoy-a", "decoy-b"),
    )

    private val pool =
        listOf(
            fact("RECIPE", "ingredient", "basil"),
            fact("WORKOUT", "exercise", "squats"),
            fact("OPINION", "subject", "the new iPhone"),
        )

    @Test
    fun `returns nothing when consent is not granted`() =
        runTest {
            val consent = FakeConsent(granted = false)
            val api = PersonalContextApiImpl(consent, FakeKnowledge(pool))

            assertThat(api.facts()).isEmpty()
            // The gate was consulted — the empty result is the gate's doing, not an empty pool.
            assertThat(consent.checks).isEqualTo(1)
        }

    @Test
    fun `returns derived facts when consent is granted`() =
        runTest {
            val api = PersonalContextApiImpl(FakeConsent(granted = true), FakeKnowledge(pool))
            val facts = api.facts()

            assertThat(facts).hasSize(3)
            assertThat(facts.map { it.value }).containsExactly("basil", "squats", "the new iPhone")
        }

    @Test
    fun `exposed facts carry only kind key value — no receipts, no siblings`() =
        runTest {
            val api = PersonalContextApiImpl(FakeConsent(granted = true), FakeKnowledge(pool))
            val fact = api.facts().first()

            // ContextFact's entire shape is kind/key/value. The QuizFact's sourceMemoryId and the
            // sibling decoys must NOT be reachable — the type simply has no such fields.
            assertThat(fact).isInstanceOf(ContextFact::class.java)
            assertThat(fact.kind).isEqualTo("RECIPE")
            assertThat(fact.key).isEqualTo("ingredient")
            assertThat(fact.value).isEqualTo("basil")
            // No decoy/sibling string ever leaks through any exposed field.
            assertThat(api.facts().none { it.value.startsWith("decoy") }).isTrue()
        }

    @Test
    fun `non-allowlisted fields never cross — url address geo name price are excluded`() =
        runTest {
            // Every one of these is HIGH-band (they clear the 0.85 gate) yet must be dropped: a product
            // url is a raw content/media pointer with tracking params; a place address/geo is PII; a
            // product name is a raw caption line; price is not an interest. The allowlist is fail-closed.
            val leaky =
                listOf(
                    fact("PRODUCT", "url", "https://shop.example/p/42?ref=@alice_home&igshid=AbC123"),
                    fact("PRODUCT", "name", "the whole raw caption line about this product"),
                    fact("PLACE", "address", "42 Elm St, Apt 6"),
                    fact("PLACE", "geo", "40.7128,-74.0060"),
                    fact("PRODUCT", "price", "$49.99"),
                    // the one safe field
                    fact("RECIPE", "ingredient", "basil"),
                )
            val api = PersonalContextApiImpl(FakeConsent(granted = true), FakeKnowledge(leaky))

            val facts = api.facts()
            // Only the allowlisted interest field survives.
            assertThat(facts.map { it.key }).containsExactly("ingredient")
            // The url/address/etc. values are nowhere in the output — not even via a substring query.
            assertThat(api.facts(query = "http")).isEmpty()
            assertThat(api.facts(query = "elm")).isEmpty()
            assertThat(facts.none { it.value.startsWith("http") }).isTrue()
            assertThat(facts.none { it.key == "url" || it.key == "address" || it.key == "geo" }).isTrue()
        }

    @Test
    fun `query filters case-insensitively over the exposed fields`() =
        runTest {
            val api = PersonalContextApiImpl(FakeConsent(granted = true), FakeKnowledge(pool))

            assertThat(api.facts(query = "basil").map { it.value }).containsExactly("basil")
            assertThat(api.facts(query = "IPHONE").map { it.value }).containsExactly("the new iPhone")
            assertThat(api.facts(query = "zzz")).isEmpty()
        }

    @Test
    fun `limit caps the number of facts and a non-positive limit returns nothing`() =
        runTest {
            val api = PersonalContextApiImpl(FakeConsent(granted = true), FakeKnowledge(pool))

            assertThat(api.facts(limit = 2)).hasSize(2)
            assertThat(api.facts(limit = 0)).isEmpty()
        }
}
