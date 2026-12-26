package com.twilighty.yuyu.feature.checkin

import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.data.repository.CheckInRepository
import com.twilighty.yuyu.core.data.repository.WalkInRepository
import com.twilighty.yuyu.core.network.capability.FeatureSupport
import com.twilighty.yuyu.core.network.model.AddWalkInRequest
import com.twilighty.yuyu.core.network.model.CheckInResultDto
import com.twilighty.yuyu.core.network.model.EventPermissionsDto
import com.twilighty.yuyu.core.network.model.GuestDto
import com.twilighty.yuyu.core.network.model.OrgEventDetailDto
import com.twilighty.yuyu.core.network.model.OrgEventDetailResponseDto
import com.twilighty.yuyu.core.network.model.OrgRefDto
import com.twilighty.yuyu.core.network.model.RegistrationFieldDto
import com.twilighty.yuyu.core.network.model.WalkInAddedDto
import com.twilighty.yuyu.core.network.model.WalkInFormDto

/** The walk-in-form.json fixture's question. */
internal val tshirtQuestion = RegistrationFieldDto(
    id = "cm1fieldtshirt000000",
    key = "tshirt_size",
    label = "T-shirt size",
    type = "RADIO",
    required = true,
    options = listOf("S", "M", "L", "XL"),
)

internal fun walkInForm(
    available: Boolean = true,
    placesTaken: Int = 118,
    capacity: Int? = 120,
    full: Boolean = false,
    canOverride: Boolean = false,
    questions: List<RegistrationFieldDto> = listOf(tshirtQuestion),
) = WalkInFormDto(available, questions, placesTaken, capacity, full, canOverride)

internal fun walkInAdded(name: String = "Sam Rivera", email: String? = "sam@example.com", placesTaken: Int = 119, emailed: Boolean = true) =
    WalkInAddedDto(
        result = CheckInResultDto("cm1walkin00000000000", name, email, "CONFIRMED", false, "2027-03-01T10:12:00.000Z"),
        placesTaken = placesTaken,
        capacity = 120,
        emailed = emailed,
    )

/** In-memory [WalkInRepository] recording every add. */
internal class FakeWalkInRepository : WalkInRepository {
    var support = FeatureSupport.SUPPORTED
    var formResult: AppResult<WalkInFormDto> = AppResult.Success(walkInForm())
    val addResults = ArrayDeque<AppResult<WalkInAddedDto>>()
    val adds = mutableListOf<AddWalkInRequest>()
    var supportCalls = 0
    var formCalls = 0

    override suspend fun support(): FeatureSupport {
        supportCalls++
        return support
    }

    override suspend fun form(orgSlug: String, eventId: String): AppResult<WalkInFormDto> {
        formCalls++
        return formResult
    }

    override suspend fun add(orgSlug: String, eventId: String, request: AddWalkInRequest): AppResult<WalkInAddedDto> {
        adds += request
        return addResults.removeFirstOrNull() ?: AppResult.Success(walkInAdded(name = request.name, email = request.email))
    }
}

internal fun eventDetail(checkIn: Boolean = true) = OrgEventDetailResponseDto(
    event = OrgEventDetailDto(
        id = "ev1",
        slug = "open-day",
        title = "Open Day",
        startDateTime = "2027-03-01T09:00:00Z",
        organisation = OrgRefDto("civic-tech", "Civic Tech"),
    ),
    myPermissions = EventPermissionsDto(checkIn = checkIn),
)

/** [FakeCheckInRepository] whose name/email search answers [rows]. */
internal class LookupCheckInRepository(
    val base: FakeCheckInRepository = FakeCheckInRepository(),
    var rows: List<GuestDto> = emptyList(),
) : CheckInRepository by base {
    val lookups = mutableListOf<String>()

    override suspend fun lookup(orgSlug: String, eventId: String, query: String): AppResult<List<GuestDto>> {
        lookups += query
        return AppResult.Success(rows)
    }
}
