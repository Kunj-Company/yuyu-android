package com.twilighty.yuyu.core.network.api

import com.twilighty.yuyu.core.network.model.AddGuestRequest
import com.twilighty.yuyu.core.network.model.AckPushMessagesRequest
import com.twilighty.yuyu.core.network.model.AddWalkInRequest
import com.twilighty.yuyu.core.network.model.AgendaDto
import com.twilighty.yuyu.core.network.model.ApiEnvelope
import com.twilighty.yuyu.core.network.model.AuthConfigDto
import com.twilighty.yuyu.core.network.model.BroadcastContentRequest
import com.twilighty.yuyu.core.network.model.BroadcastCountRequest
import com.twilighty.yuyu.core.network.model.BroadcastMetaDto
import com.twilighty.yuyu.core.network.model.BroadcastPreviewDto
import com.twilighty.yuyu.core.network.model.BroadcastTestResultDto
import com.twilighty.yuyu.core.network.model.CheckInListsDto
import com.twilighty.yuyu.core.network.model.CheckInPreviewDto
import com.twilighty.yuyu.core.network.model.CheckInPreviewRequest
import com.twilighty.yuyu.core.network.model.CheckInRequest
import com.twilighty.yuyu.core.network.model.CheckInResultDto
import com.twilighty.yuyu.core.network.model.CheckInStatsDto
import com.twilighty.yuyu.core.network.model.CountDto
import com.twilighty.yuyu.core.network.model.EventPageDto
import com.twilighty.yuyu.core.network.model.FeedbackFormDto
import com.twilighty.yuyu.core.network.model.FeedbackStateDto
import com.twilighty.yuyu.core.network.model.FollowResultDto
import com.twilighty.yuyu.core.network.model.FollowingDto
import com.twilighty.yuyu.core.network.model.GoogleLoginRequest
import com.twilighty.yuyu.core.network.model.GuestDetailDto
import com.twilighty.yuyu.core.network.model.GuestDto
import com.twilighty.yuyu.core.network.model.GuestPageDto
import com.twilighty.yuyu.core.network.model.JudgeNextDto
import com.twilighty.yuyu.core.network.model.JudgeScoresSavedDto
import com.twilighty.yuyu.core.network.model.JudgeSubmissionDetailDto
import com.twilighty.yuyu.core.network.model.JudgeSubmissionPageDto
import com.twilighty.yuyu.core.network.model.JudgingCriteriaDto
import com.twilighty.yuyu.core.network.model.ListCheckInResultDto
import com.twilighty.yuyu.core.network.model.ListLookupDto
import com.twilighty.yuyu.core.network.model.ListRosterDto
import com.twilighty.yuyu.core.network.model.LoginRequest
import com.twilighty.yuyu.core.network.model.LookupRowsDto
import com.twilighty.yuyu.core.network.model.MeDto
import com.twilighty.yuyu.core.network.model.MyTeamResultDto
import com.twilighty.yuyu.core.network.model.OpenStateRequest
import com.twilighty.yuyu.core.network.model.OrgEventDetailResponseDto
import com.twilighty.yuyu.core.network.model.OrgEventsDto
import com.twilighty.yuyu.core.network.model.OrgScheduleDto
import com.twilighty.yuyu.core.network.model.OrganiserTeamDto
import com.twilighty.yuyu.core.network.model.PublicEventResponseDto
import com.twilighty.yuyu.core.network.model.PushDeviceResultDto
import com.twilighty.yuyu.core.network.model.PushDevicesDto
import com.twilighty.yuyu.core.network.model.PushMessagesDto
import com.twilighty.yuyu.core.network.model.RefreshRequest
import com.twilighty.yuyu.core.network.model.RegisterPushDeviceRequest
import com.twilighty.yuyu.core.network.model.RegistrationStateDto
import com.twilighty.yuyu.core.network.model.RegistrationsDto
import com.twilighty.yuyu.core.network.model.RestoreGuestRequest
import com.twilighty.yuyu.core.network.model.RosterDto
import com.twilighty.yuyu.core.network.model.RsvpIdRequest
import com.twilighty.yuyu.core.network.model.RsvpRequest
import com.twilighty.yuyu.core.network.model.RsvpResultDto
import com.twilighty.yuyu.core.network.model.SaveJudgeScoresRequest
import com.twilighty.yuyu.core.network.model.SendBroadcastRequest
import com.twilighty.yuyu.core.network.model.SendBroadcastResultDto
import com.twilighty.yuyu.core.network.model.SessionDelayRequest
import com.twilighty.yuyu.core.network.model.SessionDto
import com.twilighty.yuyu.core.network.model.ShortLinkDto
import com.twilighty.yuyu.core.network.model.SubmitJudgeReviewRequest
import com.twilighty.yuyu.core.network.model.SyncCheckInsRequest
import com.twilighty.yuyu.core.network.model.SyncCheckInsResultDto
import com.twilighty.yuyu.core.network.model.TeamPageDto
import com.twilighty.yuyu.core.network.model.UndoIdDto
import com.twilighty.yuyu.core.network.model.UpdateMeRequest
import com.twilighty.yuyu.core.network.model.UpdatePushCategoriesRequest
import com.twilighty.yuyu.core.network.model.UserDto
import com.twilighty.yuyu.core.network.model.WalkInAddedDto
import com.twilighty.yuyu.core.network.model.WalkInFormDto
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.OPTIONS
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Query

/**
 * `/api/mobile/v1` — the whole user-authenticated mobile contract
 * (docs/MOBILE_API.md). Paths are relative; the server is chosen at runtime by
 * [com.twilighty.yuyu.core.network.interceptor.BaseUrlInterceptor]. The bearer
 * is attached by [com.twilighty.yuyu.core.network.interceptor.AuthInterceptor]
 * and refreshed once on 401 by [com.twilighty.yuyu.core.network.auth.TokenAuthenticator].
 *
 * Non-2xx responses surface as `retrofit2.HttpException`; always call through
 * [com.twilighty.yuyu.core.network.error.apiCall] to get a typed result.
 * Endpoints whose success `data` is `null` return `ApiEnvelope<JsonElement>`.
 *
 * Pinned to contract 1.10.0 (server commit 82fb52d5). Routes marked "since
 * 1.7.0" and later answer a plain 404 NOT_FOUND on older servers, the same
 * body as an unknown id: check the feature with
 * [com.twilighty.yuyu.core.network.capability.ServerCapabilities] before
 * showing it.
 */
interface YuyuMobileApi {

    // ---- Sessions -------------------------------------------------------------------------

    /**
     * [deviceToken] is the `deviceToken` kept for this account, or null. It goes in a
     * header, which servers that don't support it ignore.
     */
    @POST("$PREFIX/auth/login")
    suspend fun login(
        @Body body: LoginRequest,
        @Header(DEVICE_TOKEN_HEADER) deviceToken: String? = null,
    ): ApiEnvelope<SessionDto>

    @POST("$PREFIX/auth/google")
    suspend fun loginWithGoogle(@Body body: GoogleLoginRequest): ApiEnvelope<SessionDto>

    /** Normally only called by [com.twilighty.yuyu.core.network.auth.TokenRefresher]; exposed for completeness. */
    @POST("$PREFIX/auth/refresh")
    suspend fun refresh(@Body body: RefreshRequest): ApiEnvelope<SessionDto>

    @POST("$PREFIX/auth/logout")
    suspend fun logout(@Body body: JsonObject = EMPTY_BODY): ApiEnvelope<JsonElement>

    @POST("$PREFIX/auth/logout-all")
    suspend fun logoutAll(@Body body: JsonObject = EMPTY_BODY): ApiEnvelope<JsonElement>

    @GET("$PREFIX/auth/config")
    suspend fun authConfig(): ApiEnvelope<AuthConfigDto>

    // ---- Me -------------------------------------------------------------------------------

    @GET("$PREFIX/me")
    suspend fun me(): ApiEnvelope<MeDto>

    @PATCH("$PREFIX/me")
    suspend fun updateMe(@Body body: UpdateMeRequest): ApiEnvelope<UserDto>

    @GET("$PREFIX/me/registrations")
    suspend fun myRegistrations(): ApiEnvelope<RegistrationsDto>

    @POST("$PREFIX/me/registrations/{rsvpId}/cancel")
    suspend fun cancelRegistration(
        @Path("rsvpId") rsvpId: String,
        @Body body: JsonObject = EMPTY_BODY,
    ): ApiEnvelope<JsonElement>

    /** The caller's own team on a team event, or `{ team: null }` for a solo registration. */
    @GET("$PREFIX/me/registrations/{rsvpId}/team")
    suspend fun myRegistrationTeam(@Path("rsvpId") rsvpId: String): ApiEnvelope<MyTeamResultDto>

    // ---- Me: personal agenda (since 1.8.0, MobileFeature.AGENDA) ---------------------------

    @GET("$PREFIX/me/registrations/{rsvpId}/agenda")
    suspend fun agenda(@Path("rsvpId") rsvpId: String): ApiEnvelope<AgendaDto>

    /** Stars a `PublicEvent.schedule` session; idempotent. CONFLICT when the event isn't live or agendas are off. */
    @PUT("$PREFIX/me/registrations/{rsvpId}/agenda/{sessionId}")
    suspend fun starAgendaSession(
        @Path("rsvpId") rsvpId: String,
        @Path("sessionId") sessionId: String,
        @Body body: JsonObject = EMPTY_BODY,
    ): ApiEnvelope<AgendaDto>

    /** Idempotent; also works on an event that is no longer live. */
    @DELETE("$PREFIX/me/registrations/{rsvpId}/agenda/{sessionId}")
    suspend fun unstarAgendaSession(
        @Path("rsvpId") rsvpId: String,
        @Path("sessionId") sessionId: String,
    ): ApiEnvelope<AgendaDto>

    // ---- Me: following organisations (with 1.10.0, MobileFeature.FOLLOWING) ----------------

    @GET("$PREFIX/me/following")
    suspend fun following(): ApiEnvelope<FollowingDto>

    /** Idempotent. `following` at once for a verified account, else `confirmation_sent`. */
    @PUT("$PREFIX/me/following/{orgSlug}")
    suspend fun follow(
        @Path("orgSlug") orgSlug: String,
        @Body body: JsonObject = EMPTY_BODY,
    ): ApiEnvelope<FollowResultDto>

    /** Idempotent; `data` is null. */
    @DELETE("$PREFIX/me/following/{orgSlug}")
    suspend fun unfollow(@Path("orgSlug") orgSlug: String): ApiEnvelope<JsonElement>

    // ---- Me: push devices (since 1.10.0, MobileFeature.PUSH_DEVICES) -----------------------

    @GET("$PREFIX/me/push-devices")
    suspend fun pushDevices(): ApiEnvelope<PushDevicesDto>

    /**
     * Registers this phone as a pull device bound to this session (provisional 1.11.0: no
     * token). One per session; registering again returns the same device. CONFLICT when the
     * server's Android channel is off (check `available.android` first).
     */
    @POST("$PREFIX/me/push-devices")
    suspend fun registerPushDevice(@Body body: RegisterPushDeviceRequest): ApiEnvelope<PushDeviceResultDto>

    /** Any of the caller's own devices, browsers included; anyone else's is NOT_FOUND. */
    @PATCH("$PREFIX/me/push-devices/{deviceId}")
    suspend fun updatePushDevice(
        @Path("deviceId") deviceId: String,
        @Body body: UpdatePushCategoriesRequest,
    ): ApiEnvelope<PushDeviceResultDto>

    /** `data` is null. NOT_FOUND when already gone or never the caller's: treat both as removed. */
    @DELETE("$PREFIX/me/push-devices/{deviceId}")
    suspend fun deletePushDevice(@Path("deviceId") deviceId: String): ApiEnvelope<JsonElement>

    // ---- Me: pulled notifications (PROVISIONAL 1.11.0, MobileFeature.PULL_NOTIFICATIONS) ---

    /** Queued, unexpired, unacknowledged messages for this phone, oldest first (at most about 50). */
    @GET("$PREFIX/me/push-devices/{deviceId}/messages")
    suspend fun pushMessages(@Path("deviceId") deviceId: String): ApiEnvelope<PushMessagesDto>

    /** `data` is null. Unacknowledged messages come back on the next fetch until they expire. */
    @POST("$PREFIX/me/push-devices/{deviceId}/messages/ack")
    suspend fun ackPushMessages(
        @Path("deviceId") deviceId: String,
        @Body body: AckPushMessagesRequest,
    ): ApiEnvelope<JsonElement>

    // ---- Public ---------------------------------------------------------------------------

    @GET("$PREFIX/public/discover")
    suspend fun discover(
        @Query("cursor") cursor: String? = null,
        @Query("limit") limit: Int? = null,
    ): ApiEnvelope<EventPageDto>

    @GET("$PREFIX/public/search")
    suspend fun search(@Query("q") query: String): ApiEnvelope<EventPageDto>

    @GET("$PREFIX/public/short/{code}")
    suspend fun resolveShortLink(@Path("code") code: String): ApiEnvelope<ShortLinkDto>

    @GET("$PREFIX/public/events/{orgSlug}/{eventSlug}")
    suspend fun publicEvent(
        @Path("orgSlug") orgSlug: String,
        @Path("eventSlug") eventSlug: String,
    ): ApiEnvelope<PublicEventResponseDto>

    @POST("$PREFIX/rsvp")
    suspend fun rsvp(@Body body: RsvpRequest): ApiEnvelope<RsvpResultDto>

    @GET("$PREFIX/public/events/{orgSlug}/{eventSlug}/feedback")
    suspend fun feedbackForm(
        @Path("orgSlug") orgSlug: String,
        @Path("eventSlug") eventSlug: String,
    ): ApiEnvelope<FeedbackFormDto>

    // ---- Organiser: events ----------------------------------------------------------------

    /** [filter]: upcoming | past | all (see OrgEventsFilter). */
    @GET("$PREFIX/orgs/{orgSlug}/events")
    suspend fun orgEvents(
        @Path("orgSlug") orgSlug: String,
        @Query("filter") filter: String? = null,
    ): ApiEnvelope<OrgEventsDto>

    @GET("$PREFIX/orgs/{orgSlug}/events/{eventId}")
    suspend fun orgEvent(
        @Path("orgSlug") orgSlug: String,
        @Path("eventId") eventId: String,
    ): ApiEnvelope<OrgEventDetailResponseDto>

    // ---- Organiser: guests ----------------------------------------------------------------

    @GET("$PREFIX/orgs/{orgSlug}/events/{eventId}/guests")
    suspend fun guests(
        @Path("orgSlug") orgSlug: String,
        @Path("eventId") eventId: String,
        @Query("status") status: String? = null,
        @Query("checkedIn") checkedIn: String? = null,
        @Query("q") query: String? = null,
        @Query("cursor") cursor: String? = null,
        @Query("limit") limit: Int? = null,
    ): ApiEnvelope<GuestPageDto>

    @GET("$PREFIX/orgs/{orgSlug}/events/{eventId}/guests/{rsvpId}")
    suspend fun guest(
        @Path("orgSlug") orgSlug: String,
        @Path("eventId") eventId: String,
        @Path("rsvpId") rsvpId: String,
    ): ApiEnvelope<GuestDetailDto>

    @POST("$PREFIX/orgs/{orgSlug}/events/{eventId}/guests/{rsvpId}/approve")
    suspend fun approveGuest(
        @Path("orgSlug") orgSlug: String,
        @Path("eventId") eventId: String,
        @Path("rsvpId") rsvpId: String,
        @Body body: JsonObject = EMPTY_BODY,
    ): ApiEnvelope<GuestDto>

    @POST("$PREFIX/orgs/{orgSlug}/events/{eventId}/guests/{rsvpId}/reject")
    suspend fun rejectGuest(
        @Path("orgSlug") orgSlug: String,
        @Path("eventId") eventId: String,
        @Path("rsvpId") rsvpId: String,
        @Body body: JsonObject = EMPTY_BODY,
    ): ApiEnvelope<GuestDto>

    @POST("$PREFIX/orgs/{orgSlug}/events/{eventId}/guests/{rsvpId}/promote")
    suspend fun promoteGuest(
        @Path("orgSlug") orgSlug: String,
        @Path("eventId") eventId: String,
        @Path("rsvpId") rsvpId: String,
        @Body body: JsonObject = EMPTY_BODY,
    ): ApiEnvelope<GuestDto>

    /** Reverses a decline (REJECTED guests only): confirmed when there is room, otherwise waitlisted. TEAM_MEMBER for a team's guest. */
    @POST("$PREFIX/orgs/{orgSlug}/events/{eventId}/guests/{rsvpId}/reaccept")
    suspend fun reacceptGuest(
        @Path("orgSlug") orgSlug: String,
        @Path("eventId") eventId: String,
        @Path("rsvpId") rsvpId: String,
        @Body body: JsonObject = EMPTY_BODY,
    ): ApiEnvelope<GuestDto>

    /** 201 Created. */
    @POST("$PREFIX/orgs/{orgSlug}/events/{eventId}/guests")
    suspend fun addGuest(
        @Path("orgSlug") orgSlug: String,
        @Path("eventId") eventId: String,
        @Body body: AddGuestRequest,
    ): ApiEnvelope<GuestDto>

    @DELETE("$PREFIX/orgs/{orgSlug}/events/{eventId}/guests/{rsvpId}")
    suspend fun deleteGuest(
        @Path("orgSlug") orgSlug: String,
        @Path("eventId") eventId: String,
        @Path("rsvpId") rsvpId: String,
    ): ApiEnvelope<UndoIdDto>

    @POST("$PREFIX/orgs/{orgSlug}/events/{eventId}/guests/restore")
    suspend fun restoreGuest(
        @Path("orgSlug") orgSlug: String,
        @Path("eventId") eventId: String,
        @Body body: RestoreGuestRequest,
    ): ApiEnvelope<JsonElement>

    // ---- Organiser: teams (TEAM events; manageRegistrations, else FORBIDDEN) ---------------

    /** [status]: see TeamStatusFilter. [limit] 1–100 (server default 50). */
    @GET("$PREFIX/orgs/{orgSlug}/events/{eventId}/teams")
    suspend fun teams(
        @Path("orgSlug") orgSlug: String,
        @Path("eventId") eventId: String,
        @Query("status") status: String? = null,
        @Query("q") query: String? = null,
        @Query("cursor") cursor: String? = null,
        @Query("limit") limit: Int? = null,
    ): ApiEnvelope<TeamPageDto>

    /** Confirms every member together. TEAM_INCOMPLETE below the minimum size, CAPACITY_FULL with no free place. */
    @POST("$PREFIX/orgs/{orgSlug}/events/{eventId}/teams/{teamId}/approve")
    suspend fun approveTeam(
        @Path("orgSlug") orgSlug: String,
        @Path("eventId") eventId: String,
        @Path("teamId") teamId: String,
        @Body body: JsonObject = EMPTY_BODY,
    ): ApiEnvelope<OrganiserTeamDto>

    @POST("$PREFIX/orgs/{orgSlug}/events/{eventId}/teams/{teamId}/reject")
    suspend fun rejectTeam(
        @Path("orgSlug") orgSlug: String,
        @Path("eventId") eventId: String,
        @Path("teamId") teamId: String,
        @Body body: JsonObject = EMPTY_BODY,
    ): ApiEnvelope<OrganiserTeamDto>

    /** Off the waitlist. CAPACITY_FULL with no free place. */
    @POST("$PREFIX/orgs/{orgSlug}/events/{eventId}/teams/{teamId}/promote")
    suspend fun promoteTeam(
        @Path("orgSlug") orgSlug: String,
        @Path("eventId") eventId: String,
        @Path("teamId") teamId: String,
        @Body body: JsonObject = EMPTY_BODY,
    ): ApiEnvelope<OrganiserTeamDto>

    // ---- Organiser: check-in --------------------------------------------------------------

    /** Body: exactly one of `rawInput` / `rsvpId`. */
    @POST("$PREFIX/orgs/{orgSlug}/events/{eventId}/check-in/preview")
    suspend fun checkInPreview(
        @Path("orgSlug") orgSlug: String,
        @Path("eventId") eventId: String,
        @Body body: CheckInPreviewRequest,
    ): ApiEnvelope<CheckInPreviewDto>

    /** NEEDS_FORCE (409) when a status override is possible: retry with `force = true`. */
    @POST("$PREFIX/orgs/{orgSlug}/events/{eventId}/check-in")
    suspend fun checkIn(
        @Path("orgSlug") orgSlug: String,
        @Path("eventId") eventId: String,
        @Body body: CheckInRequest,
    ): ApiEnvelope<CheckInResultDto>

    @POST("$PREFIX/orgs/{orgSlug}/events/{eventId}/check-in/undo")
    suspend fun undoCheckIn(
        @Path("orgSlug") orgSlug: String,
        @Path("eventId") eventId: String,
        @Body body: RsvpIdRequest,
    ): ApiEnvelope<JsonElement>

    /** [query] must be at least 2 characters. */
    @GET("$PREFIX/orgs/{orgSlug}/events/{eventId}/check-in/lookup")
    suspend fun checkInLookup(
        @Path("orgSlug") orgSlug: String,
        @Path("eventId") eventId: String,
        @Query("q") query: String,
    ): ApiEnvelope<LookupRowsDto>

    @GET("$PREFIX/orgs/{orgSlug}/events/{eventId}/check-in/stats")
    suspend fun checkInStats(
        @Path("orgSlug") orgSlug: String,
        @Path("eventId") eventId: String,
    ): ApiEnvelope<CheckInStatsDto>

    @GET("$PREFIX/orgs/{orgSlug}/events/{eventId}/check-in/roster")
    suspend fun checkInRoster(
        @Path("orgSlug") orgSlug: String,
        @Path("eventId") eventId: String,
    ): ApiEnvelope<RosterDto>

    @POST("$PREFIX/orgs/{orgSlug}/events/{eventId}/check-in/sync")
    suspend fun syncCheckIns(
        @Path("orgSlug") orgSlug: String,
        @Path("eventId") eventId: String,
        @Body body: SyncCheckInsRequest,
    ): ApiEnvelope<SyncCheckInsResultDto>

    // ---- Organiser: add walk-in (since 1.7.0, MobileFeature.WALK_INS) ---------------------

    @GET("$PREFIX/orgs/{orgSlug}/events/{eventId}/check-in/walk-ins")
    suspend fun walkInForm(
        @Path("orgSlug") orgSlug: String,
        @Path("eventId") eventId: String,
    ): ApiEnvelope<WalkInFormDto>

    /** 201 Created. CAPACITY_FULL when full: retry with `overrideCapacity` only when `canOverride`. */
    @POST("$PREFIX/orgs/{orgSlug}/events/{eventId}/check-in/walk-ins")
    suspend fun addWalkIn(
        @Path("orgSlug") orgSlug: String,
        @Path("eventId") eventId: String,
        @Body body: AddWalkInRequest,
    ): ApiEnvelope<WalkInAddedDto>

    // ---- Organiser: check-in lists and rooms (since 1.9.0, MobileFeature.CHECK_IN_LISTS) --

    @GET("$PREFIX/orgs/{orgSlug}/events/{eventId}/check-in/lists")
    suspend fun checkInLists(
        @Path("orgSlug") orgSlug: String,
        @Path("eventId") eventId: String,
    ): ApiEnvelope<CheckInListsDto>

    /**
     * Body: exactly one of `rawInput` / `rsvpId`. NEEDS_FORCE for the waitlist (retry with
     * `force = true`); CONFLICT when not eligible or the list is archived; NOT_REGISTERED.
     */
    @POST("$PREFIX/orgs/{orgSlug}/events/{eventId}/check-in/lists/{listId}")
    suspend fun checkInToList(
        @Path("orgSlug") orgSlug: String,
        @Path("eventId") eventId: String,
        @Path("listId") listId: String,
        @Body body: CheckInRequest,
    ): ApiEnvelope<ListCheckInResultDto>

    /** `data` is null. CONFLICT when the guest isn't in the list or it is archived. */
    @POST("$PREFIX/orgs/{orgSlug}/events/{eventId}/check-in/lists/{listId}/undo")
    suspend fun undoListCheckIn(
        @Path("orgSlug") orgSlug: String,
        @Path("eventId") eventId: String,
        @Path("listId") listId: String,
        @Body body: RsvpIdRequest,
    ): ApiEnvelope<JsonElement>

    /** [query]: 2–200 characters; at most 12 rows. */
    @GET("$PREFIX/orgs/{orgSlug}/events/{eventId}/check-in/lists/{listId}/lookup")
    suspend fun listLookup(
        @Path("orgSlug") orgSlug: String,
        @Path("eventId") eventId: String,
        @Path("listId") listId: String,
        @Query("q") query: String,
    ): ApiEnvelope<ListLookupDto>

    /** [filter]: see ListGuestFilter. [query] up to 100 characters. 100 a page. */
    @GET("$PREFIX/orgs/{orgSlug}/events/{eventId}/check-in/lists/{listId}/guests")
    suspend fun listGuests(
        @Path("orgSlug") orgSlug: String,
        @Path("eventId") eventId: String,
        @Path("listId") listId: String,
        @Query("filter") filter: String? = null,
        @Query("q") query: String? = null,
        @Query("cursor") cursor: String? = null,
    ): ApiEnvelope<ListRosterDto>

    /**
     * Room mode: the server picks the session open in room [trackId] now, on every request.
     * NO_SESSION (409) when nothing is open there; otherwise the same answers as a list.
     * Undo with the result's `listId`.
     */
    @POST("$PREFIX/orgs/{orgSlug}/events/{eventId}/check-in/rooms/{trackId}")
    suspend fun checkInToRoom(
        @Path("orgSlug") orgSlug: String,
        @Path("eventId") eventId: String,
        @Path("trackId") trackId: String,
        @Body body: CheckInRequest,
    ): ApiEnvelope<ListCheckInResultDto>

    // ---- Organiser: emails ----------------------------------------------------------------

    @GET("$PREFIX/orgs/{orgSlug}/events/{eventId}/broadcasts/meta")
    suspend fun broadcastMeta(
        @Path("orgSlug") orgSlug: String,
        @Path("eventId") eventId: String,
    ): ApiEnvelope<BroadcastMetaDto>

    @POST("$PREFIX/orgs/{orgSlug}/events/{eventId}/broadcasts/count")
    suspend fun broadcastCount(
        @Path("orgSlug") orgSlug: String,
        @Path("eventId") eventId: String,
        @Body body: BroadcastCountRequest,
    ): ApiEnvelope<CountDto>

    @POST("$PREFIX/orgs/{orgSlug}/events/{eventId}/broadcasts/preview")
    suspend fun broadcastPreview(
        @Path("orgSlug") orgSlug: String,
        @Path("eventId") eventId: String,
        @Body body: BroadcastContentRequest,
    ): ApiEnvelope<BroadcastPreviewDto>

    @POST("$PREFIX/orgs/{orgSlug}/events/{eventId}/broadcasts/test")
    suspend fun broadcastTest(
        @Path("orgSlug") orgSlug: String,
        @Path("eventId") eventId: String,
        @Body body: BroadcastContentRequest,
    ): ApiEnvelope<BroadcastTestResultDto>

    /**
     * 201 Created. The 5-second undo is client-side: delay this call, don't call-then-cancel.
     * [idempotencyKey] (contract 1.5.0, 8–100 of `A-Z a-z 0-9 - _`): one per composed message,
     * reused when the same message is retried, so a retry returns the broadcast already queued
     * instead of emailing everyone twice. Null omits the header (older servers ignore it anyway).
     */
    @POST("$PREFIX/orgs/{orgSlug}/events/{eventId}/broadcasts")
    suspend fun sendBroadcast(
        @Path("orgSlug") orgSlug: String,
        @Path("eventId") eventId: String,
        @Body body: SendBroadcastRequest,
        @Header("Idempotency-Key") idempotencyKey: String?,
    ): ApiEnvelope<SendBroadcastResultDto>

    // ---- Organiser: day-of ----------------------------------------------------------------

    @GET("$PREFIX/orgs/{orgSlug}/events/{eventId}/schedule")
    suspend fun schedule(
        @Path("orgSlug") orgSlug: String,
        @Path("eventId") eventId: String,
    ): ApiEnvelope<OrgScheduleDto>

    @POST("$PREFIX/orgs/{orgSlug}/events/{eventId}/schedule/sessions/{sessionId}/delay")
    suspend fun setSessionDelay(
        @Path("orgSlug") orgSlug: String,
        @Path("eventId") eventId: String,
        @Path("sessionId") sessionId: String,
        @Body body: SessionDelayRequest,
    ): ApiEnvelope<JsonElement>

    @POST("$PREFIX/orgs/{orgSlug}/events/{eventId}/feedback/state")
    suspend fun setFeedbackState(
        @Path("orgSlug") orgSlug: String,
        @Path("eventId") eventId: String,
        @Body body: OpenStateRequest,
    ): ApiEnvelope<FeedbackStateDto>

    @POST("$PREFIX/orgs/{orgSlug}/events/{eventId}/registration/state")
    suspend fun setRegistrationState(
        @Path("orgSlug") orgSlug: String,
        @Path("eventId") eventId: String,
        @Body body: OpenStateRequest,
    ): ApiEnvelope<RegistrationStateDto>

    // ---- Judging (myPermissions.judge, or GET /me `judging`) -------------------------------

    /** [filter]: see JudgeSubmissionFilter. 25 a page. */
    @GET("$PREFIX/orgs/{orgSlug}/events/{eventId}/judging/submissions")
    suspend fun judgeSubmissions(
        @Path("orgSlug") orgSlug: String,
        @Path("eventId") eventId: String,
        @Query("filter") filter: String? = null,
        @Query("q") query: String? = null,
        @Query("cursor") cursor: String? = null,
    ): ApiEnvelope<JudgeSubmissionPageDto>

    /** "Score next project", picked on the server; `next` is null when nothing is left or judging isn't open. */
    @GET("$PREFIX/orgs/{orgSlug}/events/{eventId}/judging/next")
    suspend fun judgeNext(
        @Path("orgSlug") orgSlug: String,
        @Path("eventId") eventId: String,
    ): ApiEnvelope<JudgeNextDto>

    @GET("$PREFIX/orgs/{orgSlug}/events/{eventId}/judging/criteria")
    suspend fun judgingCriteria(
        @Path("orgSlug") orgSlug: String,
        @Path("eventId") eventId: String,
    ): ApiEnvelope<JudgingCriteriaDto>

    @GET("$PREFIX/orgs/{orgSlug}/events/{eventId}/judging/submissions/{submissionId}")
    suspend fun judgeSubmission(
        @Path("orgSlug") orgSlug: String,
        @Path("eventId") eventId: String,
        @Path("submissionId") submissionId: String,
    ): ApiEnvelope<JudgeSubmissionDetailDto>

    /** Saves a draft without submitting. JUDGING_CLOSED, NOT_VISIBLE. */
    @PUT("$PREFIX/orgs/{orgSlug}/events/{eventId}/judging/submissions/{submissionId}/scores")
    suspend fun saveJudgeScores(
        @Path("orgSlug") orgSlug: String,
        @Path("eventId") eventId: String,
        @Path("submissionId") submissionId: String,
        @Body body: SaveJudgeScoresRequest,
    ): ApiEnvelope<JudgeScoresSavedDto>

    /** Submits the review. JUDGING_CLOSED, INCOMPLETE_SCORES, NOT_VISIBLE. */
    @POST("$PREFIX/orgs/{orgSlug}/events/{eventId}/judging/submissions/{submissionId}/review")
    suspend fun submitJudgeReview(
        @Path("orgSlug") orgSlug: String,
        @Path("eventId") eventId: String,
        @Path("submissionId") submissionId: String,
        @Body body: SubmitJudgeReviewRequest,
    ): ApiEnvelope<JudgeSubmissionDetailDto>

    // ---- Capability probe ------------------------------------------------------------------

    /**
     * `OPTIONS` on a route under [PREFIX]. Used only by
     * [com.twilighty.yuyu.core.network.capability.ServerCapabilities]: call that instead.
     * [path] is relative to [PREFIX] and may contain `/`.
     */
    @OPTIONS("$PREFIX/{path}")
    suspend fun routeOptions(@Path("path", encoded = true) path: String): Response<Unit>

    companion object {
        const val PREFIX = "api/mobile/v1"

        /** Carries the stored device token on password sign-in (when the server supports it). A secret. */
        const val DEVICE_TOKEN_HEADER = "X-Yuyu-Device-Token"
        val EMPTY_BODY: JsonObject = buildJsonObject { }
    }
}
