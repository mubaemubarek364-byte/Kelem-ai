package com.example.data.repository

import com.example.data.local.ChatMessageEntity
import com.example.data.local.ChatSessionEntity
import com.example.data.local.QelemDao
import com.example.data.local.SavedPromptEntity
import kotlinx.coroutines.flow.Flow

class QelemHistoryRepository(private val dao: QelemDao) {
    val sessions: Flow<List<ChatSessionEntity>> = dao.observeSessions()
    val savedPrompts: Flow<List<SavedPromptEntity>> = dao.observeSavedPrompts()

    fun observeMessages(sessionId: Long): Flow<List<ChatMessageEntity>> =
        dao.observeMessages(sessionId)

    suspend fun createSession(title: String, languageTag: String = "am"): Long {
        val now = System.currentTimeMillis()
        return dao.insertSession(
            ChatSessionEntity(
                title = title,
                languageTag = languageTag,
                createdAt = now,
                updatedAt = now
            )
        )
    }

    suspend fun updateSessionHeader(sessionId: Long, title: String) {
        dao.updateSessionHeader(sessionId, title, System.currentTimeMillis())
    }

    suspend fun deleteSession(sessionId: Long) {
        dao.deleteSession(sessionId)
    }

    suspend fun addMessage(message: ChatMessageEntity): Long {
        val id = dao.insertMessage(message)
        dao.touchSession(message.sessionId, message.timestamp)
        return id
    }

    suspend fun savePrompt(prompt: SavedPromptEntity): Long =
        dao.insertSavedPrompt(prompt)

    suspend fun deleteSavedPrompt(promptId: Long) =
        dao.deleteSavedPrompt(promptId)
}
