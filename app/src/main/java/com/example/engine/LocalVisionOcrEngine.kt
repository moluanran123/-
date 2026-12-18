package com.example.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.net.Uri
import android.os.SystemClock
import com.example.model.MenuAnalysisResult
import com.example.model.MenuItemOcr
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs

class LocalVisionOcrEngine(private val context: Context) {

    private val recognizer by lazy {
        TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    }

    suspend fun loadBitmapFromUri(uri: Uri): Bitmap? = withContext(Dispatchers.IO) {
        context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream)
        }
    }

    suspend fun analyzeMenuBitmap(
        bitmap: Bitmap,
        query: String,
        maxEdge: Int = 960
    ): MenuAnalysisResult = withContext(Dispatchers.Default) {
        val srcW = bitmap.width
        val srcH = bitmap.height
        val safeMaxEdge = maxEdge.coerceIn(448, 1280)
        val workingBitmap = downscaleForFastInference(bitmap, maxEdge = safeMaxEdge)
        val procW = workingBitmap.width
        val procH = workingBitmap.height

        val srcArea = (srcW.toLong() * srcH.toLong()).coerceAtLeast(1L)
        val procArea = (procW.toLong() * procH.toLong()).coerceAtLeast(1L)
        val savingsPct = (((srcArea - procArea).toDouble() / srcArea.toDouble()) * 100.0)
            .toInt()
            .coerceIn(0, 99)

        val ocrStart = SystemClock.elapsedRealtime()
        val visionText = try {
            recognizeText(workingBitmap)
        } finally {
            if (workingBitmap !== bitmap && !workingBitmap.isRecycled) {
                workingBitmap.recycle()
            }
        }
        val ocrDuration = (SystemClock.elapsedRealtime() - ocrStart).coerceAtLeast(1L)

        val parseStart = SystemClock.elapsedRealtime()
        val parsedItems = extractMenuItems(visionText)
        val answerTuple = answerQuestion(query, parsedItems, visionText.text)
        val parseDuration = (SystemClock.elapsedRealtime() - parseStart).coerceAtLeast(1L)

        MenuAnalysisResult(
            query = query,
            answer = answerTuple.first,
            highlightedItem = answerTuple.second,
            allItems = parsedItems,
            rawText = visionText.text,
            ocrLatencyMs = ocrDuration,
            parseLatencyMs = parseDuration,
            imageWidth = procW,
            imageHeight = procH,
            sourceResolution = "${srcW}×${srcH}",
            processedResolution = "${procW}×${procH}",
            tokenSavingsPercent = savingsPct
        )
    }

    private fun downscaleForFastInference(src: Bitmap, maxEdge: Int): Bitmap {
        val maxSide = maxOf(src.width, src.height)
        if (maxSide <= maxEdge) return src
        val ratio = maxEdge.toFloat() / maxSide.toFloat()
        val targetW = (src.width * ratio).toInt().coerceAtLeast(1)
        val targetH = (src.height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(src, targetW, targetH, true)
    }

    private suspend fun recognizeText(bitmap: Bitmap): Text = suspendCancellableCoroutine { cont ->
        val inputImage = InputImage.fromBitmap(bitmap, 0)
        recognizer.process(inputImage)
            .addOnSuccessListener { result ->
                if (cont.isActive) cont.resume(result)
            }
            .addOnFailureListener { e ->
                if (cont.isActive) cont.resumeWithException(e)
            }
    }

    private fun extractMenuItems(visionText: Text): List<MenuItemOcr> {
        val lines = visionText.textBlocks.flatMap { it.lines }
        val priceRegex = Regex("""([¥￥$]\s*\d+(?:\.\d{1,2})?|\d+(?:\.\d{1,2})?\s*元)""")
        val numberOnlyRegex = Regex("""^\d{1,4}(?:\.\d{1,2})?$""")

        val items = mutableListOf<MenuItemOcr>()
        val usedIndices = mutableSetOf<Int>()

        // Pass 1: Lines containing both dish name and price
        lines.forEachIndexed { idx, line ->
            val text = line.text.trim()
            val match = priceRegex.find(text)
            if (match != null) {
                val priceValue = parsePriceValue(match.value)
                val nameCandidate = text.replace(match.value, "")
                    .replace("·", "")
                    .replace(".", "")
                    .trim()
                if (priceValue != null && nameCandidate.isNotEmpty() && !nameCandidate.all { it.isDigit() }) {
                    items.add(
                        MenuItemOcr(
                            name = nameCandidate,
                            price = priceValue,
                            priceText = match.value.trim(),
                            boundingBox = line.boundingBox,
                            rawLine = text
                        )
                    )
                    usedIndices.add(idx)
                }
            }
        }

        // Pass 2: Pair separate price-only lines with nearest same-row dish line
        lines.forEachIndexed { idx, priceLine ->
            if (idx in usedIndices) return@forEachIndexed
            val priceText = priceLine.text.trim()
            val isPriceLine = priceRegex.matches(priceText) || numberOnlyRegex.matches(priceText)
            val priceValue = parsePriceValue(priceText)
            val priceBox = priceLine.boundingBox ?: return@forEachIndexed
            if (!isPriceLine || priceValue == null || priceValue <= 0.0 || priceValue > 9999.0) return@forEachIndexed

            val priceCenterY = priceBox.centerY()
            val rowThreshold = (priceBox.height().coerceAtLeast(24)) * 1.4f

            var bestIdx = -1
            var bestDist = Float.MAX_VALUE
            lines.forEachIndexed { candIdx, candLine ->
                if (candIdx == idx || candIdx in usedIndices) return@forEachIndexed
                val candText = candLine.text.trim()
                val candBox = candLine.boundingBox ?: return@forEachIndexed
                if (candText.isEmpty() || priceRegex.matches(candText) || numberOnlyRegex.matches(candText)) return@forEachIndexed
                val dy = abs(candBox.centerY() - priceCenterY).toFloat()
                if (dy <= rowThreshold && candBox.left < priceBox.right && dy < bestDist) {
                    bestDist = dy
                    bestIdx = candIdx
                }
            }

            if (bestIdx != -1) {
                val nameLine = lines[bestIdx]
                val combinedBox = Rect(nameLine.boundingBox ?: priceBox).apply { union(priceBox) }
                val formattedPrice = if (priceText.contains("¥") || priceText.contains("￥") || priceText.contains("元")) {
                    priceText
                } else {
                    "¥$priceText"
                }
                items.add(
                    MenuItemOcr(
                        name = nameLine.text.trim(),
                        price = priceValue,
                        priceText = formattedPrice,
                        boundingBox = combinedBox,
                        rawLine = "${nameLine.text.trim()} $formattedPrice"
                    )
                )
                usedIndices.add(idx)
                usedIndices.add(bestIdx)
            }
        }

        // Preserve top-to-bottom spatial order for positional queries ("最上面那个", "第二道菜")
        return items.distinctBy { it.name to it.price }
            .sortedBy { it.boundingBox?.top ?: Int.MAX_VALUE }
    }

    private fun parsePriceValue(raw: String): Double? {
        val cleaned = Regex("""\d+(?:\.\d{1,2})?""").find(raw)?.value ?: return null
        return cleaned.toDoubleOrNull()
    }

    private fun answerQuestion(
        query: String,
        items: List<MenuItemOcr>,
        rawText: String
    ): Pair<String, MenuItemOcr?> {
        val q = NaturalCommandNormalizer.normalize(query).ifEmpty { query.trim() }.lowercase()
        if (items.isEmpty()) {
            val preview = rawText.lines().filter { it.isNotBlank() }.take(4).joinToString(" / ")
            return if (preview.isEmpty()) {
                "离线视觉未在图片中检测到清晰的文字，请调整光线或对准菜单重新识别。" to null
            } else {
                "离线 OCR 已提取文字（$preview），但未发现明确的价格数字（如 ¥18 或 18元）。" to null
            }
        }

        // 1. Positional / spatial questions ("最上面那道菜是什么", "最后一个菜", "第2个")
        val ordinalIdx = NaturalCommandNormalizer.parseOrdinalIndex(q)
        if (ordinalIdx != null) {
            val resolved = if (ordinalIdx == -1) items.lastOrNull() else items.getOrNull(ordinalIdx)
            if (resolved != null) {
                val posLabel = if (ordinalIdx == -1) "最底部/最后一道" else "第 ${ordinalIdx + 1} 道"
                return "按画面从上到下定位，$posLabel 菜品是「${resolved.name}」，标价 ${resolved.priceText}。" to resolved
            }
        }

        // 2. Count question ("一共有几道菜")
        if (q.contains("几道") || q.contains("多少道") || q.contains("几个菜") || q.contains("数量")) {
            val cheapest = items.minByOrNull { it.price }
            return "画面中一共识别出 ${items.size} 道带价格的菜品，价格区间为 ${items.minOf { it.price }.toInt()}–${items.maxOf { it.price }.toInt()} 元。" to cheapest
        }

        // 3. Budget cap filtering ("20元以下有什么", "不超过25块")
        val budgetMatch = Regex("""(\d+(?:\.\d{1,2})?)\s*[元块]?(?:以下|以内|之内|之下|预算)""").find(q)
            ?: Regex("""(?:不超过|低于|少于)\s*(\d+(?:\.\d{1,2})?)""").find(q)
        if (budgetMatch != null) {
            val cap = budgetMatch.groupValues[1].toDoubleOrNull()
            if (cap != null) {
                val underBudget = items.filter { it.price <= cap }.sortedBy { it.price }
                return if (underBudget.isEmpty()) {
                    "没有找到 ${cap.toInt()} 元及以下的菜品（最低为「${items.minByOrNull { it.price }?.name}」${items.minByOrNull { it.price }?.priceText}）。" to null
                } else {
                    val listText = underBudget.joinToString("、") { "${it.name}(${it.priceText})" }
                    "${cap.toInt()} 元及以下共有 ${underBudget.size} 个选择：$listText。" to underBudget.first()
                }
            }
        }

        // 4. Specific dish price lookup ("煎饺多少钱", "乌龙茶几块")
        if (q.contains("多少") || q.contains("几块") || q.contains("价格") || q.contains("多贵")) {
            val directDish = items.firstOrNull { item ->
                val cleanName = item.name.lowercase()
                q.contains(cleanName) ||
                    listOf("豚骨", "酱油", "黑蒜", "辣", "煎饺", "乌龙茶", "乌龙").any { kw ->
                        q.contains(kw) && cleanName.contains(kw)
                    }
            }
            if (directDish != null) {
                return "「${directDish.name}」在菜单上的标价是 ${directDish.priceText}。" to directDish
            }
        }

        // Filter if query specifies a category/dish keyword
        val keywordHints = listOf("拉面", "面", "饭", "饺", "饮", "茶", "咖啡", "ramen")
        val activeHint = keywordHints.firstOrNull { q.contains(it) }
        val filtered = if (activeHint != null) {
            items.filter { it.name.lowercase().contains(activeHint) }.ifEmpty { items }
        } else {
            items
        }

        return when {
            q.contains("最贵") || q.contains("最高") || q.contains("expensive") -> {
                val maxItem = filtered.maxByOrNull { it.price }
                if (maxItem != null) {
                    "这张菜单上最贵的${activeHint ?: "菜品"}是「${maxItem.name}」，价格为 ${maxItem.priceText}。" to maxItem
                } else {
                    "未能比较价格。" to null
                }
            }
            q.contains("最便宜") || q.contains("最低") || q.contains("cheapest") -> {
                val minItem = filtered.minByOrNull { it.price }
                if (minItem != null) {
                    "这张菜单上最便宜的${activeHint ?: "菜品"}是「${minItem.name}」，仅需 ${minItem.priceText}。" to minItem
                } else {
                    "未能比较价格。" to null
                }
            }
            else -> {
                val minItem = filtered.minByOrNull { it.price }
                val summary = filtered.take(6).joinToString("、") { "${it.name} (${it.priceText})" }
                val lead = if (minItem != null) {
                    "离线共识别出 ${items.size} 道菜品，其中最便宜的是「${minItem.name}」(${minItem.priceText})。"
                } else {
                    "离线识别结果：$summary"
                }
                "$lead 列表：$summary" to minItem
            }
        }
    }

    fun createSampleRamenMenuBitmap(): Bitmap {
        val width = 960
        val height = 1200
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        canvas.drawColor(Color.parseColor("#FAF6EE"))

        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#2B2118")
            style = Paint.Style.STROKE
            strokeWidth = 6f
        }
        canvas.drawRect(36f, 36f, width - 36f, height - 36f, borderPaint)

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#1D1610")
            textSize = 54f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText("深夜一碗 · 日式拉面屋", width / 2f, 130f, titlePaint)

        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#7A5C43")
            textSize = 30f
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText("每日现熬豚骨高汤 · 本店支持扫码点餐", width / 2f, 185f, subPaint)

        val dividerPaint = Paint().apply {
            color = Color.parseColor("#D6C7B2")
            strokeWidth = 3f
        }
        canvas.drawLine(80f, 225f, width - 80f, 225f, dividerPaint)

        val itemPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#221A14")
            textSize = 38f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val descPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#6E5D4F")
            textSize = 26f
        }
        val pricePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#B53723")
            textSize = 40f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            textAlign = Paint.Align.RIGHT
        }

        val entries = listOf(
            Triple("招牌浓汤豚骨拉面", "慢熬12小时猪骨汤底 + 溏心蛋", "¥28"),
            Triple("经典东京酱油拉面", "柴鱼昆布清汤 + 炙烧叉烧", "¥18"),
            Triple("黑蒜油厚切叉烧拉面", "北海道风味焦香黑蒜 + 双倍叉烧", "¥34"),
            Triple("地狱辣味增拉面", "赤味增秘制辣酱 + 脆笋", "¥30"),
            Triple("黄金脆皮煎饺", "6只装 · 猪白菜馅配醋汁", "¥14"),
            Triple("冰镇乌龙茶", "无糖解腻冷泡茶", "¥8")
        )

        var y = 320f
        entries.forEach { (name, desc, price) ->
            canvas.drawText(name, 88f, y, itemPaint)
            canvas.drawText(price, width - 88f, y, pricePaint)
            canvas.drawText(desc, 88f, y + 44f, descPaint)
            canvas.drawLine(88f, y + 76f, width - 88f, y + 76f, dividerPaint)
            y += 140f
        }

        return bitmap
    }
}
