package com.example.engine

object NaturalCommandNormalizer {

    private val leadingFillers = listOf(
        "麻烦你", "麻烦", "请帮我", "请问", "帮我", "替我", "给我", "为我",
        "我想", "我要", "能不能", "可以帮我", "可以", "你帮我", "先帮我", "顺便帮我",
        "那个啥", "那个", "这个啥", "就是", "然后", "那个呢",
        "嗯", "呃", "啊", "哎", "喂", "哈喽"
    )

    private val trailingParticles = setOf(
        '呀', '啊', '吧', '呢', '哦', '喔', '嘛', '咯', '哈', '啦', '呗', '哟', '么', '吗',
        '。', '，', ',', '.', '！', '!', '？', '?', '、', ' '
    )

    // Common Chinese ASR homophone / noisy-environment typos repaired deterministically
    private val homophoneRepairs = mapOf(
        "抖因" to "抖音",
        "斗音" to "抖音",
        "抖阴" to "抖音",
        "魏信" to "微信",
        "微辛" to "微信",
        "威信" to "微信",
        "每团" to "美团",
        "煤团" to "美团",
        "知付宝" to "支付宝",
        "支附宝" to "支付宝",
        "直付" to "支付",
        "挺止" to "停止",
        "停之" to "停止",
        "亭子" to "停止",
        "确任" to "确认",
        "却认" to "确认",
        "山除" to "删除",
        "轻空" to "清空",
        "下衣个" to "下一个",
        "下伊个" to "下一个",
        "上衣个" to "上一个",
        "第衣个" to "第一个",
        "在来一份" to "再来一份",
        "在点一个" to "再点一个",
        "设至" to "设置",
        "摄制" to "设置",
        "相鸡" to "相机",
        "象机" to "相机",
        "拉免" to "拉面",
        "最偏一" to "最便宜",
        "最便以" to "最便宜"
    )

    private val vagueDeicticPhrases = listOf(
        "这个东西", "那个东西", "这个玩意", "那个玩意", "这玩意", "那玩意",
        "这个应用", "那个应用", "这个软件", "那个软件", "这个页面", "那个页面",
        "这个", "那个", "它"
    )

    private val chineseOrdinalMap = mapOf(
        "第一个" to 0, "第1个" to 0, "第一项" to 0, "第一道" to 0, "最上面" to 0, "上面那个" to 0, "顶上那个" to 0,
        "第二个" to 1, "第2个" to 1, "第二项" to 1, "第二道" to 1,
        "第三个" to 2, "第3个" to 2, "第三项" to 2, "第三道" to 2,
        "第四个" to 3, "第4个" to 3, "第四项" to 3, "第四道" to 3,
        "第五个" to 4, "第5个" to 4, "第五项" to 4, "第五道" to 4,
        "第六个" to 5, "第6个" to 5, "第六项" to 5, "第六道" to 5
    )

    /**
     * Strips conversational Chinese prefixes, softeners ("一下"), trailing modal particles,
     * and repairs common noisy-environment ASR homophone typos.
     */
    fun normalize(raw: String): String {
        var text = raw.trim()
        if (text.isEmpty()) return ""

        for ((typo, canonical) in homophoneRepairs) {
            if (text.contains(typo)) {
                text = text.replace(typo, canonical)
            }
        }

        text = stripTrailingParticles(text)

        var changed = true
        while (changed && text.isNotEmpty()) {
            changed = false
            for (prefix in leadingFillers) {
                if (text.startsWith(prefix)) {
                    text = text.removePrefix(prefix).trimStart('，', ',', ' ', '：', ':')
                    changed = true
                    break
                }
            }
        }

        text = text
            .replace("一下子", "")
            .replace("一下", "")
            .replace("帮我", "")
            .replace("给我", "")
            .trim()

        text = stripTrailingParticles(text)
        return text
    }

    /**
     * Splits compound Chinese utterances ("筛选拉面，然后点第二个") into ordered pipeline steps
     * while preserving single-sentence questions or menu queries intact.
     */
    fun splitCompoundCommands(raw: String): List<String> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return emptyList()

        var repaired = trimmed
        for ((typo, canonical) in homophoneRepairs) {
            if (repaired.contains(typo)) {
                repaired = repaired.replace(typo, canonical)
            }
        }

        if (!repaired.contains("然后") && !repaired.contains("接着") && !repaired.contains("并且") &&
            !repaired.contains("顺便") && !repaired.contains("再点") && !repaired.contains("再去") &&
            !repaired.contains("，") && !repaired.contains(",")
        ) {
            return listOf(repaired)
        }

        // Preserve "再" prefix when splitting "筛选拉面再点第二个" -> ["筛选拉面", "点第二个"]
        val tokenized = repaired
            .replace("然后再去", "|")
            .replace("然后再", "|")
            .replace("然后", "|")
            .replace("接着再", "|")
            .replace("接着", "|")
            .replace("并且", "|")
            .replace("顺便", "|")
            .replace("再去", "|去")
            .replace("再点", "|点")
            .replace("，", "|")
            .replace(",", "|")

        val parts = tokenized.split("|")
            .map { normalize(it).ifEmpty { it.trim() } }
            .filter { it.isNotBlank() }
            .take(4)

        return if (parts.isEmpty()) listOf(repaired) else parts
    }

    /**
     * Resolves spatial/ordinal references ("第一个", "第二个", "下面那个", "最后一个").
     * Returns null if not an ordinal expression, or -1 to signify "last item".
     */
    fun parseOrdinalIndex(command: String): Int? {
        val cleaned = normalize(command)
        if (cleaned.contains("最后一个") || cleaned.contains("最下面") || cleaned.contains("下面那个") || cleaned.contains("底下那个")) {
            return -1
        }
        chineseOrdinalMap.entries.firstOrNull { (token, _) -> cleaned.contains(token) }?.let {
            return it.value
        }
        return null
    }

    fun isRepeatLastCommand(command: String): Boolean {
        val cleaned = normalize(command)
        return cleaned.contains("再来一份") ||
            cleaned.contains("再点一份") ||
            cleaned.contains("再点一个") ||
            cleaned.contains("再来一个") ||
            cleaned.contains("重复上一")
    }

    fun isVagueDeicticTarget(target: String): Boolean {
        val cleaned = normalize(target)
        if (cleaned.isEmpty()) return true
        return vagueDeicticPhrases.any { cleaned == it || cleaned == "打开$it" || cleaned == "发送$it" || cleaned == "点$it" }
    }

    private fun stripTrailingParticles(input: String): String {
        var end = input.length
        while (end > 0 && input[end - 1] in trailingParticles) {
            end--
        }
        return input.substring(0, end).trim()
    }
}
