package fr.tachoperso.core

import fr.tachoperso.core.rules.Amplitude
import fr.tachoperso.core.rules.Analysis
import fr.tachoperso.core.rules.Period
import fr.tachoperso.core.rules.Timeline
import fr.tachoperso.core.tacho.ActivityType
import fr.tachoperso.core.tacho.ActivityType.AVAILABILITY
import fr.tachoperso.core.tacho.ActivityType.DRIVING
import fr.tachoperso.core.tacho.ActivityType.REST
import fr.tachoperso.core.tacho.ActivityType.WORK
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals

class AmplitudeTest {
    private val paris = ZoneId.of("Europe/Paris")

    private fun analysis(start: LocalDateTime, vararg blocks: Pair<ActivityType, Int>): Analysis {
        var t = start.atZone(paris).toInstant()
        val periods = mutableListOf(Period(t.minusSeconds(48 * 3600), t, REST))
        blocks.forEach { (type, min) ->
            val end = t.plusSeconds(min * 60L)
            periods += Period(t, end, type)
            t = end
        }
        return Analysis(Timeline.merge(periods), paris)
    }

    @Test
    fun `45 min retirees au-dela de 6 h d amplitude`() {
        // 6h00 → 15h45 : 9h45 d'amplitude, 8h de conduite.
        val a = analysis(LocalDateTime.of(2026, 10, 5, 6, 0), DRIVING to 240, REST to 45, DRIVING to 240, WORK to 60, REST to 900)
        val d = Amplitude.months(a).single().days.single()
        assertEquals(585, d.amplitude)
        assertEquals(45, d.deduction)
        assertEquals(540, d.net)
    }

    @Test
    fun `rien retire sur une petite journee`() {
        // 3h de conduite + 1h de travail = 4h d'amplitude.
        val a = analysis(LocalDateTime.of(2026, 10, 5, 6, 0), DRIVING to 180, WORK to 60, REST to 900)
        val d = Amplitude.months(a).single().days.single()
        assertEquals(240, d.amplitude)
        assertEquals(0, d.deduction)
        assertEquals(240, d.net)
    }

    @Test
    fun `conduite de plus de 4h30 meme sous 6 h d amplitude`() {
        val a = analysis(LocalDateTime.of(2026, 10, 5, 6, 0), DRIVING to 275, WORK to 10, REST to 900)
        assertEquals(45, Amplitude.months(a).single().days.single().deduction)
    }

    @Test
    fun `amplitude de plus de 6 h mais TDS et conduite sous les seuils`() {
        // 6h00 → 13h00 : 7h d'amplitude, 3h de conduite + 2h de travail = 5h de TDS.
        val a = analysis(LocalDateTime.of(2026, 10, 5, 6, 0), DRIVING to 180, REST to 120, WORK to 120, REST to 900)
        val d = Amplitude.months(a).single().days.single()
        assertEquals(420, d.amplitude)
        assertEquals(300, d.service)
        assertEquals(0, d.deduction)
    }

    @Test
    fun `TDS de plus de 6 h avec moins de 4h30 de conduite`() {
        // 4h de conduite + 1h de travail + 1h15 d'attente = 6h15 de TDS.
        val a = analysis(LocalDateTime.of(2026, 10, 5, 6, 0), DRIVING to 240, WORK to 60, AVAILABILITY to 75, REST to 900)
        assertEquals(45, Amplitude.months(a).single().days.single().deduction)
    }

    @Test
    fun `semaine du dimanche 22 h au dimanche 21 h 59`() {
        assertEquals(LocalDateTime.of(2026, 11, 22, 22, 0), Amplitude.weekStart(LocalDateTime.of(2026, 11, 22, 22, 0)))
        assertEquals(LocalDateTime.of(2026, 11, 15, 22, 0), Amplitude.weekStart(LocalDateTime.of(2026, 11, 22, 21, 59)))
        assertEquals(LocalDateTime.of(2026, 11, 22, 22, 0), Amplitude.weekStart(LocalDateTime.of(2026, 11, 25, 6, 0)))
        // Prise de poste dim 22/11 à 23h puis lun 23/11 et dim 29/11 à 21h : même semaine.
        val a = analysis(
            LocalDateTime.of(2026, 11, 22, 23, 0),
            DRIVING to 240, REST to 660, // fin 3h, reprise lun 14h
            DRIVING to 240, REST to 6 * 24 * 60 - 660, // reprise dim 29/11 à 21h
            DRIVING to 60, REST to 900,
        )
        val weeks = Amplitude.months(a).single().weeks(paris)
        assertEquals(1, weeks.size)
        assertEquals(3, weeks.single().count)
        assertEquals(LocalDateTime.of(2026, 11, 29, 21, 59), weeks.single().end)
    }

    @Test
    fun `semaine a cheval sur deux mois partagee`() {
        // Ven 30/10, sam 31/10, dim 1/11 à 6h : même semaine (dim 25/10 22h → dim 1/11 21h59).
        val a = analysis(
            LocalDateTime.of(2026, 10, 30, 6, 0),
            DRIVING to 240, REST to 24 * 60 - 240, // sam 31/10 6h
            DRIVING to 240, REST to 24 * 60 - 240, // dim 1/11 6h
            DRIVING to 240, REST to 900,
        )
        val months = Amplitude.months(a)
        assertEquals(listOf(YearMonth.of(2026, 11), YearMonth.of(2026, 10)), months.map { it.month })
        val oct = months[1].weeks(paris).single()
        assertEquals(2, oct.count)
        assertEquals(true, oct.partial)
        val nov = months[0].weeks(paris).single()
        assertEquals(oct.start, nov.start) // même semaine 25/10 22h → 1/11 21h59
        assertEquals(1, nov.count)
    }

    @Test
    fun `journee de nuit rattachee au mois de prise de poste`() {
        // Prise le 31/10 à 22h, fin le 1/11 à 8h.
        val a = analysis(LocalDateTime.of(2026, 10, 31, 22, 0), DRIVING to 270, REST to 45, DRIVING to 285, REST to 900)
        val months = Amplitude.months(a)
        assertEquals(listOf(YearMonth.of(2026, 10)), months.map { it.month })
        assertEquals(600 - 45L, months.single().net)
    }

    @Test
    fun `recap mensuel`() {
        val a = analysis(
            LocalDateTime.of(2026, 10, 5, 6, 0),
            DRIVING to 240, REST to 45, DRIVING to 240, WORK to 60, REST to 660, // 9h45
            DRIVING to 180, WORK to 60, REST to 900, // 4h
        )
        val m = Amplitude.months(a).single()
        assertEquals(2, m.count)
        assertEquals(585 + 240L, m.gross)
        assertEquals(45, m.deductions)
        assertEquals(780, m.net)
        assertEquals(390, m.average)
        assertEquals(585, m.longest!!.amplitude)
    }
}
