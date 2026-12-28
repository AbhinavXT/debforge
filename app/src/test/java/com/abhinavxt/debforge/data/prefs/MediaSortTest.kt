package com.abhinavxt.debforge.data.prefs

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.abhinavxt.debforge.data.local.DebForgeDatabase
import com.abhinavxt.debforge.data.profile.ActiveProfile
import com.abhinavxt.debforge.domain.SortOrder
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MediaSortTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private lateinit var db: DebForgeDatabase
    private lateinit var settings: SettingsStore

    @Before
    fun open() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(context, DebForgeDatabase::class.java).allowMainThreadQueries().build()
        settings = SettingsStore(context, ActiveProfile(context, db.profileDao()))
        context.settingsDataStore.edit { it.clear() }
        Unit
    }

    @After
    fun close() = db.close()

    @Test fun defaultsToNewestAndPersistsPerSection() = runBlocking {
        assertEquals(SortOrder.DATE_DESC, settings.mediaSortAudioFlow.first())
        assertEquals(SortOrder.DATE_DESC, settings.mediaSortVideoFlow.first())
        settings.setMediaSortAudio(SortOrder.NAME_ASC)
        assertEquals(SortOrder.DATE_DESC, settings.mediaSortVideoFlow.first())
        settings.setMediaSortVideo(SortOrder.SIZE_DESC)
        assertEquals(SortOrder.NAME_ASC, settings.mediaSortAudioFlow.first())
        assertEquals(SortOrder.SIZE_DESC, settings.mediaSortVideoFlow.first())
    }

    @Test fun unknownStoredNameFallsBackToNewest() = runBlocking {
        context.settingsDataStore.edit { it[stringPreferencesKey("media_sort_video")] = "BY_MOOD" }
        assertEquals(SortOrder.DATE_DESC, settings.mediaSortVideoFlow.first())
    }

    @Test fun sortIsBackedUpAndRestored() = runBlocking {
        settings.setMediaSortVideo(SortOrder.NAME_DESC)
        val values = settings.backupValues()
        context.settingsDataStore.edit { it.clear() }
        settings.restoreValues(values)
        assertEquals(SortOrder.NAME_DESC, settings.mediaSortVideoFlow.first())
    }
}
