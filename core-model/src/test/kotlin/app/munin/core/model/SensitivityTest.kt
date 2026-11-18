package app.munin.core.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SensitivityTest {
    @Test
    fun `category maps to the documented gating level`() {
        assertThat(SensitivityCategory.NONE.level).isEqualTo(SensitivityLevel.PUBLIC)
        assertThat(SensitivityCategory.PERSONAL.level).isEqualTo(SensitivityLevel.PERSONAL)
        assertThat(SensitivityCategory.HEALTH.level).isEqualTo(SensitivityLevel.SENSITIVE)
        assertThat(SensitivityCategory.FINANCIAL.level).isEqualTo(SensitivityLevel.SENSITIVE)
        assertThat(SensitivityCategory.SEXUAL.level).isEqualTo(SensitivityLevel.SENSITIVE)
        assertThat(SensitivityCategory.MINOR.level).isEqualTo(SensitivityLevel.EXCLUDED)
    }

    @Test
    fun `every category maps to a level`() {
        SensitivityCategory.entries.forEach { category ->
            // Must not throw — the mapping is total.
            assertThat(category.level).isNotNull()
        }
    }
}
