package com.twilighty.yuyu.core.data.push

import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.data.repository.PushRepository
import com.twilighty.yuyu.core.network.capability.FeatureSupport
import com.twilighty.yuyu.core.network.model.PushAvailabilityDto
import com.twilighty.yuyu.core.network.model.PushCategoryDto
import com.twilighty.yuyu.core.network.model.PushDeviceDto
import com.twilighty.yuyu.core.network.model.PushDevicesDto
import com.twilighty.yuyu.core.network.model.PushMessageDto
import javax.inject.Provider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl

internal const val SERVER = "https://yuyu.example/"
internal const val ACCOUNT = "https://yuyu.example/ u1"

internal class FakeSession : PushSessionSource {
    val key = MutableStateFlow<String?>(ACCOUNT)
    val server: HttpUrl = SERVER.toHttpUrl()
    var accountLookups = 0
    override val accountKey = key
    override suspend fun signedInAccount(): PushAccount? {
        accountLookups++
        return key.value?.let { PushAccount(server, it) }
    }
}

internal class FakePushRepository : PushRepository {
    var support = FeatureSupport.SUPPORTED
    var android = true
    var devicesResult: AppResult<PushDevicesDto>? = null
    var registerResult: AppResult<PushDeviceDto> = AppResult.Success(device())
    var registers = 0
    var deviceLoads = 0

    /** Each fetch takes the next answer; the last one repeats. */
    val messageAnswers = ArrayDeque<AppResult<List<PushMessageDto>>>()
    var ackResult: AppResult<Unit> = AppResult.Success(Unit)
    val fetches = mutableListOf<String>()
    val acks = mutableListOf<Pair<String, List<String>>>()

    /** Runs inside register(), after the request "went out". */
    var onRegister: () -> Unit = {}

    override suspend fun featureSupport() = support
    override suspend fun devices(): AppResult<PushDevicesDto> {
        deviceLoads++
        return devicesResult ?: AppResult.Success(PushDevicesDto(available = PushAvailabilityDto(android = android)))
    }
    override suspend fun register(): AppResult<PushDeviceDto> {
        registers++
        onRegister()
        return registerResult
    }
    override suspend fun messages(deviceId: String): AppResult<List<PushMessageDto>> {
        fetches += deviceId
        return (if (messageAnswers.size > 1) messageAnswers.removeFirst() else messageAnswers.firstOrNull()) ?: AppResult.Success(emptyList())
    }
    override suspend fun ack(deviceId: String, ids: List<String>): AppResult<Unit> {
        acks += deviceId to ids
        return ackResult
    }
    override suspend fun setMutedCategories(deviceId: String, muted: List<String>) = error("unused")
    override suspend fun removeDevice(deviceId: String) = error("unused")
    override val categories: StateFlow<List<PushCategoryDto>> = MutableStateFlow(emptyList())

    companion object {
        fun device(id: String = "d1") = PushDeviceDto(id = id, platform = "android", createdAt = "2026-12-20T08:15:00.000Z", thisApp = true)
    }
}

internal class MemoryPullStore : PullNotificationStore {
    var accountKey: String? = null
    var device: String? = null
    val seen = mutableMapOf<String, Long>()
    var notBefore = 0L
    var cleared = 0

    override suspend fun deviceId(accountKey: String) = device.takeIf { this.accountKey == accountKey }
    override suspend fun setDeviceId(accountKey: String, deviceId: String) {
        this.accountKey = accountKey
        device = deviceId
    }
    override suspend fun clearDevice() {
        device = null
    }
    override suspend fun seenIds(): Set<String> = seen.keys.toSet()
    override suspend fun markSeen(expiries: Map<String, Long>, nowMillis: Long) {
        val pruned = pruneSeen(seen + expiries, nowMillis)
        seen.clear()
        seen.putAll(pruned)
    }
    override suspend fun notBeforeMillis() = notBefore
    override suspend fun setNotBefore(millis: Long) {
        notBefore = millis
    }
    override suspend fun clear() {
        cleared++
        accountKey = null
        device = null
        seen.clear()
        notBefore = 0
    }
}

internal class RecordingScheduler : PushFetchScheduler(Provider { error("no WorkManager in tests") }) {
    var scheduled = 0
    var cancelled = 0
    override fun schedule() {
        scheduled++
    }
    override fun cancel() {
        cancelled++
    }
}

internal class RecordingPresenter : PulledNotificationPresenter {
    var allowed = true
    val shown = mutableListOf<PushMessageDto>()
    val servers = mutableListOf<HttpUrl>()
    override fun show(message: PushMessageDto, server: HttpUrl): Boolean {
        if (!allowed) return false
        shown += message
        servers += server
        return true
    }
}

internal fun message(
    id: String,
    expiresAt: String? = "2026-12-27T12:00:00.000Z",
    title: String = "Approved",
    tag: String? = null,
    category: String = "essential",
) = PushMessageDto(
    id = id,
    kind = "registration-approved",
    category = category,
    title = title,
    body = "You're in.",
    url = "/ticket/abc",
    tag = tag,
    createdAt = "2026-12-26T12:00:00.000Z",
    expiresAt = expiresAt,
)
