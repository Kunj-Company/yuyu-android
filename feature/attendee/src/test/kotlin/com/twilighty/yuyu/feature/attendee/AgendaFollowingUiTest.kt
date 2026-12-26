package com.twilighty.yuyu.feature.attendee

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.twilighty.yuyu.core.designsystem.theme.YuyuTheme
import com.twilighty.yuyu.core.network.model.RsvpStatus
import com.twilighty.yuyu.feature.attendee.agenda.AgendaStars
import com.twilighty.yuyu.feature.attendee.agenda.MyAgendaScreen
import com.twilighty.yuyu.feature.attendee.agenda.MyAgendaUiState
import com.twilighty.yuyu.feature.attendee.event.EventDetailScreen
import com.twilighty.yuyu.feature.attendee.event.EventDetailUiState
import com.twilighty.yuyu.feature.attendee.event.FollowState
import com.twilighty.yuyu.feature.attendee.following.FollowingScreen
import com.twilighty.yuyu.feature.attendee.following.FollowingUiState
import com.twilighty.yuyu.feature.attendee.ticket.TicketContext
import com.twilighty.yuyu.feature.attendee.ticket.TicketScreen
import com.twilighty.yuyu.feature.attendee.ticket.TicketUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AgendaFollowingUiTest {
    @get:Rule
    val compose = createComposeRule()

    private val event = Fixtures.publicEvent()

    private fun showEvent(state: EventDetailUiState, onStar: (String) -> Unit = {}, onFollow: () -> Unit = {}) {
        compose.setContent {
            YuyuTheme(darkTheme = false) {
                EventDetailScreen(state, {}, {}, {}, {}, {}, onToggleStar = onStar, onToggleFollow = onFollow)
            }
        }
    }

    @Test
    fun eventPageShowsStarsAndFollow() {
        val starred = mutableListOf<String>()
        var follows = 0
        showEvent(
            EventDetailUiState(
                loading = false,
                data = event,
                agenda = AgendaStars("r1", open = true, starred = setOf("clsession0000000000000001")),
                follow = FollowState(following = false),
            ),
            onStar = { starred += it },
            onFollow = { follows++ },
        )
        compose.onNodeWithText("Follow").performClick()
        assertEquals(1, follows)
        compose.onNodeWithText("My agenda (1)").performScrollTo()
        compose.onNodeWithContentDescription("Star Welcome").assertIsOn()
        compose.onNodeWithContentDescription("Star Lightning talks").performScrollTo().assertIsOff().performClick()
        assertEquals(listOf("clsession0000000000000002"), starred)
    }

    @Test
    fun eventPageWithoutAgendaOrFollowingShowsNeither() {
        showEvent(EventDetailUiState(loading = false, data = event))
        compose.onAllNodesWithTag("star-toggle").assertCountEquals(0)
        compose.onNodeWithTag("follow-button").assertDoesNotExist()
        compose.onNodeWithText("Hosted by Civic Tech Meetup").assertExists()
    }

    @Test
    fun ticketShowsTeamAndAgenda() {
        val reg = Fixtures.registrations().upcoming.first()
        compose.setContent {
            YuyuTheme(darkTheme = false) {
                TicketScreen(
                    token = "tkEXAMPLEownerTicketToken01",
                    state = TicketUiState(
                        loading = false,
                        context = TicketContext(reg.rsvpId, RsvpStatus.CONFIRMED, null, canCancel = false, attendeeName = "Ada Lovelace", event = reg.event),
                        shareUrl = "https://yuyu.example/ticket/tk",
                        team = reg.team,
                        agenda = Fixtures.agenda(),
                    ),
                    onBack = {},
                    onOpenEvent = { _, _ -> },
                    onAskCancel = {},
                    onConfirmCancel = {},
                    onDismissCancel = {},
                    onAnimationDone = {},
                    onMessageShown = {},
                )
            }
        }
        compose.onNodeWithTag("ticket-team").performScrollTo()
        compose.onNodeWithText("Byte Club").assertExists()
        compose.onNodeWithText("You: Leader").assertExists()
        compose.onNodeWithText("3 of 4 members").assertExists()
        compose.onNodeWithText("Grace H.").assertExists()
        compose.onNodeWithText("Manage team on the web").assertExists()
        compose.onNodeWithTag("ticket-agenda").performScrollTo()
        compose.onNodeWithText("3 starred sessions · 2 clashing").assertExists()
    }

    @Test
    fun myAgendaListsClashes() {
        compose.setContent {
            YuyuTheme(darkTheme = true) {
                MyAgendaScreen(
                    MyAgendaUiState(eventTitle = "Maker Faire", timezone = "UTC", loading = false, agenda = Fixtures.agenda()),
                    onBack = {},
                    onOpenEvent = {},
                    onRefresh = {},
                    onUnstar = {},
                    onMessageShown = {},
                )
            }
        }
        compose.onNodeWithText("Clashes with Building robots together").assertExists()
        compose.onNodeWithText("Running 15 min late").assertExists()
        compose.onNodeWithText("Sat 4 May · 9:00 AM – 9:45 AM").assertExists()
    }

    @Test
    fun followingListShowsSinceAndUnfollow() {
        val unfollowed = mutableListOf<String>()
        compose.setContent {
            YuyuTheme(darkTheme = false) {
                FollowingScreen(
                    FollowingUiState(loading = false, organisations = Fixtures.following()),
                    onBack = {},
                    onRefresh = {},
                    onUnfollow = { unfollowed += it.slug },
                    onMessageShown = {},
                )
            }
        }
        compose.onNodeWithText("Riverside Makers").assertExists()
        compose.onNodeWithText("Following since 2 Nov 2026").assertExists()
        compose.onAllNodesWithText("Unfollow")[0].performClick()
        assertEquals(listOf("riverside-makers"), unfollowed)
    }
}
