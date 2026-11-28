package fr.tachoperso.core.rules

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/**
 * Amplitude d'une journée de travail (prise → fin de poste, entre deux repos journaliers), diminuée
 * de la coupure obligatoire de 45 min lorsque la conduite dépasse 4 h 30 ou le temps de service
 * (TDS = conduite + travail + attente) dépasse 6 h.
 * La journée est rattachée à la date (et au mois) de prise de poste, heure de Paris.
 */
data class AmplitudeDay(val date: LocalDate, val shift: Shift) {
    val amplitude: Long get() = shift.amplitude
    val driving: Long get() = shift.driving
    val service: Long get() = shift.service
    val deduction: Long get() = Amplitude.deduction(shift)
    val net: Long get() = (amplitude - deduction).coerceAtLeast(0)
    /** Journée encore en cours (pas de repos journalier après la dernière activité lue). */
    val inProgress: Boolean get() = shift.restAfter == null
}

/** Total d'un groupe de journées (mois ou semaine). */
interface AmplitudeTotals {
    val days: List<AmplitudeDay>
    val count: Int get() = days.size
    val gross: Long get() = days.sumOf { it.amplitude }
    val deductions: Long get() = days.sumOf { it.deduction }
    val net: Long get() = days.sumOf { it.net }
    val average: Long get() = if (days.isEmpty()) 0 else net / days.size
    val longest: AmplitudeDay? get() = days.maxByOrNull { it.amplitude }
}

/**
 * Semaine de travail du dimanche 22 h au dimanche suivant 21 h 59 (heure de Paris).
 * [start] = dimanche 22 h d'ouverture ; une journée compte pour la semaine de sa prise de poste.
 * Dans un mois, seules les journées de ce mois y figurent ([partial] si la semaine déborde du mois).
 */
data class AmplitudeWeek(val start: LocalDateTime, override val days: List<AmplitudeDay>, val partial: Boolean = false) : AmplitudeTotals {
    /** Dernière minute de la semaine : dimanche suivant 21 h 59. */
    val end: LocalDateTime get() = start.plusDays(7).minusMinutes(1)
}

/** Récapitulatif mensuel des amplitudes. */
data class AmplitudeMonth(val month: YearMonth, override val days: List<AmplitudeDay>) : AmplitudeTotals {
    /** Semaines du mois, plus anciennes d'abord, limitées aux journées du mois. */
    fun weeks(zone: ZoneId): List<AmplitudeWeek> =
        days.groupBy { Amplitude.weekStart(it.shift.start.atZone(zone).toLocalDateTime()) }
            .map { (start, d) ->
                // Du dimanche d'ouverture (22 h – minuit) au dimanche de clôture.
                val spans = (0L..7L).map { YearMonth.from(start.toLocalDate().plusDays(it)) }
                AmplitudeWeek(start, d, partial = spans.any { it != month })
            }
            .sortedBy { it.start }
}

object Amplitude {
    const val BREAK = 45L
    const val DRIVING_THRESHOLD = 270L
    const val SERVICE_THRESHOLD = 360L

    /** 45 min dès que l'une des deux conditions (ou les deux) est remplie. */
    fun deduction(s: Shift): Long =
        if (s.driving > DRIVING_THRESHOLD || s.service > SERVICE_THRESHOLD) BREAK else 0

    /** Dimanche 22 h ouvrant la semaine qui contient [t] (heure locale). */
    fun weekStart(t: LocalDateTime): LocalDateTime =
        t.plusHours(2).toLocalDate()
            .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            .minusDays(1).atTime(22, 0)

    /** Toutes les journées de travail, plus récentes d'abord, groupées par mois de prise de poste. */
    fun months(a: Analysis): List<AmplitudeMonth> =
        a.shifts.filter { it.service > 0 }
            .map { AmplitudeDay(a.localDate(it.start), it) }
            .groupBy { YearMonth.from(it.date) }
            .map { (m, d) -> AmplitudeMonth(m, d.sortedBy { it.shift.start }) }
            .sortedByDescending { it.month }
}
