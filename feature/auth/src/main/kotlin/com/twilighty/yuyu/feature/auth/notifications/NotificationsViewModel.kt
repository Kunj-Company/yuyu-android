package com.twilighty.yuyu.feature.auth.notifications

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.common.result.displayMessage
import com.twilighty.yuyu.core.data.push.PushPreferences
import com.twilighty.yuyu.core.data.push.PushRegistrar
import com.twilighty.yuyu.core.data.push.PushRegistrationResult
import com.twilighty.yuyu.core.data.push.PushTokenSource
import com.twilighty.yuyu.core.data.repository.PushRepository
import com.twilighty.yuyu.core.network.capability.FeatureSupport
import com.twilighty.yuyu.core.network.model.PushCategoryDto
import com.twilighty.yuyu.core.network.model.PushDeviceDto
import com.twilighty.yuyu.core.network.model.PushDevicesDto
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface NotificationsContent {
    data object Loading : NotificationsContent

    /** The server is older than contract 1.10.0. */
    data object ServerUnsupported : NotificationsContent

    data class Error(val message: String) : NotificationsContent

    data class Ready(
        /** This build has Firebase settings. */
        val buildSupported: Boolean,
        /** The server's Android channel is on (`available.android`). */
        val channelOn: Boolean,
        val categories: List<PushCategoryDto>,
        /** The device this app session registered (`thisApp`), if any. */
        val thisPhone: PushDeviceDto?,
        /** The account's browsers and other phones. */
        val otherDevices: List<PushDeviceDto>,
    ) : NotificationsContent {
        /** Registering is possible but this phone isn't registered (yet). */
        val canRegister: Boolean get() = buildSupported && channelOn && thisPhone == null
    }
}

data class NotificationsUiState(
    val content: NotificationsContent = NotificationsContent.Loading,
    val refreshing: Boolean = false,
    /** Registering this phone after the screen found it missing. */
    val registering: Boolean = false,
    /** A category switch whose change is on its way. */
    val savingCategory: String? = null,
    val confirmRemove: PushDeviceDto? = null,
    val removing: Boolean = false,
    val message: String? = null,
)

/**
 * Account → Notifications: this phone's categories (`PATCH mutedCategories`),
 * the account's other devices with Remove, and why notifications can't arrive
 * when they can't (this build, the server, its channel; Android's permission
 * is checked by the screen).
 */
@HiltViewModel
class NotificationsViewModel @Inject constructor(
    private val repository: PushRepository,
    private val registrar: PushRegistrar,
    private val tokens: PushTokenSource,
    private val preferences: PushPreferences,
) : ViewModel() {
    private val state = MutableStateFlow(NotificationsUiState())
    val uiState: StateFlow<NotificationsUiState> = state.asStateFlow()

    /** One automatic registration per screen: a failing server must not be asked again and again. */
    private var triedRegistering = false

    init {
        load()
    }

    fun refresh() {
        if (state.value.refreshing) return
        state.update { it.copy(refreshing = true) }
        load()
    }

    fun retry() {
        state.update { it.copy(content = NotificationsContent.Loading) }
        load()
    }

    private fun load() {
        viewModelScope.launch {
            when (repository.featureSupport()) {
                FeatureSupport.UNSUPPORTED -> state.update { it.copy(content = NotificationsContent.ServerUnsupported, refreshing = false) }
                FeatureSupport.UNKNOWN -> showLoadError(UNREACHABLE)
                FeatureSupport.SUPPORTED -> when (val result = repository.devices()) {
                    is AppResult.Success -> {
                        val ready = ready(result.data)
                        state.update { it.copy(content = ready, refreshing = false) }
                        if (ready.canRegister && !triedRegistering) registerThisPhone()
                    }
                    is AppResult.Failure -> showLoadError(result.error.displayMessage)
                }
            }
        }
    }

    /** A failed refresh keeps what is on screen and says why; a failed first load shows the error. */
    private fun showLoadError(message: String) = state.update {
        if (it.content is NotificationsContent.Ready) {
            it.copy(refreshing = false, message = message)
        } else {
            it.copy(content = NotificationsContent.Error(message), refreshing = false)
        }
    }

    private fun ready(dto: PushDevicesDto) = NotificationsContent.Ready(
        buildSupported = tokens.isAvailable,
        channelOn = dto.available.android,
        categories = dto.categories,
        thisPhone = dto.devices.firstOrNull { it.thisApp },
        otherDevices = dto.devices.filterNot { it.thisApp },
    )

    /** Registers this phone (it should have been at sign-in; the server may have been off or unreachable then). */
    fun registerThisPhone() {
        if (state.value.registering) return
        triedRegistering = true
        state.update { it.copy(registering = true) }
        viewModelScope.launch {
            val result = registrar.register()
            val devices = repository.devices()
            state.update { current ->
                val content = (devices as? AppResult.Success)?.data?.let(::ready) ?: current.content
                current.copy(
                    content = content,
                    registering = false,
                    // The other outcomes are explained by the status card the reloaded state shows.
                    message = if (result == PushRegistrationResult.Failed) "This phone couldn't be set up for notifications. Try again." else null,
                )
            }
        }
    }

    /** Turns [category] on or off for this phone. */
    fun setCategoryEnabled(category: String, enabled: Boolean) {
        val ready = state.value.content as? NotificationsContent.Ready ?: return
        val device = ready.thisPhone ?: return
        if (state.value.savingCategory != null) return
        val muted = if (enabled) device.mutedCategories - category else (device.mutedCategories + category).distinct()
        val optimistic = device.copy(mutedCategories = muted)
        state.update { it.copy(content = ready.copy(thisPhone = optimistic), savingCategory = category) }
        viewModelScope.launch {
            val result = repository.setMutedCategories(device.id, muted)
            state.update { current ->
                val now = current.content as? NotificationsContent.Ready
                when (result) {
                    is AppResult.Success -> current.copy(
                        content = now?.copy(thisPhone = result.data) ?: current.content,
                        savingCategory = null,
                    )
                    is AppResult.Failure -> current.copy(
                        content = now?.copy(thisPhone = device) ?: current.content,
                        savingCategory = null,
                        message = result.error.displayMessage,
                    )
                }
            }
        }
    }

    fun askRemove(device: PushDeviceDto?) = state.update { it.copy(confirmRemove = device) }

    fun confirmRemove() {
        val device = state.value.confirmRemove ?: return
        if (state.value.removing) return
        state.update { it.copy(removing = true) }
        viewModelScope.launch {
            val result = repository.removeDevice(device.id)
            state.update { current ->
                val ready = current.content as? NotificationsContent.Ready
                when (result) {
                    is AppResult.Success -> current.copy(
                        content = ready?.copy(otherDevices = ready.otherDevices.filterNot { it.id == device.id }) ?: current.content,
                        confirmRemove = null,
                        removing = false,
                        message = "${deviceTitle(device)} removed.",
                    )
                    is AppResult.Failure -> current.copy(removing = false, confirmRemove = null, message = result.error.displayMessage)
                }
            }
        }
    }

    /** The person asked for the permission here: the app won't also ask on its own. */
    fun permissionAskedNow() {
        viewModelScope.launch { preferences.markPermissionAsked() }
    }

    fun messageShown() = state.update { it.copy(message = null) }

    private companion object {
        const val UNREACHABLE = "We couldn't reach your Yuyu server. Check your connection and try again."
    }
}
