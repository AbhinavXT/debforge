package com.abhinavxt.debforge.data.local

import androidx.room.Database
import com.abhinavxt.debforge.data.usage.UsageDao
import com.abhinavxt.debforge.data.usage.UsageEntity
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.abhinavxt.debforge.data.metadata.MediaMetaDao
import com.abhinavxt.debforge.data.metadata.MediaMetaEntity
import com.abhinavxt.debforge.data.profile.DEFAULT_PROFILE_ID
import com.abhinavxt.debforge.data.profile.insertDefaultProfile
import com.abhinavxt.debforge.domain.DownloadState
import com.abhinavxt.debforge.download.watch.WatchDao
import com.abhinavxt.debforge.download.watch.WatchEntity
import com.abhinavxt.debforge.domain.ProviderId

class Converters {
    @TypeConverter
    fun stateToString(state: DownloadState): String = state.name

    @TypeConverter
    fun stringToState(value: String): DownloadState = DownloadState.valueOf(value)

    @TypeConverter
    fun providerToString(provider: ProviderId): String = provider.name

    // Unknown values (a provider removed in a future version) fall back to RD
    // rather than crashing the whole query.
    @TypeConverter
    fun stringToProvider(value: String): ProviderId =
        ProviderId.fromName(value) ?: ProviderId.REAL_DEBRID
}

@Database(
    entities = [
        DownloadEntity::class, ChunkEntity::class, MediaMetaEntity::class, WatchEntity::class, UsageEntity::class,
        com.abhinavxt.debforge.data.playback.PlaybackEntity::class,
        com.abhinavxt.debforge.data.history.HistoryEntity::class,
        com.abhinavxt.debforge.data.subscriptions.SubscriptionEntity::class,
        com.abhinavxt.debforge.data.subscriptions.FeedItemEntity::class,
        com.abhinavxt.debforge.data.sponsor.SponsorSegmentEntity::class,
        com.abhinavxt.debforge.data.bookmarks.BookmarkEntity::class,
        com.abhinavxt.debforge.data.watchlist.WatchlistEntity::class,
        com.abhinavxt.debforge.data.profile.ProfileEntity::class
    ],
    version = 24,
    // Schemas land in app/schemas (commit them): DatabaseMigrationTest checks
    // every migration against them. v1–v7 were rebuilt from the migrations.
    exportSchema = true
)
@TypeConverters(Converters::class)
abstract class DebForgeDatabase : RoomDatabase() {
    abstract fun downloadDao(): DownloadDao
    abstract fun chunkDao(): ChunkDao
    abstract fun mediaMetaDao(): MediaMetaDao
    abstract fun watchDao(): WatchDao
    abstract fun usageDao(): UsageDao
    abstract fun playbackDao(): com.abhinavxt.debforge.data.playback.PlaybackDao
    abstract fun historyDao(): com.abhinavxt.debforge.data.history.HistoryDao
    abstract fun subscriptionDao(): com.abhinavxt.debforge.data.subscriptions.SubscriptionDao
    abstract fun sponsorSegmentDao(): com.abhinavxt.debforge.data.sponsor.SponsorSegmentDao
    abstract fun bookmarkDao(): com.abhinavxt.debforge.data.bookmarks.BookmarkDao
    abstract fun watchlistDao(): com.abhinavxt.debforge.data.watchlist.WatchlistDao
    abstract fun profileDao(): com.abhinavxt.debforge.data.profile.ProfileDao

    companion object {
        const val NAME = "debforge.db"

        /** Every migration, oldest first. A new one goes here (and DatabaseMigrationTest checks it). Lazy: they are declared below. */
        val ALL_MIGRATIONS: Array<Migration> by lazy {
            arrayOf(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16, MIGRATION_16_17, MIGRATION_17_18, MIGRATION_18_19, MIGRATION_19_20, MIGRATION_20_21, MIGRATION_21_22, MIGRATION_22_23, MIGRATION_23_24)
        }

        /** A fresh install runs no migration, so the default profile is created here. */
        val ON_CREATE = object : Callback() {
            override fun onCreate(db: SupportSQLiteDatabase) = insertDefaultProfile(db)
        }

        /**
         * v23 -> v24: profiles. Watch progress and history get a profile and both tables are rebuilt for the
         * new primary key; every existing row moves to the default profile. The watchlist already had one.
         */
        val MIGRATION_23_24 = object : Migration(23, 24) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `profiles` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`name` TEXT NOT NULL, `color` INTEGER NOT NULL, `locked` INTEGER NOT NULL, " +
                        "`position` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, `pinHash` TEXT, `pinSalt` TEXT)"
                )
                insertDefaultProfile(db)

                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `playback_positions_new` (`profileId` INTEGER NOT NULL, " +
                        "`itemId` TEXT NOT NULL, `provider` TEXT NOT NULL, `sourceRef` TEXT NOT NULL, " +
                        "`filename` TEXT NOT NULL, `title` TEXT NOT NULL, `showKey` TEXT, " +
                        "`positionMs` INTEGER NOT NULL, `durationMs` INTEGER NOT NULL, `finished` INTEGER NOT NULL, " +
                        "`updatedAt` INTEGER NOT NULL, `parentRef` TEXT, PRIMARY KEY(`profileId`, `itemId`))"
                )
                val positions = "`itemId`, `provider`, `sourceRef`, `filename`, `title`, `showKey`, `positionMs`, " +
                    "`durationMs`, `finished`, `updatedAt`, `parentRef`"
                db.execSQL(
                    "INSERT INTO `playback_positions_new` (`profileId`, $positions) " +
                        "SELECT $DEFAULT_PROFILE_ID, $positions FROM `playback_positions`"
                )
                db.execSQL("DROP TABLE `playback_positions`")
                db.execSQL("ALTER TABLE `playback_positions_new` RENAME TO `playback_positions`")
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_playback_positions_profileId_updatedAt` " +
                        "ON `playback_positions` (`profileId`, `updatedAt`)"
                )

                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `play_history_new` (`profileId` INTEGER NOT NULL, `itemId` TEXT NOT NULL, " +
                        "`kind` TEXT NOT NULL, `origin` TEXT NOT NULL, `provider` TEXT, `sourceRef` TEXT NOT NULL, " +
                        "`parentRef` TEXT, `showKey` TEXT, `title` TEXT NOT NULL, `subtitle` TEXT, `artworkUrl` TEXT, " +
                        "`positionMs` INTEGER NOT NULL, `durationMs` INTEGER NOT NULL, `playedAt` INTEGER NOT NULL, " +
                        "`playCount` INTEGER NOT NULL DEFAULT 1, PRIMARY KEY(`profileId`, `itemId`))"
                )
                val history = "`itemId`, `kind`, `origin`, `provider`, `sourceRef`, `parentRef`, `showKey`, `title`, " +
                    "`subtitle`, `artworkUrl`, `positionMs`, `durationMs`, `playedAt`, `playCount`"
                db.execSQL(
                    "INSERT INTO `play_history_new` (`profileId`, $history) " +
                        "SELECT $DEFAULT_PROFILE_ID, $history FROM `play_history`"
                )
                db.execSQL("DROP TABLE `play_history`")
                db.execSQL("ALTER TABLE `play_history_new` RENAME TO `play_history`")
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_play_history_profileId_playedAt` " +
                        "ON `play_history` (`profileId`, `playedAt`)"
                )
            }
        }

        /**
         * v1 -> v2: add an index on `downloads.state`. The Active screen reads
         * by state (`observeByState`) and the queue puller hits `nextInState`
         * constantly — both turn into index scans instead of full table scans.
         *
         * Index name matches Room's auto-generated convention so the
         * migrated schema matches what Room would create from scratch.
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_downloads_state` ON `downloads` (`state`)")
            }
        }

        /**
         * v2 -> v3: multi-provider support. Every row that exists at upgrade
         * time was queued from Real-Debrid, so the column defaults to that.
         * The DEFAULT literal must match @ColumnInfo(defaultValue) on
         * DownloadEntity.provider or Room's schema validation fails.
         */
        /**
         * v6 -> v7: where the user got to in each video (resume, Continue
         * watching). Must match PlaybackEntity exactly: nullable columns
         * only where the Kotlin type is nullable, no defaults, and Room's
         * index naming.
         */
        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `playback_positions` (" +
                        "`itemId` TEXT NOT NULL, `provider` TEXT NOT NULL, `sourceRef` TEXT NOT NULL, " +
                        "`filename` TEXT NOT NULL, `title` TEXT NOT NULL, `showKey` TEXT, " +
                        "`positionMs` INTEGER NOT NULL, `durationMs` INTEGER NOT NULL, " +
                        "`finished` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`itemId`))"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_playback_positions_updatedAt` ON `playback_positions` (`updatedAt`)"
                )
            }
        }

        /** v7 -> v8: the torrent a watched file came from (nullable, no default: matches the entity). */
        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `playback_positions` ADD COLUMN `parentRef` TEXT")
            }
        }

        /** v8 -> v9: the in-app browser's Referer / User-Agent per download (nullable, no default: matches the entity). */
        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `downloads` ADD COLUMN `referer` TEXT")
                db.execSQL("ALTER TABLE `downloads` ADD COLUMN `userAgent` TEXT")
            }
        }

        /** v9 -> v10: a stream's separate audio playlist (nullable, no default: matches the entity). */
        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `downloads` ADD COLUMN `audioUrl` TEXT")
            }
        }

        /** v10 -> v11: human title and artist (nullable, no default: matches the entity). */
        val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `downloads` ADD COLUMN `title` TEXT")
                db.execSQL("ALTER TABLE `downloads` ADD COLUMN `artist` TEXT")
            }
        }

        /**
         * v11 -> v12: play history. New table only; `playback_positions` and everything else are
         * untouched. Seeded from the videos already watched so History is not empty after the update
         * (a row with no download behind it still plays from the cloud).
         */
        val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `play_history` (`itemId` TEXT NOT NULL, `kind` TEXT NOT NULL, " +
                        "`origin` TEXT NOT NULL, `provider` TEXT, `sourceRef` TEXT NOT NULL, `parentRef` TEXT, " +
                        "`showKey` TEXT, `title` TEXT NOT NULL, `subtitle` TEXT, `artworkUrl` TEXT, " +
                        "`positionMs` INTEGER NOT NULL, `durationMs` INTEGER NOT NULL, `playedAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`itemId`))"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_play_history_playedAt` ON `play_history` (`playedAt`)")
                db.execSQL(
                    "INSERT OR IGNORE INTO play_history (itemId, kind, origin, provider, sourceRef, parentRef, showKey, " +
                        "title, subtitle, artworkUrl, positionMs, durationMs, playedAt) " +
                        "SELECT itemId, 'VIDEO', CASE WHEN itemId LIKE 'ytstream:%' THEN 'YOUTUBE' ELSE 'CLOUD' END, " +
                        "CASE WHEN itemId LIKE 'ytstream:%' THEN NULL ELSE provider END, " +
                        "CASE WHEN itemId LIKE 'ytstream:%' THEN substr(itemId, 10) ELSE sourceRef END, " +
                        "parentRef, showKey, title, NULL, NULL, positionMs, durationMs, updatedAt " +
                        "FROM playback_positions"
                )
            }
        }

        /**
         * v12 -> v13: followed channels and podcasts, their feed items, and cached SponsorBlock
         * segments. New tables only; nothing existing is touched.
         */
        val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `subscriptions` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`kind` TEXT NOT NULL, `url` TEXT NOT NULL, `title` TEXT NOT NULL, `artworkUrl` TEXT, " +
                        "`autoDownload` TEXT NOT NULL DEFAULT 'OFF', `since` INTEGER NOT NULL, `etag` TEXT, " +
                        "`lastModified` TEXT, `lastChecked` INTEGER NOT NULL DEFAULT 0)"
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_subscriptions_url` ON `subscriptions` (`url`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `feed_items` (`subId` INTEGER NOT NULL, `itemKey` TEXT NOT NULL, " +
                        "`title` TEXT NOT NULL, `mediaUrl` TEXT, `publishedAt` INTEGER NOT NULL, `durationSec` INTEGER, " +
                        "`thumbUrl` TEXT, `isNew` INTEGER NOT NULL, `queued` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`subId`, `itemKey`), FOREIGN KEY(`subId`) REFERENCES `subscriptions`(`id`) " +
                        "ON UPDATE NO ACTION ON DELETE CASCADE )"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_feed_items_subId` ON `feed_items` (`subId`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `sponsor_segments` (`videoId` TEXT NOT NULL, `json` TEXT NOT NULL, " +
                        "`fetchedAt` INTEGER NOT NULL, PRIMARY KEY(`videoId`))"
                )
            }
        }

        /** v13 -> v14: album, album artist and track number of imported audio (NULL until the tags are read). */
        val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `downloads` ADD COLUMN `album` TEXT")
                db.execSQL("ALTER TABLE `downloads` ADD COLUMN `albumArtist` TEXT")
                db.execSQL("ALTER TABLE `downloads` ADD COLUMN `trackNo` INTEGER")
            }
        }

        /** v14 -> v15: bookmarks in long audio and video. */
        val MIGRATION_14_15 = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `bookmarks` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`itemId` TEXT NOT NULL, `positionMs` INTEGER NOT NULL, `name` TEXT, `createdAt` INTEGER NOT NULL)"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_bookmarks_itemId` ON `bookmarks` (`itemId`)")
            }
        }

        /** v15 -> v16: watches can be notify-only, and carry the files the user ticked. */
        val MIGRATION_15_16 = object : Migration(15, 16) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `watches` ADD COLUMN `notifyOnly` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `watches` ADD COLUMN `selected` TEXT")
            }
        }

        /** v16 -> v17: a watch can be muted (the user switched it off); kept as a marker. */
        val MIGRATION_16_17 = object : Migration(16, 17) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `watches` ADD COLUMN `muted` INTEGER NOT NULL DEFAULT 0")
            }
        }

        /** v17 -> v18: per-channel filters on subscriptions (hide Shorts, length range, title keyword). */
        val MIGRATION_17_18 = object : Migration(17, 18) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `subscriptions` ADD COLUMN `hideShorts` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `subscriptions` ADD COLUMN `minMinutes` INTEGER")
                db.execSQL("ALTER TABLE `subscriptions` ADD COLUMN `maxMinutes` INTEGER")
                db.execSQL("ALTER TABLE `subscriptions` ADD COLUMN `titleContains` TEXT")
            }
        }

        /** v18 -> v19: channels can be pinned to the top of the followed channels list. */
        val MIGRATION_18_19 = object : Migration(18, 19) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `subscriptions` ADD COLUMN `pinned` INTEGER NOT NULL DEFAULT 0")
            }
        }

        /** v19 -> v20: podcast episodes can be marked played. */
        val MIGRATION_19_20 = object : Migration(19, 20) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `feed_items` ADD COLUMN `played` INTEGER NOT NULL DEFAULT 0")
            }
        }

        /** v20 -> v21: play history counts plays (existing rows count once). */
        val MIGRATION_20_21 = object : Migration(20, 21) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `play_history` ADD COLUMN `playCount` INTEGER NOT NULL DEFAULT 1")
            }
        }

        /** v21 -> v22: observed playlists and per-source auto-download settings (existing rows get the defaults). */
        val MIGRATION_21_22 = object : Migration(21, 22) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `subscriptions` ADD COLUMN `folder` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `subscriptions` ADD COLUMN `quality` TEXT")
                db.execSQL("ALTER TABLE `subscriptions` ADD COLUMN `paused` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `subscriptions` ADD COLUMN `intervalHours` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `subscriptions` ADD COLUMN `lastError` TEXT")
            }
        }

        /** v22 -> v23: the movie and show watchlist. New table only. */
        val MIGRATION_22_23 = object : Migration(22, 23) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `watchlist` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`profileId` INTEGER NOT NULL, `tmdbId` INTEGER NOT NULL, `kind` TEXT NOT NULL, " +
                        "`title` TEXT NOT NULL, `originalTitle` TEXT, `year` INTEGER, `releaseDate` TEXT, " +
                        "`posterPath` TEXT, `imdbId` TEXT, `targetSeason` INTEGER, `addedAt` INTEGER NOT NULL, " +
                        "`state` TEXT NOT NULL DEFAULT 'WANTED', `lastCheckedAt` INTEGER NOT NULL DEFAULT 0, " +
                        "`lastError` TEXT, `foundTitle` TEXT, `foundHash` TEXT, `foundMagnet` TEXT, `foundSize` INTEGER, " +
                        "`foundCached` INTEGER, `foundAt` INTEGER, `notifiedHash` TEXT, `addedTo` TEXT)"
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_watchlist_profileId_kind_tmdbId` " +
                        "ON `watchlist` (`profileId`, `kind`, `tmdbId`)"
                )
            }
        }

        /** v5 -> v6: data-usage stats (bytes per day, service and network kind). */
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `data_usage` (" +
                        "`day` TEXT NOT NULL, `provider` TEXT NOT NULL, `metered` INTEGER NOT NULL, " +
                        "`bytes` INTEGER NOT NULL, PRIMARY KEY(`day`, `provider`, `metered`))"
                )
            }
        }

        /** v4 -> v5: "download when ready" watch list. */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `watches` (" +
                        "`provider` TEXT NOT NULL, `jobRef` TEXT NOT NULL, `name` TEXT NOT NULL, " +
                        "`createdAt` INTEGER NOT NULL, PRIMARY KEY(`provider`, `jobRef`))"
                )
            }
        }

        /** v3 -> v4: TMDB metadata cache for the poster view. */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `media_meta` (" +
                        "`cacheKey` TEXT NOT NULL, `found` INTEGER NOT NULL, `title` TEXT, " +
                        "`year` INTEGER, `posterPath` TEXT, `backdropPath` TEXT, `overview` TEXT, " +
                        "`fetchedAt` INTEGER NOT NULL, PRIMARY KEY(`cacheKey`))"
                )
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE `downloads` ADD COLUMN `provider` TEXT NOT NULL DEFAULT 'REAL_DEBRID'"
                )
            }
        }
    }
}
