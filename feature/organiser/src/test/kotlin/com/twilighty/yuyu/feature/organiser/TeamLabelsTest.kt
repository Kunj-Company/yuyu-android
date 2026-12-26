package com.twilighty.yuyu.feature.organiser

import com.twilighty.yuyu.core.common.result.AppError
import com.twilighty.yuyu.core.network.model.TeamFilterCountsDto
import com.twilighty.yuyu.feature.organiser.teams.TeamAction
import com.twilighty.yuyu.feature.organiser.teams.checkInLabel
import com.twilighty.yuyu.feature.organiser.teams.confirmCopy
import com.twilighty.yuyu.feature.organiser.teams.moved
import com.twilighty.yuyu.feature.organiser.teams.teamActionErrorMessage
import com.twilighty.yuyu.feature.organiser.teams.teamActions
import com.twilighty.yuyu.feature.organiser.teams.teamMemberMessage
import com.twilighty.yuyu.feature.organiser.teams.teamSizeLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TeamLabelsTest {
    @Test
    fun sizeLabelsMatchTheWeb() {
        assertEquals("3 people · 2 to 5", teamSizeLabel(3, 2, 5))
        assertEquals("1 person · up to 4", teamSizeLabel(1, null, 4))
        assertEquals("1 person · up to 4", teamSizeLabel(1, 1, 4))
        assertEquals("4 people · exactly 4", teamSizeLabel(4, 4, 4))
        assertEquals("2 people", teamSizeLabel(2, null, null))
        assertEquals("2 people · at least 3", teamSizeLabel(2, 3, null))
    }

    @Test
    fun checkInLabelCountsArrivedMembers() {
        assertEquals("1 of 2 checked in", team("a").checkInLabel())
        assertNull(team("a", members = emptyList()).checkInLabel())
    }

    @Test
    fun actionsFollowTheTeamsStatus() {
        assertEquals(listOf(TeamAction.Approve, TeamAction.Decline), teamActions(team("a", "PENDING_APPROVAL")))
        assertEquals(listOf(TeamAction.Promote, TeamAction.Decline), teamActions(team("a", "WAITLISTED")))
        assertTrue(teamActions(team("a", "CONFIRMED")).isEmpty())
        assertTrue(teamActions(team("a", "REJECTED")).isEmpty())
    }

    @Test
    fun declineConfirmationIsDangerousAndNamesTheTeam() {
        val copy = confirmCopy(team("a", name = "Robo Rangers"), TeamAction.Decline)
        assertTrue(copy.danger)
        assertEquals("Everyone in Robo Rangers will be told they don't have a place.", copy.body)
        assertTrue(confirmCopy(team("a", size = 2), TeamAction.Approve).body.startsWith("Both members"))
    }

    @Test
    fun countsMoveWithTheTeam() {
        val counts = TeamFilterCountsDto(all = 2, pendingApproval = 1, confirmed = 1, incomplete = 1)
        val after = counts.moved(team("a", "PENDING_APPROVAL", incomplete = true), team("a", "CONFIRMED", incomplete = false))
        assertEquals(TeamFilterCountsDto(all = 2, pendingApproval = 0, confirmed = 2, incomplete = 0), after)
    }

    @Test
    fun otherErrorsKeepTheirMessage() {
        assertEquals(AppError.Network().message, teamActionErrorMessage(AppError.Network(), team("a"), TeamAction.Approve))
        assertEquals(
            "Only people who manage registrations can change teams.",
            teamActionErrorMessage(AppError.Forbidden(), team("a"), TeamAction.Approve),
        )
    }

    @Test
    fun teamMemberMessageNamesTheTeam() {
        assertEquals(
            "Ada is in Robo Rangers, so their place changes with the whole team. Approve, decline or give a place in Teams.",
            teamMemberMessage("Ada", "Robo Rangers"),
        )
        assertTrue(teamMemberMessage("Ada", null).contains("in a team"))
    }
}
