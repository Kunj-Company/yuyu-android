package com.twilighty.yuyu.feature.auth.navigation

import androidx.compose.runtime.Composable
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import com.twilighty.yuyu.feature.auth.about.AboutScreen
import com.twilighty.yuyu.feature.auth.account.AccountScreen
import com.twilighty.yuyu.feature.auth.server.ServerSetupScreen
import com.twilighty.yuyu.feature.auth.signin.SignInScreen
import kotlinx.serialization.Serializable

/** Pick the Yuyu server (shown while no server is saved). */
@Serializable
data object ServerSetupRoute

/** Email/password (+ code step) and Google sign-in (shown while signed out). */
@Serializable
data object SignInRoute

/** Bottom-nav "Account" tab. */
@Serializable
data object AccountRoute

/**
 * Signed-out destinations. Success needs no navigation callback: the session
 * state changes and `:app` swaps to the signed-in UI.
 */
fun NavGraphBuilder.signedOutGraph(onOpenStation: () -> Unit) {
    composable<ServerSetupRoute> { ServerSetupScreen() }
    composable<SignInRoute> { SignInScreen(onOpenStation = onOpenStation) }
}

/** About Yuyu: version, contributors and changelog (from Account). */
@Serializable
data object AboutRoute

/** The Account tab. [onOpenDesignGallery] is only reachable in debug builds. */
fun NavGraphBuilder.accountScreen(
    onOpenDesignGallery: () -> Unit,
    onOpenStation: () -> Unit,
    onOpenAbout: () -> Unit,
    onBack: () -> Unit,
    followingEntry: @Composable () -> Unit = {},
    onOpenNotifications: () -> Unit = {},
) {
    composable<AccountRoute> {
        AccountScreen(
            onOpenDesignGallery = onOpenDesignGallery,
            onOpenStation = onOpenStation,
            onOpenAbout = onOpenAbout,
            followingEntry = followingEntry,
            onOpenNotifications = onOpenNotifications,
        )
    }
    composable<AboutRoute> { AboutScreen(onBack = onBack) }
}
