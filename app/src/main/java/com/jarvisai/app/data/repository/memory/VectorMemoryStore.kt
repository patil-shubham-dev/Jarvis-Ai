package com.jarvisai.app.data.repository.memory

import android.content.Context
import com.jarvisai.app.api.LlmClient
import com.jarvisai.app.data.local.dao.MemoryDao
import com.jarvisai.app.data.models.MemorySnippetEntity
import com.jarvisai.app.utils.SecurePrefs
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.sqrt

/**
 * Layer A: Vector Memory (Semantic Recall)
 * Converts text into embeddings and performs cosine similarity for context retrieval.
 */
@Singleton
class VectorMemoryStore @Inject constructor(
    @ApplicationContext private val context: Context,
    private val memoryDao: MemoryDao,
    private val llmClient: LlmClient
) {
    /**
     * Stores a memory snippet with its vector embedding and metadata.
     */
    suspend fun store(
        text: String,
        module: String,
        type: String = "context",
        importance: Float = 0.5f,
        summary: String = ""
    ) {
        val apiKey = SecurePrefs.getApiKey(context)
        try {
            val embedding = if (apiKey.isBlank()) {
                emptyList()
            } else {
                try {
                    llmClient.getEmbeddings(apiKey, text, "text-embedding-3-small")
                } catch (e: Exception) {
                    android.util.Log.w("VectorMemoryStore", "Embedding unavailable; storing local memory", e)
                    emptyList()
                }
            }

            // Deduplication check (limited to most recent 200 to avoid O(n) full scan)
            val recentSnippets = memoryDao.getRecentSnippets(200)
            val mostSimilar = if (embedding.isNotEmpty()) {
                recentSnippets
                    .filter { it.embedding.isNotEmpty() }
                    .map { it to cosineSimilarity(embedding, it.embedding) }
                    .maxByOrNull { it.second }
            } else {
                recentSnippets
                    .filter { it.text.equals(text, ignoreCase = true) }
                    .map { it to 1f }
                    .firstOrNull()
            }

            if (mostSimilar != null && mostSimilar.second > 0.9f) {
                val existing = mostSimilar.first
                memoryDao.insertSnippet(existing.copy(
                    text = text,
                    embedding = embedding,
                    importance = importance,
                    summary = summary,
                    timestamp = System.currentTimeMillis()
                ))
                return
            }

            memoryDao.insertSnippet(MemorySnippetEntity(
                text = text,
                embedding = embedding,
                type = type,
                importance = importance,
                module = module,
                summary = summary
            ))
        } catch (e: Exception) {
            android.util.Log.e("VectorMemoryStore", "Failed to store memory: ${e.message}")
        }
    }

    /**
     * Retrieves the 5 most relevant context snippets for a query.
     */
    suspend fun search(query: String, limit: Int = 5): List<String> {
        val apiKey = SecurePrefs.getApiKey(context)
        val allSnippets = memoryDao.getAllSnippets()
        if (allSnippets.isEmpty()) return emptyList()
        if (apiKey.isBlank()) return lexicalSearch(query, allSnippets, limit)

        return try {
            val queryEmbedding = llmClient.getEmbeddings(apiKey, query, "text-embedding-3-small")
            if (queryEmbedding.isEmpty()) return lexicalSearch(query, allSnippets, limit)
            val semantic = allSnippets
                .filter { it.embedding.isNotEmpty() }
                .map { it to cosineSimilarity(queryEmbedding, it.embedding) }
                .sortedByDescending { it.second }
                .take(limit)
                .map { it.first.text }
            if (semantic.isNotEmpty()) semantic else lexicalSearch(query, allSnippets, limit)
        } catch (e: Exception) {
            lexicalSearch(query, allSnippets, limit)
        }
    }

    private fun lexicalSearch(query: String, snippets: List<MemorySnippetEntity>, limit: Int): List<String> {
        val words = query.lowercase().split(Regex("\\W+")).filter { it.length > 2 }
        if (words.isEmpty()) return snippets.take(limit).map { it.text }
        return snippets
            .map { snippet ->
                val haystack = "${snippet.text} ${snippet.summary}".lowercase()
                snippet to words.count { haystack.contains(it) }
            }
            .filter { it.second > 0 }
            .sortedByDescending { it.second }
            .take(limit)
            .map { it.first.text }
    }

    /**
     * Standard Cosine Similarity calculation.
     */
    private fun cosineSimilarity(v1: List<Float>, v2: List<Float>): Float {
        if (v1.size != v2.size || v1.isEmpty()) return 0f
        var dotProduct = 0.0f
        var norm1 = 0.0f
        var norm2 = 0.0f
        for (i in v1.indices) {
            dotProduct += v1[i] * v2[i]
            norm1 += v1[i] * v1[i]
            norm2 += v2[i] * v2[i]
        }
        val denominator = sqrt(norm1) * sqrt(norm2)
        return if (denominator == 0f) 0f else dotProduct / denominator
    }
}
