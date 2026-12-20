package com.example

import com.example.engine.AntiInterferenceFilter
import com.example.engine.CloudLlmPlanner
import com.example.engine.NaturalCommandNormalizer
import com.example.engine.PaymentGuardrail
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalPilotEngineTest {

    @Test
    fun normalizer_stripsFillersParticlesAndRepairsHomophones() {
        assertEquals("打开抖音", NaturalCommandNormalizer.normalize("帮我打开抖因呀"))
        assertEquals("停止", NaturalCommandNormalizer.normalize("麻烦亭子吧"))
        assertEquals("再来一份", NaturalCommandNormalizer.normalize("在来一份呗"))
        assertEquals("点最便宜的拉面", NaturalCommandNormalizer.normalize("帮我点一下最便宜的拉免啦"))
    }

    @Test
    fun normalizer_splitsCompoundMultiStepCommands() {
        val steps = NaturalCommandNormalizer.splitCompoundCommands("帮我筛选拉面呀，然后点第二个")
        assertEquals(listOf("筛选拉面", "点第二个"), steps)

        val steps2 = NaturalCommandNormalizer.splitCompoundCommands("点最便宜的拉面再点煎饺")
        assertEquals(listOf("点最便宜的拉面", "点煎饺"), steps2)
    }

    @Test
    fun normalizer_parsesSpatialOrdinalsAndRepeat() {
        assertEquals(0, NaturalCommandNormalizer.parseOrdinalIndex("点第一个"))
        assertEquals(1, NaturalCommandNormalizer.parseOrdinalIndex("点第2个"))
        assertEquals(-1, NaturalCommandNormalizer.parseOrdinalIndex("点下面那个"))
        assertTrue(NaturalCommandNormalizer.isRepeatLastCommand("帮我再来一份呀"))
    }

    @Test
    fun guardrail_enforcesHardBlockAndConfirmationGate() {
        val payVerdict = PaymentGuardrail.inspectActionRisk("立即支付 28 元")
        assertEquals(PaymentGuardrail.RiskLevel.HARD_BLOCKED, payVerdict.riskLevel)
        assertTrue(payVerdict.blocked)

        val sendVerdict = PaymentGuardrail.inspectActionRisk("帮我发送呀")
        assertEquals(PaymentGuardrail.RiskLevel.CONFIRM_REQUIRED, sendVerdict.riskLevel)
        assertFalse(sendVerdict.blocked)

        val deleteVerdict = PaymentGuardrail.inspectActionRisk("删除所有")
        assertEquals(PaymentGuardrail.RiskLevel.CONFIRM_REQUIRED, deleteVerdict.riskLevel)

        assertTrue(PaymentGuardrail.isStopCommand("亭子"))
        assertTrue(PaymentGuardrail.isConfirmCommand("确任"))
    }

    @Test
    fun antiInterference_filtersVideoDialogueAndAllowsEmergencyStop() {
        val rejected = AntiInterferenceFilter.filterTranscript(
            rawText = "今天天气真好我们一起去街上吃个拉面顺便看看风景吧",
            requireWakeWord = false,
            shortVideoFilterEnabled = true
        )
        assertTrue(rejected is AntiInterferenceFilter.FilterResult.RejectedAsBackgroundAudio)

        val emergencyStop = AntiInterferenceFilter.filterTranscript(
            rawText = "停止",
            requireWakeWord = true,
            shortVideoFilterEnabled = true
        )
        assertTrue(emergencyStop is AntiInterferenceFilter.FilterResult.Accepted)

        val wakeAccepted = AntiInterferenceFilter.filterTranscript(
            rawText = "小派 帮我打开抖因呀",
            requireWakeWord = true,
            shortVideoFilterEnabled = true
        )
        assertTrue(wakeAccepted is AntiInterferenceFilter.FilterResult.Accepted)
        assertEquals("打开抖音", (wakeAccepted as AntiInterferenceFilter.FilterResult.Accepted).cleanedCommand)
    }

    @Test
    fun cloudPlanner_validatesHttpsUrlsAndBlocksLocalPrivateHosts() {
        val planner = CloudLlmPlanner()

        val valid = planner.validateEndpointUrl("https://api.deepseek.com")
        assertTrue(valid is CloudLlmPlanner.UrlValidationResult.Valid)
        assertEquals(
            "https://api.deepseek.com/chat/completions",
            (valid as CloudLlmPlanner.UrlValidationResult.Valid).chatCompletionsUrl
        )

        val validV1 = planner.validateEndpointUrl("https://api.siliconflow.cn/v1/")
        assertTrue(validV1 is CloudLlmPlanner.UrlValidationResult.Valid)
        assertEquals(
            "https://api.siliconflow.cn/v1/chat/completions",
            (validV1 as CloudLlmPlanner.UrlValidationResult.Valid).chatCompletionsUrl
        )

        assertTrue(planner.validateEndpointUrl("http://api.deepseek.com") is CloudLlmPlanner.UrlValidationResult.Invalid)
        assertTrue(planner.validateEndpointUrl("https://127.0.0.1/v1") is CloudLlmPlanner.UrlValidationResult.Invalid)
        assertTrue(planner.validateEndpointUrl("https://192.168.1.10/v1") is CloudLlmPlanner.UrlValidationResult.Invalid)
        assertTrue(planner.validateEndpointUrl("https://169.254.169.254/latest") is CloudLlmPlanner.UrlValidationResult.Invalid)
        assertTrue(planner.validateEndpointUrl("https://localhost:8080") is CloudLlmPlanner.UrlValidationResult.Invalid)
    }

    @Test
    fun cloudPlanner_blocksPaymentOtpAndRedactsCardOrPhone() {
        val planner = CloudLlmPlanner()

        assertNotNull(planner.containsSensitivePrivacyData("立即支付 28 元"))
        assertNotNull(planner.containsSensitivePrivacyData("我的验证码是 492810"))
        assertNotNull(planner.containsSensitivePrivacyData("卡号 6222021001122334567"))
        assertNull(planner.containsSensitivePrivacyData("帮我推荐两样 40 元以内的拉面搭配"))

        val redacted = planner.redactSensitiveText("联系手机 13812345678，卡号 6222021001122334567")
        assertFalse(redacted.contains("13812345678"))
        assertFalse(redacted.contains("6222021001122334567"))
        assertTrue(redacted.contains("[手机号已脱敏]"))
        assertTrue(redacted.contains("[卡号已脱敏]"))
    }

    @Test
    fun cloudPlanner_parsesNormalizedGuiCoordinatesAcrossFormats() {
        val planner = CloudLlmPlanner()

        val (pt1, exp1) = planner.parseNormalizedGuiCoordinates(
            rawContent = "<point>912 118</point> 定位到右上角弹窗关闭按钮",
            imageWidth = 1080,
            imageHeight = 2400,
            modelUsed = "autoglm-phone"
        )
        assertNotNull(pt1)
        assertEquals(912, pt1!!.normX)
        assertEquals(118, pt1.normY)
        assertEquals(985, pt1.pixelX)
        assertEquals(283, pt1.pixelY)
        assertTrue(exp1.contains("关闭按钮"))

        val (pt2, _) = planner.parseNormalizedGuiCoordinates(
            rawContent = """do(action="Tap", element=[500, 250])""",
            imageWidth = 1000,
            imageHeight = 2000,
            modelUsed = "autoglm-phone"
        )
        assertNotNull(pt2)
        assertEquals(500, pt2!!.pixelX)
        assertEquals(500, pt2.pixelY)

        val (pt3, _) = planner.parseNormalizedGuiCoordinates(
            rawContent = "box [100, 200, 300, 400]",
            imageWidth = 1000,
            imageHeight = 1000,
            modelUsed = "UI-TARS-1.5-7B"
        )
        assertNotNull(pt3)
        assertEquals(200, pt3!!.normX)
        assertEquals(300, pt3.normY)

        assertTrue(planner.isGuiGroundingQuery("帮我定位右上角关闭弹窗按钮"))
        assertFalse(planner.isGuiGroundingQuery("最便宜的拉面多少钱"))
    }

    @Test
    fun cloudPlanner_cleansSenseVoiceControlTags() {
        val planner = CloudLlmPlanner()
        assertEquals(
            "打开抖音",
            planner.cleanSenseVoiceTranscript("<|zh|><|NEUTRAL|><|Speech|><|woitn|>打开抖音")
        )
        assertEquals(
            "帮我点最便宜的拉面",
            planner.cleanSenseVoiceTranscript("<|zh|><|HAPPY|>帮我点最便宜的拉面")
        )
    }

    @Test
    fun vadRecorder_encodesValidPcm16WavHeader() {
        val samples = ShortArray(160) { (it * 50 - 3000).toShort() }
        val wav = com.example.engine.VadAudioRecorder.encodePcm16ToWav(samples, sampleRate = 16000)
        assertEquals(44 + samples.size * 2, wav.size)
        assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(wav, 8, 4, Charsets.US_ASCII))
        assertEquals("fmt ", String(wav, 12, 4, Charsets.US_ASCII))
        assertEquals("data", String(wav, 36, 4, Charsets.US_ASCII))

        val payload = wav.copyOfRange(44, wav.size)
        val decoded = com.example.engine.VadAudioRecorder.decodePcm16LeBytes(payload)
        assertEquals(samples.size, decoded.size)
        assertEquals(samples[0], decoded[0])
        assertEquals(samples[159], decoded[159])
    }

    @Test
    fun screenChangeVerifier_detectsMeaningfulDelta() {
        val base = com.example.accessibility.ScreenSignature(
            width = 16,
            height = 24,
            lumaGrid = IntArray(384) { 40 }
        )
        val slightNoise = com.example.accessibility.ScreenSignature(
            width = 16,
            height = 24,
            lumaGrid = IntArray(384) { 42 }
        )
        val drawerOpened = com.example.accessibility.ScreenSignature(
            width = 16,
            height = 24,
            lumaGrid = IntArray(384) { idx -> if (idx >= 192) 220 else 40 }
        )
        assertFalse(com.example.accessibility.ScreenChangeVerifier.compareSignatures(base, slightNoise).changed)
        assertTrue(com.example.accessibility.ScreenChangeVerifier.compareSignatures(base, drawerOpened).changed)
    }

    @Test
    fun visualCoordCache_normalizesEquivalentCommands() {
        assertEquals(
            "评论",
            com.example.accessibility.VisualCoordCache.canonicalTargetKey("帮我打开评论区呀")
        )
        assertEquals(
            "评论",
            com.example.accessibility.VisualCoordCache.canonicalTargetKey("点击评论")
        )
        assertEquals(
            "右上角关闭叉号",
            com.example.accessibility.VisualCoordCache.canonicalTargetKey("点击右上角的叉号")
        )
    }
}
