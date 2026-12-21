package com.lateinlabs.chronoself.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
  entities = [CalendarEntity::class, EventEntity::class, PendingMutationEntity::class],
  version = 5,
  exportSchema = false,
)
abstract class ChronoDatabase : RoomDatabase() {
  abstract fun calendarDao(): CalendarDao

  companion object {
    @Volatile private var INSTANCE: ChronoDatabase? = null

    private val MIGRATION_1_2 =
      object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
          db.execSQL("ALTER TABLE calendars ADD COLUMN accountId TEXT NOT NULL DEFAULT 'local'")
          db.execSQL("ALTER TABLE calendars ADD COLUMN shareRole TEXT NOT NULL DEFAULT 'OWNER'")
          db.execSQL("ALTER TABLE calendars ADD COLUMN publicSlug TEXT")
          db.execSQL("ALTER TABLE calendars ADD COLUMN nativeCalendarId INTEGER")
          db.execSQL("ALTER TABLE events ADD COLUMN accountId TEXT NOT NULL DEFAULT 'local'")
          db.execSQL("ALTER TABLE events ADD COLUMN nativeEventId INTEGER")
        }
      }

    private val MIGRATION_2_3 =
      object : Migration(2, 3) {
        override fun migrate(db: SupportSQLiteDatabase) {
          db.execSQL("ALTER TABLE calendars ADD COLUMN detailLevel TEXT NOT NULL DEFAULT 'FULL'")
          db.execSQL("ALTER TABLE calendars ADD COLUMN permCreate INTEGER NOT NULL DEFAULT 1")
          db.execSQL("ALTER TABLE calendars ADD COLUMN permEdit INTEGER NOT NULL DEFAULT 1")
          db.execSQL("ALTER TABLE calendars ADD COLUMN permDelete INTEGER NOT NULL DEFAULT 1")
          db.execSQL("ALTER TABLE calendars ADD COLUMN permManageShares INTEGER NOT NULL DEFAULT 1")
          db.execSQL("ALTER TABLE calendars ADD COLUMN permExport INTEGER NOT NULL DEFAULT 1")
        }
      }

    private val MIGRATION_3_4 =
      object : Migration(3, 4) {
        override fun migrate(db: SupportSQLiteDatabase) {
          db.execSQL("ALTER TABLE events ADD COLUMN recurrenceInterval INTEGER NOT NULL DEFAULT 1")
          db.execSQL("ALTER TABLE events ADD COLUMN recurrenceDaysOfWeek TEXT NOT NULL DEFAULT ''")
          db.execSQL("ALTER TABLE events ADD COLUMN recurrenceUntilEpochMillis INTEGER")
          db.execSQL("ALTER TABLE events ADD COLUMN recurrenceCount INTEGER")
          db.execSQL("ALTER TABLE events ADD COLUMN exceptionDates TEXT NOT NULL DEFAULT ''")
          db.execSQL("ALTER TABLE events ADD COLUMN seriesParentId TEXT")
          db.execSQL("ALTER TABLE events ADD COLUMN timeZoneId TEXT NOT NULL DEFAULT ''")
        }
      }

    private val MIGRATION_4_5 =
      object : Migration(4, 5) {
        override fun migrate(db: SupportSQLiteDatabase) {
          db.execSQL("ALTER TABLE calendars ADD COLUMN tzid TEXT NOT NULL DEFAULT ''")
          db.execSQL("ALTER TABLE calendars ADD COLUMN kind TEXT NOT NULL DEFAULT 'primary'")
          db.execSQL("ALTER TABLE calendars ADD COLUMN sourceUrl TEXT")

          db.execSQL("ALTER TABLE events ADD COLUMN uid TEXT NOT NULL DEFAULT ''")
          db.execSQL("ALTER TABLE events ADD COLUMN masterId TEXT")
          db.execSQL("ALTER TABLE events ADD COLUMN recurrenceIdUtc INTEGER")
          db.execSQL("ALTER TABLE events ADD COLUMN seriesLinkId TEXT")
          db.execSQL("ALTER TABLE events ADD COLUMN meetingUrl TEXT NOT NULL DEFAULT ''")
          db.execSQL("ALTER TABLE events ADD COLUMN startDate TEXT")
          db.execSQL("ALTER TABLE events ADD COLUMN endDate TEXT")
          db.execSQL("ALTER TABLE events ADD COLUMN rrule TEXT NOT NULL DEFAULT ''")
          db.execSQL("ALTER TABLE events ADD COLUMN byMonthDay TEXT NOT NULL DEFAULT ''")
          db.execSQL("ALTER TABLE events ADD COLUMN bySetPos TEXT NOT NULL DEFAULT ''")
          db.execSQL("ALTER TABLE events ADD COLUMN untilUtc INTEGER")
          db.execSQL("ALTER TABLE events ADD COLUMN endTimeZoneId TEXT NOT NULL DEFAULT ''")
          db.execSQL("ALTER TABLE events ADD COLUMN status TEXT NOT NULL DEFAULT 'confirmed'")
          db.execSQL("ALTER TABLE events ADD COLUMN transparency TEXT NOT NULL DEFAULT 'opaque'")
          db.execSQL("ALTER TABLE events ADD COLUMN visibility TEXT NOT NULL DEFAULT 'default'")
          db.execSQL("ALTER TABLE events ADD COLUMN organizerEmail TEXT NOT NULL DEFAULT ''")
          db.execSQL("ALTER TABLE events ADD COLUMN sequence INTEGER NOT NULL DEFAULT 0")
          db.execSQL("ALTER TABLE events ADD COLUMN attendeesJson TEXT NOT NULL DEFAULT ''")
          db.execSQL("ALTER TABLE events ADD COLUMN alarmsJson TEXT NOT NULL DEFAULT ''")
          db.execSQL("ALTER TABLE events ADD COLUMN rsvpStatus TEXT NOT NULL DEFAULT ''")

          db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS pending_mutations (
              idempotencyKey TEXT NOT NULL PRIMARY KEY,
              accountId TEXT NOT NULL,
              action TEXT NOT NULL,
              payloadJson TEXT NOT NULL,
              createdAt INTEGER NOT NULL
            )
            """.trimIndent()
          )
        }
      }

    fun getInstance(context: Context): ChronoDatabase {
      return INSTANCE
        ?: synchronized(this) {
          INSTANCE
            ?: Room.databaseBuilder(
                context.applicationContext,
                ChronoDatabase::class.java,
                "chronoself.db",
              )
              .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
              .build()
              .also { INSTANCE = it }
        }
    }
  }
}
