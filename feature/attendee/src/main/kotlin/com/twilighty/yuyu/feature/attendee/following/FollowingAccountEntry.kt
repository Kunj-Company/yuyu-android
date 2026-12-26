package com.twilighty.yuyu.feature.attendee.following

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Business
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.twilighty.yuyu.core.data.repository.FollowingRepository
import com.twilighty.yuyu.core.designsystem.component.ListRow
import com.twilighty.yuyu.core.designsystem.component.SectionHeader
import com.twilighty.yuyu.core.designsystem.component.YuyuCard
import com.twilighty.yuyu.core.designsystem.motion.appearOnEnter
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Whether the Account tab offers "Following": only when the server is known to have it. */
@HiltViewModel
class FollowingEntryViewModel @Inject constructor(private val repository: FollowingRepository) : ViewModel() {
    private val available = MutableStateFlow(false)
    val visible: StateFlow<Boolean> = available.asStateFlow()

    /** Asked on every return to the tab: an unknown answer (offline) isn't cached, so it can turn up later. */
    fun check() {
        if (available.value) return
        viewModelScope.launch { available.value = repository.isAvailable() }
    }
}

/**
 * The Account tab's "Following" section (contract 1.10.0 server release): a
 * header and a row, emitted straight into the Account column so nothing (not
 * even a gap) shows on servers without following. `:app` places it.
 */
@Composable
fun FollowingAccountEntry(onOpen: () -> Unit, viewModel: FollowingEntryViewModel = hiltViewModel()) {
    val visible by viewModel.visible.collectAsStateWithLifecycle()
    LifecycleResumeEffect(viewModel) {
        viewModel.check()
        onPauseOrDispose { }
    }
    if (!visible) return
    SectionHeader("Following", modifier = Modifier.appearOnEnter())
    YuyuCard(contentPadding = PaddingValues(0.dp), modifier = Modifier.appearOnEnter(delayMillis = 40)) {
        ListRow(
            title = "Organisations you follow",
            supporting = "Emails when they announce new events",
            leadingIcon = Icons.Outlined.Business,
            showChevron = true,
            onClick = onOpen,
        )
    }
}
