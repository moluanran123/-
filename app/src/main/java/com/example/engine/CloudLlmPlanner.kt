package com.example.engine

import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Base64
import com.example.model.GuiTargetPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.URI
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.roundToInt

@Serializable
data class CloudChatMessage(
    val role: String,
    val content: String
)

@Serializable
data class CloudChatRequest(
    val model: String,
    val messages: List<CloudChatMessage>,
    val temperature: Double = 0.1,
    @SerialName("max_tokens")
    val maxTokens: Int = 380,
    val stream: Boolean = false
)

@Serializable
data class CloudChatChoice(
    val message: CloudChatMessage? = null
)

@Serializable
data class CloudChatResponse(
    val choices: List<CloudChatChoice> = emptyList()
)

@Serializable
data class CloudPlanJson(
    val kind: String = "REPLY",
    val target: String = "",
    val steps: List<String> = emptyList(),
    val reply: String = ""
)

sealed class CloudPlanResult {
    data class Success(
        val plan: CloudPlanJson,
        val latencyMs: Long,
        val modelUsed: String
    ) : CloudPlanResult()

    data class BlockedByPrivacy(val reason: String) : CloudPlanResult()
    data class Failure(val reason: String, val latencyMs: Long = 0L) : CloudPlanResult()
}

sealed class CloudOcrAnswerResult {
    data class Success(
        val answer: String,
        val latencyMs: Long,
        val modelUsed: String
    ) : CloudOcrAnswerResult()

    data class BlockedByPrivacy(val reason: String) : CloudOcrAnswerResult()
    data class Failure(val reason: String, val latencyMs: Long = 0L) : CloudOcrAnswerResult()
}

sealed class CloudGuiGroundingResult {
    data class Success(
        val target: GuiTargetPoint,
        val explanation: String,
        val latencyMs: Long,
        val modelUsed: String
    ) : CloudGuiGroundingResult()

    data class BlockedByPrivacy(val reason: String) : CloudGuiGroundingResult()
    data class Failure(val reason: String, val latencyMs: Long = 0L) : CloudGuiGroundingResult()
}

@Serializable
data class CloudAsrResponse(
    val text: String = ""
)

sealed class CloudAsrResult {
    data class Success(val text: String, val latencyMs: Long, val modelUsed: String) : CloudAsrResult()
    data class Failure(val reason: String, val latencyMs: Long = 0L) : CloudAsrResult()
}

class CloudLlmPlanner {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    sealed class UrlValidationResult {
        data class Valid(val chatCompletionsUrl: String, val host: String) : UrlValidationResult()
        data class Invalid(val message: String) : UrlValidationResult()
    }

    fun validateEndpointUrl(rawBaseUrl: String): UrlValidationResult {
        val trimmed = rawBaseUrl.trim().trimEnd('/')
        if (trimmed.isEmpty()) {
            return UrlValidationResult.Invalid("接口地址不能为空")
        }
        val uri = try {
            URI(trimmed)
        } catch (_: Throwable) {
            return UrlValidationResult.Invalid("接口地址格式无效")
        }
        val scheme = uri.scheme?.lowercase().orEmpty()
        if (scheme != "https") {
            return UrlValidationResult.Invalid("出于传输安全要求，云端接口仅允许使用 https:// 协议")
        }
        val host = uri.host?.lowercase().orEmpty()
        if (host.isEmpty()) {
            return UrlValidationResult.Invalid("接口地址缺少合法域名")
        }
        if (isDisallowedHost(host)) {
            return UrlValidationResult.Invalid("不允许指向本机或内网保留地址 ($host)")
        }
        val fullUrl = if (trimmed.endsWith("/chat/completions")) {
            trimmed
        } else {
            "$trimmed/chat/completions"
        }
        return UrlValidationResult.Valid(fullUrl, host)
    }

    private fun isDisallowedHost(host: String): Boolean {
        if (host == "localhost" || host == "127.0.0.1" || host == "::1" || host.endsWith(".local")) {
            return true
        }
        if (host.startsWith("10.") || host.startsWith("192.168.") || host.startsWith("169.254.")) {
            return true
        }
        if (host.startsWith("172.")) {
            val second = host.removePrefix("172.").substringBefore('.').toIntOrNull()
            if (second != null && second in 16..31) return true
        }
        return try {
            val addr = InetAddress.getByName(host)
            addr.isLoopbackAddress || addr.isSiteLocalAddress || addr.isLinkLocalAddress || addr.isAnyLocalAddress
        } catch (_: Throwable) {
            // Host could be offline during validation; literal rules above still guard private IPs
            false
        }
    }

    fun containsSensitivePrivacyData(text: String): String? {
        val lower = text.lowercase()
        if (PaymentGuardrail.inspectCommand(lower).blocked) {
            return "指令包含敏感资金/支付内容，本地策略禁止上传至云端"
        }
        if (Regex("""\b\d{16,19}\b""").containsMatchIn(text)) {
            return "检测到疑似银行卡号数字，已阻止上传云端"
        }
        if ((lower.contains("验证码") || lower.contains("动态码") || lower.contains("密码")) &&
            Regex("""\d{4,8}""").containsMatchIn(text)
        ) {
            return "检测到验证码/密码信息，已阻止上传云端"
        }
        return null
    }

    fun redactSensitiveText(text: String): String {
        return text
            .replace(Regex("""\b\d{16,19}\b"""), "[卡号已脱敏]")
            .replace(Regex("""\b1[3-9]\d{9}\b"""), "[手机号已脱敏]")
    }

    suspend fun pingEndpoint(
        baseUrl: String,
        apiKey: String,
        modelName: String
    ): Pair<Boolean, String> {
        val validated = validateEndpointUrl(baseUrl)
        if (validated is UrlValidationResult.Invalid) {
            return false to validated.message
        }
        if (apiKey.isBlank()) {
            return false to "请先填写 API Key 或在 AI Studio Secrets 面板设置 CLOUD_LLM_API_KEY"
        }
        val valid = validated as UrlValidationResult.Valid
        val model = modelName.trim().ifEmpty { "deepseek-chat" }

        val req = CloudChatRequest(
            model = model,
            messages = listOf(
                CloudChatMessage("user", "只回复 OK")
            ),
            temperature = 0.0,
            maxTokens = 8
        )
        return executeChatCompletion(valid.chatCompletionsUrl, apiKey, req).fold(
            onSuccess = { (reply, ms) ->
                true to "云端连通正常 ($model @ ${valid.host}) · 耗时 ${ms}ms · 回复：${reply.take(24)}"
            },
            onFailure = { err ->
                false to "连接失败：${err.message ?: "网络异常"}"
            }
        )
    }

    suspend fun planCommand(
        userCommand: String,
        installedAppLabels: List<String>,
        sandboxDishSummary: String,
        baseUrl: String,
        apiKey: String,
        modelName: String,
        privacyRedactionEnabled: Boolean
    ): CloudPlanResult {
        if (privacyRedactionEnabled) {
            containsSensitivePrivacyData(userCommand)?.let { reason ->
                return CloudPlanResult.BlockedByPrivacy(reason)
            }
        }
        val validated = validateEndpointUrl(baseUrl)
        if (validated is UrlValidationResult.Invalid) {
            return CloudPlanResult.Failure(validated.message)
        }
        if (apiKey.isBlank()) {
            return CloudPlanResult.Failure("尚未配置云端 API Key")
        }
        val valid = validated as UrlValidationResult.Valid
        val model = modelName.trim().ifEmpty { "deepseek-chat" }
        val safeCommand = if (privacyRedactionEnabled) redactSensitiveText(userCommand) else userCommand

        val systemPrompt = """
你是 LocalPilot 手机端侧控制器的“云端极速规划大脑”（非思考模式）。本地零模型路由未能直接匹配用户口语，请你只输出一个合法 JSON 对象，不要输出 markdown 代码块。
JSON 格式：
{"kind":"SANDBOX_STEPS|OPEN_APP|WEB_SEARCH|VISION_QUERY|REPLY","target":"可选目标名","steps":["可选的沙盒步骤指令"],"reply":"简短中文说明或直接回答"}

规则：
1. 绝对禁止规划任何付款、转账、结算动作。
2. 若用户想在内置餐厅沙盒点菜/筛选/找便宜的菜/多步点单，设 kind="SANDBOX_STEPS"，steps 填入可由沙盒执行的具体短指令，例如 ["筛选拉面","点经典东京酱油拉面"] 或 ["点黄金脆皮煎饺"]。
   当前沙盒菜品：$sandboxDishSummary
3. 若用户想打开某个已安装应用（最接近名称），设 kind="OPEN_APP"，target 填应用名（如 "抖音"、"微信"、"设置"）。
   已安装应用参考：${installedAppLabels.take(35).joinToString(", ")}
4. 若用户想联网查询资料/天气/新闻/攻略，设 kind="WEB_SEARCH"，target 填简洁搜索关键词。
5. 若是普通知识问答、计算或文本建议，设 kind="REPLY"，reply 给出 1-3 句清晰中文回答。
""".trimIndent()

        val req = CloudChatRequest(
            model = model,
            messages = listOf(
                CloudChatMessage("system", systemPrompt),
                CloudChatMessage("user", safeCommand)
            ),
            temperature = 0.1,
            maxTokens = 320
        )

        return executeChatCompletion(valid.chatCompletionsUrl, apiKey, req).fold(
            onSuccess = { (content, ms) ->
                val parsed = parsePlanJson(content)
                CloudPlanResult.Success(plan = parsed, latencyMs = ms, modelUsed = model)
            },
            onFailure = { err ->
                CloudPlanResult.Failure(err.message ?: "云端请求失败")
            }
        )
    }

    suspend fun answerOcrText(
        ocrText: String,
        question: String,
        baseUrl: String,
        apiKey: String,
        modelName: String,
        privacyRedactionEnabled: Boolean
    ): CloudOcrAnswerResult {
        if (privacyRedactionEnabled) {
            containsSensitivePrivacyData(question)?.let { return CloudOcrAnswerResult.BlockedByPrivacy(it) }
            containsSensitivePrivacyData(ocrText)?.let { return CloudOcrAnswerResult.BlockedByPrivacy(it) }
        }
        val validated = validateEndpointUrl(baseUrl)
        if (validated is UrlValidationResult.Invalid) {
            return CloudOcrAnswerResult.Failure(validated.message)
        }
        if (apiKey.isBlank()) {
            return CloudOcrAnswerResult.Failure("尚未配置云端 API Key")
        }
        val valid = validated as UrlValidationResult.Valid
        val model = modelName.trim().ifEmpty { "deepseek-chat" }

        val safeOcr = if (privacyRedactionEnabled) redactSensitiveText(ocrText) else ocrText
        val safeQ = if (privacyRedactionEnabled) redactSensitiveText(question) else question

        val systemPrompt = """
你是手机离线 OCR 识别后的“云端极速理解助手”（非思考模式）。下面仅传入本地 OCR 提取出来的文字，不包含原图，请严格基于文字内容简洁回答用户问题（1-3 句中文，算准价格和搭配，不要编造文字里没有的菜品）。
""".trimIndent()

        val req = CloudChatRequest(
            model = model,
            messages = listOf(
                CloudChatMessage("system", systemPrompt),
                CloudChatMessage("user", "【本地 OCR 提取文本】\n${safeOcr.take(2200)}\n\n【用户问题】$safeQ")
            ),
            temperature = 0.1,
            maxTokens = 280
        )

        return executeChatCompletion(valid.chatCompletionsUrl, apiKey, req).fold(
            onSuccess = { (content, ms) ->
                CloudOcrAnswerResult.Success(answer = content.trim(), latencyMs = ms, modelUsed = model)
            },
            onFailure = { err ->
                CloudOcrAnswerResult.Failure(err.message ?: "云端识图推理失败")
            }
        )
    }

    fun isGuiGroundingQuery(query: String): Boolean {
        val lower = query.lowercase()
        val keywords = listOf(
            "点哪里", "在哪", "哪个按钮", "图标", "弹窗", "关闭", "叉号", "跳过",
            "点赞", "评论", "收藏", "分享", "关注", "搜索框", "输入框", "位置",
            "坐标", "定位", "点击", "怎么点", "帮我找"
        )
        return keywords.any { lower.contains(it) }
    }

    suspend fun locateGuiElement(
        bitmap: Bitmap,
        instruction: String,
        baseUrl: String,
        apiKey: String,
        modelName: String,
        privacyRedactionEnabled: Boolean
    ): CloudGuiGroundingResult {
        if (privacyRedactionEnabled) {
            containsSensitivePrivacyData(instruction)?.let { reason ->
                return CloudGuiGroundingResult.BlockedByPrivacy(reason)
            }
        }
        val validated = validateEndpointUrl(baseUrl)
        if (validated is UrlValidationResult.Invalid) {
            return CloudGuiGroundingResult.Failure(validated.message)
        }
        if (apiKey.isBlank()) {
            return CloudGuiGroundingResult.Failure("尚未配置云端视觉模型 API Key")
        }
        val valid = validated as UrlValidationResult.Valid
        val model = modelName.trim().ifEmpty { "autoglm-phone" }
        val safeInstruction = if (privacyRedactionEnabled) redactSensitiveText(instruction) else instruction

        val base64Image = withContext(Dispatchers.Default) {
            encodeDownsampledJpegBase64(bitmap)
        }

        val systemPrompt = """
你是专注国内主流手机 App 界面的 GUI 控件定位助手（兼容 AutoGLM-Phone / UI-TARS / Qwen-VL 规范）。
请根据用户指令在截图中定位目标控件或图标中心点，严格使用 0~1000 归一化坐标输出：
1. 必须包含坐标标签：<point>x y</point>（x 和 y 均为 0~1000 的整数，左上角为 0 0，右下角为 1000 1000）。
2. 用 1 句简短中文说明定位到的控件名称或作用，不要输出支付、转账等越权操作。
示例：<point>912 118</point> 定位到右上角弹窗关闭按钮「×」。
""".trimIndent()

        fun buildPayload(targetModel: String): JsonObject = buildJsonObject {
            put("model", targetModel)
            put("temperature", 0.0)
            put("max_tokens", 180)
            put("stream", false)
            putJsonArray("messages") {
                add(
                    buildJsonObject {
                        put("role", "system")
                        put("content", systemPrompt)
                    }
                )
                add(
                    buildJsonObject {
                        put("role", "user")
                        putJsonArray("content") {
                            add(
                                buildJsonObject {
                                    put("type", "text")
                                    put("text", "目标操作或控件：$safeInstruction")
                                }
                            )
                            add(
                                buildJsonObject {
                                    put("type", "image_url")
                                    put(
                                        "image_url",
                                        buildJsonObject {
                                            put("url", "data:image/jpeg;base64,$base64Image")
                                        }
                                    )
                                }
                            )
                        }
                    }
                )
            }
        }

        var usedModel = model
        var completionResult = executeRawJsonCompletion(
            valid.chatCompletionsUrl,
            apiKey,
            buildPayload(usedModel)
        )
        if (completionResult.isFailure &&
            valid.host.contains("bigmodel.cn") &&
            usedModel.equals("autoglm-phone", ignoreCase = true)
        ) {
            val errMsg = completionResult.exceptionOrNull()?.message.orEmpty()
            val shouldFallbackModel = !errMsg.contains("HTTP 401")
            if (shouldFallbackModel) {
                val fallbackModel = "glm-4v-flash"
                val fallbackResult = executeRawJsonCompletion(
                    valid.chatCompletionsUrl,
                    apiKey,
                    buildPayload(fallbackModel)
                )
                if (fallbackResult.isSuccess) {
                    usedModel = fallbackModel
                    completionResult = fallbackResult
                } else {
                    val fbMsg = fallbackResult.exceptionOrNull()?.message.orEmpty()
                    return CloudGuiGroundingResult.Failure(
                        "autoglm-phone 不可用（$errMsg）；已尝试标准免费视觉模型 glm-4v-flash 仍失败（$fbMsg）"
                    )
                }
            }
        }

        return completionResult.fold(
            onSuccess = { (content, ms) ->
                val (point, explanation) = parseNormalizedGuiCoordinates(
                    rawContent = content,
                    imageWidth = bitmap.width.coerceAtLeast(1),
                    imageHeight = bitmap.height.coerceAtLeast(1),
                    modelUsed = usedModel
                )
                if (point == null) {
                    CloudGuiGroundingResult.Failure("模型 ($usedModel) 未返回有效的 0~1000 控件坐标：$content", ms)
                } else {
                    CloudGuiGroundingResult.Success(
                        target = point,
                        explanation = explanation,
                        latencyMs = ms,
                        modelUsed = usedModel
                    )
                }
            },
            onFailure = { err ->
                CloudGuiGroundingResult.Failure(err.message ?: "云端 GUI 定位失败")
            }
        )
    }

    fun parseNormalizedGuiCoordinates(
        rawContent: String,
        imageWidth: Int,
        imageHeight: Int,
        modelUsed: String
    ): Pair<GuiTargetPoint?, String> {
        val text = rawContent.trim()
        val actionType = when {
            text.contains("swipe", ignoreCase = true) || text.contains("滑动") -> "swipe"
            text.contains("long_press", ignoreCase = true) || text.contains("长按") -> "long_press"
            else -> "tap"
        }

        var normX: Int? = null
        var normY: Int? = null

        val pointRegex = Regex("""<point>\s*(\d{1,4})\s*[,\s]\s*(\d{1,4})\s*</point>""", RegexOption.IGNORE_CASE)
        val elementRegex = Regex("""element\s*=\s*\[\s*(\d{1,4})\s*,\s*(\d{1,4})\s*(?:,\s*(\d{1,4})\s*,\s*(\d{1,4})\s*)?]""", RegexOption.IGNORE_CASE)
        val clickRegex = Regex("""(?:click|tap|start_box)\s*[=(]\s*['"]?\(?\s*(\d{1,4})\s*[,\s]\s*(\d{1,4})\s*\)?['"]?""", RegexOption.IGNORE_CASE)
        val boxRegex = Regex("""\[\s*(\d{1,4})\s*,\s*(\d{1,4})\s*,\s*(\d{1,4})\s*,\s*(\d{1,4})\s*]""")
        val pairBracketRegex = Regex("""\[\s*(\d{1,4})\s*,\s*(\d{1,4})\s*]""")
        val pairRegex = Regex("""\(\s*(\d{1,4})\s*,\s*(\d{1,4})\s*\)""")

        pointRegex.find(text)?.let { m ->
            normX = m.groupValues[1].toIntOrNull()
            normY = m.groupValues[2].toIntOrNull()
        }
        if (normX == null || normY == null) {
            elementRegex.find(text)?.let { m ->
                val x1 = m.groupValues[1].toIntOrNull()
                val y1 = m.groupValues[2].toIntOrNull()
                val x2 = m.groupValues[3].toIntOrNull()
                val y2 = m.groupValues[4].toIntOrNull()
                if (x1 != null && y1 != null && x2 != null && y2 != null) {
                    normX = (x1 + x2) / 2
                    normY = (y1 + y2) / 2
                } else {
                    normX = x1
                    normY = y1
                }
            }
        }
        if (normX == null || normY == null) {
            clickRegex.find(text)?.let { m ->
                normX = m.groupValues[1].toIntOrNull()
                normY = m.groupValues[2].toIntOrNull()
            }
        }
        if (normX == null || normY == null) {
            boxRegex.find(text)?.let { m ->
                val x1 = m.groupValues[1].toIntOrNull()
                val y1 = m.groupValues[2].toIntOrNull()
                val x2 = m.groupValues[3].toIntOrNull()
                val y2 = m.groupValues[4].toIntOrNull()
                if (x1 != null && y1 != null && x2 != null && y2 != null) {
                    normX = (x1 + x2) / 2
                    normY = (y1 + y2) / 2
                }
            }
        }
        if (normX == null || normY == null) {
            pairBracketRegex.find(text)?.let { m ->
                normX = m.groupValues[1].toIntOrNull()
                normY = m.groupValues[2].toIntOrNull()
            }
        }
        if (normX == null || normY == null) {
            pairRegex.find(text)?.let { m ->
                normX = m.groupValues[1].toIntOrNull()
                normY = m.groupValues[2].toIntOrNull()
            }
        }

        val x = normX?.coerceIn(0, 1000) ?: return null to text
        val y = normY?.coerceIn(0, 1000) ?: return null to text

        val pixelX = ((x / 1000.0) * imageWidth).roundToInt().coerceIn(0, imageWidth)
        val pixelY = ((y / 1000.0) * imageHeight).roundToInt().coerceIn(0, imageHeight)

        val cleanedExplain = text
            .replace(Regex("""<point>[\s\S]*?</point>""", RegexOption.IGNORE_CASE), "")
            .trim()
            .ifEmpty { "已定位控件中心点 ($x, $y)" }

        return GuiTargetPoint(
            normX = x,
            normY = y,
            pixelX = pixelX,
            pixelY = pixelY,
            actionType = actionType,
            targetLabel = cleanedExplain.take(48),
            modelUsed = modelUsed
        ) to cleanedExplain
    }

    private fun encodeDownsampledJpegBase64(bitmap: Bitmap, maxEdge: Int = 896): String {
        val longest = max(bitmap.width, bitmap.height).coerceAtLeast(1)
        val scaled = if (longest > maxEdge) {
            val ratio = maxEdge.toFloat() / longest.toFloat()
            val targetW = (bitmap.width * ratio).roundToInt().coerceAtLeast(1)
            val targetH = (bitmap.height * ratio).roundToInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
        } else {
            bitmap
        }
        val baos = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 78, baos)
        if (scaled !== bitmap) {
            scaled.recycle()
        }
        return Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
    }

    private fun parsePlanJson(rawContent: String): CloudPlanJson {
        val cleaned = rawContent.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val jsonSlice = Regex("""\{[\s\S]*}""").find(cleaned)?.value ?: cleaned
        return try {
            json.decodeFromString<CloudPlanJson>(jsonSlice)
        } catch (_: Throwable) {
            CloudPlanJson(kind = "REPLY", reply = cleaned.ifEmpty { "云端已返回响应" })
        }
    }

    private suspend fun executeChatCompletion(
        url: String,
        apiKey: String,
        requestPayload: CloudChatRequest
    ): Result<Pair<String, Long>> {
        val bodyJson = json.encodeToString(requestPayload)
        return postChatCompletionBody(url, apiKey, bodyJson)
    }

    private suspend fun executeRawJsonCompletion(
        url: String,
        apiKey: String,
        requestObject: JsonObject
    ): Result<Pair<String, Long>> {
        val bodyJson = json.encodeToString(JsonObject.serializer(), requestObject)
        return postChatCompletionBody(url, apiKey, bodyJson)
    }

    private suspend fun postChatCompletionBody(
        url: String,
        apiKey: String,
        bodyJson: String
    ): Result<Pair<String, Long>> = withContext(Dispatchers.IO) {
        val start = SystemClock.elapsedRealtime()
        try {
            val request = Request.Builder()
                .url(url)
                .addHeader("Authorization", "Bearer ${apiKey.trim()}")
                .addHeader("Content-Type", "application/json")
                .post(bodyJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            client.newCall(request).execute().use { response ->
                val elapsed = (SystemClock.elapsedRealtime() - start).coerceAtLeast(1L)
                val bodyText = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val providerMsg = extractProviderErrorMessage(bodyText)
                    val detailSuffix = if (providerMsg.isNotBlank()) "：$providerMsg" else ""
                    val hint = when (response.code) {
                        401, 403 -> "API Key 无效或无权限 (HTTP ${response.code})$detailSuffix"
                        404 -> "接口路径或模型不存在 (HTTP 404)$detailSuffix"
                        429 -> "请求过于频繁或额度不足 (HTTP 429)$detailSuffix"
                        else -> "云端返回错误 (HTTP ${response.code})$detailSuffix"
                    }
                    return@withContext Result.failure(IllegalStateException(hint))
                }
                val parsed = json.decodeFromString<CloudChatResponse>(bodyText)
                val reply = parsed.choices.firstOrNull()?.message?.content?.trim().orEmpty()
                if (reply.isEmpty()) {
                    Result.failure(IllegalStateException("云端模型返回内容为空"))
                } else {
                    Result.success(reply to elapsed)
                }
            }
        } catch (t: Throwable) {
            Result.failure(IllegalStateException(t.message ?: "网络请求异常"))
        }
    }

    private fun extractProviderErrorMessage(bodyText: String): String {
        if (bodyText.isBlank()) return ""
        return try {
            val root = json.parseToJsonElement(bodyText).jsonObject
            val errObj = root["error"]?.jsonObject
            val msg = errObj?.get("message")?.jsonPrimitive?.contentOrNull
                ?: root["message"]?.jsonPrimitive?.contentOrNull
                ?: ""
            msg.trim().take(80)
        } catch (_: Throwable) {
            ""
        }
    }

    fun cleanSenseVoiceTranscript(raw: String): String {
        return raw
            .replace(Regex("""<\|[^|>]+\|>"""), "")
            .trim()
    }

    suspend fun transcribeAudioWav(
        wavBytes: ByteArray,
        baseUrl: String,
        apiKey: String,
        modelName: String
    ): CloudAsrResult = withContext(Dispatchers.IO) {
        val validated = validateEndpointUrl(baseUrl)
        if (validated is UrlValidationResult.Invalid) {
            return@withContext CloudAsrResult.Failure(validated.message)
        }
        if (apiKey.isBlank()) {
            return@withContext CloudAsrResult.Failure("尚未配置云端语音识别 API Key")
        }
        val valid = validated as UrlValidationResult.Valid
        val cleanBase = baseUrl.trim().trimEnd('/')
        val audioUrl = when {
            cleanBase.endsWith("/audio/transcriptions") -> cleanBase
            cleanBase.endsWith("/chat/completions") -> cleanBase.removeSuffix("/chat/completions") + "/audio/transcriptions"
            else -> "$cleanBase/audio/transcriptions"
        }
        val model = modelName.trim().ifEmpty { "FunAudioLLM/SenseVoiceSmall" }

        val start = SystemClock.elapsedRealtime()
        try {
            val multipart = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart("model", model)
                .addFormDataPart(
                    "file",
                    "speech.wav",
                    wavBytes.toRequestBody("audio/wav".toMediaType())
                )
                .build()

            val request = Request.Builder()
                .url(audioUrl)
                .addHeader("Authorization", "Bearer ${apiKey.trim()}")
                .addHeader("Accept", "application/json")
                .post(multipart)
                .build()

            client.newCall(request).execute().use { response ->
                val elapsed = (SystemClock.elapsedRealtime() - start).coerceAtLeast(1L)
                val bodyText = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val hint = when (response.code) {
                        401, 403 -> "语音接口 Key 无效 (HTTP ${response.code})"
                        404 -> "语音接口路径不存在 (${valid.host} HTTP 404)"
                        429 -> "语音识别请求过频 (HTTP 429)"
                        else -> "云端语音识别错误 (HTTP ${response.code})"
                    }
                    return@withContext CloudAsrResult.Failure(hint, elapsed)
                }
                val parsed = json.decodeFromString<CloudAsrResponse>(bodyText)
                val cleanText = cleanSenseVoiceTranscript(parsed.text)
                CloudAsrResult.Success(text = cleanText, latencyMs = elapsed, modelUsed = model)
            }
        } catch (t: Throwable) {
            CloudAsrResult.Failure(t.message ?: "语音识别请求异常")
        }
    }
}
