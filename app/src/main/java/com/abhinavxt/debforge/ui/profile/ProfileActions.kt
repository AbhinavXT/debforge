package com.abhinavxt.debforge.ui.profile

import android.app.Activity
import com.abhinavxt.debforge.data.profile.ActiveProfile
import com.abhinavxt.debforge.data.profile.Profile
import com.abhinavxt.debforge.data.profile.ProfileRepository
import com.abhinavxt.debforge.data.profile.ProfileSwitcher
import com.abhinavxt.debforge.data.profile.SwitchResult
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

/** What the profile screens do with profiles: [ProfileRepository] and [ProfileSwitcher] as one thing. */
interface ProfileActions {
    val profiles: Flow<List<Profile>>
    val activeId: StateFlow<Long>
    val unlockedIds: StateFlow<Set<Long>>

    suspend fun switchTo(id: Long, activity: Activity, pin: String?): SwitchResult
    suspend fun create(name: String, color: Int): Long?
    suspend fun rename(id: Long, name: String): Boolean
    suspend fun recolor(id: Long, color: Int): Boolean
    suspend fun setLock(id: Long, pin: String?): Boolean
    suspend fun removeLock(id: Long): Boolean
    suspend fun delete(id: Long): Boolean
    fun lockNeedsPin(): Boolean
    suspend fun isUnlocked(id: Long): Boolean
}

class RepositoryProfileActions @Inject constructor(
    private val repository: ProfileRepository,
    private val switcher: ProfileSwitcher,
    active: ActiveProfile
) : ProfileActions {
    override val profiles = repository.profiles
    override val activeId = active.id
    override val unlockedIds = repository.unlockedIds

    override suspend fun switchTo(id: Long, activity: Activity, pin: String?) = switcher.switchTo(id, activity, pin)
    override suspend fun create(name: String, color: Int) = repository.create(name, color)
    override suspend fun rename(id: Long, name: String) = repository.rename(id, name)
    override suspend fun recolor(id: Long, color: Int) = repository.recolor(id, color)
    override suspend fun setLock(id: Long, pin: String?) = repository.setLock(id, pin)
    override suspend fun removeLock(id: Long) = repository.removeLock(id)
    override suspend fun delete(id: Long) = repository.delete(id)
    override fun lockNeedsPin() = repository.lockNeedsPin()
    override suspend fun isUnlocked(id: Long) = repository.isUnlockedThisSession(id)
}

@Module
@InstallIn(SingletonComponent::class)
abstract class ProfileActionsModule {
    @Binds
    abstract fun actions(impl: RepositoryProfileActions): ProfileActions
}
