package com.twilighty.yuyu.feature.checkin.navigation

import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import com.twilighty.yuyu.feature.checkin.lists.CheckInTarget
import com.twilighty.yuyu.feature.checkin.lists.ListDeskScreen
import com.twilighty.yuyu.feature.checkin.lists.ListRosterScreen
import com.twilighty.yuyu.feature.checkin.lists.RoomDeskScreen
import kotlinx.serialization.Serializable

/** The desk for one check-in list or session (contract 1.9.0). [listName] shows until the list loads. */
@Serializable
data class ListDeskRoute(val orgSlug: String, val eventId: String, val listId: String, val listName: String)

/** Room mode for one programme track. */
@Serializable
data class RoomDeskRoute(val orgSlug: String, val eventId: String, val trackId: String, val roomName: String)

/** "Guests for <list>". */
@Serializable
data class ListRosterRoute(val orgSlug: String, val eventId: String, val listId: String, val listName: String)

/**
 * Switches the organiser desk to [target]. A list or room desk always sits
 * straight on top of the entry scanner, so back (or choosing Entry) returns
 * to entry check-in as it was.
 */
fun NavController.openCheckInTarget(orgSlug: String, eventId: String, target: CheckInTarget) {
    when (target) {
        CheckInTarget.Entry -> if (!popBackStack<ScannerRoute>(inclusive = false)) popBackStack()
        is CheckInTarget.InList -> navigate(ListDeskRoute(orgSlug, eventId, target.listId, target.name)) {
            popUpTo<ScannerRoute>()
        }
        is CheckInTarget.InRoom -> navigate(RoomDeskRoute(orgSlug, eventId, target.trackId, target.name)) {
            popUpTo<ScannerRoute>()
        }
    }
}

/** List desk, room desk and list roster. Registered by [checkInGraph]. */
internal fun NavGraphBuilder.checkInListsGraph(navController: NavController) {
    composable<ListDeskRoute> { entry ->
        val route = entry.toRoute<ListDeskRoute>()
        ListDeskScreen(
            onBack = navController::popBackStack,
            onChooseTarget = { navController.openCheckInTarget(route.orgSlug, route.eventId, it) },
            onOpenGuests = { listId, name -> navController.navigate(ListRosterRoute(route.orgSlug, route.eventId, listId, name)) },
        )
    }
    composable<RoomDeskRoute> { entry ->
        val route = entry.toRoute<RoomDeskRoute>()
        RoomDeskScreen(
            onBack = navController::popBackStack,
            onChooseTarget = { navController.openCheckInTarget(route.orgSlug, route.eventId, it) },
        )
    }
    composable<ListRosterRoute> {
        ListRosterScreen(onBack = navController::popBackStack)
    }
}
