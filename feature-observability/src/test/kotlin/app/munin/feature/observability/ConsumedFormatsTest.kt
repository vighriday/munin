package app.munin.feature.observability

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The date and time patterns the Consumed panel renders with.
 *
 * Pinned directly rather than through the screen: the defect was not in what got drawn, it was in
 * *which pattern was chosen*, and that is a one-line decision worth asserting on its own.
 *
 * What was wrong before: two fixed patterns, `HH:mm` and `MMM d`, held in top-level `val`s. `HH`
 * forces a 24-hour clock regardless of the user's setting; `MMM d` forces month-before-day, which is
 * the minority convention worldwide. Each test below states the old behaviour it rules out.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ConsumedFormatsTest {
    private val afternoon = LocalTime.of(14, 30)
    private val fifthOfJanuary = LocalDate.of(2026, 1, 5)

    private val spanish = Locale.forLanguageTag("es-ES")

    @Test
    fun `a 12-hour phone is not shown a 24-hour clock`() {
        val rendered = localized(Locale.US, "hm").format(afternoon)

        // The old `HH:mm` produced "14:30" here, on a device where every other app said "2:30 PM".
        assertThat(rendered).contains("2:30")
        assertThat(rendered).doesNotContain("14")
    }

    @Test
    fun `a 24-hour phone still gets a 24-hour clock`() {
        assertThat(localized(Locale.US, "Hm").format(afternoon)).contains("14:30")
    }

    @Test
    fun `the short date follows the locale's field order`() {
        val us = localized(Locale.US, "MMMd").format(fifthOfJanuary)
        val es = localized(spanish, "MMMd").format(fifthOfJanuary)

        // Asserted as "which field comes first" rather than against literal month abbreviations,
        // which differ between ICU versions and would make this a test of the JDK, not of us.
        assertThat(us.first().isDigit()).isFalse() // Jan 5
        assertThat(es.first().isDigit()).isTrue() // 5 ene
    }

    @Test
    fun `the old fixed pattern is what got the order wrong`() {
        // The bug, stated as a test so it cannot quietly return: a hardcoded `MMM d` translates its
        // month name but keeps English field order, which reads as a mistake in Spanish rather than
        // as a foreign date.
        val old = DateTimeFormatter.ofPattern("MMM d", spanish).format(fifthOfJanuary)

        assertThat(old.first().isDigit()).isFalse()
        assertThat(localized(spanish, "MMMd").format(fifthOfJanuary)).isNotEqualTo(old)
    }

    @Test
    fun `month names are still translated`() {
        val us = localized(Locale.US, "MMMd").format(fifthOfJanuary)
        val es = localized(spanish, "MMMd").format(fifthOfJanuary)

        // Locale-correct ORDER is not the same as locale-correct TEXT; both have to hold.
        assertThat(es.lowercase(spanish)).doesNotContain("jan")
        assertThat(us.lowercase(Locale.US)).contains("jan")
    }
}
