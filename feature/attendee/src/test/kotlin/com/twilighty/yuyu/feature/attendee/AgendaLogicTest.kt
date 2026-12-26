package com.twilighty.yuyu.feature.attendee

import com.twilighty.yuyu.core.common.result.AppError
import com.twilighty.yuyu.core.network.model.AgendaDto
import com.twilighty.yuyu.core.network.model.AgendaSessionDto
import com.twilighty.yuyu.core.network.model.MyTeamDto
import com.twilighty.yuyu.feature.attendee.agenda.AgendaStars
import com.twilighty.yuyu.feature.attendee.agenda.agendaErrorMessage
import com.twilighty.yuyu.feature.attendee.agenda.agendaItems
import com.twilighty.yuyu.feature.attendee.agenda.clashLabel
import com.twilighty.yuyu.feature.attendee.agenda.hasAgenda
import com.twilighty.yuyu.feature.attendee.agenda.nextAgendaItem
import com.twilighty.yuyu.feature.attendee.following.followingSinceLabel
import com.twilighty.yuyu.feature.attendee.ticket.teamRoleLabel
import com.twilighty.yuyu.feature.attendee.ticket.teamSizeLabel
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgendaLogicTest {
    private val agenda = Fixtures.agenda()

    @Test
    fun agendaItemsAreSoonestFirstWithClashTitles() {
        // Shuffled on purpose: the screen sorts by live start whatever the order.
        val items = agendaItems(agenda.copy(sessions = agenda.sessions.reversed()))
        assertEquals(listOf("Opening keynote", "Soldering for beginners", "Building robots together"), items.map { it.title })
        val soldering = items[1]
        assertEquals(listOf("Building robots together"), soldering.clashesWith)
        assertEquals(15, soldering.delayMinutes)
        assertEquals("Workshop room", soldering.trackName)
        assertFalse(items[0].clashes)
        assertTrue(items[2].clashes)
    }

    @Test
    fun clashesWithUnknownSessionsAreDropped() {
        val one = AgendaSessionDto("a", title = "A", startDateTime = "2030-05-04T09:00:00.000Z", endDateTime = "2030-05-04T10:00:00.000Z", clashesWith = listOf("gone"))
        assertFalse(agendaItems(AgendaDto(open = true, sessions = listOf(one))).single().clashes)
    }

    @Test
    fun clashLabelReadsNaturally() {
        assertEquals("Clashes with A", clashLabel(listOf("A")))
        assertEquals("Clashes with A and B", clashLabel(listOf("A", "B")))
        assertEquals("Clashes with A, B and C", clashLabel(listOf("A", "B", "C")))
    }

    @Test
    fun nextItemIsTheFirstThatHasNotEnded() {
        val items = agendaItems(agenda)
        assertEquals("Opening keynote", nextAgendaItem(items, Instant.parse("2030-05-04T08:00:00Z"))?.title)
        assertEquals("Soldering for beginners", nextAgendaItem(items, Instant.parse("2030-05-04T10:00:00Z"))?.title)
        assertNull(nextAgendaItem(items, Instant.parse("2030-05-05T00:00:00Z")))
    }

    @Test
    fun optimisticStarsSettleAndRollBack() {
        val stars = AgendaStars.from("r1", agenda)
        assertEquals(3, stars.count)

        val unstarring = stars.toggled("clsession00000000000000003")
        assertFalse("clsession00000000000000003" in unstarring.starred)
        assertEquals(setOf("clsession00000000000000003"), unstarring.pending)

        // Refused: the star comes back.
        val back = unstarring.rolledBack("clsession00000000000000003")
        assertEquals(stars.starred, back.starred)
        assertTrue(back.pending.isEmpty())

        // Two quick taps: the first answer doesn't undo the second, still on its way.
        val two = stars.toggled("clsession00000000000000003").toggled("new")
        val firstAnswer = agenda.copy(sessions = agenda.sessions.filterNot { it.id == "clsession00000000000000003" })
        val settled = two.settled("clsession00000000000000003", firstAnswer)
        assertEquals(setOf("clsession00000000000000001", "clsession00000000000000002", "new"), settled.starred)
        assertEquals(setOf("new"), settled.pending)

        // The server says agendas closed meanwhile.
        assertFalse(stars.toggled("x").settled("x", AgendaDto(open = false)).open)
    }

    @Test
    fun onlyLiveRegistrationsHaveAnAgenda() {
        assertTrue(hasAgenda("CONFIRMED"))
        assertTrue(hasAgenda("WAITLISTED"))
        assertTrue(hasAgenda("PENDING_APPROVAL"))
        assertFalse(hasAgenda("REJECTED"))
        assertFalse(hasAgenda("CANCELLED"))
        assertFalse(hasAgenda(null))
    }

    @Test
    fun failuresAreWordedForPeople() {
        assertEquals("You're offline. Try again when you're connected.", agendaErrorMessage(AppError.Network()))
        assertEquals("Too many changes. Try again in 1 minute.", agendaErrorMessage(AppError.RateLimited("Too many changes.", 60)))
        assertEquals("Personal agendas are off.", agendaErrorMessage(AppError.Conflict("Personal agendas are off.")))
    }

    @Test
    fun teamLabels() {
        val team = Fixtures.myTeam()
        assertEquals("2 of 4 members", teamSizeLabel(team))
        assertEquals("1 member", teamSizeLabel(MyTeamDto(size = 1)))
        assertEquals("3 members", teamSizeLabel(MyTeamDto(size = 3)))
        assertEquals("Member", teamRoleLabel(team.role))
        assertEquals("Leader", teamRoleLabel("LEADER"))
    }

    @Test
    fun followingSinceIsADate() {
        assertEquals("Following since 2 Nov 2026", followingSinceLabel(Fixtures.following().first().followingSince))
        assertNull(followingSinceLabel("not a date"))
    }
}
