package com.abhinavxt.debforge.data.subscriptions

/** What a "Check now" did. */
sealed interface CheckNowResult {
    /** The source was checked; [queued] new items were found. */
    data class Done(val queued: Int) : CheckNowResult

    /** Skipped: YouTube blocked us recently and checks are backing off. */
    data object Blocked : CheckNowResult

    /** Skipped: the source is paused. */
    data object Paused : CheckNowResult
}

/** Runs one check of a single observed source (a playlist or an auto-downloading channel), for the "Check now" button. */
fun interface ObserveCheckNow {
    suspend fun check(id: Long): CheckNowResult
}
