package com.twilighty.yuyu.feature.attendee

import com.twilighty.yuyu.core.common.result.AppError
import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.feature.attendee.common.certificateResult
import com.twilighty.yuyu.feature.attendee.common.readBounded
import java.io.ByteArrayInputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CertificateDownloadTest {
    private val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())

    @Test
    fun savesOnlyJpegs() {
        val ok = certificateResult(200, "image/jpeg", null, 3) { jpeg }
        assertArrayEquals(jpeg, (ok as AppResult.Success).data)
        val html = certificateResult(200, "text/html; charset=utf-8", null, 10) { error("must not read") }
        assertTrue((html as AppResult.Failure).error is AppError.Unknown)
        // Without a Content-Type the bytes decide.
        assertTrue(certificateResult(200, null, null, -1) { jpeg } is AppResult.Success)
        assertTrue(certificateResult(200, null, null, -1) { "<html>".toByteArray() } is AppResult.Failure)
        assertTrue(certificateResult(200, "image/jpeg", null, -1) { ByteArray(0) } is AppResult.Failure)
    }

    @Test
    fun busyAndRateLimitedCarryTheWait() {
        val limited = certificateResult(429, "text/plain", "60", -1) { null } as AppResult.Failure
        assertEquals(AppError.RateLimited("Too many certificate downloads.", 60), limited.error)
        val busy = certificateResult(503, "text/plain", "30", -1) { null } as AppResult.Failure
        assertEquals(30L, (busy.error as AppError.RateLimited).retryAfterSeconds)
        assertTrue((certificateResult(404, null, null, -1) { null } as AppResult.Failure).error is AppError.NotFound)
        assertTrue((certificateResult(500, null, null, -1) { null } as AppResult.Failure).error is AppError.Server)
    }

    @Test
    fun oversizedBodiesAreRefused() {
        assertTrue(certificateResult(200, "image/jpeg", null, 11L * 1024 * 1024) { error("must not read") } is AppResult.Failure)
        assertNull(readBounded(ByteArrayInputStream(ByteArray(11)), limit = 10))
        assertEquals(10, readBounded(ByteArrayInputStream(ByteArray(10)), limit = 10)!!.size)
        // A body without a length is bounded while reading.
        assertTrue(certificateResult(200, "image/jpeg", null, -1) { null } is AppResult.Failure)
    }
}
