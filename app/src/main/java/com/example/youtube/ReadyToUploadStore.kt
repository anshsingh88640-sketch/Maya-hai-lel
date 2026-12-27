package com.example.youtube

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class ReadyToUploadItem(
    val id: String,
    val dateIso: String,
    val videoFileName: String,
    val galleryUri: String,
    val relativePath: String,
    val titleOptions: List<String>,
    val selectedTitle: String,
    val description: String,
    val tags: List<String>,
    val hashtags: List<String>,
    val humanizedScript: String,
    val engineUsed: String,
    val insightsSummary: String,
    val monetizationNote: String,
    val savedAtMs: Long = System.currentTimeMillis(),
    val status: String = "READY_TO_UPLOAD" // READY_TO_UPLOAD | PLAN_ONLY
) {
    fun formattedTagsForCopy(): String = (tags + hashtags).distinct().joinToString(", ")

    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("dateIso", dateIso)
        .put("videoFileName", videoFileName)
        .put("galleryUri", galleryUri)
        .put("relativePath", relativePath)
        .put("titleOptions", JSONArray(titleOptions))
        .put("selectedTitle", selectedTitle)
        .put("description", description)
        .put("tags", JSONArray(tags))
        .put("hashtags", JSONArray(hashtags))
        .put("humanizedScript", humanizedScript)
        .put("engineUsed", engineUsed)
        .put("insightsSummary", insightsSummary)
        .put("monetizationNote", monetizationNote)
        .put("savedAtMs", savedAtMs)
        .put("status", status)

    companion object {
        fun fromJson(o: JSONObject): ReadyToUploadItem = ReadyToUploadItem(
            id = o.optString("id"),
            dateIso = o.optString("dateIso"),
            videoFileName = o.optString("videoFileName"),
            galleryUri = o.optString("galleryUri"),
            relativePath = o.optString("relativePath"),
            titleOptions = o.optJSONArray("titleOptions").toList(),
            selectedTitle = o.optString("selectedTitle"),
            description = o.optString("description"),
            tags = o.optJSONArray("tags").toList(),
            hashtags = o.optJSONArray("hashtags").toList(),
            humanizedScript = o.optString("humanizedScript"),
            engineUsed = o.optString("engineUsed"),
            insightsSummary = o.optString("insightsSummary"),
            monetizationNote = o.optString("monetizationNote"),
            savedAtMs = o.optLong("savedAtMs", System.currentTimeMillis()),
            status = o.optString("status", "READY_TO_UPLOAD")
        )

        private fun JSONArray?.toList(): List<String> {
            if (this == null) return emptyList()
            return (0 until length()).mapNotNull { optString(it).takeIf { s -> s.isNotBlank() } }
        }
    }
}

/**
 * Local persistent library storing every daily generated video alongside its Title options,
 * SEO Description, Tags/Hashtags, and Gallery path (`Movies/Maya/YYYY-MM-DD_video.mp4`).
 */
class ReadyToUploadStore(context: Context) {

    private val storageFile = File(context.applicationContext.filesDir, "ready_to_upload_library.json")
    private val _items = MutableStateFlow(loadFromDisk())
    val items: StateFlow<List<ReadyToUploadItem>> = _items.asStateFlow()

    fun listRecentTitles(limit: Int = 12): List<String> =
        _items.value.take(limit).flatMap { listOf(it.selectedTitle) + it.titleOptions }.distinct()

    fun upsert(item: ReadyToUploadItem) {
        val updated = (listOf(item) + _items.value.filterNot { it.id == item.id }).take(50)
        _items.value = updated
        saveToDisk(updated)
    }

    fun selectTitle(itemId: String, title: String) {
        val updated = _items.value.map {
            if (it.id == itemId) it.copy(selectedTitle = title) else it
        }
        _items.value = updated
        saveToDisk(updated)
    }

    fun delete(itemId: String) {
        val updated = _items.value.filterNot { it.id == itemId }
        _items.value = updated
        saveToDisk(updated)
    }

    private fun loadFromDisk(): List<ReadyToUploadItem> {
        if (!storageFile.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(storageFile.readText())
            (0 until arr.length()).mapNotNull { i ->
                arr.optJSONObject(i)?.let { ReadyToUploadItem.fromJson(it) }
            }.sortedByDescending { it.savedAtMs }
        }.getOrDefault(emptyList())
    }

    private fun saveToDisk(list: List<ReadyToUploadItem>) {
        runCatching {
            val arr = JSONArray()
            list.forEach { arr.put(it.toJson()) }
            storageFile.writeText(arr.toString())
        }
    }
}
