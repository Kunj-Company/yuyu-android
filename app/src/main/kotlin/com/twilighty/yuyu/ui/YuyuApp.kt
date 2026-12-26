package com.twilighty.yuyu.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.ConfirmationNumber
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.twilighty.yuyu.AppUiState
import com.twilighty.yuyu.AppViewModel
import com.twilighty.yuyu.BuildConfig
import com.twilighty.yuyu.core.data.repository.SessionState
import com.twilighty.yuyu.core.designsystem.component.YuyuSnackbarHost
import com.twilighty.yuyu.core.designsystem.gallery.DesignSystemGallery
import com.twilighty.yuyu.core.designsystem.motion.LocalReducedMotion
import com.twilighty.yuyu.core.designsystem.motion.YuyuSpecs
import com.twilighty.yuyu.core.designsystem.motion.YuyuStateTransition
import com.twilighty.yuyu.core.designsystem.theme.YuyuTheme
import com.twilighty.yuyu.feature.attendee.navigation.AttendeeGraph
import com.twilighty.yuyu.feature.attendee.navigation.ExploreGraph
import com.twilighty.yuyu.feature.attendee.navigation.ExploreRoute
import com.twilighty.yuyu.feature.attendee.navigation.MyTicketsRoute
import com.twilighty.yuyu.feature.attendee.navigation.exploreGraph
import com.twilighty.yuyu.feature.attendee.navigation.attendeeGraph
import com.twilighty.yuyu.feature.attendee.navigation.navigateToDiscover
import com.twilighty.yuyu.feature.attendee.navigation.navigateToEventDetail
import com.twilighty.yuyu.feature.attendee.navigation.feedbackScreen
import com.twilighty.yuyu.feature.attendee.following.FollowingAccountEntry
import com.twilighty.yuyu.feature.attendee.navigation.navigateToFollowing
import com.twilighty.yuyu.feature.attendee.navigation.navigateToFeedback
import com.twilighty.yuyu.feature.attendee.navigation.navigateToTicket
import com.twilighty.yuyu.feature.auth.navigation.AboutRoute
import com.twilighty.yuyu.feature.auth.navigation.AccountRoute
import com.twilighty.yuyu.feature.auth.navigation.ServerSetupRoute
import com.twilighty.yuyu.feature.auth.navigation.SignInRoute
import com.twilighty.yuyu.feature.auth.navigation.accountScreen
import com.twilighty.yuyu.feature.auth.navigation.signedOutGraph
import com.twilighty.yuyu.feature.auth.notifications.navigateToNotifications
import com.twilighty.yuyu.feature.auth.notifications.notificationsScreen
import com.twilighty.yuyu.feature.broadcasts.navigation.broadcastsGraph
import com.twilighty.yuyu.feature.broadcasts.navigation.navigateToBroadcastCompose
import com.twilighty.yuyu.feature.broadcasts.navigation.navigateToBroadcastHistory
import com.twilighty.yuyu.feature.checkin.navigation.checkInGraph
import com.twilighty.yuyu.feature.judging.navigation.judgingGraph
import com.twilighty.yuyu.feature.judging.navigation.navigateToJudgeSubmissions
import com.twilighty.yuyu.feature.judging.navigation.navigateToJudgingEvents
import com.twilighty.yuyu.feature.checkin.navigation.navigateToOpenStation
import com.twilighty.yuyu.feature.checkin.navigation.navigateToScanner
import com.twilighty.yuyu.feature.checkin.navigation.navigateToStationUnlock
import com.twilighty.yuyu.feature.checkin.navigation.stationGraph
import com.twilighty.yuyu.feature.organiser.navigation.OrganiserExternalNavigation
import com.twilighty.yuyu.feature.organiser.navigation.OrganiserGraph
import com.twilighty.yuyu.feature.organiser.navigation.OrganiserHomeRoute
import com.twilighty.yuyu.feature.organiser.navigation.organiserGraph
import com.twilighty.yuyu.navigation.DeepLink
import com.twilighty.yuyu.navigation.SignedOutLinks
import com.twilighty.yuyu.push.PushPermissionPrompt
import kotlinx.serialization.Serializable

/** Debug-only design-system gallery (reached from Account). */
@Serializable
data object DesignGalleryRoute

private enum class TopLevel(val label: String, val icon: ImageVector, val graph: Any) {
    Explore("Explore", Icons.Outlined.Explore, ExploreGraph),
    Tickets("Tickets", Icons.Outlined.ConfirmationNumber, AttendeeGraph),
    Organise("Organise", Icons.Outlined.Groups, OrganiserGraph),
    Account("Account", Icons.Outlined.AccountCircle, AccountRoute),
}

@Composable
fun YuyuApp(state: AppUiState, viewModel: AppViewModel) {
    val c = YuyuTheme.colors
    // Cross-fade between loading, signed-out and signed-in, keyed on the kind
    // of session so token refreshes inside a session don't re-animate.
    YuyuStateTransition(
        targetState = state.session,
        modifier = Modifier.fillMaxSize().background(c.bgCanvas),
        contentKey = { session ->
            when (session) {
                SessionState.Loading -> "loading"
                SessionState.NoServer, is SessionState.SignedOut -> "signedOut"
                is SessionState.SignedIn -> "signedIn"
            }
        },
        label = "session",
    ) { session ->
        when (session) {
            SessionState.Loading -> Box(Modifier.fillMaxSize().background(c.bgCanvas))
            SessionState.NoServer, is SessionState.SignedOut -> SignedOutHost(hasServer = session !is SessionState.NoServer, viewModel = viewModel)
            is SessionState.SignedIn -> SignedInApp(state, viewModel)
        }
    }
}

@Composable
private fun SignedOutHost(hasServer: Boolean, viewModel: AppViewModel) {
    // Recreated whenever the step changes; the state (not navigation) decides the screen.
    val navController = rememberNavController()
    val transitions = YuyuNavTransitions(reduced = LocalReducedMotion.current)
    NavHost(
        navController = navController,
        startDestination = if (hasServer) SignInRoute else ServerSetupRoute,
        modifier = Modifier.fillMaxSize().background(YuyuTheme.colors.bgCanvas),
        enterTransition = transitions.enter,
        exitTransition = transitions.exit,
        popEnterTransition = transitions.popEnter,
        popExitTransition = transitions.popExit,
    ) {
        signedOutGraph(onOpenStation = { navController.navigateToOpenStation() })
        // Door stations need no account: volunteers open them from a station link.
        stationGraph(navController)
        // Nor do feedback forms: guests open their personal link from an email.
        feedbackScreen(navController)
    }
    LaunchedEffect(hasServer) {
        // Only move when the step really changed (e.g. server saved, or "Use a different server").
        val current = navController.currentDestination ?: return@LaunchedEffect
        val onTarget = if (hasServer) current.hasRoute<SignInRoute>() else current.hasRoute<ServerSetupRoute>()
        if (!onTarget) {
            navController.navigate(if (hasServer) SignInRoute else ServerSetupRoute) {
                popUpTo(navController.graph.id) { inclusive = true }
            }
        }
    }
    // After the step check above (effects run in order), so it isn't undone by it.
    val pending by viewModel.pendingDeepLink.collectAsStateWithLifecycle()
    LaunchedEffect(pending, hasServer) {
        val link = pending
        if (!hasServer || !SignedOutLinks.opensWithoutAccount(link)) return@LaunchedEffect
        viewModel.consumeDeepLink()
        when (link) {
            is DeepLink.Station -> navController.navigateToStationUnlock(link.orgSlug, link.eventSlug)
            is DeepLink.Feedback -> navController.navigateToFeedback(link.orgSlug, link.eventSlug, link.ticketToken)
            else -> Unit
        }
    }
}

@Composable
private fun SignedInApp(state: AppUiState, viewModel: AppViewModel) {
    val navController = rememberNavController()
    val backStack by navController.currentBackStackEntryAsState()
    val destination = backStack?.destination
    val snackbar = remember { SnackbarHostState() }
    val pending by viewModel.pendingDeepLink.collectAsStateWithLifecycle()
    val context = LocalContext.current

    LaunchedEffect(pending) {
        val link = pending ?: return@LaunchedEffect
        viewModel.consumeDeepLink()
        when (link) {
            is DeepLink.Ticket -> navController.navigateToTicket(link.token)
            is DeepLink.Event -> navController.navigateToEventDetail(link.orgSlug, link.eventSlug)
            is DeepLink.Feedback -> navController.navigateToFeedback(link.orgSlug, link.eventSlug, link.ticketToken)
            is DeepLink.Station -> navController.navigateToStationUnlock(link.orgSlug, link.eventSlug)
            is DeepLink.Discover -> navController.navigateToDiscover(link.query)
            is DeepLink.ShortCode -> {
                val target = viewModel.resolveShortLink(link.code)
                if (target != null) {
                    navController.navigateToEventDetail(target.orgSlug, target.eventSlug)
                } else {
                    snackbar.showSnackbar("That link doesn't lead to an event.")
                }
            }
            is DeepLink.OpenInBrowser -> com.twilighty.yuyu.core.designsystem.util.openInBrowser(context, link.url)
            DeepLink.MyTickets -> navController.navigate(AttendeeGraph) {
                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                launchSingleTop = true
                restoreState = true
            }
            DeepLink.Notifications -> navController.navigateToNotifications()
        }
    }

    // Asks for the notification permission once, after this phone first registered for push.
    PushPermissionPrompt()

    val tabs = TopLevel.entries.filter { it != TopLevel.Organise || state.showOrganise }
    val showBottomBar = destination != null && isTopLevelDestination(destination)
    val reduced = LocalReducedMotion.current
    val transitions = remember(reduced) { YuyuNavTransitions(reduced, ::isTopLevelDestination) }

    Scaffold(
        containerColor = YuyuTheme.colors.bgCanvas,
        contentWindowInsets = WindowInsets(0),
        snackbarHost = { YuyuSnackbarHost(snackbar) },
        bottomBar = {
            AnimatedVisibility(
                visible = showBottomBar,
                enter = if (reduced) fadeIn() else slideInVertically(YuyuSpecs.standard()) { it } + fadeIn(YuyuSpecs.standard()),
                exit = if (reduced) fadeOut() else slideOutVertically(YuyuSpecs.standard(200)) { it } + fadeOut(YuyuSpecs.standard(200)),
            ) {
                YuyuBottomBar(tabs, destination, navController)
            }
        },
    ) { padding ->
        NavHost(
            navController = navController,
            // Explore first, as on iOS.
            startDestination = ExploreGraph,
            modifier = Modifier.fillMaxSize().padding(padding),
            enterTransition = transitions.enter,
            exitTransition = transitions.exit,
            popEnterTransition = transitions.popEnter,
            popExitTransition = transitions.popExit,
        ) {
            exploreGraph(navController)
            attendeeGraph(navController)
            organiserGraph(
                navController,
                OrganiserExternalNavigation(
                    openScanner = navController::navigateToScanner,
                    openStation = navController::navigateToStationUnlock,
                    openBroadcastCompose = navController::navigateToBroadcastCompose,
                    openBroadcastHistory = navController::navigateToBroadcastHistory,
                    openPublicEvent = { org, event -> navController.navigateToEventDetail(org, event) },
                    openJudging = navController::navigateToJudgeSubmissions,
                    openJudgingEvents = navController::navigateToJudgingEvents,
                ),
            )
            checkInGraph(navController)
            broadcastsGraph(navController)
            judgingGraph(navController)
            accountScreen(
                onOpenDesignGallery = { navController.navigate(DesignGalleryRoute) },
                onOpenStation = { navController.navigateToOpenStation() },
                onOpenAbout = { navController.navigate(AboutRoute) },
                onBack = navController::popBackStack,
                followingEntry = { FollowingAccountEntry(onOpen = navController::navigateToFollowing) },
                onOpenNotifications = navController::navigateToNotifications,
            )
            notificationsScreen(onBack = navController::popBackStack)
            if (BuildConfig.DEBUG) {
                composable<DesignGalleryRoute> { DesignSystemGallery(onBack = navController::popBackStack) }
            }
        }
    }
}

/** The bottom-bar tab roots; moving between them is a tab switch, not a push. */
private fun isTopLevelDestination(destination: NavDestination): Boolean =
    destination.hasRoute<ExploreRoute>() || destination.hasRoute<MyTicketsRoute>() ||
        destination.hasRoute<OrganiserHomeRoute>() || destination.hasRoute<AccountRoute>()

@Composable
private fun YuyuBottomBar(tabs: List<TopLevel>, destination: NavDestination?, navController: NavHostController) {
    val c = YuyuTheme.colors
    NavigationBar(containerColor = c.bgCanvas, contentColor = c.text, tonalElevation = androidx.compose.ui.unit.Dp(0f)) {
        tabs.forEach { tab ->
            val selected = destination?.hierarchy?.any { it.hasRoute(tab.graph::class) } == true
            NavigationBarItem(
                selected = selected,
                onClick = {
                    navController.navigate(tab.graph) {
                        popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                        launchSingleTop = true
                        restoreState = true
                    }
                },
                icon = { Icon(tab.icon, contentDescription = null) },
                label = { Text(tab.label, style = YuyuTheme.typography.chip) },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = c.text,
                    selectedTextColor = c.text,
                    indicatorColor = c.bgEmphasis,
                    unselectedIconColor = c.textMuted,
                    unselectedTextColor = c.textMuted,
                ),
            )
        }
    }
}
