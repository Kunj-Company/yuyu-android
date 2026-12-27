package com.twilighty.yuyu.core.data.repository

import android.os.Build
import com.twilighty.yuyu.core.common.result.AppError
import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.common.result.map
import com.twilighty.yuyu.core.common.result.onSuccess
import com.twilighty.yuyu.core.network.api.YuyuMobileApi
import com.twilighty.yuyu.core.network.capability.FeatureSupport
import com.twilighty.yuyu.core.network.capability.MobileFeature
import com.twilighty.yuyu.core.network.capability.ServerCapabilities
import com.twilighty.yuyu.core.network.error.apiCall
import com.twilighty.yuyu.core.network.error.apiCallUnit
import com.twilighty.yuyu.core.network.model.AckPushMessagesRequest
import com.twilighty.yuyu.core.network.model.PushCategoryDto
import com.twilighty.yuyu.core.network.model.PushDeviceDto
import com.twilighty.yuyu.core.network.model.PushDevicesDto
import com.twilighty.yuyu.core.network.model.PushMessageDto
import com.twilighty.yuyu.core.network.model.RegisterPushDeviceRequest
import com.twilighty.yuyu.core.network.model.UpdatePushCategoriesRequest
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Push devices (contract 1.10.0, `me/push-devices`) with the notifications
 * the app pulls (PROVISIONAL 1.11.0, `me/push-devices/:deviceId/messages`).
 * Older servers don't have the routes: ask [featureSupport] before showing
 * anything, and register only when `available.android` is true.
 */
interface PushRepository {
    /** Whether the current server sends the app notifications to pull ([MobileFeature.PULL_NOTIFICATIONS]). */
    suspend fun featureSupport(): FeatureSupport

    /** `GET me/push-devices`: the channels that are on, the categories and the account's devices. */
    suspend fun devices(): AppResult<PushDevicesDto>

    /** Registers this phone for this session (no token); the same session gets the same device back. */
    suspend fun register(): AppResult<PushDeviceDto>

    /** `GET me/push-devices/:deviceId/messages`: the queued messages, oldest first. */
    suspend fun messages(deviceId: String): AppResult<List<PushMessageDto>>

    /** `POST me/push-devices/:deviceId/messages/ack`: these won't be fetched again. */
    suspend fun ack(deviceId: String, ids: List<String>): AppResult<Unit>

    /** Replaces the categories [deviceId] turned off. */
    suspend fun setMutedCategories(deviceId: String, muted: List<String>): AppResult<PushDeviceDto>

    /** Removes one of the account's devices; one that is already gone counts as removed. */
    suspend fun removeDevice(deviceId: String): AppResult<Unit>

    /** The categories with the server's wording, as last loaded (empty until then). */
    val categories: StateFlow<List<PushCategoryDto>>
}

@Singleton
class PushRepositoryImpl @Inject constructor(
    private val api: YuyuMobileApi,
    private val capabilities: ServerCapabilities,
) : PushRepository {
    private val categoryState = MutableStateFlow<List<PushCategoryDto>>(emptyList())
    override val categories: StateFlow<List<PushCategoryDto>> = categoryState.asStateFlow()

    override suspend fun featureSupport(): FeatureSupport = capabilities.check(MobileFeature.PULL_NOTIFICATIONS)

    override suspend fun devices(): AppResult<PushDevicesDto> =
        apiCall { api.pushDevices() }.onSuccess { if (it.categories.isNotEmpty()) categoryState.value = it.categories }

    override suspend fun register(): AppResult<PushDeviceDto> =
        apiCall { api.registerPushDevice(RegisterPushDeviceRequest(deviceName = deviceName())) }.map { it.device }

    override suspend fun messages(deviceId: String): AppResult<List<PushMessageDto>> =
        apiCall { api.pushMessages(deviceId) }.map { it.messages }

    override suspend fun ack(deviceId: String, ids: List<String>): AppResult<Unit> =
        apiCallUnit { api.ackPushMessages(deviceId, AckPushMessagesRequest(ids.distinct())) }

    override suspend fun setMutedCategories(deviceId: String, muted: List<String>): AppResult<PushDeviceDto> =
        apiCall { api.updatePushDevice(deviceId, UpdatePushCategoriesRequest(muted.distinct())) }.map { it.device }

    override suspend fun removeDevice(deviceId: String): AppResult<Unit> =
        when (val result = apiCallUnit { api.deletePushDevice(deviceId) }) {
            // Already removed (on the website, or by a sign-out there): the result is the same.
            is AppResult.Failure -> if (result.error is AppError.NotFound) AppResult.Success(Unit) else result
            is AppResult.Success -> result
        }

    /** "Google Pixel 8": the server shows it as "Google Pixel 8 (Android app)". */
    private fun deviceName(): String? =
        listOf(Build.MANUFACTURER, Build.MODEL).filter { !it.isNullOrBlank() }.distinct()
            .joinToString(" ").take(MAX_DEVICE_NAME).ifBlank { null }

    private companion object {
        const val MAX_DEVICE_NAME = 120
    }
}
