package com.snsvideo.app.data

import android.content.Context
import android.util.AtomicFile
import com.snsvideo.app.model.HistoryItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

class HistoryRepository(context: Context) {

    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = false
    }
    private val file = AtomicFile(File(context.filesDir, "history_v1.json"))
    private val mutex = Mutex()

    private val _history = MutableStateFlow<List<HistoryItem>>(emptyList())
    val history: StateFlow<List<HistoryItem>> = _history.asStateFlow()

    suspend fun load() = withContext(Dispatchers.IO) {
        mutex.withLock {
            val loaded = runCatching {
                val bytes = file.readFully()
                if (bytes.isNotEmpty()) {
                    json.decodeFromString<List<HistoryItem>>(bytes.decodeToString())
                } else {
                    emptyList()
                }
            }.getOrDefault(emptyList())
            _history.value = loaded.sortedByDescending { it.timestamp }
        }
    }

    suspend fun upsert(item: HistoryItem) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val updated = buildList {
                add(item)
                _history.value.forEach { existing ->
                    if (existing.id != item.id) add(existing)
                }
            }.take(200)
            _history.value = updated
            persistLocked(updated)
        }
    }

    suspend fun delete(itemId: String) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val updated = _history.value.filterNot { it.id == itemId }
            _history.value = updated
            persistLocked(updated)
        }
    }

    suspend fun clearAll() = withContext(Dispatchers.IO) {
        mutex.withLock {
            _history.value = emptyList()
            persistLocked(emptyList())
        }
    }

    private fun persistLocked(items: List<HistoryItem>) {
        var stream = runCatching { file.startWrite() }.getOrNull() ?: return
        try {
            val bytes = json.encodeToString(items).encodeToByteArray()
            stream.write(bytes)
            file.finishWrite(stream)
        } catch (_: Exception) {
            file.failWrite(stream)
        }
    }
}
