package app.munin.core.routing

import app.munin.core.model.RunnerTier
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class AiLedgerTest {
    @Test
    fun `each engine maps to its runner tier`() {
        assertThat(AiEngine.NANO.runnerTier).isEqualTo(RunnerTier.ON_DEVICE_HIGH)
        assertThat(AiEngine.GEMMA.runnerTier).isEqualTo(RunnerTier.ON_DEVICE_HIGH)
        assertThat(AiEngine.CLOUD.runnerTier).isEqualTo(RunnerTier.CLOUD_OPTIN)
        assertThat(AiEngine.RULES.runnerTier).isEqualTo(RunnerTier.ON_DEVICE_LOW)
    }

    @Test
    fun `a stored field names the engine that wrote it`() {
        assertThat(AiEngine.of(RunnerTier.ON_DEVICE_HIGH, "gemini-nano:v3")).isEqualTo(AiEngine.NANO)
        assertThat(AiEngine.of(RunnerTier.ON_DEVICE_HIGH, "gemini-nano")).isEqualTo(AiEngine.NANO)
        assertThat(AiEngine.of(RunnerTier.ON_DEVICE_HIGH, "gemma-4-e2b-litertlm")).isEqualTo(AiEngine.GEMMA)
        assertThat(AiEngine.of(RunnerTier.CLOUD_OPTIN, "gemini-2.5-flash")).isEqualTo(AiEngine.CLOUD)
        assertThat(AiEngine.of(RunnerTier.ON_DEVICE_LOW, null)).isEqualTo(AiEngine.RULES)
    }

    @Test
    fun `a payload records its exact digest`() {
        val payload = SentPayload("abc")

        assertThat(payload.byteCount).isEqualTo(3)
        assertThat(payload.sha256).isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")
    }

    @Test
    fun `a payload counts bytes, not characters`() {
        assertThat(SentPayload("दाल").byteCount).isEqualTo(9)
    }

    @Test
    fun `only an event with a destination left the phone`() {
        assertThat(LedgerEntry(kind = LedgerEventKind.AI_CALL).leftDevice).isFalse()
        assertThat(LedgerEntry(kind = LedgerEventKind.AI_CALL, destination = "example.test").leftDevice).isTrue()
    }

    @Test
    fun `a model download and a config fetch carry no payload`() {
        val download = LedgerEntry.modelDownload("gemma-4-e2b-litertlm", "huggingface.co")
        val fetch = LedgerEntry.configFetch("firebaseremoteconfig.googleapis.com")

        assertThat(download.kind).isEqualTo(LedgerEventKind.MODEL_DOWNLOAD)
        assertThat(download.sent).isNull()
        assertThat(download.leftDevice).isTrue()
        assertThat(fetch.kind).isEqualTo(LedgerEventKind.CONFIG_FETCH)
        assertThat(fetch.sent).isNull()
        assertThat(fetch.leftDevice).isTrue()
    }
}
