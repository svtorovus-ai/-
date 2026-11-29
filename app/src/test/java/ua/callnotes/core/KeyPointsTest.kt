package ua.callnotes.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyPointsTest {
    private fun s(t: Long, text: String) = KeyPoints.Seg(t * 1000, t * 1000 + 3000, text)

    private val call = listOf(
        s(0, "Алло, привіт."),
        s(2, "Привіт, слухай, як справи взагалі?"),
        s(5, "Та нормально, на роботі трохи завал, але живемо."),
        s(9, "Ми домовились зустрітися завтра о десятій біля вокзалу."),
        s(14, "Не забудь привезти документи і п'ятсот гривень за ремонт."),
        s(19, "А погода сьогодні класна, сонце світить."),
        s(23, "Мій новий номер +380 67 123 45 67, запиши."),
        s(27, "Ага."),
        s(28, "Ну все, бувай."),
    )

    @Test fun picksAgreementsMoneyAndNumbers() {
        val pts = KeyPoints.extract(call).map { it.text }
        assertTrue(pts.any { "домовились" in it })
        assertTrue(pts.any { "гривень" in it })
        assertTrue(pts.any { "+380" in it })
    }

    @Test fun skipsSmallTalkAndFillers() {
        val pts = KeyPoints.extract(call).map { it.text }
        assertFalse(pts.any { "погода" in it })
        assertFalse(pts.any { it.startsWith("Ага") || it.startsWith("Алло") })
    }

    @Test fun keepsChronologicalOrder() {
        val pts = KeyPoints.extract(call)
        assertEquals(pts.sortedBy { it.t0Ms }, pts)
    }

    @Test fun dropsNearDuplicates() {
        val dup = listOf(
            s(0, "Домовились на завтра о десятій біля вокзалу."),
            s(4, "Домовились на завтра о десятій біля вокзалу, так."),
        )
        assertEquals(1, KeyPoints.extract(dup).size)
    }

    @Test fun emptyOnSilence() {
        assertTrue(KeyPoints.extract(emptyList()).isEmpty())
        assertTrue(KeyPoints.extract(listOf(s(0, "Ага."), s(1, "Угу."))).isEmpty())
    }

    @Test fun russianToo() {
        val pts = KeyPoints.extract(listOf(s(0, "Договорились, переведу тебе тысячу гривен в пятницу вечером.")))
        assertEquals(1, pts.size)
    }

    @Test fun timestampFormat() {
        assertEquals("00:05", TranscriptFormat.ts(5_000))
        assertEquals("12:34", TranscriptFormat.ts(754_000))
        assertEquals("1:02:03", TranscriptFormat.ts(3_723_000))
    }
}
