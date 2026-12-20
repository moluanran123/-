package com.example.accessibility

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class CachedVisualCoord(
    val packageName: String,
    val targetKey: String,
    val displayLabel: String,
    val normX: Int,
    val normY: Int,
    val modelUsed: String = "",
    val hitCount: Int = 1,
    val updatedAtMs: Long = 0L
)

/**
 * Per-app local visual coordinate memory.
 * When a cloud VLM locates an icon and local screen_changed verification confirms it worked,
 * the normalized (0..1000) coordinate is cached so future commands tap at 0 tokens.
 * Stale coordinates are automatically invalidated when verification fails.
 */
object VisualCoordCache {

    private const val FILE_NAME = "visual_coord_cache.json"
    private const val MAX_ENTRIES = 120

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val lock = Any()
    private val memory = LinkedHashMap<String, CachedVisualCoord>()
    private var loaded = false

    private val _entriesCount = MutableStateFlow(0)
    val entriesCount: StateFlow<Int> = _entriesCount.asStateFlow()

    fun canonicalTargetKey(rawTarget: String): String {
        var s = rawTarget.trim().lowercase()
        val prefixes = listOf("帮我", "麻烦", "请", "点一下", "按一下", "点击", "打开", "点掉", "关掉", "关闭", "看一下", "查看", "看")
        for (p in prefixes) {
            if (s.startsWith(p) && s.length > p.length) {
                s = s.removePrefix(p).trim()
            }
        }
        val suffixes = listOf("在哪里", "在哪", "的位置", "位置", "按钮", "图标", "呀", "啊", "吧", "呢", "吗")
        for (sf in suffixes) {
            if (s.endsWith(sf) && s.length > sf.length) {
                s = s.removeSuffix(sf).trim()
            }
        }
        s = s.replace(Regex("""[\s，,。？！?!]+"""), "")
        return when {
            s.contains("评论") -> "评论"
            s.contains("收藏") -> "收藏"
            s.contains("关注") -> "关注"
            s.contains("右上角") && (s.contains("叉") || s.contains("关")) -> "右上角关闭叉号"
            s.contains("左上角") && (s.contains("叉") || s.contains("关") || s.contains("返回")) -> "左上角关闭返回"
            else -> s.ifEmpty { rawTarget.trim().lowercase() }
        }
    }

    private fun composeKey(packageName: String, targetKey: String): String {
        val pkg = packageName.trim().lowercase().ifEmpty { "global" }
        return "$pkg::$targetKey"
    }

    fun ensureLoaded(context: Context) {
        synchronized(lock) {
            if (loaded) return
            loaded = true
            val file = File(context.filesDir, FILE_NAME)
            if (file.exists()) {
                try {
                    val text = file.readText()
                    val list = json.decodeFromString<List<CachedVisualCoord>>(text)
                    memory.clear()
                    list.forEach { entry ->
                        memory[composeKey(entry.packageName, entry.targetKey)] = entry
                    }
                    _entriesCount.value = memory.size
                } catch (_: Throwable) {
                    memory.clear()
                    _entriesCount.value = 0
                }
            }
        }
    }

    fun lookup(context: Context, packageName: String, rawTarget: String): CachedVisualCoord? {
        ensureLoaded(context)
        val key = canonicalTargetKey(rawTarget)
        if (key.isEmpty()) return null
        synchronized(lock) {
            return memory[composeKey(packageName, key)]
        }
    }

    fun recordVerified(
        context: Context,
        packageName: String,
        rawTarget: String,
        normX: Int,
        normY: Int,
        modelUsed: String
    ) {
        ensureLoaded(context)
        val key = canonicalTargetKey(rawTarget)
        if (key.isEmpty()) return
        val pkg = packageName.trim().ifEmpty { return }
        synchronized(lock) {
            val mapKey = composeKey(pkg, key)
            val prev = memory[mapKey]
            val updated = CachedVisualCoord(
                packageName = pkg,
                targetKey = key,
                displayLabel = key,
                normX = normX.coerceIn(0, 1000),
                normY = normY.coerceIn(0, 1000),
                modelUsed = modelUsed,
                hitCount = (prev?.hitCount ?: 0) + 1,
                updatedAtMs = System.currentTimeMillis()
            )
            memory.remove(mapKey)
            memory[mapKey] = updated
            while (memory.size > MAX_ENTRIES) {
                val firstKey = memory.entries.firstOrNull()?.key ?: break
                memory.remove(firstKey)
            }
            persistLocked(context)
        }
    }

    fun invalidate(context: Context, packageName: String, rawTarget: String) {
        ensureLoaded(context)
        val key = canonicalTargetKey(rawTarget)
        if (key.isEmpty()) return
        synchronized(lock) {
            val removed = memory.remove(composeKey(packageName, key))
            if (removed != null) {
                persistLocked(context)
            }
        }
    }

    fun clearAll(context: Context) {
        ensureLoaded(context)
        synchronized(lock) {
            memory.clear()
            persistLocked(context)
        }
    }

    fun snapshotCount(context: Context): Int {
        ensureLoaded(context)
        synchronized(lock) {
            return memory.size
        }
    }

    private fun persistLocked(context: Context) {
        _entriesCount.value = memory.size
        try {
            val file = File(context.filesDir, FILE_NAME)
            val payload = json.encodeToString(memory.values.toList())
            file.writeText(payload)
        } catch (_: Throwable) {
            // Keep in-memory cache working even if storage write fails
        }
    }
}
