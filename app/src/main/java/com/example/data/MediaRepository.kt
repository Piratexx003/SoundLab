package com.example.data

import kotlinx.coroutines.flow.Flow

class MediaRepository(private val mediaDao: MediaDao) {
    val allItems: Flow<List<MediaItem>> = mediaDao.getAllItems()

    suspend fun insert(item: MediaItem) {
        mediaDao.insertItem(item)
    }

    suspend fun deleteById(id: Int) {
        mediaDao.deleteItemById(id)
    }
}
