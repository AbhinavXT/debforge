package com.abhinavxt.debforge.ui.profile

import android.app.Activity
import android.os.Looper
import com.abhinavxt.debforge.data.profile.Profile
import com.abhinavxt.debforge.data.profile.SwitchResult
import kotlinx.coroutines.flow.MutableStateFlow
import org.robolectric.Shadows.shadowOf

fun profile(id: Long, locked: Boolean = false, hasPin: Boolean = false) =
    Profile(id, if (id == 1L) "" else "p$id", 0, locked, hasPin)

/** Runs what is due on the main thread, [ms] from now. */
fun idle(ms: Long = 0) {
    if (ms > 0) shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(ms))
    repeat(5) { shadowOf(Looper.getMainLooper()).idle() }
}

class FakeActions(vararg initial: Profile) : ProfileActions {
    override val profiles = MutableStateFlow(initial.toList())
    override val activeId = MutableStateFlow(1L)
    override val unlockedIds = MutableStateFlow(emptySet<Long>())

    val calls = mutableListOf<String>()
    var needsPin = false
    var result: (Long, String?) -> SwitchResult = { _, _ -> SwitchResult.Switched }

    override suspend fun switchTo(id: Long, activity: Activity, pin: String?): SwitchResult {
        calls += "switch $id $pin"
        return result(id, pin).also {
            if (it == SwitchResult.Switched) {
                unlockedIds.value += id
                activeId.value = id
            }
        }
    }

    override suspend fun create(name: String, color: Int): Long? = 9L.also { calls += "create $name" }
    override suspend fun rename(id: Long, name: String) = true.also { calls += "rename $id $name" }
    override suspend fun recolor(id: Long, color: Int) = true.also { calls += "recolor $id $color" }
    override suspend fun setLock(id: Long, pin: String?) = true.also { calls += "lock $id $pin" }
    override suspend fun removeLock(id: Long) = true.also { calls += "unlock $id" }
    override suspend fun delete(id: Long) = true.also { calls += "delete $id" }
    override fun lockNeedsPin() = needsPin
    override suspend fun isUnlocked(id: Long) = id in unlockedIds.value
}
