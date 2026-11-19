package app.munin.core.routing

import app.munin.core.model.SensitivityLevel
import com.google.common.truth.Truth.assertWithMessage
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import java.io.File

/**
 * Every case in `shared/routing-vectors.json` must get exactly its expected decision. The web router
 * runs the same file, so the two platforms can't drift apart without one of these suites failing.
 */
class RoutingVectorsTest {
    private val cases =
        Json.parseToJsonElement(File(System.getProperty("munin.sharedDir"), "routing-vectors.json").readText())
            .jsonObject.getValue("cases").jsonArray

    @Test
    fun `the shared file holds the cases`() {
        assertWithMessage("routing vectors").that(cases.size).isAtLeast(MIN_CASES)
    }

    @Test
    fun `the shared cases use every route and every reason the router gives`() {
        val expectations = cases.map { it.jsonObject.getValue("expect").jsonObject }
        val routes = expectations.map { it.string("route") }.toSet()
        val reasons = expectations.flatMap { e -> e.getValue("reasons").jsonArray.map { it.jsonPrimitive.content } }

        // CLOUD_ON_DEVICE_FAILED is added by the inference layer when an on-device attempt falls back to
        // the cloud at run time; the router never gives it.
        val routerReasons = ReasonCode.entries.filter { it != ReasonCode.CLOUD_ON_DEVICE_FAILED }.map { it.name }

        assertWithMessage("routes").that(routes).containsExactlyElementsIn(Route.entries.map { it.name })
        assertWithMessage("reasons").that(reasons.toSet()).containsExactlyElementsIn(routerReasons)
    }

    @Test
    fun `every shared case gets exactly its expected decision`() {
        for (element in cases) {
            val case = element.jsonObject
            val name = case.string("name")
            val expect = case.getValue("expect").jsonObject
            val decision = PrivacyRouter.route(request(case.getValue("request").jsonObject))

            assertWithMessage(name).that(decision.route.name).isEqualTo(expect.string("route"))
            assertWithMessage(name).that(decision.payload.name).isEqualTo(expect.string("payload"))
            assertWithMessage(name)
                .that(decision.reasons.map { it.name })
                .containsExactlyElementsIn(expect.getValue("reasons").jsonArray.map { it.jsonPrimitive.content })
                .inOrder()
        }
    }

    private fun request(r: JsonObject) =
        RouteRequest(
            task = AiTask.valueOf(r.string("task")),
            origin = DataOrigin.valueOf(r.string("origin")),
            sensitivity = SensitivityLevel.valueOf(r.string("sensitivity")),
            sensitivityKnown = r.bool("sensitivityKnown"),
            language = DetectedLanguage(r.string("language"), r.bool("nanoValidated")),
            estimatedTokens = r.int("estimatedTokens"),
            device =
                DeviceState(
                    nano = EngineAvailability.valueOf(r.string("nano")),
                    gemma = EngineAvailability.valueOf(r.string("gemma")),
                    foreground = r.bool("foreground"),
                    online = r.bool("online"),
                    metered = r.bool("metered"),
                ),
            mode = PrivacyMode.valueOf(r.string("mode")),
            cloud =
                CloudState(
                    configured = r.bool("cloudConfigured"),
                    enabled = r.bool("cloudEnabled"),
                    budgetLeft = r.int("budgetLeft"),
                ),
            nanoTokenBudget = r.int("nanoTokenBudget"),
            gemmaTokenBudget = r.int("gemmaTokenBudget"),
        )

    private fun JsonObject.string(key: String) = getValue(key).jsonPrimitive.content

    private fun JsonObject.bool(key: String) = getValue(key).jsonPrimitive.boolean

    private fun JsonObject.int(key: String) = getValue(key).jsonPrimitive.int

    private companion object {
        const val MIN_CASES = 60
    }
}
