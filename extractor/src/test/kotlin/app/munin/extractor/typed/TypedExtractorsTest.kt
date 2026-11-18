package app.munin.extractor.typed

import app.munin.core.common.AppResult
import app.munin.core.common.MuninClock
import app.munin.extractor.model.FusedSignals
import app.munin.extractor.model.TypedExtraction
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.time.Instant

private val fixedClock =
    object : MuninClock {
        override fun now(): Instant = Instant.parse("2026-01-01T00:00:00Z")
    }

class RecipeExtractorTest {
    private val extractor = RecipeExtractor(fixedClock)

    @Test
    fun `extracts ingredients steps and servings`() =
        runTest {
            val text =
                buildString {
                    appendLine("Creamy Pasta")
                    appendLine("Ingredients:")
                    appendLine("2 cups pasta")
                    appendLine("1 tbsp olive oil")
                    appendLine("Steps:")
                    appendLine("1. Boil the pasta")
                    appendLine("2. Add the oil")
                    appendLine("Serves 4")
                }
            val result = extractor.extract(FusedSignals(caption = text))
            val recipe = (result as AppResult.Success).data as TypedExtraction.Recipe

            assertThat(recipe.ingredients.map { it.value }).containsExactly("2 cups pasta", "1 tbsp olive oil")
            assertThat(recipe.steps.map { it.value }).containsExactly("1. Boil the pasta", "2. Add the oil")
            assertThat(recipe.servings?.value).isEqualTo(4)
        }

    @Test
    fun `canHandle detects recipe content`() {
        assertThat(extractor.canHandle(FusedSignals(caption = "add 2 cups flour"))).isTrue()
        assertThat(extractor.canHandle(FusedSignals(caption = "a nice walk in the park"))).isFalse()
    }
}

class ProductExtractorTest {
    private val extractor = ProductExtractor(fixedClock)

    @Test
    fun `extracts name price and url`() =
        runTest {
            val caption = "Cool Gadget X\nOnly $29.99 today\nhttps://shop.example.com/gadget"
            val result = extractor.extract(FusedSignals(caption = caption))
            val product = (result as AppResult.Success).data as TypedExtraction.Product

            assertThat(product.name?.value).isEqualTo("Cool Gadget X")
            assertThat(product.price?.value).isEqualTo("$29.99")
            assertThat(product.url?.value).isEqualTo("https://shop.example.com/gadget")

            // A regex hit is grounded but not verified — it must render soft (MEDIUM),
            // never as HIGH-band asserted fact. Guards against a future confidence bump to >= 0.85.
            assertThat(product.url?.confidence?.band).isEqualTo(app.munin.core.model.ConfidenceBand.MEDIUM)
            assertThat(product.price?.confidence?.band).isEqualTo(app.munin.core.model.ConfidenceBand.MEDIUM)
            assertThat(product.name?.confidence?.band).isEqualTo(app.munin.core.model.ConfidenceBand.MEDIUM)
        }
}
