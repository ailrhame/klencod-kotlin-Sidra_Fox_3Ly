package com.sidra.fox.data

data class ChatMessage(
    val id: Long,
    val sender: String,
    val text: String,
    val timestamp: Long,
    val pinned: Boolean = false,
    val feedback: Int = 0,
    val conversationId: String = "default",
    val editedAt: Long? = null,
    val replyToMessageId: Long? = null,
    val attachmentUri: String? = null
)

data class Conversation(
    val id: String,
    val title: String,
    val createdAt: Long,
    val updatedAt: Long,
    val archived: Boolean = false,
    val pinned: Boolean = false,
    val projectId: String? = null
)

data class SidraProject(
    val id: String,
    val title: String,
    val createdAt: Long
)


data class KnowledgePair(
    val id: Long = 0,
    val question: String,
    val answer: String,
    val source: String = "manual",
    val projectId: String = ""
)

data class UserSettings(
    val theme: String = "night",
    val font: String = "cairo",
    val fontSize: Int = 15,
    val bubbleRadius: Int = 20,
    val messageStyle: String = "classic",
    val userMessageStyle: String = "gradient",
    val assistantMessageStyle: String = "minimal",
    val userBubbleTint: String = "default",
    val assistantBubbleTint: String = "default",
    val weather: String = "none",
    val accent: String = "default",
    val lineHeight: Float = 1.55f,
    val reverseMessages: Boolean = false,
    val density: String = "compact",
    val streamSpeed: Float = 1f,
    val reduceMotion: Boolean = false,
    val wallpaper: String = "plain",
    val voiceSpeed: Float = 1f,
    val profileImageUri: String = "",
    val chatWallpaperUri: String = "",
    val webSearchEnabled: Boolean = true,
    val searxngBaseUrl: String = "",
    val localQwenEnabled: Boolean = false,
    val assistantMode: String = "general",
    val customAccentHex: String = "",
    val interfaceStyle: String = "glass",
    val autoReadReplies: Boolean = false,
    val taskRemindersEnabled: Boolean = true,
    val speechLanguage: String = "ar-IQ",
)

/**
 * Compatibility model for a legacy AiClient.kt file that may remain in an IDE workspace.
 * The current Sidra Fox runtime uses LocalQwenEngine; this model does not enable cloud AI.
 */
data class AiSettings(
    val baseUrl: String = "https://dashscope-intl.aliyuncs.com/compatible-mode/v1",
    val model: String = "qwen3.8-flash",
    val apiKeyConfigured: Boolean = false
)

data class SidraStats(
    val questions: Int = 0,
    val likes: Int = 0,
    val dislikes: Int = 0,
    val knowledgeCount: Int = 0,
    val filesCount: Int = 0,
    val searches: Int = 0
)

data class SidraState(
    val messages: List<ChatMessage> = emptyList(),
    val conversations: List<Conversation> = emptyList(),
    val projects: List<SidraProject> = emptyList(),
    val selectedConversationId: String = "default",
    val settings: UserSettings = UserSettings(),
    val stats: SidraStats = SidraStats(),
    val searchQuery: String = "",
    val busy: Boolean = false,
    val typing: Boolean = false,
    val presenceConnecting: Boolean = false,
    val streamingReply: String? = null,
    val toast: String? = null,
    val localModelReady: Boolean = false,
    val localModelPartialBytes: Long = 0L,
    val localModelDownloading: Boolean = false,
    val localModelProgress: Float = 0f,
    val localModelError: String? = null,
    val knowledgeReady: Boolean = false,
    val knowledgeImporting: Boolean = true,
    val knowledgeProgress: Float = 0f,
    val workspace: WorkspaceData = WorkspaceData(),
    val savedMessages: List<ChatMessage> = emptyList(),
    val searchResults: List<ChatMessage> = emptyList(),
    val allMessageCount: Int = 0,
    val allConversationCount: Int = 0,
    val knowledgePreview: List<KnowledgePair> = emptyList(),
    val knowledgeSources: List<String> = emptyList(),
    val webSearchResults: List<FreeWebSearch.Result> = emptyList(),
    val webSearchBusy: Boolean = false,
    val webSearchError: String? = null,
)
