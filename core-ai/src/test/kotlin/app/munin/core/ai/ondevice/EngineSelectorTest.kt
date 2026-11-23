package app.munin.core.ai.ondevice

import app.munin.core.routing.DetectedLanguage
import app.munin.core.routing.EngineAvailability
import app.munin.core.routing.EngineAvailability.ABSENT
import app.munin.core.routing.EngineAvailability.BUSY
import app.munin.core.routing.EngineAvailability.DOWNLOADING
import app.munin.core.routing.EngineAvailability.EXHAUSTED
import app.munin.core.routing.EngineAvailability.READY
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class EngineSelectorTest {
    private val english = DetectedLanguage.of("en")
    private val hindi = DetectedLanguage.of("hi")

    private fun order(
        nano: EngineAvailability = READY,
        gemma: EngineAvailability = READY,
        mediaPipe: EngineAvailability = ABSENT,
        foreground: Boolean = true,
        language: DetectedLanguage? = english,
        images: Int = 0,
    ): List<EngineKind> =
        EngineSelector.order(
            candidates =
                listOf(
                    EngineCandidate(EngineKind.NANO_STABLE, nano, maxImages = 1),
                    EngineCandidate(EngineKind.GEMMA_LITERTLM, gemma, maxImages = 1),
                    EngineCandidate(EngineKind.GEMMA_MEDIAPIPE, mediaPipe, maxImages = 0),
                ),
            foreground = foreground,
            language = language,
            imageCount = images,
        )

    @Test
    fun `nano comes first in the foreground for a validated language`() {
        assertThat(order()).containsExactly(EngineKind.NANO_STABLE, EngineKind.GEMMA_LITERTLM).inOrder()
    }

    @Test
    fun `a request with no language hint treats nano as validated`() {
        assertThat(order(language = null).first()).isEqualTo(EngineKind.NANO_STABLE)
    }

    @Test
    fun `nano never runs in the background`() {
        assertThat(order(foreground = false)).containsExactly(EngineKind.GEMMA_LITERTLM)
    }

    @Test
    fun `hindi goes to gemma first and keeps nano as a best effort`() {
        assertThat(order(language = hindi))
            .containsExactly(EngineKind.GEMMA_LITERTLM, EngineKind.NANO_STABLE)
            .inOrder()
    }

    @Test
    fun `hindi on a phone without gemma still uses nano`() {
        assertThat(order(gemma = ABSENT, language = hindi)).containsExactly(EngineKind.NANO_STABLE)
    }

    @Test
    fun `a busy engine still counts as usable`() {
        assertThat(order(nano = BUSY).first()).isEqualTo(EngineKind.NANO_STABLE)
    }

    @Test
    fun `nano out of quota moves to gemma`() {
        assertThat(order(nano = EXHAUSTED)).containsExactly(EngineKind.GEMMA_LITERTLM)
    }

    @Test
    fun `a model still downloading cannot serve`() {
        assertThat(order(nano = DOWNLOADING, gemma = DOWNLOADING)).isEmpty()
    }

    @Test
    fun `mediapipe gemma is used only without a litert model`() {
        assertThat(order(nano = ABSENT, gemma = ABSENT, mediaPipe = READY)).containsExactly(EngineKind.GEMMA_MEDIAPIPE)
        assertThat(order(nano = ABSENT, gemma = READY, mediaPipe = READY)).containsExactly(EngineKind.GEMMA_LITERTLM)
    }

    @Test
    fun `an engine that cannot take the image is skipped`() {
        assertThat(order(nano = ABSENT, gemma = ABSENT, mediaPipe = READY, images = 1)).isEmpty()
        assertThat(order(images = 2)).isEmpty()
        assertThat(order(images = 1).first()).isEqualTo(EngineKind.NANO_STABLE)
    }

    private fun ladderOrder(
        full: EngineAvailability = READY,
        fast: EngineAvailability = READY,
        stable: EngineAvailability = READY,
        gemma: EngineAvailability = READY,
        foreground: Boolean = true,
        language: DetectedLanguage? = english,
    ): List<EngineKind> =
        EngineSelector.order(
            // Listed out of order, because the preference must not depend on how engines are passed in.
            candidates =
                listOf(
                    EngineCandidate(EngineKind.GEMMA_LITERTLM, gemma, maxImages = 1),
                    EngineCandidate(EngineKind.NANO_STABLE, stable, maxImages = 1),
                    EngineCandidate(EngineKind.NANO_PREVIEW_FAST, fast, maxImages = 1),
                    EngineCandidate(EngineKind.NANO_PREVIEW_FULL, full, maxImages = 1),
                ),
            foreground = foreground,
            language = language,
            imageCount = 0,
        )

    @Test
    fun `nano configurations go full, fast, stable, then gemma`() {
        assertThat(ladderOrder())
            .containsExactly(
                EngineKind.NANO_PREVIEW_FULL,
                EngineKind.NANO_PREVIEW_FAST,
                EngineKind.NANO_STABLE,
                EngineKind.GEMMA_LITERTLM,
            ).inOrder()
    }

    @Test
    fun `a nano configuration that can't run is left out`() {
        assertThat(ladderOrder(full = ABSENT, fast = DOWNLOADING))
            .containsExactly(EngineKind.NANO_STABLE, EngineKind.GEMMA_LITERTLM)
            .inOrder()
    }

    @Test
    fun `no nano configuration runs in the background`() {
        assertThat(ladderOrder(foreground = false)).containsExactly(EngineKind.GEMMA_LITERTLM)
    }

    @Test
    fun `hindi keeps every nano configuration behind gemma`() {
        assertThat(ladderOrder(language = hindi))
            .containsExactly(
                EngineKind.GEMMA_LITERTLM,
                EngineKind.NANO_PREVIEW_FULL,
                EngineKind.NANO_PREVIEW_FAST,
                EngineKind.NANO_STABLE,
            ).inOrder()
    }

    @Test
    fun `nothing usable gives an empty order`() {
        assertThat(order(nano = ABSENT, gemma = ABSENT)).isEmpty()
        assertThat(order(gemma = ABSENT, foreground = false)).isEmpty()
    }
}
