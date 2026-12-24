package messaging.client

import java.util.Calendar
import java.util.TimeZone

private const val WEEK = 10080
const val QUIET_PLANS = 8

/** Days count from Monday as 0. Times are minutes of the day on the local clock. */
data class QuietPlan(
    val days: List<Int> = emptyList(),
    val from: Int = 22 * 60,
    val to: Int = 7 * 60,
    val on: Boolean = true,
) {
    // Fields can be missing in a stored profile, whatever their types say.
    @Suppress("SENSELESS_COMPARISON")
    val valid
        get() =
            days != null &&
                days.isNotEmpty() &&
                days.toSet().size == days.size &&
                days.all { it in 0..6 } &&
                from in 0..1439 &&
                to in 0..1439
}

data class QuietSpan(val since: Long = 0, val until: Long? = null)

/**
 * Quiet time of one profile. While it lasts nothing alerts: no chat, no topic and no temporary
 * alert. Messages still arrive and count as unread.
 */
data class Quiet(
    private val plans: List<QuietPlan>? = null,
    /** Started by hand. Without an end it lasts until its reader ends it. */
    val timed: QuietSpan? = null,
    /** The part of a plan its reader ended early. */
    val skip: QuietSpan? = null,
) {
    val schedule
        get() = plans.orEmpty().filter { it.valid }.take(QUIET_PLANS)

    /** The end, [Long.MAX_VALUE] if it has none, or 0 if it isn't quiet. */
    fun until(now: Long, zone: TimeZone = TimeZone.getDefault()): Long {
        // A clock set back ends what was started by hand, rather than prolonging it.
        val hand =
            if (timed == null || now < timed.since) 0
            else timed.until?.let { if (now < it) it else 0 } ?: Long.MAX_VALUE
        if (hand == Long.MAX_VALUE) return hand
        if (hand == 0L && skip != null && now >= skip.since && now < (skip.until ?: 0)) return 0
        return maxOf(hand, planned(if (hand > 0) hand else now, zone))
    }

    fun start(hours: Int?, now: Long) =
        Quiet(schedule, QuietSpan(now, hours?.let { now + it * 3600000L }))

    /** Ends what was started by hand, and skips the rest of a plan that is running. */
    fun end(now: Long, zone: TimeZone = TimeZone.getDefault()): Quiet {
        val rest = planned(now, zone)
        if (rest == 0L) return Quiet(schedule)
        return Quiet(
            schedule,
            skip = QuietSpan(now, if (rest == Long.MAX_VALUE) now + 86400000L else rest),
        )
    }

    fun with(next: List<QuietPlan>): Quiet {
        require(next.size <= QUIET_PLANS && next.all { it.valid })
        // A new plan takes effect at once. An earlier "not now" was about the old ones.
        return Quiet(next, timed)
    }

    private fun planned(now: Long, zone: TimeZone): Long {
        val c = Calendar.getInstance(zone).apply { timeInMillis = now }
        val day = (c.get(Calendar.DAY_OF_WEEK) + 5) % 7
        val left =
            quietLeft(schedule, day * 1440 + c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE))
        if (left < 0) return Long.MAX_VALUE
        if (left == 0) return 0
        c.set(Calendar.SECOND, 0)
        c.set(Calendar.MILLISECOND, 0)
        // Wall clock again, so a night with a clock change still ends at the hour someone chose.
        val end = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE) + left
        c.set(Calendar.HOUR_OF_DAY, 0)
        c.set(Calendar.MINUTE, 0)
        c.add(Calendar.DAY_OF_MONTH, end / 1440)
        c.set(Calendar.HOUR_OF_DAY, end % 1440 / 60)
        c.set(Calendar.MINUTE, end % 60)
        return c.timeInMillis
    }
}

/**
 * How many minutes from this one stay quiet. A plan that crosses midnight belongs to the day it
 * starts on. The same start and end last a whole day. -1 is always.
 */
internal fun quietLeft(plans: List<QuietPlan>, at: Int): Int {
    fun covered(m: Int) =
        plans
            .filter { it.on }
            .maxOfOrNull { p ->
                val length = if (p.to > p.from) p.to - p.from else p.to - p.from + 1440
                p.days.maxOf { d -> (length - Math.floorMod(m - d * 1440 - p.from, WEEK)) }
            }
            ?.coerceAtLeast(0) ?: 0
    var total = 0
    while (true) {
        val more = covered((at + total) % WEEK)
        if (more == 0) return total
        total += more
        if (total >= WEEK) return -1
    }
}
