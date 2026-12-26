package com.twilighty.yuyu.feature.auth.notifications

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Computer
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.PhoneIphone
import androidx.compose.material.icons.outlined.SettingsSuggest
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.twilighty.yuyu.core.designsystem.brand.DotFaceMood
import com.twilighty.yuyu.core.designsystem.component.ConfirmDialog
import com.twilighty.yuyu.core.designsystem.component.ErrorState
import com.twilighty.yuyu.core.designsystem.component.ListRow
import com.twilighty.yuyu.core.designsystem.component.LoadingState
import com.twilighty.yuyu.core.designsystem.component.MessageState
import com.twilighty.yuyu.core.designsystem.component.SectionHeader
import com.twilighty.yuyu.core.designsystem.component.YuyuButton
import com.twilighty.yuyu.core.designsystem.component.YuyuButtonSize
import com.twilighty.yuyu.core.designsystem.component.YuyuButtonVariant
import com.twilighty.yuyu.core.designsystem.component.YuyuCard
import com.twilighty.yuyu.core.designsystem.component.YuyuCardTone
import com.twilighty.yuyu.core.designsystem.component.YuyuSnackbarHost
import com.twilighty.yuyu.core.designsystem.component.YuyuSwitchRow
import com.twilighty.yuyu.core.designsystem.component.YuyuTopBar
import com.twilighty.yuyu.core.designsystem.motion.YuyuSpecs
import com.twilighty.yuyu.core.designsystem.motion.YuyuStateTransition
import com.twilighty.yuyu.core.designsystem.motion.rememberEntranceState
import com.twilighty.yuyu.core.designsystem.motion.staggeredEntrance
import com.twilighty.yuyu.core.designsystem.theme.YuyuTheme
import com.twilighty.yuyu.core.network.model.PushDeviceDto
import com.twilighty.yuyu.core.network.model.PushPlatform

@Composable
fun NotificationsScreen(
    onBack: () -> Unit,
    viewModel: NotificationsViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            viewModel.messageShown()
        }
    }

    // Android's switch for this app, read again whenever the screen comes back (from Settings, say).
    var osEnabled by remember { mutableStateOf(notificationsAllowed(context)) }
    var deniedHere by rememberSaveable { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        osEnabled = notificationsAllowed(context)
        onPauseOrDispose { }
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        osEnabled = notificationsAllowed(context)
        if (!granted) deniedHere = true
    }
    // Whether Android may hold back the background fetch to save battery; read again on return from Settings.
    var batteryRestricted by remember { mutableStateOf(batteryOptimised(context)) }
    LifecycleResumeEffect(Unit) {
        batteryRestricted = batteryOptimised(context)
        onPauseOrDispose { }
    }
    // Android 13+ can still show its permission dialog; otherwise (or after a refusal) only Settings can turn them on.
    val canRequest = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !deniedHere &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED

    Scaffold(
        topBar = { YuyuTopBar("Notifications", onBack = onBack) },
        snackbarHost = { YuyuSnackbarHost(snackbar) },
        containerColor = YuyuTheme.colors.bgCanvas,
    ) { padding ->
        YuyuStateTransition(
            targetState = state.content,
            modifier = Modifier.fillMaxSize().padding(padding),
            contentKey = { it::class },
            label = "notifications",
        ) { content ->
            when (content) {
                NotificationsContent.Loading -> LoadingState(label = "Loading notifications")
                NotificationsContent.ServerUnsupported -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    MessageState(
                        DotFaceMood.Sleepy,
                        title = "Not on this server yet",
                        body = "Your Yuyu server doesn't send notifications to the app yet. They'll be here once it's updated.",
                    )
                }
                is NotificationsContent.Error -> ErrorState(content.message, title = "Couldn't load notifications", onRetry = viewModel::retry)
                is NotificationsContent.Ready -> PullToRefreshBox(
                    isRefreshing = state.refreshing,
                    onRefresh = viewModel::refresh,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    ReadyContent(
                        content = content,
                        state = state,
                        osEnabled = osEnabled,
                        canRequest = canRequest,
                        onAllow = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                viewModel.permissionAskedNow()
                                launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        },
                        onOpenSettings = { openNotificationSettings(context) },
                        batteryRestricted = batteryRestricted,
                        onOpenBatterySettings = { openBatterySettings(context) },
                        onRegister = viewModel::registerThisPhone,
                        onCategoryChange = viewModel::setCategoryEnabled,
                        onRemove = viewModel::askRemove,
                    )
                }
            }
        }
    }

    state.confirmRemove?.let { device ->
        ConfirmDialog(
            title = "Remove ${deviceTitle(device)}?",
            body = "It stops getting notifications from this account. You can turn them on there again at any time.",
            confirmLabel = "Remove",
            danger = true,
            confirmLoading = state.removing,
            onConfirm = viewModel::confirmRemove,
            onDismiss = { viewModel.askRemove(null) },
        )
    }
}

@Composable
private fun ReadyContent(
    content: NotificationsContent.Ready,
    state: NotificationsUiState,
    osEnabled: Boolean,
    canRequest: Boolean,
    onAllow: () -> Unit,
    onOpenSettings: () -> Unit,
    batteryRestricted: Boolean,
    onOpenBatterySettings: () -> Unit,
    onRegister: () -> Unit,
    onCategoryChange: (String, Boolean) -> Unit,
    onRemove: (PushDeviceDto) -> Unit,
) {
    val c = YuyuTheme.colors
    val t = YuyuTheme.typography
    val entrance = rememberEntranceState()
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .widthIn(max = 840.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            "Notifications tell you when something changes for you. Every email still arrives as before.",
            style = t.bodyUi,
            color = c.textSecondary,
        )
        if (content.channelOn) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    "The app checks your Yuyu server for new ones: about every minute while it's open, and within about " +
                        "15 minutes while it's closed (sometimes later when the phone is idle).",
                    style = t.caption,
                    color = c.textMuted,
                )
                if (batteryRestricted) {
                    YuyuButton(
                        "Battery settings",
                        onOpenBatterySettings,
                        variant = YuyuButtonVariant.Quiet,
                        size = YuyuButtonSize.Small,
                    )
                }
            }
        }

        val status = statusFor(content, state.registering, osEnabled)
        if (status != null) {
            StatusCard(
                status = status,
                canRequest = canRequest,
                registering = state.registering,
                onAllow = onAllow,
                onOpenSettings = onOpenSettings,
                onRegister = onRegister,
                modifier = Modifier.staggeredEntrance(entrance, "status", 0),
            )
        }

        val phone = content.thisPhone
        if (phone != null) {
            Column(Modifier.staggeredEntrance(entrance, "phone", 1), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionHeader("Send to this phone")
                YuyuCard(Modifier.animateContentSize(YuyuSpecs.standard()), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
                    content.categories.forEach { category ->
                        val saving = state.savingCategory == category.key
                        YuyuSwitchRow(
                            title = category.label,
                            description = if (saving) "Saving…" else category.description.ifBlank { null },
                            checked = category.key !in phone.mutedCategories,
                            onCheckedChange = { onCategoryChange(category.key, it) },
                            enabled = state.savingCategory == null,
                        )
                    }
                }
            }
        }

        Column(Modifier.staggeredEntrance(entrance, "devices", 2), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionHeader("Your other devices")
            if (content.otherDevices.isEmpty()) {
                Text(
                    "No other browsers or phones get notifications from this account. To add a browser, open Account → Notifications on the website there.",
                    style = t.bodyUi,
                    color = c.textMuted,
                )
            } else {
                YuyuCard(Modifier.animateContentSize(YuyuSpecs.standard()), contentPadding = PaddingValues(0.dp)) {
                    content.otherDevices.forEachIndexed { index, device ->
                        ListRow(
                            title = deviceTitle(device),
                            supporting = deviceDetails(device),
                            leadingIcon = platformIcon(device.platform),
                            trailing = { YuyuButton("Remove", { onRemove(device) }, variant = YuyuButtonVariant.Quiet, size = YuyuButtonSize.Small) },
                            divider = index < content.otherDevices.lastIndex,
                        )
                    }
                }
            }
        }

        Text(
            "Signing out stops notifications on this phone. Signing in again turns them back on.",
            style = t.caption,
            color = c.textMuted,
        )
        Spacer(Modifier.height(16.dp))
    }
}

/** Why this phone can't get notifications right now, most fundamental first. */
internal enum class NotificationsStatus { ChannelOff, OsDisabled, NotRegistered }

internal fun statusFor(content: NotificationsContent.Ready, registering: Boolean, osEnabled: Boolean): NotificationsStatus? = when {
    !content.channelOn -> NotificationsStatus.ChannelOff
    !osEnabled -> NotificationsStatus.OsDisabled
    content.thisPhone == null || registering -> NotificationsStatus.NotRegistered
    else -> null
}

@Composable
private fun StatusCard(
    status: NotificationsStatus,
    canRequest: Boolean,
    registering: Boolean,
    onAllow: () -> Unit,
    onOpenSettings: () -> Unit,
    onRegister: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = YuyuTheme.colors
    val t = YuyuTheme.typography
    val (title, body) = when (status) {
        NotificationsStatus.ChannelOff ->
            "Notifications for the app are off on this server" to
                "Your Yuyu server's administrators haven't turned on notifications for the Android app. Your choices are kept for when they do."
        NotificationsStatus.OsDisabled ->
            "Notifications are off for Yuyu on this phone" to
                "Allow notifications to get them here. Your choices below still apply."
        NotificationsStatus.NotRegistered ->
            if (registering) {
                "Setting up this phone…" to "This takes a moment."
            } else {
                "This phone isn't set up for notifications yet" to "Check your connection and try again."
            }
    }
    YuyuCard(modifier.animateContentSize(YuyuSpecs.standard()), tone = YuyuCardTone.Subtle) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
            Icon(
                if (status == NotificationsStatus.OsDisabled) Icons.Outlined.SettingsSuggest else Icons.Outlined.NotificationsOff,
                contentDescription = null,
                tint = c.warningFg,
                modifier = Modifier.size(22.dp),
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = t.bodyUiMedium, color = c.text, modifier = Modifier.semantics { heading() })
                Text(body, style = t.bodyUi, color = c.textSecondary)
                when (status) {
                    NotificationsStatus.OsDisabled -> {
                        Spacer(Modifier.height(4.dp))
                        if (canRequest) YuyuButton("Allow notifications", onAllow, size = YuyuButtonSize.Small)
                        YuyuButton("Open Android settings", onOpenSettings, variant = YuyuButtonVariant.Quiet, size = YuyuButtonSize.Small)
                    }
                    NotificationsStatus.NotRegistered -> {
                        Spacer(Modifier.height(4.dp))
                        YuyuButton(
                            "Try again",
                            onRegister,
                            variant = YuyuButtonVariant.Secondary,
                            size = YuyuButtonSize.Small,
                            loading = registering,
                            loadingText = "Setting up…",
                        )
                    }
                    else -> Unit
                }
            }
        }
    }
}

private fun platformIcon(platform: String): ImageVector = when (platform) {
    PushPlatform.WEB -> Icons.Outlined.Computer
    PushPlatform.ANDROID -> Icons.Outlined.PhoneAndroid
    PushPlatform.IOS -> Icons.Outlined.PhoneIphone
    else -> Icons.Outlined.Devices
}

private fun notificationsAllowed(context: Context): Boolean {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
    ) {
        return false
    }
    return NotificationManagerCompat.from(context).areNotificationsEnabled()
}

/**
 * True when Android may delay the background fetch to save battery (the app
 * isn't exempt from battery optimisation). Reading it needs no permission.
 */
private fun batteryOptimised(context: Context): Boolean {
    val power = context.getSystemService(PowerManager::class.java) ?: return false
    return !power.isIgnoringBatteryOptimizations(context.packageName)
}

/**
 * Android's battery optimisation list, where the person can exempt Yuyu
 * themselves. (Asking directly would need REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
 * which Play allows only for a few kinds of apps.) Falls back to the app info page.
 */
private fun openBatterySettings(context: Context) {
    try {
        context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
    } catch (e: ActivityNotFoundException) {
        runCatching {
            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
        }
    }
}

/** This app's notification settings, or its app info page where those can't be opened directly. */
private fun openNotificationSettings(context: Context) {
    val notifications = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
    try {
        context.startActivity(notifications)
    } catch (e: ActivityNotFoundException) {
        runCatching {
            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
        }
    }
}
