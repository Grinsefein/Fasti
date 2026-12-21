package com.lateinlabs.chronoself.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface CalendarDao {
  @Query(
    "SELECT * FROM calendars WHERE accountId = :accountId AND deletedAt IS NULL ORDER BY isDefault DESC, name ASC"
  )
  fun observeCalendars(accountId: String): Flow<List<CalendarEntity>>

  @Query("SELECT * FROM calendars WHERE deletedAt IS NULL ORDER BY isDefault DESC, name ASC")
  fun observeAllCalendarsAcrossAccounts(): Flow<List<CalendarEntity>>

  @Query("SELECT * FROM calendars WHERE accountId = :accountId AND deletedAt IS NULL")
  suspend fun getCalendarsSnapshot(accountId: String): List<CalendarEntity>

  @Query("SELECT * FROM calendars WHERE deletedAt IS NULL")
  suspend fun getAllCalendarsAcrossAccountsSnapshot(): List<CalendarEntity>

  @Query("SELECT * FROM calendars WHERE accountId = :accountId AND syncState != 'SYNCED'")
  suspend fun getPendingCalendars(accountId: String): List<CalendarEntity>

  @Query("SELECT COUNT(*) FROM calendars WHERE accountId = :accountId")
  suspend fun getCalendarCount(accountId: String): Int

  @Query(
    "SELECT * FROM calendars WHERE accountId = :accountId AND nativeCalendarId = :nativeId LIMIT 1"
  )
  suspend fun getCalendarByNativeId(accountId: String, nativeId: Long): CalendarEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertCalendar(calendar: CalendarEntity)

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertCalendars(calendars: List<CalendarEntity>)

  @Query("UPDATE calendars SET isVisible = :isVisible WHERE id = :calendarId")
  suspend fun setCalendarVisibility(calendarId: String, isVisible: Boolean)

  @Query("UPDATE calendars SET publicSlug = :slug, updatedAt = :updatedAt WHERE id = :calendarId")
  suspend fun updatePublicSlug(calendarId: String, slug: String?, updatedAt: Long)

  @Query("UPDATE calendars SET syncState = 'SYNCED' WHERE id IN (:ids)")
  suspend fun markCalendarsSynced(ids: List<String>)

  @Query("UPDATE calendars SET isDefault = 0, updatedAt = :updatedAt, syncState = 'PENDING_UPSERT' WHERE accountId = :accountId AND isDefault = 1")
  suspend fun clearDefaultCalendar(accountId: String, updatedAt: Long)

  @Query(
    "SELECT * FROM events WHERE accountId = :accountId AND deletedAt IS NULL ORDER BY startEpochMillis ASC"
  )
  fun observeAllEvents(accountId: String): Flow<List<EventEntity>>

  @Query("SELECT * FROM events WHERE deletedAt IS NULL ORDER BY startEpochMillis ASC")
  fun observeAllEventsAcrossAccounts(): Flow<List<EventEntity>>

  @Query("SELECT * FROM events WHERE accountId = :accountId AND deletedAt IS NULL")
  suspend fun getEventsSnapshot(accountId: String): List<EventEntity>

  @Query("SELECT * FROM events WHERE deletedAt IS NULL")
  suspend fun getAllEventsAcrossAccountsSnapshot(): List<EventEntity>

  @Query("SELECT * FROM events WHERE id = :id LIMIT 1")
  suspend fun getEventById(id: String): EventEntity?

  @Query("SELECT * FROM events WHERE masterId = :masterId AND deletedAt IS NULL")
  suspend fun getOverridesForMaster(masterId: String): List<EventEntity>

  @Query(
    "SELECT * FROM events WHERE accountId = :accountId AND nativeEventId = :nativeEventId LIMIT 1"
  )
  suspend fun getEventByNativeId(accountId: String, nativeEventId: Long): EventEntity?

  @Query("SELECT * FROM events WHERE accountId = :accountId AND syncState != 'SYNCED'")
  suspend fun getPendingEvents(accountId: String): List<EventEntity>

  @Query(
    "SELECT (SELECT COUNT(*) FROM events WHERE accountId = :accountId AND syncState != 'SYNCED') + (SELECT COUNT(*) FROM calendars WHERE accountId = :accountId AND syncState != 'SYNCED')"
  )
  fun observePendingCount(accountId: String): Flow<Int>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertEvent(event: EventEntity)

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertEvents(events: List<EventEntity>)

  @Query("UPDATE events SET syncState = 'SYNCED' WHERE id IN (:ids)")
  suspend fun markEventsSynced(ids: List<String>)

  @Query(
    "SELECT * FROM events WHERE accountId = :accountId AND deletedAt IS NOT NULL ORDER BY deletedAt DESC"
  )
  fun observeDeletedEvents(accountId: String): Flow<List<EventEntity>>

  @Query("SELECT * FROM events WHERE deletedAt IS NOT NULL ORDER BY deletedAt DESC")
  fun observeAllDeletedEventsAcrossAccounts(): Flow<List<EventEntity>>

  @Query("SELECT id FROM events WHERE accountId = :accountId AND deletedAt IS NOT NULL")
  suspend fun getDeletedEventIds(accountId: String): List<String>

  @Query(
    "UPDATE events SET deletedAt = NULL, updatedAt = :updatedAt, syncState = 'PENDING_UPSERT' WHERE id = :id"
  )
  suspend fun restoreEvent(id: String, updatedAt: Long)

  @Query("DELETE FROM events WHERE id = :id")
  suspend fun hardDeleteEvent(id: String)

  @Query("DELETE FROM events WHERE id IN (:ids)")
  suspend fun hardDeleteEvents(ids: List<String>)

  @Query("DELETE FROM events WHERE accountId = :accountId")
  suspend fun deleteEventsByAccount(accountId: String)

  @Query("DELETE FROM calendars WHERE accountId = :accountId")
  suspend fun deleteCalendarsByAccount(accountId: String)

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertPendingMutation(mutation: PendingMutationEntity)

  @Query("SELECT * FROM pending_mutations WHERE accountId = :accountId ORDER BY createdAt ASC")
  suspend fun getPendingMutations(accountId: String): List<PendingMutationEntity>

  @Query("DELETE FROM pending_mutations WHERE idempotencyKey = :key")
  suspend fun deletePendingMutation(key: String)
}
