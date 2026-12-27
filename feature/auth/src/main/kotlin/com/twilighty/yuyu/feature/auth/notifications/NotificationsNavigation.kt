package com.twilighty.yuyu.feature.auth.notifications

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import com.twilighty.yuyu.core.data.repository.PushRepository
import com.twilighty.yuyu.core.designsystem.component.ListRow
import com.twilighty.yuyu.core.designsystem.component.SectionHeader
import com.twilighty.yuyu.core.designsystem.component.YuyuCard
import com.twilighty.yuyu.core.designsystem.motion.appearOnEnter
import com.twilighty.yuyu.core.network.capability.FeatureSupport
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

/** Account → Notifications (push devices, contract 1.10.0; pulled notifications, provisional 1.11.0). */
@Serializable
data object NotificationsRoute

fun NavController.navigateToNotifications() = navigate(NotificationsRoute) { launchSingleTop = true }

fun NavGraphBuilder.notificationsScreen(onBack: () -> Unit) {
    composable<NotificationsRoute> { NotificationsScreen(onBack = onBack) }
}

/** Shows the Account entry only on servers that send the app notifications; asks again while the answer isn't known. */
@HiltViewModel
class NotificationsEntryViewModel @Inject constructor(
    private val repository: PushRepository,
) : ViewModel() {
    private val state = MutableStateFlow(false)
    val visible: StateFlow<Boolean> = state.asStateFlow()

    fun check() {
        if (state.value) return
        viewModelScope.launch { state.value = repository.featureSupport() == FeatureSupport.SUPPORTED }
    }
}

/** The Notifications section of the Account tab; emits nothing on servers that don't send the app notifications. */
@Composable
fun NotificationsAccountSection(
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: NotificationsEntryViewModel = hiltViewModel(),
) {
    LifecycleResumeEffect(viewModel) {
        viewModel.check()
        onPauseOrDispose { }
    }
    val visible by viewModel.visible.collectAsStateWithLifecycle()
    if (!visible) return
    Column(modifier.appearOnEnter(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SectionHeader("Notifications")
        YuyuCard(contentPadding = PaddingValues(0.dp)) {
            ListRow(
                title = "Notifications",
                supporting = "What this phone tells you, and your other devices",
                leadingIcon = Icons.Outlined.Notifications,
                showChevron = true,
                onClick = onOpen,
            )
        }
    }
}
