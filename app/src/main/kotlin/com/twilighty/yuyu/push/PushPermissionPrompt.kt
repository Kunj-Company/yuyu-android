package com.twilighty.yuyu.push

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.twilighty.yuyu.core.data.push.PushPreferences
import com.twilighty.yuyu.core.data.push.PushRegistrar
import com.twilighty.yuyu.core.designsystem.component.ConfirmDialog
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@HiltViewModel
class PushPermissionViewModel @Inject constructor(
    registrar: PushRegistrar,
    private val preferences: PushPreferences,
) : ViewModel() {
    /** This phone just registered for push and the app hasn't asked for permission before. */
    val shouldAsk: StateFlow<Boolean> = combine(registrar.registered, preferences.permissionAsked) { registered, asked ->
        registered && !asked
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    fun asked() {
        viewModelScope.launch { preferences.markPermissionAsked() }
    }
}

/**
 * Asks for the Android 13+ notification permission once, right after this
 * phone first registered for push (so never at a cold start, and only when
 * the server sends app notifications at all). "Not now" or a refusal is
 * respected: the app doesn't ask again on its own; Account → Notifications
 * offers it again.
 */
@Composable
fun PushPermissionPrompt(viewModel: PushPermissionViewModel = hiltViewModel()) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    val context = LocalContext.current
    val shouldAsk by viewModel.shouldAsk.collectAsStateWithLifecycle()
    var showRationale by rememberSaveable { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    LaunchedEffect(shouldAsk) {
        if (!shouldAsk) return@LaunchedEffect
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (granted) viewModel.asked() else showRationale = true
    }

    if (showRationale) {
        ConfirmDialog(
            title = "Get notifications?",
            body = "Yuyu can tell you straight away when your registration is approved, an event you're going to changes, " +
                "or its organisers send a message. You choose which kinds in Account → Notifications.",
            confirmLabel = "Allow",
            dismissLabel = "Not now",
            onConfirm = {
                showRationale = false
                viewModel.asked()
                launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
            },
            onDismiss = {
                showRationale = false
                viewModel.asked()
            },
        )
    }
}
