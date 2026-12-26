package com.twilighty.yuyu.feature.attendee

import androidx.lifecycle.SavedStateHandle
import com.twilighty.yuyu.core.common.result.AppError
import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.data.repository.FollowOutcome
import com.twilighty.yuyu.core.network.model.AgendaDto
import com.twilighty.yuyu.core.network.model.AgendaSessionDto
import com.twilighty.yuyu.core.network.model.MyRsvpDto
import com.twilighty.yuyu.feature.attendee.agenda.MyAgendaViewModel
import com.twilighty.yuyu.feature.attendee.event.EventDetailViewModel
import com.twilighty.yuyu.feature.attendee.event.FollowState
import com.twilighty.yuyu.feature.attendee.following.FollowingViewModel
import com.twilighty.yuyu.feature.attendee.ticket.RecentTicketStore
import com.twilighty.yuyu.feature.attendee.ticket.TicketLiveWatcher
import com.twilighty.yuyu.feature.attendee.ticket.TicketViewModel
import com.twilighty.yuyu.feature.attendee.tickets.MyTicketsViewModel
import com.twilighty.yuyu.feature.attendee.reminders.ReminderScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AgendaFollowingViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private val rsvpId = "clrsvp000000000000000001"
    private val welcome = "clsession0000000000000001"
    private val talks = "clsession0000000000000002"

    private fun session(id: String) = AgendaSessionDto(id, title = id, startDateTime = "2030-05-10T17:00:00.000Z", endDateTime = "2030-05-10T17:15:00.000Z")

    private fun eventViewModel(
        events: FakePublicEventsRepository = FakePublicEventsRepository(),
        agenda: FakeAgendaRepository = FakeAgendaRepository(),
        following: FakeFollowingRepository = FakeFollowingRepository(),
        auth: FakeAuthRepository = FakeAuthRepository(),
    ) = EventDetailViewModel(
        SavedStateHandle(mapOf("orgSlug" to "civic-tech", "eventSlug" to "spring-hack-night")),
        events,
        auth,
        agenda,
        following,
    )

    // ---- Event page: stars --------------------------------------------------------------------

    @Test
    fun starsShowForARegistrationWhenTheAgendaIsOpen() = runTest(dispatcher) {
        val agenda = FakeAgendaRepository(agendaAnswer = { AppResult.Success(AgendaDto(open = true, sessions = listOf(session(welcome)))) })
        val vm = eventViewModel(agenda = agenda)
        advanceUntilIdle()
        val stars = vm.uiState.value.agenda!!
        assertTrue(vm.uiState.value.showStars)
        assertEquals(rsvpId, stars.rsvpId)
        assertEquals(setOf(welcome), stars.starred)
    }

    @Test
    fun noStarsWhenClosedUnsupportedOrNotRegistered() = runTest(dispatcher) {
        val closed = eventViewModel(agenda = FakeAgendaRepository(agendaAnswer = { AppResult.Success(AgendaDto(open = false)) }))
        advanceUntilIdle()
        assertFalse(closed.uiState.value.showStars)

        val unsupported = FakeAgendaRepository(available = false)
        val old = eventViewModel(agenda = unsupported)
        advanceUntilIdle()
        assertNull(old.uiState.value.agenda)
        assertTrue(unsupported.calls.isEmpty())

        val events = FakePublicEventsRepository()
        val fixture = Fixtures.publicEvent()
        events.event = AppResult.Success(fixture.copy(registration = fixture.registration.copy(myRsvp = null)))
        val guest = FakeAgendaRepository()
        val vm = eventViewModel(events = events, agenda = guest)
        advanceUntilIdle()
        assertNull(vm.uiState.value.agenda)
        assertTrue(guest.calls.isEmpty())

        // A declined registration has no agenda either.
        events.event = AppResult.Success(fixture.copy(registration = fixture.registration.copy(myRsvp = MyRsvpDto(rsvpId, "REJECTED", null))))
        val declined = eventViewModel(events = events, agenda = guest)
        advanceUntilIdle()
        assertNull(declined.uiState.value.agenda)
    }

    @Test
    fun starringIsOptimisticAndSettlesOnTheServersAnswer() = runTest(dispatcher) {
        val agenda = FakeAgendaRepository()
        val vm = eventViewModel(agenda = agenda)
        advanceUntilIdle()

        vm.toggleStar(talks)
        // Shown at once, before the server answers.
        assertTrue(talks in vm.uiState.value.agenda!!.starred)
        assertTrue(talks in vm.uiState.value.agenda!!.pending)
        advanceUntilIdle()
        assertEquals(setOf(talks), vm.uiState.value.agenda!!.starred)
        assertTrue(vm.uiState.value.agenda!!.pending.isEmpty())

        vm.toggleStar(talks)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.agenda!!.starred.isEmpty())
        assertEquals(listOf("get $rsvpId", "star $talks", "unstar $talks"), agenda.calls)
    }

    @Test
    fun aRefusedStarRollsBackAndSaysWhy() = runTest(dispatcher) {
        val agenda = FakeAgendaRepository()
        val vm = eventViewModel(agenda = agenda)
        advanceUntilIdle()

        agenda.change = { _, _, _ -> AppResult.Failure(AppError.RateLimited("Too many changes. Try again in a minute.", 60)) }
        vm.toggleStar(welcome)
        advanceUntilIdle()
        assertFalse(welcome in vm.uiState.value.agenda!!.starred)
        assertEquals("Too many changes. Try again in a minute.", vm.uiState.value.message)
        vm.onMessageShown()

        // CONFLICT: the event stopped offering agendas. Roll back, say so, ask again (which hides the stars).
        agenda.change = { _, _, _ -> AppResult.Failure(AppError.Conflict("Personal agendas aren't available for this event.")) }
        agenda.agendaAnswer = { AppResult.Success(AgendaDto(open = false)) }
        vm.toggleStar(welcome)
        advanceUntilIdle()
        assertEquals("Personal agendas aren't available for this event.", vm.uiState.value.message)
        assertFalse(vm.uiState.value.showStars)
    }

    // ---- Event page: follow -------------------------------------------------------------------

    @Test
    fun followButtonOnlyOnServersWithFollowing() = runTest(dispatcher) {
        val unsupported = FakeFollowingRepository(available = false)
        val vm = eventViewModel(following = unsupported)
        advanceUntilIdle()
        assertNull(vm.uiState.value.follow)
        assertTrue(unsupported.calls.isEmpty())

        // Signed out: no button (Explore and event pages need an account in this app anyway).
        val signedOut = eventViewModel(auth = FakeAuthRepository(user = null))
        advanceUntilIdle()
        assertNull(signedOut.uiState.value.follow)

        // Offline while checking: no button rather than a wrong one.
        val offline = eventViewModel(following = FakeFollowingRepository(list = AppResult.Failure(AppError.Network())))
        advanceUntilIdle()
        assertNull(offline.uiState.value.follow)
    }

    @Test
    fun followSaysWhenAConfirmationLinkWasEmailed() = runTest(dispatcher) {
        val following = FakeFollowingRepository()
        val vm = eventViewModel(following = following)
        advanceUntilIdle()
        assertEquals(FollowState(following = false), vm.uiState.value.follow)

        following.followAnswer = AppResult.Success(FollowOutcome.ConfirmationSent)
        vm.toggleFollow()
        assertTrue(vm.uiState.value.follow!!.busy)
        advanceUntilIdle()
        assertEquals(FollowState(following = false), vm.uiState.value.follow)
        assertEquals("We've emailed you a confirmation link. Open it to start following Civic Tech Meetup.", vm.uiState.value.message)

        following.followAnswer = AppResult.Success(FollowOutcome.Following)
        vm.toggleFollow()
        advanceUntilIdle()
        assertEquals(FollowState(following = true), vm.uiState.value.follow)
        assertEquals("You're following Civic Tech Meetup. We'll email you when they announce a new event.", vm.uiState.value.message)

        vm.toggleFollow()
        advanceUntilIdle()
        assertEquals(FollowState(following = false), vm.uiState.value.follow)
        assertEquals("You no longer follow Civic Tech Meetup.", vm.uiState.value.message)
        assertEquals(listOf("follow civic-tech", "follow civic-tech", "unfollow civic-tech"), following.calls.filter { it != "list" })
    }

    @Test
    fun aRateLimitedFollowKeepsTheButtonAsItWas() = runTest(dispatcher) {
        val following = FakeFollowingRepository(list = AppResult.Success(Fixtures.following().map { it.copy(slug = "civic-tech") }.take(1)))
        val vm = eventViewModel(following = following)
        advanceUntilIdle()
        assertEquals(FollowState(following = true), vm.uiState.value.follow)

        following.unfollowAnswer = AppResult.Failure(AppError.RateLimited("Too many requests.", 30))
        vm.toggleFollow()
        advanceUntilIdle()
        assertEquals(FollowState(following = true), vm.uiState.value.follow)
        assertEquals("Too many requests. Try again in under a minute.", vm.uiState.value.message)
    }

    // ---- My agenda ----------------------------------------------------------------------------

    private fun agendaViewModel(agenda: FakeAgendaRepository) = MyAgendaViewModel(
        SavedStateHandle(
            mapOf("rsvpId" to "r1", "orgSlug" to "o", "eventSlug" to "e", "eventTitle" to "Maker Faire", "timezone" to "Asia/Kolkata"),
        ),
        agenda,
    )

    @Test
    fun myAgendaShowsTheSavedCopyThenTheFreshOne() = runTest(dispatcher) {
        val fresh = Fixtures.agenda()
        val agenda = FakeAgendaRepository(agendaAnswer = { AppResult.Success(fresh) })
        agenda.cache["r1"] = fresh.copy(sessions = fresh.sessions.take(1))
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        agenda.gate = gate
        val vm = agendaViewModel(agenda)
        runCurrent()
        assertEquals(1, vm.uiState.value.items.size)
        assertFalse(vm.uiState.value.loading)
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(3, vm.uiState.value.items.size)
        assertFalse(vm.uiState.value.loading)
        assertEquals("Maker Faire", vm.uiState.value.eventTitle)
    }

    @Test
    fun myAgendaOfflineKeepsTheSavedCopy() = runTest(dispatcher) {
        val agenda = FakeAgendaRepository(agendaAnswer = { AppResult.Failure(AppError.Network()) })
        agenda.cache["r1"] = Fixtures.agenda()
        val vm = agendaViewModel(agenda)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.offline)
        assertNull(vm.uiState.value.error)
        assertEquals(3, vm.uiState.value.items.size)

        // Nothing saved and offline: an error to retry.
        val empty = agendaViewModel(FakeAgendaRepository(agendaAnswer = { AppResult.Failure(AppError.Network()) }))
        advanceUntilIdle()
        assertEquals("You're offline or the server can't be reached.", empty.uiState.value.error)
    }

    @Test
    fun unstarringInMyAgendaIsOptimisticWithRollback() = runTest(dispatcher) {
        val fixture = Fixtures.agenda()
        val agenda = FakeAgendaRepository(agendaAnswer = { AppResult.Success(fixture) })
        val vm = agendaViewModel(agenda)
        advanceUntilIdle()

        agenda.change = { _, _, _ -> AppResult.Failure(AppError.RateLimited("Too many changes. Try again in a minute.")) }
        vm.unstar("clsession00000000000000002")
        assertEquals(2, vm.uiState.value.items.size)
        advanceUntilIdle()
        assertEquals(3, vm.uiState.value.items.size)
        assertEquals("Too many changes. Try again in a minute.", vm.uiState.value.message)

        agenda.change = null
        vm.unstar("clsession00000000000000002")
        advanceUntilIdle()
        assertEquals(listOf("Opening keynote", "Building robots together"), vm.uiState.value.items.map { it.title })
    }

    @Test
    fun aClosedAgendaIsNotAList() = runTest(dispatcher) {
        val vm = agendaViewModel(FakeAgendaRepository(agendaAnswer = { AppResult.Success(AgendaDto(open = false)) }))
        advanceUntilIdle()
        assertFalse(vm.uiState.value.open)
        assertTrue(vm.uiState.value.items.isEmpty())
    }

    // ---- Following list -----------------------------------------------------------------------

    @Test
    fun followingListNewestFirstWithUnfollow() = runTest(dispatcher) {
        val following = FakeFollowingRepository(list = AppResult.Success(Fixtures.following()))
        val vm = FollowingViewModel(following)
        advanceUntilIdle()
        assertEquals(listOf("harbour-coders", "riverside-makers"), vm.uiState.value.organisations.map { it.slug })

        following.unfollowAnswer = AppResult.Failure(AppError.RateLimited("Too many requests. Try again shortly."))
        vm.unfollow(vm.uiState.value.organisations.first())
        assertTrue("harbour-coders" in vm.uiState.value.busy)
        advanceUntilIdle()
        assertEquals(2, vm.uiState.value.organisations.size)
        assertEquals("Too many requests. Try again shortly.", vm.uiState.value.message)

        following.unfollowAnswer = AppResult.Success(Unit)
        vm.unfollow(vm.uiState.value.organisations.first())
        advanceUntilIdle()
        assertEquals(listOf("riverside-makers"), vm.uiState.value.organisations.map { it.slug })
        assertEquals("You no longer follow Harbour Coders.", vm.uiState.value.message)
    }

    @Test
    fun followingListErrorWhenNothingLoaded() = runTest(dispatcher) {
        val vm = FollowingViewModel(FakeFollowingRepository(list = AppResult.Failure(AppError.Network())))
        advanceUntilIdle()
        assertTrue(vm.uiState.value.offline)
        assertEquals("You're offline or the server can't be reached.", vm.uiState.value.error)
    }

    // ---- Ticket: team and agenda --------------------------------------------------------------

    private fun ticketViewModel(me: FakeMeRepository, teams: FakeMyTeamRepository, agenda: FakeAgendaRepository) = TicketViewModel(
        SavedStateHandle(mapOf("token" to "tkEXAMPLEownerTicketToken01")),
        me,
        FakeAuthRepository(),
        RecentTicketStore(),
        TicketLiveWatcher(FakePublicEventsRepository()),
        CoroutineScope(dispatcher),
        teams,
        agenda,
    )

    @Test
    fun ticketShowsTheKnownTeamThenRefreshesIt() = runTest(dispatcher) {
        val registrations = Fixtures.registrations()
        val known = registrations.upcoming.first().team!!
        val teams = FakeMyTeamRepository(mapOf(rsvpId to known))
        teams.remote = { AppResult.Success(known.copy(size = 4)) }
        val vm = ticketViewModel(FakeMeRepository(registrations), teams, FakeAgendaRepository(available = false))
        advanceUntilIdle()
        assertEquals(listOf(rsvpId), teams.refreshed)
        assertEquals(4, vm.uiState.value.team?.size)
        assertEquals("Byte Club", vm.uiState.value.team?.name)
    }

    @Test
    fun ticketAgendaUsesTheSavedCopyWhenTheServerCantBeAsked() = runTest(dispatcher) {
        val agenda = FakeAgendaRepository(available = false)
        agenda.cache[rsvpId] = Fixtures.agenda()
        val vm = ticketViewModel(FakeMeRepository(Fixtures.registrations()), FakeMyTeamRepository(), agenda)
        advanceUntilIdle()
        assertEquals(3, vm.uiState.value.agendaItems?.size)
        assertTrue(agenda.calls.isEmpty())

        // A closed agenda shows nothing on the ticket.
        val closed = FakeAgendaRepository(agendaAnswer = { AppResult.Success(AgendaDto(open = false)) })
        val vm2 = ticketViewModel(FakeMeRepository(Fixtures.registrations()), FakeMyTeamRepository(), closed)
        advanceUntilIdle()
        assertNull(vm2.uiState.value.agendaItems)
    }

    // ---- My tickets: team chips ---------------------------------------------------------------

    @Test
    fun myTicketsKeepsTeamsFromTheRefresh() = runTest(dispatcher) {
        val teams = FakeMyTeamRepository()
        val vm = MyTicketsViewModel(
            FakeMeRepository(Fixtures.registrations()),
            ReminderScheduler(FakeReminderWork()),
            FakeReminderPreferences(),
            FakeNotificationPermission(false),
            FakeCertificateStore(),
            teams,
        )
        advanceUntilIdle()
        assertEquals("Byte Club", vm.uiState.value.teams[rsvpId]?.name)
        assertEquals(setOf(rsvpId), vm.uiState.value.teams.keys)
    }
}
