package com.example.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "media_items")
data class MediaItem(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val fileName: String,
    val filePath: String,
    val fileSize: Long,
    val durationMs: Long,
    val timestamp: Long = System.currentTimeMillis(),
    val toolType: String // "Cutter", "Merge", "Converter", "Extractor", "Looper", "Recorder", "CombineVE", "AddBGM", "MusicPhoto", "Ringtone"
)
