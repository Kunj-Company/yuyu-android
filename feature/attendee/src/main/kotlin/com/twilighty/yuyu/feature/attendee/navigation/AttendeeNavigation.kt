package com.twilighty.yuyu.feature.attendee.navigation

import androidx.navigation.NavController
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavOptionsBuilder
import androidx.navigation.compose.composable
import androidx.navigation.compose.navigation
import androidx.navigation.toRoute
import com.twilighty.yuyu.feature.attendee.agenda.MyAgendaRoute as MyAgendaScreenRoute
import com.twilighty.yuyu.feature.attendee.discover.DiscoverRoute as DiscoverScreenRoute
import com.twilighty.yuyu.feature.attendee.event.EventDetailRoute as EventDetailScreenRoute
import com.twilighty.yuyu.feature.attendee.feedback.FeedbackRoute as FeedbackScreenRoute
import com.twilighty.yuyu.feature.attendee.following.FollowingRoute as FollowingScreenRoute
import com.twilighty.yuyu.feature.attendee.register.RegisterRoute as RegisterScreenRoute
import com.twilighty.yuyu.feature.attendee.ticket.TicketRoute as TicketScreenRoute
import com.twilighty.yuyu.feature.attendee.tickets.MyTicketsRoute as MyTicketsScreenRoute
import kotlinx.serialization.Serializable

/** The attendee nested graph (bottom-nav "Tickets" tab). */
@Serializable
data object AttendeeGraph

/** The Explore tab (bottom-nav, first): public events to discover and search. */
@Serializable
data object ExploreGraph

/** Explore's root: the Discover list without a back arrow. */
@Serializable
data object ExploreRoute

/** Home: my upcoming/past registrations + a "Discover" entry. */
@Serializable
data object MyTicketsRoute

/** Discover / search public events. [query] pre-fills the search box. */
@Serializable
data class DiscoverRoute(val query: String? = null)

/** Public event page. Also the target of `/{org}/{event}` links and resolved short links. */
@Serializable
data class EventDetailRoute(val orgSlug: String, val eventSlug: String)

/** Registration form for an event. */
@Serializable
data class RegisterRoute(val orgSlug: String, val eventSlug: String)

/**
 * The live ticket for [token] (from `/ticket/{token}` links, a registration or a
 * fresh RSVP). Works offline from the encrypted ticket cache.
 */
@Serializable
data class TicketRoute(val token: String) {
    // Ticket tokens are secrets: keep them out of logs and crash reports.
    override fun toString(): String = "TicketRoute(token=██)"
}

/**
 * Feedback form (`/{org}/{event}/feedback`). [ticketToken] is set when opened
 * from a personal feedback link (`?t=`); it identifies the guest for the
 * certificate and opens an invite-only event's form. Secret: never log it.
 */
@Serializable
data class FeedbackRoute(val orgSlug: String, val eventSlug: String, val ticketToken: String? = null) {
    override fun toString(): String = "FeedbackRoute(orgSlug=$orgSlug, eventSlug=$eventSlug, ticket=${ticketToken != null})"
}

/**
 * "My agenda" for one registration (contract 1.8.0): the sessions starred on
 * the event's programme at live times. Opened from the ticket and the event
 * page, which pass what the screen shows before it loads.
 */
@Serializable
data class MyAgendaRoute(
    val rsvpId: String,
    val orgSlug: String,
    val eventSlug: String,
    val eventTitle: String,
    val timezone: String,
)

/** Account → Following: the organisations this account follows (contract 1.10.0 server release). */
@Serializable
data object FollowingRoute

fun NavController.navigateToMyAgenda(route: MyAgendaRoute) = navigate(route) { launchSingleTop = true }

fun NavController.navigateToFollowing() = navigate(FollowingRoute) { launchSingleTop = true }

fun NavController.navigateToDiscover(query: String? = null, builder: NavOptionsBuilder.() -> Unit = {}) =
    navigate(DiscoverRoute(query), builder)

fun NavController.navigateToEventDetail(orgSlug: String, eventSlug: String, builder: NavOptionsBuilder.() -> Unit = {}) =
    navigate(EventDetailRoute(orgSlug, eventSlug), builder)

fun NavController.navigateToRegister(orgSlug: String, eventSlug: String) = navigate(RegisterRoute(orgSlug, eventSlug))

fun NavController.navigateToTicket(token: String, builder: NavOptionsBuilder.() -> Unit = {}) =
    navigate(TicketRoute(token), builder)

fun NavController.navigateToFeedback(
    orgSlug: String,
    eventSlug: String,
    ticketToken: String? = null,
    builder: NavOptionsBuilder.() -> Unit = {},
) = navigate(FeedbackRoute(orgSlug, eventSlug, ticketToken), builder)

/** Registers every attendee screen. Owned by `:feature:attendee`. */
fun NavGraphBuilder.attendeeGraph(navController: NavController) {
    navigation<AttendeeGraph>(startDestination = MyTicketsRoute) {
        composable<MyTicketsRoute> {
            MyTicketsScreenRoute(
                onOpenTicket = { navController.navigateToTicket(it) { launchSingleTop = true } },
                onOpenEvent = { org, event -> navController.navigateToEventDetail(org, event) },
                onDiscover = { navController.navigateToDiscover() },
            )
        }
        composable<DiscoverRoute> {
            DiscoverScreenRoute(
                onBack = navController::popBackStack,
                onOpenEvent = { org, event -> navController.navigateToEventDetail(org, event) },
            )
        }
        composable<EventDetailRoute> { entry ->
            val route = entry.toRoute<EventDetailRoute>()
            EventDetailScreenRoute(
                onBack = navController::popBackStack,
                onRegister = { navController.navigateToRegister(route.orgSlug, route.eventSlug) },
                onOpenTicket = { navController.navigateToTicket(it) { launchSingleTop = true } },
                onFeedback = { navController.navigateToFeedback(route.orgSlug, route.eventSlug) },
                onOpenAgenda = navController::navigateToMyAgenda,
            )
        }
        composable<RegisterRoute> {
            RegisterScreenRoute(
                onBack = navController::popBackStack,
                onOpenTicket = { token ->
                    // Replace the form with the ticket so Back returns to the event page.
                    navController.navigateToTicket(token) {
                        popUpTo<RegisterRoute> { inclusive = true }
                        launchSingleTop = true
                    }
                },
            )
        }
        composable<TicketRoute> {
            TicketScreenRoute(
                onBack = navController::popBackStack,
                onOpenEvent = { org, event -> navController.navigateToEventDetail(org, event) { launchSingleTop = true } },
                onOpenAgenda = navController::navigateToMyAgenda,
            )
        }
        composable<MyAgendaRoute> { entry ->
            val route = entry.toRoute<MyAgendaRoute>()
            MyAgendaScreenRoute(
                onBack = navController::popBackStack,
                onOpenEvent = {
                    // Opened from that event's page: go back to it rather than stacking a second copy.
                    val previous = navController.previousBackStackEntry
                    val fromEvent = previous?.destination?.hasRoute<EventDetailRoute>() == true &&
                        previous.toRoute<EventDetailRoute>().let { it.orgSlug == route.orgSlug && it.eventSlug == route.eventSlug }
                    if (fromEvent) navController.popBackStack() else navController.navigateToEventDetail(route.orgSlug, route.eventSlug)
                },
            )
        }
        composable<FollowingRoute> {
            FollowingScreenRoute(onBack = navController::popBackStack)
        }
        feedbackScreen(navController)
    }
}

/**
 * The feedback form on its own. Also registered while signed out: a personal
 * feedback link (`?t=`) from an email works without an account, and public
 * events' forms need none either.
 */
fun NavGraphBuilder.feedbackScreen(navController: NavController) {
    composable<FeedbackRoute> {
        FeedbackScreenRoute(onBack = navController::popBackStack)
    }
}

/**
 * The Explore tab. Event pages, registration and tickets opened from here are
 * the attendee graph's screens, so Back returns to Explore.
 */
fun NavGraphBuilder.exploreGraph(navController: NavController) {
    navigation<ExploreGraph>(startDestination = ExploreRoute) {
        composable<ExploreRoute> {
            DiscoverScreenRoute(
                onBack = null,
                onOpenEvent = { org, event -> navController.navigateToEventDetail(org, event) },
            )
        }
    }
}
