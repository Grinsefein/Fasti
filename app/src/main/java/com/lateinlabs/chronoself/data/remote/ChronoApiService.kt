package com.lateinlabs.chronoself.data.remote

import com.lateinlabs.chronoself.data.model.SharePermissions
import com.lateinlabs.chronoself.data.model.ShareRole
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.ResponseBody
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.Url

@JsonClass(generateAdapter = true)
data class HealthResponse(
  val status: String,
  val service: String,
  val version: String,
  val serverTime: Long,
)

@JsonClass(generateAdapter = true)
data class AuthRequest(val email: String, val password: String, val name: String? = null)

@JsonClass(generateAdapter = true)
data class UserDto(val id: String, val email: String? = null, val name: String = "", val username: String? = null, val role: String = "user")

@JsonClass(generateAdapter = true)
data class AuthResponse(val token: String, val user: UserDto)

@JsonClass(generateAdapter = true)
data class CalendarDto(
  val id: String,
  val name: String,
  val colorKey: String,
  val isDefault: Boolean,
  val tzid: String = "",
  val kind: String = "primary",
  val sourceUrl: String? = null,
  val shareRole: String = "OWNER",
  val sharePermissions: SharePermissions? = null,
  val publicSlug: String? = null,
  val updatedAt: Long,
  val deletedAt: Long? = null,
)

@JsonClass(generateAdapter = true)
data class EventDto(
  val id: String,
  val calendarId: String,
  val uid: String = "",
  val masterId: String? = null,
  val recurrenceId: Long? = null,
  val seriesLinkId: String? = null,
  val title: String,
  val description: String = "",
  val location: String = "",
  val meetingUrl: String = "",
  val eventType: String = "EVENT",
  val startEpochMillis: Long,
  val endEpochMillis: Long,
  val startDate: String? = null,
  val endDate: String? = null,
  val isAllDay: Boolean = false,
  val colorKey: String = "peacock",
  val recurrenceRule: String = "NONE",
  val rrule: String = "",
  val recurrenceInterval: Int = 1,
  val recurrenceDaysOfWeek: String = "",
  val byMonthDay: String = "",
  val recurrenceUntilEpochMillis: Long? = null,
  val untilUtc: Long? = null,
  val recurrenceCount: Int? = null,
  val exceptionDates: String = "",
  val seriesParentId: String? = null,
  val timeZoneId: String = "",
  val endTimeZoneId: String = "",
  val status: String = "confirmed",
  val transparency: String = "opaque",
  val visibility: String = "default",
  val organizerEmail: String = "",
  val sequence: Int = 0,
  val reminderMinutes: Int = 15,
  val isStarred: Boolean = false,
  val isCompleted: Boolean = false,
  val attachmentUri: String? = null,
  val updatedAt: Long,
  val deletedAt: Long? = null,
)

@JsonClass(generateAdapter = true)
data class SyncRequest(
  val since: Long,
  val calendars: List<CalendarDto>,
  val events: List<EventDto>,
)

@JsonClass(generateAdapter = true)
data class SyncResponse(
  val serverTime: Long,
  val calendars: List<CalendarDto>,
  val events: List<EventDto>,
)

@JsonClass(generateAdapter = true)
data class RsvpRequest(val partstat: String, val comment: String = "")

@JsonClass(generateAdapter = true)
data class RsvpResponse(val partstat: String = "", val updated: Boolean = false)

@JsonClass(generateAdapter = true)
data class FreeBusyRequest(val users: List<String>, val from: Long, val to: Long)

@JsonClass(generateAdapter = true)
data class BusyIntervalDto(val startUtc: Long, val endUtc: Long)

@JsonClass(generateAdapter = true)
data class FreeBusyCalendarDto(val busy: List<BusyIntervalDto> = emptyList())

@JsonClass(generateAdapter = true)
data class FreeBusyResponse(
  val fromUtc: Long = 0L,
  val toUtc: Long = 0L,
  val calendars: Map<String, FreeBusyCalendarDto> = emptyMap(),
)

@JsonClass(generateAdapter = true)
data class SuggestSlotDto(val startUtc: Long, val endUtc: Long)

@JsonClass(generateAdapter = true)
data class SuggestResponse(
  val durationMinutes: Int = 30,
  val slots: List<SuggestSlotDto> = emptyList(),
)

@JsonClass(generateAdapter = true)
data class ShareEntryDto(
  val id: String,
  val email: String,
  val role: String,
  val permissions: SharePermissions? = null,
  val createdAt: Long,
) {
  fun resolvedPermissions(): SharePermissions =
    permissions
      ?: SharePermissions.forRole(
        ShareRole.entries.firstOrNull { it.name == role } ?: ShareRole.VIEW
      )
}

@JsonClass(generateAdapter = true)
data class ShareLinkDto(
  val id: String,
  val calendarId: String = "",
  val label: String,
  val slug: String,
  val detailLevel: String = "FULL",
  val allowIcs: Boolean = true,
  val allowCreate: Boolean = false,
  val allowEdit: Boolean = false,
  val allowDelete: Boolean = false,
  val isActive: Boolean = true,
  val expiresAt: Long? = null,
  val createdAt: Long = 0L,
  val updatedAt: Long = 0L,
) {
  val isFreeBusyOnly: Boolean
    get() = detailLevel == "FREE_BUSY"

  fun permissionSummary(): String =
    buildList {
        add(if (isFreeBusyOnly) "Free/Busy only" else "Full details")
        if (allowCreate) add("Add")
        if (allowEdit) add("Edit")
        if (allowDelete) add("Delete")
        if (!allowCreate && !allowEdit && !allowDelete && !isFreeBusyOnly) add("Read-only")
        if (allowIcs) add(".ics")
      }
      .joinToString(" • ")
}

@JsonClass(generateAdapter = true)
data class ShareListResponse(
  val publicSlug: String? = null,
  val shares: List<ShareEntryDto> = emptyList(),
  val links: List<ShareLinkDto> = emptyList(),
)

@JsonClass(generateAdapter = true)
data class ShareCreateRequest(
  val email: String,
  val role: String,
  val permissions: SharePermissions? = null,
)

@JsonClass(generateAdapter = true)
data class ShareUpdateRequest(
  val role: String? = null,
  val permissions: SharePermissions? = null,
)

@JsonClass(generateAdapter = true)
data class CreateShareLinkRequest(
  val label: String,
  val detailLevel: String = "FULL",
  val allowIcs: Boolean = true,
  val allowCreate: Boolean = false,
  val allowEdit: Boolean = false,
  val allowDelete: Boolean = false,
  val expiresInDays: Int? = null,
)

@JsonClass(generateAdapter = true)
data class UpdateShareLinkRequest(
  val label: String? = null,
  val detailLevel: String? = null,
  val allowIcs: Boolean? = null,
  val allowCreate: Boolean? = null,
  val allowEdit: Boolean? = null,
  val allowDelete: Boolean? = null,
  val isActive: Boolean? = null,
  val expiresInDays: Int? = null,
  val clearExpiry: Boolean? = null,
)

@JsonClass(generateAdapter = true)
data class PublicLinkRequest(val enabled: Boolean, val regenerate: Boolean = false)

@JsonClass(generateAdapter = true)
data class PublicLinkResponse(val publicSlug: String? = null)

@JsonClass(generateAdapter = true)
data class PurgeEventsRequest(val ids: List<String>)

@JsonClass(generateAdapter = true)
data class PurgeEventsResponse(val purged: Int = 0)

interface ChronoApiService {
  @GET suspend fun checkHealth(@Url url: String): HealthResponse

  @POST suspend fun register(@Url url: String, @Body body: AuthRequest): AuthResponse

  @POST suspend fun login(@Url url: String, @Body body: AuthRequest): AuthResponse

  @POST
  suspend fun sync(
    @Url url: String,
    @Header("Authorization") bearerToken: String,
    @Body body: SyncRequest,
  ): SyncResponse

  @POST
  suspend fun submitRsvp(
    @Url url: String,
    @Header("Authorization") bearerToken: String,
    @Body body: RsvpRequest,
  ): RsvpResponse

  @POST
  suspend fun freeBusy(
    @Url url: String,
    @Header("Authorization") bearerToken: String,
    @Body body: FreeBusyRequest,
  ): FreeBusyResponse

  @GET
  suspend fun suggestSlots(
    @Url url: String,
    @Header("Authorization") bearerToken: String,
  ): SuggestResponse

  @GET
  suspend fun fetchInviteIcs(
    @Url url: String,
    @Header("Authorization") bearerToken: String,
  ): ResponseBody

  @PATCH
  suspend fun patchBlueprintEvent(
    @Url url: String,
    @Header("Authorization") bearerToken: String,
    @Body body: Map<String, Any?>,
  ): ResponseBody

  @DELETE
  suspend fun deleteBlueprintEvent(
    @Url url: String,
    @Header("Authorization") bearerToken: String,
  ): ResponseBody

  @GET
  suspend fun getShares(
    @Url url: String,
    @Header("Authorization") bearerToken: String,
  ): ShareListResponse

  @POST
  suspend fun addShare(
    @Url url: String,
    @Header("Authorization") bearerToken: String,
    @Body body: ShareCreateRequest,
  ): ShareListResponse

  @PATCH
  suspend fun updateShare(
    @Url url: String,
    @Header("Authorization") bearerToken: String,
    @Body body: ShareUpdateRequest,
  ): ShareListResponse

  @DELETE
  suspend fun deleteShare(
    @Url url: String,
    @Header("Authorization") bearerToken: String,
  ): ShareListResponse

  @POST
  suspend fun togglePublicLink(
    @Url url: String,
    @Header("Authorization") bearerToken: String,
    @Body body: PublicLinkRequest,
  ): PublicLinkResponse

  @POST
  suspend fun createShareLink(
    @Url url: String,
    @Header("Authorization") bearerToken: String,
    @Body body: CreateShareLinkRequest,
  ): ShareListResponse

  @PATCH
  suspend fun updateShareLink(
    @Url url: String,
    @Header("Authorization") bearerToken: String,
    @Body body: UpdateShareLinkRequest,
  ): ShareListResponse

  @POST
  suspend fun regenerateShareLink(
    @Url url: String,
    @Header("Authorization") bearerToken: String,
  ): ShareListResponse

  @DELETE
  suspend fun deleteShareLink(
    @Url url: String,
    @Header("Authorization") bearerToken: String,
  ): ShareListResponse

  @POST
  suspend fun purgeEvents(
    @Url url: String,
    @Header("Authorization") bearerToken: String,
    @Body body: PurgeEventsRequest,
  ): PurgeEventsResponse

  companion object {
    fun create(): ChronoApiService {
      val logger = HttpLoggingInterceptor().apply { level = HttpLoggingInterceptor.Level.BASIC }
      val client =
        OkHttpClient.Builder()
          .connectTimeout(10, TimeUnit.SECONDS)
          .readTimeout(15, TimeUnit.SECONDS)
          .writeTimeout(15, TimeUnit.SECONDS)
          .addInterceptor(logger)
          .build()

      val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()

      return Retrofit.Builder()
        .baseUrl("https://localhost/")
        .client(client)
        .addConverterFactory(MoshiConverterFactory.create(moshi))
        .build()
        .create(ChronoApiService::class.java)
    }
  }
}
