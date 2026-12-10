package com.sidra.fox.data

import com.sidra.fox.BuildConfig

import android.content.Context
import android.net.Uri
import android.util.Base64
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStore
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader

private val Context.sidraStore by preferencesDataStore(name = "sidra_preferences")

class SidraRepository(private val context: Context, private val dao: SidraDao) {
    val knowledgeCount: Flow<Int> = dao.observeKnowledgeCount()
    val conversations: Flow<List<ConversationEntity>> = dao.observeConversations()
    val projects: Flow<List<ProjectEntity>> = dao.observeProjects()

    private object Keys {
        val theme = stringPreferencesKey("theme")
        val font = stringPreferencesKey("font")
        val fontSize = intPreferencesKey("font_size")
        val bubbleRadius = intPreferencesKey("bubble_radius")
        val messageStyle = stringPreferencesKey("message_style")
        val userMessageStyle = stringPreferencesKey("user_message_style")
        val assistantMessageStyle = stringPreferencesKey("assistant_message_style")
        val userBubbleTint = stringPreferencesKey("user_bubble_tint")
        val assistantBubbleTint = stringPreferencesKey("assistant_bubble_tint")
        val draftsJson = stringPreferencesKey("conversation_drafts_json")
        val seedVersion = intPreferencesKey("seed_version")
        val weather = stringPreferencesKey("weather")
        val accent = stringPreferencesKey("accent")
        val lineHeight = floatPreferencesKey("line_height")
        val reverse = booleanPreferencesKey("reverse_messages")
        val density = stringPreferencesKey("message_density")
        val streamSpeed = floatPreferencesKey("stream_speed")
        val reduceMotion = booleanPreferencesKey("reduce_motion")
        val wallpaper = stringPreferencesKey("wallpaper")
        val voiceSpeed = floatPreferencesKey("voice_speed")
        val profileImageUri = stringPreferencesKey("profile_image_uri")
        val chatWallpaperUri = stringPreferencesKey("chat_wallpaper_uri")
        val webSearchEnabled = booleanPreferencesKey("web_search_enabled")
        val searxngBaseUrl = stringPreferencesKey("searxng_base_url")
        val localQwenEnabled = booleanPreferencesKey("local_qwen_enabled")
        val questions = intPreferencesKey("questions")
        val likes = intPreferencesKey("likes")
        val dislikes = intPreferencesKey("dislikes")
        val webSearchCount = intPreferencesKey("web_search_count")
        val workspaceJson = stringPreferencesKey("workspace_json")
        val assistantMode = stringPreferencesKey("assistant_mode")
        val customAccentHex = stringPreferencesKey("custom_accent_hex")
        val interfaceStyle = stringPreferencesKey("interface_style")
        val autoReadReplies = booleanPreferencesKey("auto_read_replies")
        val taskRemindersEnabled = booleanPreferencesKey("task_reminders_enabled")
        val speechLanguage = stringPreferencesKey("speech_language")
    }

    private fun settingsFrom(p: Preferences) = UserSettings(
        theme = p[Keys.theme] ?: "night",
        font = when (p[Keys.font]) { "amiri" -> "serif"; "reemkufi", "notokufi" -> "sans"; else -> p[Keys.font] ?: "cairo" },
        fontSize = p[Keys.fontSize] ?: 15,
        bubbleRadius = p[Keys.bubbleRadius] ?: 20,
        messageStyle = p[Keys.messageStyle] ?: "classic",
        userMessageStyle = p[Keys.userMessageStyle] ?: "gradient",
        assistantMessageStyle = p[Keys.assistantMessageStyle] ?: "minimal",
        userBubbleTint = p[Keys.userBubbleTint] ?: "default",
        assistantBubbleTint = p[Keys.assistantBubbleTint] ?: "default",
        weather = p[Keys.weather] ?: "none",
        accent = p[Keys.accent] ?: "default",
        lineHeight = p[Keys.lineHeight] ?: 1.55f,
        reverseMessages = p[Keys.reverse] ?: false,
        density = p[Keys.density] ?: "compact",
        streamSpeed = p[Keys.streamSpeed] ?: 1f,
        reduceMotion = p[Keys.reduceMotion] ?: false,
        wallpaper = p[Keys.wallpaper] ?: "plain",
        voiceSpeed = p[Keys.voiceSpeed] ?: 1f,
        profileImageUri = p[Keys.profileImageUri] ?: "",
        chatWallpaperUri = p[Keys.chatWallpaperUri] ?: "",
        webSearchEnabled = p[Keys.webSearchEnabled] ?: true,
        searxngBaseUrl = p[Keys.searxngBaseUrl] ?: "",
        localQwenEnabled = p[Keys.localQwenEnabled] ?: false,
        assistantMode = p[Keys.assistantMode] ?: "general",
        customAccentHex = p[Keys.customAccentHex] ?: "",
        interfaceStyle = p[Keys.interfaceStyle] ?: "glass",
        autoReadReplies = p[Keys.autoReadReplies] ?: false,
        taskRemindersEnabled = p[Keys.taskRemindersEnabled] ?: true,
        speechLanguage = p[Keys.speechLanguage] ?: "ar-IQ",
    )

    val settings: Flow<UserSettings> = context.sidraStore.data.map(::settingsFrom)

    val workspace: Flow<WorkspaceData> = context.sidraStore.data.map { p -> workspaceFrom(p[Keys.workspaceJson].orEmpty()) }

    val stats: Flow<SidraStats> = context.sidraStore.data.map { p ->
        SidraStats(
            questions = p[Keys.questions] ?: 0,
            likes = p[Keys.likes] ?: 0,
            dislikes = p[Keys.dislikes] ?: 0,
            searches = p[Keys.webSearchCount] ?: 0
        )
    }

    fun observeMessages(conversationId: String): Flow<List<MessageEntity>> = dao.observeMessages(conversationId)

    suspend fun ensureDefaultConversation() {
        val existing = dao.allConversations()
        if (existing.isEmpty()) {
            val now = System.currentTimeMillis()
            dao.upsertConversation(ConversationEntity("default", "محادثة جديدة", now, now, pinned = true))
        }
    }

    suspend fun createConversation(projectId: String? = null, title: String = "محادثة جديدة"): String {
        val now = System.currentTimeMillis()
        val id = java.util.UUID.randomUUID().toString()
        dao.upsertConversation(ConversationEntity(id, title, now, now, projectId = projectId))
        return id
    }

    suspend fun createProject(title: String): String {
        val id = java.util.UUID.randomUUID().toString()
        dao.upsertProject(ProjectEntity(id, title.trim(), System.currentTimeMillis()))
        return id
    }

    suspend fun deleteProject(id: String) {
        // Keep useful project knowledge when its container is removed. A global duplicate
        // wins, otherwise the project entry is promoted to the global knowledge base.
        val globalKeys = dao.allKnowledgeKeys().toHashSet()
        dao.projectKnowledge(id).forEach { item ->
            if (item.questionKey in globalKeys) dao.deleteKnowledge(item.id)
            else {
                dao.moveKnowledgeToGlobal(item.id)
                globalKeys += item.questionKey
            }
        }
        dao.detachProject(id)
        dao.deleteProject(id)
    }

    suspend fun renameConversation(id: String, title: String) = dao.renameConversation(id, title.trim(), System.currentTimeMillis())
    suspend fun archiveConversation(id: String, archived: Boolean) = dao.setArchived(id, archived, System.currentTimeMillis())
    suspend fun pinConversation(id: String, pinned: Boolean) = dao.setConversationPinned(id, pinned, System.currentTimeMillis())
    suspend fun moveConversation(id: String, projectId: String?) = dao.moveConversationToProject(id, projectId)
    suspend fun deleteConversation(id: String) {
        dao.deleteConversationMessages(id)
        dao.deleteConversation(id)
    }

    suspend fun updateSettings(transform: (UserSettings) -> UserSettings) {
        context.sidraStore.edit { p ->
            val next = transform(settingsFrom(p))
            p[Keys.theme] = next.theme
            p[Keys.font] = next.font
            p[Keys.fontSize] = next.fontSize.coerceIn(12, 24)
            p[Keys.bubbleRadius] = next.bubbleRadius.coerceIn(8, 32)
            p[Keys.messageStyle] = next.messageStyle
            p[Keys.userMessageStyle] = next.userMessageStyle
            p[Keys.assistantMessageStyle] = next.assistantMessageStyle
            p[Keys.userBubbleTint] = next.userBubbleTint
            p[Keys.assistantBubbleTint] = next.assistantBubbleTint
            p[Keys.weather] = next.weather
            p[Keys.accent] = next.accent
            p[Keys.lineHeight] = next.lineHeight.coerceIn(1.2f, 2f)
            p[Keys.reverse] = next.reverseMessages
            p[Keys.density] = next.density
            p[Keys.streamSpeed] = next.streamSpeed.coerceIn(.5f, 2f)
            p[Keys.reduceMotion] = next.reduceMotion
            p[Keys.wallpaper] = next.wallpaper
            p[Keys.voiceSpeed] = next.voiceSpeed.coerceIn(.7f, 1.5f)
            p[Keys.profileImageUri] = next.profileImageUri.take(2048)
            p[Keys.chatWallpaperUri] = next.chatWallpaperUri.take(2048)
            p[Keys.webSearchEnabled] = next.webSearchEnabled
            p[Keys.searxngBaseUrl] = next.searxngBaseUrl.trim().trimEnd('/').take(300)
            p[Keys.localQwenEnabled] = next.localQwenEnabled
            p[Keys.assistantMode] = next.assistantMode.take(32)
            p[Keys.customAccentHex] = next.customAccentHex.take(9)
            p[Keys.interfaceStyle] = next.interfaceStyle.take(24)
            p[Keys.autoReadReplies] = next.autoReadReplies
            p[Keys.taskRemindersEnabled] = next.taskRemindersEnabled
            p[Keys.speechLanguage] = if (next.speechLanguage in setOf("ar-IQ", "ar-SA", "en-US")) next.speechLanguage else "ar-IQ"
        }
    }

    suspend fun saveDraft(conversationId: String, draft: String) {
        context.sidraStore.edit { prefs ->
            val current = runCatching { JSONObject(prefs[Keys.draftsJson] ?: "{}") }.getOrElse { JSONObject() }
            if (draft.isBlank()) current.remove(conversationId) else current.put(conversationId, draft)
            prefs[Keys.draftsJson] = current.toString()
        }
    }

    suspend fun loadDraft(conversationId: String): String = runCatching {
        JSONObject(context.sidraStore.data.first()[Keys.draftsJson] ?: "{}").optString(conversationId, "")
    }.getOrDefault("")

    private fun workspaceFrom(raw: String): WorkspaceData = runCatching {
        val root = JSONObject(raw.ifBlank { "{}" })
        val prompts = root.optJSONArray("prompts") ?: JSONArray()
        val tasks = root.optJSONArray("tasks") ?: JSONArray()
        val notes = root.optJSONArray("notes") ?: JSONArray()
        val snippets = root.optJSONArray("snippets") ?: JSONArray()
        val activities = root.optJSONArray("activities") ?: JSONArray()
        WorkspaceData(
            prompts = (0 until minOf(prompts.length(), 250)).mapNotNull { index ->
                val item = prompts.optJSONObject(index) ?: return@mapNotNull null
                val title = item.optString("title").take(100)
                val prompt = item.optString("prompt").take(12_000)
                if (title.isBlank() || prompt.isBlank()) null else PromptTemplate(
                    id = item.optString("id").ifBlank { java.util.UUID.randomUUID().toString() },
                    title = title, description = item.optString("description").take(300), prompt = prompt,
                    category = item.optString("category", "عام").take(40), createdAt = item.optLong("createdAt", System.currentTimeMillis())
                )
            },
            tasks = (0 until minOf(tasks.length(), 500)).mapNotNull { index ->
                val item = tasks.optJSONObject(index) ?: return@mapNotNull null
                val title = item.optString("title").take(180)
                if (title.isBlank()) null else WorkspaceTask(
                    id = item.optString("id").ifBlank { java.util.UUID.randomUUID().toString() },
                    title = title, details = item.optString("details").take(2_000),
                    dueAt = item.optLong("dueAt").takeIf { it > 0L }, completed = item.optBoolean("completed"),
                    createdAt = item.optLong("createdAt", System.currentTimeMillis())
                )
            },
            notes = (0 until minOf(notes.length(), 500)).mapNotNull { index ->
                val item = notes.optJSONObject(index) ?: return@mapNotNull null
                val title = item.optString("title").take(180)
                if (title.isBlank()) null else WorkspaceNote(
                    id = item.optString("id").ifBlank { java.util.UUID.randomUUID().toString() },
                    title = title, body = item.optString("body").take(20_000), updatedAt = item.optLong("updatedAt", System.currentTimeMillis())
                )
            },
            snippets = (0 until minOf(snippets.length(), 250)).mapNotNull { index ->
                val item = snippets.optJSONObject(index) ?: return@mapNotNull null
                val title = item.optString("title").take(180)
                val code = item.optString("code").take(30_000)
                if (title.isBlank() || code.isBlank()) null else WorkspaceSnippet(
                    id = item.optString("id").ifBlank { java.util.UUID.randomUUID().toString() },
                    title = title, language = item.optString("language", "text").take(32), code = code,
                    createdAt = item.optLong("createdAt", System.currentTimeMillis())
                )
            },
            activities = (0 until minOf(activities.length(), 200)).mapNotNull { index ->
                val item = activities.optJSONObject(index) ?: return@mapNotNull null
                val action = item.optString("action").take(100)
                if (action.isBlank()) null else WorkspaceActivity(
                    id = item.optString("id").ifBlank { java.util.UUID.randomUUID().toString() },
                    action = action,
                    detail = item.optString("detail").take(240),
                    timestamp = item.optLong("timestamp", System.currentTimeMillis())
                )
            }
        )
    }.getOrDefault(WorkspaceData())

    private fun workspaceToJson(data: WorkspaceData): String = JSONObject().apply {
        put("prompts", JSONArray().apply { data.prompts.take(250).forEach { item ->
            put(JSONObject().put("id", item.id).put("title", item.title).put("description", item.description)
                .put("prompt", item.prompt).put("category", item.category).put("createdAt", item.createdAt))
        } })
        put("tasks", JSONArray().apply { data.tasks.take(500).forEach { item ->
            put(JSONObject().put("id", item.id).put("title", item.title).put("details", item.details)
                .put("dueAt", item.dueAt ?: JSONObject.NULL).put("completed", item.completed).put("createdAt", item.createdAt))
        } })
        put("notes", JSONArray().apply { data.notes.take(500).forEach { item ->
            put(JSONObject().put("id", item.id).put("title", item.title).put("body", item.body).put("updatedAt", item.updatedAt))
        } })
        put("snippets", JSONArray().apply { data.snippets.take(250).forEach { item ->
            put(JSONObject().put("id", item.id).put("title", item.title).put("language", item.language)
                .put("code", item.code).put("createdAt", item.createdAt))
        } })
        put("activities", JSONArray().apply { data.activities.takeLast(200).forEach { item ->
            put(JSONObject().put("id", item.id).put("action", item.action).put("detail", item.detail).put("timestamp", item.timestamp))
        } })
    }.toString()

    private suspend fun updateWorkspace(transform: (WorkspaceData) -> WorkspaceData) {
        context.sidraStore.edit { preferences ->
            val current = workspaceFrom(preferences[Keys.workspaceJson].orEmpty())
            preferences[Keys.workspaceJson] = workspaceToJson(transform(current))
        }
    }

    suspend fun addActivity(item: WorkspaceActivity) = updateWorkspace { current ->
        current.copy(activities = (current.activities + item).takeLast(200))
    }

    suspend fun savePrompt(item: PromptTemplate) = updateWorkspace { current ->
        current.copy(prompts = (current.prompts.filterNot { it.id == item.id } + item).takeLast(250))
    }
    suspend fun deletePrompt(id: String) = updateWorkspace { it.copy(prompts = it.prompts.filterNot { row -> row.id == id }) }
    suspend fun saveTask(item: WorkspaceTask) = updateWorkspace { current ->
        current.copy(tasks = (current.tasks.filterNot { it.id == item.id } + item).takeLast(500))
    }
    suspend fun deleteTask(id: String) = updateWorkspace { it.copy(tasks = it.tasks.filterNot { row -> row.id == id }) }
    suspend fun saveNote(item: WorkspaceNote) = updateWorkspace { current ->
        current.copy(notes = (current.notes.filterNot { it.id == item.id } + item).sortedByDescending { it.updatedAt }.take(500))
    }
    suspend fun deleteNote(id: String) = updateWorkspace { it.copy(notes = it.notes.filterNot { row -> row.id == id }) }
    suspend fun saveSnippet(item: WorkspaceSnippet) = updateWorkspace { current ->
        current.copy(snippets = (current.snippets.filterNot { it.id == item.id } + item).takeLast(250))
    }
    suspend fun deleteSnippet(id: String) = updateWorkspace { it.copy(snippets = it.snippets.filterNot { row -> row.id == id }) }

    suspend fun cloneConversationThrough(sourceConversationId: String, throughMessageId: Long): String {
        val sourceConversation = dao.allConversations().firstOrNull { it.id == sourceConversationId }
        val sourceMessages = dao.messagesForConversation(sourceConversationId)
        val targetIndex = sourceMessages.indexOfFirst { it.id == throughMessageId }
        require(targetIndex >= 0) { "الرسالة المحددة لم تعد موجودة." }
        val now = System.currentTimeMillis()
        val newId = java.util.UUID.randomUUID().toString()
        val title = "فرع: ${(sourceConversation?.title ?: "محادثة").take(45)}"
        dao.upsertConversation(ConversationEntity(newId, title, now, now, projectId = sourceConversation?.projectId))
        val copied = sourceMessages.take(targetIndex + 1)
        val oldToNew = HashMap<Long, Long>()
        copied.forEach { message ->
            val newMessageId = dao.insertMessage(message.copy(id = 0L, conversationId = newId, replyToMessageId = null))
            if (newMessageId > 0L) oldToNew[message.id] = newMessageId
        }
        copied.forEach { message ->
            val newMessageId = oldToNew[message.id] ?: return@forEach
            val newReplyId = message.replyToMessageId?.let(oldToNew::get)
            if (newReplyId != null) dao.setReplyTo(newMessageId, newReplyId)
        }
        return newId
    }

    suspend fun addMessage(
        conversationId: String,
        sender: String,
        text: String,
        replyToMessageId: Long? = null,
        attachmentUri: String? = null,
        timestamp: Long = System.currentTimeMillis()
    ): Long {
        val id = dao.insertMessage(MessageEntity(
            sender = sender, text = text, timestamp = timestamp,
            conversationId = conversationId, replyToMessageId = replyToMessageId,
            attachmentUri = attachmentUri
        ))
        val conversation = dao.allConversations().firstOrNull { it.id == conversationId }
        if (conversation != null) {
            val title = if (sender == "user" && conversation.title == "محادثة جديدة") text.take(38).ifBlank { conversation.title } else conversation.title
            dao.upsertConversation(conversation.copy(title = title, updatedAt = timestamp))
        }
        return id
    }

    suspend fun editMessage(id: Long, text: String) = dao.editMessage(id, text, System.currentTimeMillis())
    suspend fun deleteMessage(id: Long) = dao.deleteMessage(id)
    suspend fun deleteMessagesFrom(conversationId: String, id: Long) = dao.deleteMessagesFrom(conversationId, id)
    suspend fun pinMessage(id: Long, pinned: Boolean) = dao.setPinned(id, pinned)
    suspend fun feedback(id: Long, value: Int) = dao.setFeedback(id, value)
    suspend fun clearMessages(conversationId: String) = dao.clearMessages(conversationId)

    suspend fun removeLegacyGamificationData() {
        context.sidraStore.edit { it.remove(intPreferencesKey("coins")) }
    }

    suspend fun removeLegacyCloudAiSettings() {
        context.sidraStore.edit { prefs ->
            prefs.remove(stringPreferencesKey("ai_base_url"))
            prefs.remove(stringPreferencesKey("ai_model"))
            prefs.remove(stringPreferencesKey("ai_key_encrypted"))
            prefs.remove(stringPreferencesKey("ai_key_iv"))
        }
    }

    suspend fun updateStats(questionDelta: Int = 0, likeDelta: Int = 0, dislikeDelta: Int = 0) {
        context.sidraStore.edit { p ->
            p[Keys.questions] = ((p[Keys.questions] ?: 0) + questionDelta).coerceAtLeast(0)
            p[Keys.likes] = ((p[Keys.likes] ?: 0) + likeDelta).coerceAtLeast(0)
            p[Keys.dislikes] = ((p[Keys.dislikes] ?: 0) + dislikeDelta).coerceAtLeast(0)
        }
    }

    suspend fun incrementWebSearchCount() {
        context.sidraStore.edit { preferences ->
            preferences[Keys.webSearchCount] = (((preferences[Keys.webSearchCount] ?: 0).toLong() + 1L).coerceAtMost(Int.MAX_VALUE.toLong())).toInt()
        }
    }

    suspend fun allKnowledge(): List<KnowledgeEntity> = dao.allKnowledge()
    suspend fun knowledgeForScope(projectId: String?): List<KnowledgeEntity> = dao.knowledgeForScope(projectId.orEmpty())
    suspend fun searchKnowledge(projectId: String?, query: String): List<KnowledgeEntity> = dao.searchKnowledge(projectId.orEmpty(), query.trim().take(160))
    suspend fun knowledgeSources(projectId: String? = null): List<String> = dao.knowledgeSourcesForScope(projectId.orEmpty())
    suspend fun allMessages(): List<MessageEntity> = dao.allMessages()
    suspend fun messagesForConversation(id: String): List<MessageEntity> = dao.messagesForConversation(id)
    suspend fun allConversations(): List<ConversationEntity> = dao.allConversations()
    suspend fun allProjects(): List<ProjectEntity> = dao.allProjects()

    suspend fun importText(content: String, source: String, projectId: String = ""): Int = withContext(Dispatchers.IO) {
        val pairs = parsePairs(content, source, projectId)
        if (pairs.isNotEmpty()) dao.insertKnowledge(pairs)
        pairs.size
    }

    suspend fun readDocumentText(uri: Uri, displayName: String): String = withContext(Dispatchers.IO) {
        context.contentResolver.openInputStream(uri)?.use { input ->
            if (displayName.endsWith(".pdf", true)) {
                PDDocument.load(input).use { PDFTextStripper().getText(it) }
            } else BufferedReader(InputStreamReader(input, Charsets.UTF_8)).use { it.readText() }
        }.orEmpty()
    }

    suspend fun importUri(uri: Uri, displayName: String, projectId: String = ""): Int = withContext(Dispatchers.IO) {
        val content = readDocumentText(uri, displayName)
        importText(content, displayName, projectId)
    }

    suspend fun addKnowledge(question: String, answer: String, projectId: String = "") {
        val cleanQuestion = question.trim().take(2_000)
        val cleanAnswer = answer.trim().take(12_000)
        require(cleanQuestion.length >= 2 && cleanAnswer.length >= 2) { "السؤال والإجابة غير صالحين." }
        val key = normalize(cleanQuestion)
        require(key.isNotBlank()) { "اكتب سؤالاً صالحاً." }
        dao.insertKnowledge(
            KnowledgeEntity(
                question = cleanQuestion,
                answer = cleanAnswer,
                source = "إضافة يدوية",
                questionKey = key,
                projectId = projectId.trim().take(80)
            )
        )
    }

    suspend fun updateKnowledge(id: Long, question: String, answer: String) {
        require(question.trim().length >= 2 && answer.trim().length >= 2) { "السؤال والإجابة غير صالحين." }
        dao.updateKnowledge(id, question.trim(), answer.trim(), normalize(question))
    }

    suspend fun deleteKnowledge(id: Long) = dao.deleteKnowledge(id)
    suspend fun clearKnowledge() = dao.clearKnowledge()

    private fun parsePairs(content: String, source: String, projectId: String = ""): List<KnowledgeEntity> {
        val pattern = Regex(
            "(?:^|\\n)\\s*(?:سؤال|question)\\s*[:：]\\s*(.*?)\\s*\\n\\s*(?:جواب|إجابة|answer)\\s*[:：]\\s*(.*?)(?=\\n\\s*(?:سؤال|question)\\s*[:：]|\\z)",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        return pattern.findAll(content).mapNotNull { match ->
            val question = match.groupValues[1].trim()
            val answer = match.groupValues[2].trim()
            if (question.length < 2 || answer.length < 2) null
            else KnowledgeEntity(question = question, answer = answer, source = source, questionKey = normalize(question), projectId = projectId)
        }.distinctBy { normalize(it.question) }.toList()
    }

    suspend fun seedBuiltInKnowledge(onProgress: (Float) -> Unit = {}): Int = withContext(Dispatchers.IO) {
        val seeded = context.sidraStore.data.first()[Keys.seedVersion] ?: 0
        val existingCount = dao.countKnowledgeNow()
        if (seeded >= BuildConfig.VERSION_CODE && existingCount > 0) {
            onProgress(1f)
            return@withContext existingCount
        }

        val assetNames = listOf("data.txt", "sidra_extra_qa.txt", "sidra_expanded_qa.txt", "sidra_release_qa_2026.txt", "sidra_arcd_qa.txt")
        onProgress(0.02f)

        // Count lines in a lightweight first pass so the actual streaming import can report
        // meaningful progress without loading the entire 6+ MB knowledge file into memory.
        val totalLines = assetNames.sumOf { assetName ->
            context.assets.open(assetName).bufferedReader(Charsets.UTF_8).use { reader ->
                var lines = 0L
                while (reader.readLine() != null) lines++
                lines
            }
        }.coerceAtLeast(1L)
        onProgress(0.08f)

        val existingKeys = dao.allKnowledgeKeys().toHashSet()
        val parsedKeys = HashSet<String>()
        val expectedKeys = HashSet<String>()
        val batch = ArrayList<KnowledgeEntity>(128)
        var processedLines = 0L
        var parsedPairs = 0

        suspend fun flushBatch() {
            if (batch.isNotEmpty()) {
                dao.insertKnowledge(batch)
                batch.clear()
            }
        }

        var currentAssetSource = "Sidra Fox · قاعدة مدمجة"
        fun finishPair(question: StringBuilder, answer: StringBuilder?): KnowledgeEntity? {
            val q = question.toString().trim()
            val a = answer?.toString()?.trim().orEmpty()
            if (q.length < 2 || a.length < 2) return null
            return KnowledgeEntity(
                question = q,
                answer = a,
                source = currentAssetSource,
                questionKey = normalize(q)
            )
        }

        val questionLine = Regex("""^\s*(?:سؤال|question)\s*[:：]\s*(.*)$""", RegexOption.IGNORE_CASE)
        val answerLine = Regex("""^\s*(?:جواب|إجابة|answer)\s*[:：]\s*(.*)$""", RegexOption.IGNORE_CASE)
        var currentQuestion = StringBuilder()
        var currentAnswer: StringBuilder? = null

        suspend fun commitCurrentPair() {
            val item = finishPair(currentQuestion, currentAnswer)
            if (item != null && parsedKeys.add(item.questionKey)) {
                parsedPairs++
                expectedKeys.add(item.questionKey)
                if (item.questionKey !in existingKeys) batch.add(item)
                if (batch.size >= 128) flushBatch()
            }
            currentQuestion = StringBuilder()
            currentAnswer = null
        }

        assetNames.forEach { assetName ->
            currentAssetSource = when (assetName) {
                "sidra_release_qa_2026.txt" -> "Sidra Fox · حزمة تعليمية 2026"
                "sidra_arcd_qa.txt" -> "ARCD · MIT · Hugging Face"
                "data.txt" -> "Sidra Fox · قاعدة المعرفة الأصلية"
                else -> "Sidra Fox · قاعدة معرفة مدمجة"
            }
            context.assets.open(assetName).bufferedReader(Charsets.UTF_8).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    processedLines++
                    val questionMatch = questionLine.matchEntire(line)
                    if (questionMatch != null) {
                        commitCurrentPair()
                        currentQuestion.append(questionMatch.groupValues[1].trim())
                    } else {
                        val answerMatch = answerLine.matchEntire(line)
                        if (answerMatch != null && currentQuestion.isNotBlank() && currentAnswer == null) {
                            currentAnswer = StringBuilder(answerMatch.groupValues[1].trim())
                        } else if (currentAnswer != null) {
                            if (line.isNotBlank()) {
                                if (currentAnswer!!.isNotEmpty()) currentAnswer!!.append('\n')
                                currentAnswer!!.append(line.trim())
                            }
                        } else if (currentQuestion.isNotBlank() && line.isNotBlank()) {
                            currentQuestion.append(' ').append(line.trim())
                        }
                    }

                    if (processedLines % 128L == 0L) {
                        val progress = 0.08f + 0.84f * (processedLines.toFloat() / totalLines.toFloat()).coerceIn(0f, 1f)
                        onProgress(progress.coerceIn(0.08f, 0.92f))
                    }
                }
            }
            commitCurrentPair()
        }
        flushBatch()
        onProgress(0.94f)
        check(parsedPairs > 0 && expectedKeys.isNotEmpty()) {
            "لم يتم العثور على أزواج سؤال وجواب في ملفات المعرفة المدمجة. تحقق من تنسيق سؤال/جواب."
        }

        val verifiedKeys = dao.allKnowledgeKeys().toHashSet()
        val missingAfterImport = expectedKeys.count { it !in verifiedKeys }
        check(missingAfterImport == 0) {
            "استيراد قاعدة المعرفة غير مكتمل: بقي $missingAfterImport سؤالاً من أصل ${expectedKeys.size}."
        }
        val insertedCount = dao.countKnowledgeNow()
        check(insertedCount > 0) { "لم تُحفظ أي بيانات في قاعدة المعرفة المحلية." }

        context.sidraStore.edit { it[Keys.seedVersion] = BuildConfig.VERSION_CODE }
        onProgress(1f)
        insertedCount
    }

    suspend fun exportBackup(): String = withContext(Dispatchers.IO) {
        val messages = allMessages()
        val conversations = allConversations()
        val projects = allProjects()
        val knowledge = allKnowledge()
        val prefs = context.sidraStore.data.first()
        JSONObject().apply {
            put("format", "sidra-fox-backup")
            put("version", 3)
            put("createdAt", System.currentTimeMillis())
            put("settings", JSONObject().apply {
                put("theme", prefs[Keys.theme] ?: "night")
                put("font", prefs[Keys.font] ?: "cairo")
                put("fontSize", prefs[Keys.fontSize] ?: 15)
                put("bubbleRadius", prefs[Keys.bubbleRadius] ?: 20)
                put("messageStyle", prefs[Keys.messageStyle] ?: "classic")
                put("userMessageStyle", prefs[Keys.userMessageStyle] ?: "gradient")
                put("assistantMessageStyle", prefs[Keys.assistantMessageStyle] ?: "minimal")
                put("userBubbleTint", prefs[Keys.userBubbleTint] ?: "default")
                put("assistantBubbleTint", prefs[Keys.assistantBubbleTint] ?: "default")
                put("accent", prefs[Keys.accent] ?: "default")
                put("density", prefs[Keys.density] ?: "compact")
                put("streamSpeed", prefs[Keys.streamSpeed] ?: 1f)
                put("voiceSpeed", prefs[Keys.voiceSpeed] ?: 1f)
                put("profileImageUri", prefs[Keys.profileImageUri] ?: "")
                put("chatWallpaperUri", prefs[Keys.chatWallpaperUri] ?: "")
                put("webSearchEnabled", prefs[Keys.webSearchEnabled] ?: true)
                put("searxngBaseUrl", prefs[Keys.searxngBaseUrl] ?: "")
                put("localQwenEnabled", prefs[Keys.localQwenEnabled] ?: false)
                put("assistantMode", prefs[Keys.assistantMode] ?: "general")
                put("customAccentHex", prefs[Keys.customAccentHex] ?: "")
                put("interfaceStyle", prefs[Keys.interfaceStyle] ?: "glass")
                put("autoReadReplies", prefs[Keys.autoReadReplies] ?: false)
                put("taskRemindersEnabled", prefs[Keys.taskRemindersEnabled] ?: true)
                put("speechLanguage", prefs[Keys.speechLanguage] ?: "ar-IQ")
                put("lineHeight", prefs[Keys.lineHeight] ?: 1.55f)
                put("wallpaper", prefs[Keys.wallpaper] ?: "plain")
                put("weather", prefs[Keys.weather] ?: "none")
                put("reverseMessages", prefs[Keys.reverse] ?: false)
                put("reduceMotion", prefs[Keys.reduceMotion] ?: false)
            })
            put("stats", JSONObject().apply {
                put("questions", prefs[Keys.questions] ?: 0)
                put("likes", prefs[Keys.likes] ?: 0)
                put("dislikes", prefs[Keys.dislikes] ?: 0)
                put("searches", prefs[Keys.webSearchCount] ?: 0)
            })
            put("projects", JSONArray().apply { projects.forEach { put(JSONObject().put("id", it.id).put("title", it.title).put("createdAt", it.createdAt)) } })
            put("conversations", JSONArray().apply { conversations.forEach { put(JSONObject().put("id", it.id).put("title", it.title).put("createdAt", it.createdAt).put("updatedAt", it.updatedAt).put("archived", it.archived).put("pinned", it.pinned).put("projectId", it.projectId)) } })
            put("messages", JSONArray().apply { messages.forEach { put(JSONObject().put("id", it.id).put("sender", it.sender).put("text", it.text).put("timestamp", it.timestamp).put("conversationId", it.conversationId).put("pinned", it.pinned).put("feedback", it.feedback).put("editedAt", it.editedAt).put("replyToMessageId", it.replyToMessageId).put("attachmentUri", it.attachmentUri)) } })
            put("knowledge", JSONArray().apply { knowledge.forEach { put(JSONObject().put("question", it.question).put("answer", it.answer).put("source", it.source).put("projectId", it.projectId)) } })
            put("workspace", JSONObject(prefs[Keys.workspaceJson].orEmpty().ifBlank { "{}" }))
        }.toString(2)
    }

    suspend fun importBackup(json: String) = withContext(Dispatchers.IO) {
        val root = JSONObject(json)
        require(root.optString("format") == "sidra-fox-backup") { "صيغة النسخة الاحتياطية غير معروفة." }
        val projectIds = dao.allProjects().mapTo(mutableSetOf()) { it.id }
        val projectArray = root.optJSONArray("projects") ?: JSONArray()
        for (i in 0 until projectArray.length()) {
            val p = projectArray.getJSONObject(i)
            val id = p.optString("id", java.util.UUID.randomUUID().toString())
            dao.upsertProject(ProjectEntity(id, p.optString("title", "مشروع مستورد"), p.optLong("createdAt", System.currentTimeMillis())))
            projectIds += id
        }

        val conversationIds = dao.allConversations().mapTo(mutableSetOf()) { it.id }
        val conversationArray = root.optJSONArray("conversations") ?: JSONArray()
        for (i in 0 until conversationArray.length()) {
            val c = conversationArray.getJSONObject(i)
            val id = c.optString("id", java.util.UUID.randomUUID().toString())
            val projectId = c.optString("projectId").takeIf { it.isNotBlank() && it != "null" && it in projectIds }
            dao.upsertConversation(ConversationEntity(id, c.optString("title", "محادثة مستوردة"), c.optLong("createdAt", System.currentTimeMillis()), c.optLong("updatedAt", System.currentTimeMillis()), c.optBoolean("archived"), c.optBoolean("pinned"), projectId))
            conversationIds += id
        }

        // Merge backups idempotently. Repeated imports do not duplicate messages, and quote links are remapped.
        val existingMessages = dao.allMessages()
        val existingByFingerprint = existingMessages.associateBy { messageFingerprint(it.sender, it.text, it.timestamp, it.conversationId, it.attachmentUri) }.toMutableMap()
        val knownFingerprints = existingByFingerprint.keys.toMutableSet()
        val oldToNewIds = mutableMapOf<Long, Long>()
        val pendingReplies = mutableListOf<Pair<Long, Long>>()
        val messageArray = root.optJSONArray("messages") ?: JSONArray()
        for (i in 0 until messageArray.length()) {
            val m = messageArray.getJSONObject(i)
            val conversationId = m.optString("conversationId", "default").ifBlank { "default" }
            if (conversationId !in conversationIds) {
                val now = System.currentTimeMillis()
                dao.upsertConversation(ConversationEntity(conversationId, "محادثة مستوردة", now, now))
                conversationIds += conversationId
            }
            val sender = m.optString("sender", "assistant")
            val text = m.optString("text")
            val timestamp = m.optLong("timestamp", System.currentTimeMillis())
            val attachment = m.optString("attachmentUri").takeIf { it.isNotBlank() && it != "null" }
            val fingerprint = messageFingerprint(sender, text, timestamp, conversationId, attachment)
            val originalId = m.optLong("id", 0L)
            if (fingerprint in knownFingerprints) {
                val matching = existingByFingerprint[fingerprint]
                if (originalId > 0 && matching != null) oldToNewIds[originalId] = matching.id
                continue
            }
            val newId = dao.insertMessage(MessageEntity(
                sender = sender, text = text, timestamp = timestamp, pinned = m.optBoolean("pinned"),
                feedback = m.optInt("feedback"), conversationId = conversationId,
                editedAt = m.optLong("editedAt").takeIf { it > 0 }, replyToMessageId = null, attachmentUri = attachment
            ))
            if (newId > 0) {
                knownFingerprints += fingerprint
                existingByFingerprint[fingerprint] = MessageEntity(
                    id = newId, sender = sender, text = text, timestamp = timestamp,
                    pinned = m.optBoolean("pinned"), feedback = m.optInt("feedback"), conversationId = conversationId,
                    editedAt = m.optLong("editedAt").takeIf { it > 0 }, attachmentUri = attachment
                )
                if (originalId > 0) oldToNewIds[originalId] = newId
                val oldReply = m.optLong("replyToMessageId", 0L)
                if (oldReply > 0) pendingReplies += newId to oldReply
            }
        }
        pendingReplies.forEach { (messageId, oldReplyId) -> oldToNewIds[oldReplyId]?.let { dao.setReplyTo(messageId, it) } }
        val pairArray = root.optJSONArray("knowledge") ?: JSONArray()
        for (i in 0 until pairArray.length()) {
            val k = pairArray.getJSONObject(i)
            val q = k.optString("question")
            val a = k.optString("answer")
            if (q.isNotBlank() && a.isNotBlank()) dao.insertKnowledge(KnowledgeEntity(question = q, answer = a, source = k.optString("source", "backup"), questionKey = normalize(q), projectId = k.optString("projectId", "").take(80)))
        }
        root.optJSONObject("settings")?.let { s ->
            context.sidraStore.edit { p ->
                p[Keys.theme] = s.optString("theme", "night")
                p[Keys.font] = s.optString("font", "cairo")
                p[Keys.fontSize] = s.optInt("fontSize", 15).coerceIn(12, 24)
                p[Keys.bubbleRadius] = s.optInt("bubbleRadius", 20).coerceIn(8, 32)
                p[Keys.messageStyle] = s.optString("messageStyle", "classic")
                p[Keys.userMessageStyle] = s.optString("userMessageStyle", "gradient")
                p[Keys.assistantMessageStyle] = s.optString("assistantMessageStyle", "minimal")
                p[Keys.userBubbleTint] = s.optString("userBubbleTint", "default")
                p[Keys.assistantBubbleTint] = s.optString("assistantBubbleTint", "default")
                p[Keys.accent] = s.optString("accent", "default")
                p[Keys.density] = s.optString("density", "compact")
                p[Keys.streamSpeed] = s.optDouble("streamSpeed", 1.0).toFloat().coerceIn(.5f, 2f)
                p[Keys.voiceSpeed] = s.optDouble("voiceSpeed", 1.0).toFloat().coerceIn(.7f, 1.5f)
                p[Keys.profileImageUri] = s.optString("profileImageUri", "").take(2048)
                p[Keys.chatWallpaperUri] = s.optString("chatWallpaperUri", "").take(2048)
                p[Keys.webSearchEnabled] = s.optBoolean("webSearchEnabled", true)
                p[Keys.searxngBaseUrl] = s.optString("searxngBaseUrl", "").trim().trimEnd('/').take(300)
                p[Keys.localQwenEnabled] = s.optBoolean("localQwenEnabled", false)
                p[Keys.assistantMode] = s.optString("assistantMode", "general").take(32)
                p[Keys.customAccentHex] = s.optString("customAccentHex", "").take(9)
                p[Keys.interfaceStyle] = s.optString("interfaceStyle", "glass").take(24)
                p[Keys.autoReadReplies] = s.optBoolean("autoReadReplies", false)
                p[Keys.taskRemindersEnabled] = s.optBoolean("taskRemindersEnabled", true)
                val speechLanguage = s.optString("speechLanguage", "ar-IQ")
                p[Keys.speechLanguage] = if (speechLanguage in setOf("ar-IQ", "ar-SA", "en-US")) speechLanguage else "ar-IQ"
                p[Keys.lineHeight] = s.optDouble("lineHeight", 1.55).toFloat().coerceIn(1.2f, 2f)
                p[Keys.wallpaper] = s.optString("wallpaper", "plain")
                p[Keys.weather] = s.optString("weather", "none")
                p[Keys.reverse] = s.optBoolean("reverseMessages", false)
                p[Keys.reduceMotion] = s.optBoolean("reduceMotion", false)
            }
        }
        root.optJSONObject("workspace")?.let { workspaceJson ->
            val importedWorkspace = workspaceFrom(workspaceJson.toString())
            updateWorkspace { current ->
                fun <T> merge(local: List<T>, imported: List<T>, key: (T) -> String): List<T> {
                    val merged = LinkedHashMap<String, T>()
                    local.forEach { merged[key(it)] = it }
                    imported.forEach { merged[key(it)] = it }
                    return merged.values.toList()
                }
                WorkspaceData(
                    prompts = merge(current.prompts, importedWorkspace.prompts) { it.id }.takeLast(250),
                    tasks = merge(current.tasks, importedWorkspace.tasks) { it.id }.takeLast(500),
                    notes = merge(current.notes, importedWorkspace.notes) { it.id }.takeLast(500),
                    snippets = merge(current.snippets, importedWorkspace.snippets) { it.id }.takeLast(250),
                    activities = merge(current.activities, importedWorkspace.activities) { it.id }.takeLast(200)
                )
            }
        }
        root.optJSONObject("stats")?.let { stats ->
            context.sidraStore.edit { p ->
                p[Keys.questions] = stats.optInt("questions", 0).coerceAtLeast(0)
                p[Keys.likes] = stats.optInt("likes", 0).coerceAtLeast(0)
                p[Keys.dislikes] = stats.optInt("dislikes", 0).coerceAtLeast(0)
                p[Keys.webSearchCount] = stats.optInt("searches", 0).coerceAtLeast(0)
            }
        }
    }

    private fun messageFingerprint(sender: String, text: String, timestamp: Long, conversationId: String, attachmentUri: String?): String {
        val raw = listOf(sender, text, timestamp.toString(), conversationId, attachmentUri.orEmpty()).joinToString("\u0000")
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(digest, Base64.NO_WRAP)
    }

    fun normalize(value: String): String = value.lowercase()
        .replace(Regex("[\\u064B-\\u0652\\u0670\\u0640]"), "")
        .replace(Regex("[أإآٱ]"), "ا")
        .replace("ة", "ه").replace("ى", "ي")
        .replace(Regex("[!؟?.,،؛;:\"'()\\[\\]{}«»]+"), " ")
        .replace(Regex("\\s+"), " ").trim()
}
