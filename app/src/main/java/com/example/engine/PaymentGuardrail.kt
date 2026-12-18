package com.example.engine

object PaymentGuardrail {

    enum class RiskLevel {
        SAFE,
        CONFIRM_REQUIRED,
        HARD_BLOCKED
    }

    private val paymentKeywords = listOf(
        "支付", "付款", "转账", "汇款", "买单", "结算", "收银", "充值",
        "下单并付款", "确认付款", "立即支付", "去支付", "微信支付", "支付宝",
        "红包", "银行卡", "信用卡", "免密", "打款",
        "pay", "payment", "checkout", "purchase", "transfer", "billing", "buy now"
    )

    private val highRiskIrreversibleKeywords = listOf(
        "删除全部", "清空全部", "删除所有", "清空所有", "删除", "删掉", "清空", "卸载",
        "发送", "发消息", "发短信", "群发", "发布", "发朋友圈",
        "拨打", "打电话", "呼叫"
    )

    private val stopKeywords = listOf(
        "停止", "暂停", "取消", "中止", "别点", "停下", "不要", "算了", "stop", "cancel", "abort"
    )

    private val confirmKeywords = listOf(
        "确认", "确定", "是的", "继续执行", "同意", "放行", "confirm", "yes"
    )

    data class GuardrailVerdict(
        val blocked: Boolean,
        val riskLevel: RiskLevel = if (blocked) RiskLevel.HARD_BLOCKED else RiskLevel.SAFE,
        val matchedKeyword: String? = null,
        val reason: String = ""
    )

    fun isStopCommand(command: String): Boolean {
        val normalized = NaturalCommandNormalizer.normalize(command).lowercase()
        if (normalized.isEmpty()) return false
        return stopKeywords.any { normalized == it || normalized.startsWith(it) || normalized.contains("停止") }
    }

    fun isConfirmCommand(command: String): Boolean {
        val normalized = NaturalCommandNormalizer.normalize(command).lowercase()
        if (normalized.isEmpty()) return false
        return confirmKeywords.any { normalized == it || normalized.startsWith(it) }
    }

    fun inspectCommand(command: String): GuardrailVerdict {
        val normalized = NaturalCommandNormalizer.normalize(command).ifEmpty { command.trim() }.lowercase()
        val hit = paymentKeywords.firstOrNull { normalized.contains(it) }
        return if (hit != null) {
            GuardrailVerdict(
                blocked = true,
                riskLevel = RiskLevel.HARD_BLOCKED,
                matchedKeyword = hit,
                reason = "检测到敏感资金/支付指令「$hit」，已触发本地安全围栏并在执行前阻断。"
            )
        } else {
            GuardrailVerdict(blocked = false, riskLevel = RiskLevel.SAFE)
        }
    }

    /**
     * Checks both hard-blocked financial keywords and irreversible social/data/call operations
     * that require explicit user confirmation before execution.
     */
    fun inspectActionRisk(command: String): GuardrailVerdict {
        val hard = inspectCommand(command)
        if (hard.blocked) return hard

        val normalized = NaturalCommandNormalizer.normalize(command).ifEmpty { command.trim() }.lowercase()
        val highRiskHit = highRiskIrreversibleKeywords.firstOrNull { normalized.contains(it) }
        return if (highRiskHit != null) {
            GuardrailVerdict(
                blocked = false,
                riskLevel = RiskLevel.CONFIRM_REQUIRED,
                matchedKeyword = highRiskHit,
                reason = "检测到不可逆操作「$highRiskHit」（外发消息/删除/外呼/重置），为防误触需人工确认或语音说「确认」后放行。"
            )
        } else {
            GuardrailVerdict(blocked = false, riskLevel = RiskLevel.SAFE)
        }
    }

    fun inspectNodeLabel(label: String, isPaymentProtected: Boolean): GuardrailVerdict {
        if (isPaymentProtected) {
            return GuardrailVerdict(
                blocked = true,
                riskLevel = RiskLevel.HARD_BLOCKED,
                matchedKeyword = label,
                reason = "目标节点「$label」已标记为受保护支付节点，LocalPilot 拒绝自动点击。"
            )
        }
        return inspectCommand(label)
    }
}
