package com.abhinavxt.debforge.data.profile

import com.abhinavxt.debforge.data.trakt.TraktRepository
import com.abhinavxt.debforge.di.ApplicationScope
import com.abhinavxt.debforge.player.PlaybackProfileGuard
import com.abhinavxt.debforge.player.car.CarLibrary
import com.abhinavxt.debforge.widget.ContinueWidgetSync
import com.abhinavxt.debforge.widget.PlayerWidgetSync
import dagger.Binds
import dagger.Lazy
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import javax.inject.Inject

/** What a profile switch has to do around changing the id. */
interface SwitchSurroundings {
    /** Before the id changes. */
    suspend fun stopPlayback()

    /** After it: everything outside the app's screens that shows the old profile. Returns at once. */
    fun changedTo(profileId: Long)
}

class AppSwitchSurroundings @Inject constructor(
    private val playback: Lazy<PlaybackProfileGuard>,
    private val continueWidget: Lazy<ContinueWidgetSync>,
    private val playerWidget: Lazy<PlayerWidgetSync>,
    private val car: Lazy<CarLibrary>,
    private val trakt: Lazy<TraktRepository>,
    @ApplicationScope private val scope: CoroutineScope
) : SwitchSurroundings {
    override suspend fun stopPlayback() = playback.get().stopForProfileSwitch()

    override fun changedTo(profileId: Long) {
        // Each on its own: one failing or being slow holds up none of the others.
        scope.launch { runCatching { continueWidget.get().refresh() } }
        scope.launch { runCatching { playerWidget.get().refresh() } }
        scope.launch { runCatching { car.get().onProfileChanged() } }
        scope.launch { runCatching { trakt.get().syncWatched(profileId) } }
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class SwitchModule {
    @Binds
    abstract fun surroundings(impl: AppSwitchSurroundings): SwitchSurroundings
}
