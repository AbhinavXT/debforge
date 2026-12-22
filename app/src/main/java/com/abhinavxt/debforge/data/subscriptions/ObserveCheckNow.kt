package com.abhinavxt.debforge.data.subscriptions

/** Runs one check of a single observed source (a playlist or an auto-downloading channel), for the "Check now" button. */
fun interface ObserveCheckNow {
    suspend fun check(id: Long)
}
