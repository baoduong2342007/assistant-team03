package vn.team03.bepnha

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.util.Base64
import javax.crypto.spec.SecretKeySpec

class SecurityHardeningTest {
    @Test fun aesGcmRoundTripsUtf8AndUsesADifferentIvForEachEncryption() {
        val cipher = testCipher()
        val plain = "Thực đơn gia đình: canh chua cá"
        val first = cipher.encrypt(plain)
        val second = cipher.encrypt(plain)

        assertNotEquals(first, second)
        val firstIv = encryptedBytes(first).take(12)
        val secondIv = encryptedBytes(second).take(12)
        assertNotEquals(firstIv, secondIv)
        assertEquals(plain, cipher.decrypt(first))
        assertEquals(plain, cipher.decrypt(second))
    }

    @Test fun aesGcmRejectsModifiedCiphertext() {
        val cipher = testCipher()
        val encoded = cipher.encrypt("Nội dung cần bảo vệ")
        val bytes = encryptedBytes(encoded)
        bytes[12] = (bytes[12].toInt() xor 1).toByte()

        assertNull(cipher.decrypt("enc:v1:" + Base64.getEncoder().encodeToString(bytes)))
    }

    @Test fun aesGcmRejectsUnknownPrefixAndMalformedBase64() {
        val cipher = testCipher()
        val encoded = cipher.encrypt("Thực đơn")

        assertNull(cipher.decrypt(encoded.replaceFirst("enc:v1:", "enc:v2:")))
        assertNull(cipher.decrypt("enc:v1:%%%"))
    }

    @Test fun privacyRedactorMasksVietnamesePhoneNumbersAndIdentifiers() {
        val examples = mapOf(
            "Gọi 0912345678" to "Gọi [SĐT đã ẩn]",
            "Gọi 038.123.4567" to "Gọi [SĐT đã ẩn]",
            "Gọi +84 912-345-678" to "Gọi [SĐT đã ẩn]",
            "Email: cook@example.test" to "Email: [email đã ẩn]",
            "CCCD: 012345678901" to "CCCD: [mã định danh đã ẩn]",
            "Thẻ ngân hàng: 4123456789012345" to "Thẻ ngân hàng: [mã định danh đã ẩn]",
            "CMND: 123456789" to "CMND: [mã định danh đã ẩn]",
            "STK: 987654321" to "STK: [mã định danh đã ẩn]",
        )
        examples.forEach { (input, expected) ->
            assertEquals(input, expected, PrivacyRedactor.redact(input))
        }
    }

    @Test fun privacyRedactorPreservesCookingQuantitiesPricesAndTimes() {
        val text = "300g, 2 quả, 50.000đ, 100000 đồng, 2026-12-03, 18:30, 15 phút"

        assertEquals(text, PrivacyRedactor.redact(text))
    }

    @Test fun gatewayOmitsFamilyNameAndRedactorMasksDietSnapshotFields() {
        val familyName = "Nhà thử nghiệm"
        val rawRequirement = "Ăn ít muối. Liên hệ cook@example.test"
        val maskedRequirement = "Ăn ít muối. Liên hệ [email đã ẩn]"
        val base = AssistantTestCatalog.state()
        val state = base.copy(
            profile = base.profile.copy(name = familyName),
            diet = DietProfile(customRequirements = listOf(CustomRequirement(rawText = rawRequirement))),
        )
        val snapshot = AssistantGateway.snapshot(
            AssistantTestCatalog.engine, state, AssistantTestCatalog.day, Screen.TODAY, null,
        )
        assertFalse(snapshot.optJSONObject("profile")?.has("name") == true)
        assertFalse(snapshot.toString().contains(familyName))
        assertEquals(rawRequirement, snapshot.getJSONObject("diet").getString("summary"))
        assertEquals(rawRequirement, dietRequirementText(snapshot.getJSONObject("diet")))

        val diet = PrivacyRedactor.redactSnapshot(snapshot).getJSONObject("diet")

        assertEquals(maskedRequirement, diet.getString("summary"))
        assertEquals(maskedRequirement, dietRequirementText(diet))
    }

    @Test fun rateLimiterEnforcesCooldownAndAllowsAtTheBoundary() {
        var now = 0L
        val limiter = AiRateLimiter(clock = { now })
        assertEquals(AiRateLimiter.Decision.Allowed, limiter.tryAcquire())

        now = 1_499L
        val blocked = limiter.tryAcquire()
        assertTrue(blocked is AiRateLimiter.Decision.Limited)
        assertTrue((blocked as AiRateLimiter.Decision.Limited).retryAfterSeconds >= 1)

        now = 1_500L
        assertEquals(AiRateLimiter.Decision.Allowed, limiter.tryAcquire())
    }

    @Test fun rateLimiterAllowsTwelveRequestsAndReopensAfterSixtySeconds() {
        var now = 0L
        val limiter = AiRateLimiter(clock = { now })
        repeat(12) { index ->
            now = index * 1_500L
            assertEquals("Request ${index + 1}", AiRateLimiter.Decision.Allowed, limiter.tryAcquire())
        }

        now = 59_999L
        val blocked = limiter.tryAcquire()
        assertTrue(blocked is AiRateLimiter.Decision.Limited)
        assertTrue((blocked as AiRateLimiter.Decision.Limited).retryAfterSeconds >= 1)

        now = 60_001L
        assertEquals(AiRateLimiter.Decision.Allowed, limiter.tryAcquire())
    }

    @Test fun appLockOnColdStartFollowsTheSetting() {
        val policy = AppLockPolicy()

        assertTrue(policy.initialLocked(enabled = true))
        assertFalse(policy.initialLocked(enabled = false))
    }

    @Test fun appLockUsesAThirtySecondGracePeriodWhenEnabled() {
        var now = 0L
        val policy = AppLockPolicy(clock = { now })

        policy.onBackgrounded()
        now += 15_000L
        assertFalse(policy.shouldLockOnForeground(enabled = true))

        policy.onBackgrounded()
        now += 30_000L
        assertFalse(policy.shouldLockOnForeground(enabled = true))

        policy.onBackgrounded()
        now += 30_001L
        assertTrue(policy.shouldLockOnForeground(enabled = true))

        policy.onBackgrounded()
        now += 30_001L
        assertFalse(policy.shouldLockOnForeground(enabled = false))
    }

    @Test fun assistantWithCloudDisabledStaysLocalWithoutOpeningProvider() = runBlocking {
        val provider = RecordingProvider()
        val service = AssistantService(AssistantTestCatalog.engine, provider)

        val reply = service.ask(
            "Tối mai đổi món canh thành canh chua cá", emptyList(), AssistantTestCatalog.context(),
            security = SecuritySettings(cloudAiEnabled = false),
        )

        assertEquals(0, provider.payloads.size)
        assertEquals(AssistantSource.LOCAL, reply.source)
        assertTrue(reply.notice.orEmpty().contains(AssistantFailureKind.LOCAL_ONLY.explanation))
    }

    @Test fun assistantRedactsQuestionHistoryAndContextBeforeOpeningProvider() = runBlocking {
        val provider = RecordingProvider()
        val service = AssistantService(AssistantTestCatalog.engine, provider)
        val personalData = "SĐT 0912345678, email cook@example.test, CCCD 012345678901"
        val maskedData = "SĐT [SĐT đã ẩn], email [email đã ẩn], CCCD [mã định danh đã ẩn]"
        val context = AssistantTestCatalog.context()
        context.getJSONObject("diet").put("summary", "Ăn ít muối. $personalData")

        val reply = service.ask(
            "Tối nay nấu gì? $personalData",
            listOf(AssistantChatMessage("user", "Thông tin đã gửi: $personalData")),
            context,
            security = SecuritySettings(cloudAiEnabled = true, piiRedactionEnabled = true),
        )

        assertEquals(AssistantSource.AI, reply.source)
        val payload = provider.payloads.single()
        assertEquals("Tối nay nấu gì? $maskedData", payload.getString("question"))
        val message = payload.getJSONArray("history").getJSONObject(0)
        assertEquals("user", message.getString("role"))
        assertEquals("Thông tin đã gửi: $maskedData", message.getString("text"))
        val diet = payload.getJSONObject("context").getJSONObject("diet")
        assertEquals("Ăn ít muối. $maskedData", diet.getString("summary"))
    }

    @Test fun assistantFallsBackLocallyWithoutOpeningProviderWhenRateLimited() = runBlocking {
        val provider = RecordingProvider()
        val service = AssistantService(AssistantTestCatalog.engine, provider)
        val limiter = AiRateLimiter(clock = { 0L })
        assertEquals(AiRateLimiter.Decision.Allowed, limiter.tryAcquire())

        val reply = service.ask(
            "Tối mai đổi món canh thành canh chua cá", emptyList(), AssistantTestCatalog.context(),
            security = SecuritySettings(cloudAiEnabled = true), rateLimiter = limiter,
        )

        assertEquals(0, provider.payloads.size)
        assertEquals(AssistantSource.LOCAL, reply.source)
        assertTrue(reply.notice.orEmpty().contains(AssistantFailureKind.RATE_LIMITED.explanation))
    }

    @Test fun usdaSearchUrlOmitsTheApiKey() {
        val url = buildSearchUrl("cá hồi", cookingMethod = "grilled", brand = "Test Brand")

        assertEquals("https", url.protocol)
        assertFalse(url.toExternalForm().contains("api_key=", ignoreCase = true))
    }

    @Test fun usdaResponseReaderRejectsMoreThan256KiB() {
        val limit = 256 * 1024
        val body = "đ".repeat(limit / 2)
        val bytes = body.toByteArray(Charsets.UTF_8)

        assertEquals(body, readBoundedUtf8(ByteArrayInputStream(bytes)))
        assertThrows(IOException::class.java) {
            readBoundedUtf8(ByteArrayInputStream(bytes + byteArrayOf(0x61)))
        }
    }

    private fun testCipher(): AesGcmCipher {
        val key = SecretKeySpec(ByteArray(32) { it.toByte() }, "AES")
        return AesGcmCipher { key }
    }

    private fun encryptedBytes(encoded: String): ByteArray {
        assertTrue(encoded.startsWith("enc:v1:"))
        return Base64.getDecoder().decode(encoded.removePrefix("enc:v1:"))
    }

    private fun dietRequirementText(diet: JSONObject): String =
        diet.getJSONArray("custom_requirements").getJSONObject(0).getString("raw_text")

    private class RecordingProvider : AssistantProvider {
        val payloads = mutableListOf<JSONObject>()

        override fun open(payload: JSONObject): AssistantSession {
            payloads += payload
            return AssistantSession { AssistantModelReply(text = "Gợi ý bữa tối") }
        }
    }
}
