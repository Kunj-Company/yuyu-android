package com.twilighty.yuyu.feature.organiser

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.twilighty.yuyu.core.designsystem.theme.YuyuTheme
import com.twilighty.yuyu.core.network.model.OrganiserTeamDto
import com.twilighty.yuyu.feature.organiser.guests.GuestRow
import com.twilighty.yuyu.feature.organiser.guests.GuestRowActions
import com.twilighty.yuyu.feature.organiser.teams.TeamAction
import com.twilighty.yuyu.feature.organiser.teams.TeamCard
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TeamsUiTest {
    @get:Rule
    val compose = createComposeRule()

    private fun showCard(team: OrganiserTeamDto, onAction: (TeamAction) -> Unit = {}, onOpenMember: (String) -> Unit = {}) {
        compose.setContent {
            YuyuTheme(darkTheme = false) {
                TeamCard(team = team, busy = false, selectedMemberId = null, onAction = onAction, onOpenMember = onOpenMember)
            }
        }
    }

    @Test
    fun pendingTeamShowsSizeLabelsMembersAndActions() {
        val actions = mutableListOf<TeamAction>()
        showCard(team("p", name = "Robo Rangers", looking = true), onAction = { actions += it })
        compose.onNodeWithText("Robo Rangers").assertIsDisplayed()
        compose.onNodeWithText("3 people · 2 to 5 · 1 of 2 checked in").assertIsDisplayed()
        compose.onNodeWithText("Led by Leader p").assertIsDisplayed()
        compose.onNodeWithText("To approve").assertIsDisplayed()
        compose.onNodeWithText("Looking for members").assertIsDisplayed()
        compose.onNodeWithText("Leader").assertIsDisplayed()
        compose.onNodeWithText("Checked in").assertIsDisplayed()
        compose.onNodeWithText("Not checked in").assertIsDisplayed()
        compose.onNodeWithText("Approve").performClick()
        compose.onNodeWithText("Decline").performClick()
        assertEquals(listOf(TeamAction.Approve, TeamAction.Decline), actions)
    }

    @Test
    fun incompleteTeamExplainsWhy() {
        showCard(team("i", size = 1, minSize = 3, incomplete = true))
        compose.onNodeWithText("Incomplete").assertIsDisplayed()
        compose.onNodeWithText("Can't be approved yet: this team needs at least 3 people.").assertIsDisplayed()
    }

    @Test
    fun waitlistedTeamOffersAPlace() {
        showCard(team("w", "WAITLISTED"))
        compose.onNodeWithText("Give a place").assertIsDisplayed()
        compose.onNodeWithText("Decline team").assertIsDisplayed()
        compose.onNodeWithText("Approve").assertDoesNotExist()
    }

    @Test
    fun confirmedTeamHasNoActions() {
        showCard(team("c", "CONFIRMED"))
        compose.onNodeWithText("Going").assertIsDisplayed()
        compose.onNodeWithText("Give a place").assertDoesNotExist()
        compose.onNodeWithText("Decline").assertDoesNotExist()
    }

    @Test
    fun tappingAMemberOpensThem() {
        val opened = mutableListOf<String>()
        showCard(team("p"), onOpenMember = { opened += it })
        compose.onNodeWithText("Member p").performClick()
        assertEquals(listOf("p-2"), opened)
    }

    @Test
    fun teamMembersRowShowsTheTeamAndManageInTeams() {
        var managed = 0
        val g = guest("r1", "PENDING_APPROVAL", name = "Linus Member", teamName = "Robo Rangers")
        compose.setContent {
            YuyuTheme(darkTheme = false) {
                GuestRow(
                    guest = g,
                    timezone = "Europe/London",
                    actions = GuestRowActions.of(g, canManage = true),
                    busy = false,
                    onClick = {},
                    onApprove = {},
                    onDecline = {},
                    onPromote = {},
                    onRemove = {},
                    onManageInTeams = { managed++ },
                )
            }
        }
        compose.onNodeWithText("Robo Rangers").assertIsDisplayed()
        compose.onNodeWithText("Approve").assertDoesNotExist()
        compose.onNodeWithText("Manage in Teams").performClick()
        assertEquals(1, managed)
    }
}
