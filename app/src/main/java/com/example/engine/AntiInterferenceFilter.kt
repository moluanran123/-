package com.example.engine

object AntiInterferenceFilter {

    private val wakePrefixes = listOf("小派", "助手", "本地助手", "小皮")

    private val videoControlKeywords = listOf(
        "下一个", "下一条", "换一个", "滑走", "往下滑", "刷下一个",
        "上一个", "上一条", "往回滑", "返回上个",
        "点赞", "双击", "暂停视频", "继续播放"
    )

    sealed class FilterResult {
        data class Accepted(
            val cleanedCommand: String,
            val matchedWakeWord: String? = null
        ) : FilterResult()

        data class RejectedAsBackgroundAudio(val reason: String) : FilterResult()
    }

    fun filterTranscript(
        rawText: String,
        requireWakeWord: Boolean,
        shortVideoFilterEnabled: Boolean
    ): FilterResult {
        val text = rawText.trim()
        if (text.isEmpty()) {
            return FilterResult.RejectedAsBackgroundAudio("空语音片段")
        }

        // Always allow emergency stop immediately regardless of wake word
        if (PaymentGuardrail.isStopCommand(text)) {
            return FilterResult.Accepted(cleanedCommand = text)
        }

        val matchedWake = wakePrefixes.firstOrNull { text.startsWith(it) || text.contains(it) }
        val stripped = if (matchedWake != null) {
            text.substringAfter(matchedWake).trimStart('，', ',', '。', ' ', '：', ':').trim()
        } else {
            text
        }

        if (requireWakeWord && matchedWake == null) {
            return FilterResult.RejectedAsBackgroundAudio(
                "未包含唤醒词（如「小派」），已当作外放背景音过滤：「$text」"
            )
        }

        val candidate = NaturalCommandNormalizer.normalize(
            if (stripped.isNotEmpty()) stripped else text
        ).ifEmpty { stripped.ifEmpty { text } }

        if (shortVideoFilterEnabled) {
            val isLongDialogue = candidate.length > 14 && matchedWake == null
            if (isLongDialogue) {
                return FilterResult.RejectedAsBackgroundAudio(
                    "刷视频长句过滤：疑似视频对白（「$candidate」），已忽略"
                )
            }
        }

        return FilterResult.Accepted(
            cleanedCommand = candidate,
            matchedWakeWord = matchedWake
        )
    }

    fun isShortVideoGestureCommand(command: String): Boolean {
        val lower = command.trim().lowercase()
        return videoControlKeywords.any { lower.contains(it) }
    }
}
