package app.munin.feature.settings

import app.munin.core.common.AppResult
import app.munin.core.common.MuninError
import app.munin.core.model.MemoryId
import app.munin.core.testing.MainDispatcherRule
import app.munin.core.testing.TestDispatcherProvider
import app.munin.vault.SampleReels
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

/** Settings and onboarding say what loading and removing the sample reels did, and never run two at once. */
class SampleReelsViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    private class FakeSamples : SampleReels {
        val stored = MutableStateFlow(0)
        var loadResult: AppResult<Int> = AppResult.Success(43)
        var gate: CompletableDeferred<Unit>? = null
        var loads = 0

        override val count: Flow<Int> = stored

        override suspend fun isSample(memoryId: MemoryId): Boolean = false

        override suspend fun load(): AppResult<Int> {
            loads++
            gate?.await()
            if (loadResult is AppResult.Success) stored.value = 43
            return loadResult
        }

        override suspend fun remove(): AppResult<Int> {
            val removed = stored.value
            stored.value = 0
            return AppResult.Success(removed)
        }
    }

    private val samples = FakeSamples()

    // Built on first use inside a test, after the rule has swapped Dispatchers.Main. A ViewModel built in
    // a field initializer runs before the rule, so viewModelScope captured the real Main.immediate and a
    // test could hang waiting for state that was never dispatched.
    private val viewModel by lazy { SampleReelsViewModel(samples, TestDispatcherProvider(main.dispatcher)) }

    @Test
    fun `loading reports how many were added and the live count follows`() =
        runTest {
            viewModel.load()

            val state = viewModel.state.first { it.count == 43 }
            assertThat(state.outcome).isEqualTo(SampleOutcome.Loaded(43))
            assertThat(state.busy).isFalse()
        }

    @Test
    fun `removing reports how many went`() =
        runTest {
            viewModel.load()
            viewModel.remove()

            val state = viewModel.state.first { it.outcome is SampleOutcome.Removed }
            assertThat(state.outcome).isEqualTo(SampleOutcome.Removed(43))
            assertThat(state.count).isEqualTo(0)
        }

    @Test
    fun `a failed load says so`() =
        runTest {
            samples.loadResult = AppResult.Failure(MuninError.Storage("vault locked"))

            viewModel.load()

            assertThat(viewModel.state.first { it.outcome != null }.outcome).isEqualTo(SampleOutcome.LoadFailed)
        }

    @Test
    fun `a second tap while loading starts nothing`() =
        runTest {
            samples.gate = CompletableDeferred()
            viewModel.load()
            assertThat(viewModel.state.first { it.busy }.work).isEqualTo(SampleWork.LOADING)

            viewModel.load()
            viewModel.remove()
            samples.gate?.complete(Unit)

            viewModel.state.first { it.outcome != null }
            assertThat(samples.loads).isEqualTo(1)
            assertThat(samples.stored.value).isEqualTo(43)
        }
}
