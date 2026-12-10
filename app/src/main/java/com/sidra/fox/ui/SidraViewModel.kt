package com.sidra.fox.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.sidra.fox.SidraApplication
import com.sidra.fox.data.ChatMessage
import com.sidra.fox.data.Conversation
import com.sidra.fox.data.ConversationEntity
import com.sidra.fox.data.FreeWebSearch
import com.sidra.fox.data.KnowledgeEntity
import com.sidra.fox.data.KnowledgePair
import com.sidra.fox.data.LocalQwenEngine
import com.sidra.fox.data.ProjectEntity
import com.sidra.fox.data.SidraProject
import com.sidra.fox.data.SidraState
import com.sidra.fox.data.UserSettings
import com.sidra.fox.data.WorkspaceData
import com.sidra.fox.data.PromptTemplate
import com.sidra.fox.data.WorkspaceTask
import com.sidra.fox.data.WorkspaceNote
import com.sidra.fox.data.WorkspaceSnippet
import com.sidra.fox.data.WorkspaceActivity
import com.sidra.fox.data.WorkspaceReminderScheduler
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import kotlin.math.max

class SidraViewModel(app: Application) : AndroidViewModel(app) {
    private val application = app as SidraApplication
    private val repo = application.repository
    private val localQwen = LocalQwenEngine(app)
    private val freeWebSearch = FreeWebSearch()
    private val _state = MutableStateFlow(SidraState())
    val state: StateFlow<SidraState> = _state.asStateFlow()
    private val selectedId = MutableStateFlow("default")
    private var generationJob: Job? = null
    private var globalSearchJob: Job? = null
    @Volatile private var globalSearchSequence: Long = 0L
    private var memorySearchJob: Job? = null
    @Volatile private var memorySearchSequence: Long = 0L
    private var memorySearchQuery: String = ""
    private val draftUpdates = MutableStateFlow<Pair<String, String>?>(null)
    private var generationInProgress = false
    private var activeGenerationConversationId: String? = null
    private var knowledge: List<KnowledgeEntity> = emptyList()
    private var exactKnowledge: Map<String, List<KnowledgeEntity>> = emptyMap()
    private var tokenKnowledge: Map<String, List<KnowledgeEntity>> = emptyMap()
    private var questionTokens: Map<Long, Set<String>> = emptyMap()
    private var pendingCorrection: String? = null
    private val knowledgeReady = CompletableDeferred<Unit>()

    init {
        _state.update {
            it.copy(
                localModelReady = localQwen.isModelReady(),
                localModelPartialBytes = localQwen.partialModelBytes(),
            )
        }
        viewModelScope.launch {
            draftUpdates.collectLatest { update ->
                if (update != null) {
                    delay(1_000)
                    repo.saveDraft(update.first, update.second)
                }
            }
        }
        viewModelScope.launch {
            runCatching { repo.removeLegacyGamificationData() }
            runCatching { repo.removeLegacyCloudAiSettings() }
            repo.ensureDefaultConversation()
            repo.conversations.collect { items ->
                _state.update { it.copy(conversations = items.map(::toConversation)) }
                if (items.none { c -> c.id == selectedId.value }) {
                    val next = items.firstOrNull { !it.archived }?.id ?: items.firstOrNull()?.id
                    if (next != null) selectConversation(next)
                }
            }
        }
        viewModelScope.launch {
            selectedId.collectLatest { id ->
                repo.observeMessages(id).collect { rows ->
                    _state.update { it.copy(messages = rows.map(::toChatMessage), selectedConversationId = id) }
                }
            }
        }
        viewModelScope.launch { repo.projects.collect { list -> _state.update { it.copy(projects = list.map { SidraProject(it.id, it.title, it.createdAt) }) } } }
        viewModelScope.launch { repo.settings.collect { settings -> _state.update { it.copy(settings = settings) } } }
        viewModelScope.launch {
            repo.stats.collect { stats ->
                _state.update { current ->
                    current.copy(stats = stats.copy(knowledgeCount = current.stats.knowledgeCount, filesCount = current.stats.filesCount))
                }
            }
        }
        viewModelScope.launch {
            var previouslyScheduledTasks: List<WorkspaceTask>? = null
            repo.workspace.collect { data ->
                _state.update { it.copy(workspace = data) }
                if (data.tasks != previouslyScheduledTasks) {
                    previouslyScheduledTasks = data.tasks
                    val remindersEnabled = runCatching { repo.settings.first().taskRemindersEnabled }.getOrDefault(false)
                    withContext(Dispatchers.IO) {
                        data.tasks.forEach { task ->
                            if (remindersEnabled && !task.completed && (task.dueAt ?: 0L) > System.currentTimeMillis()) {
                                WorkspaceReminderScheduler.schedule(getApplication(), task)
                            } else {
                                WorkspaceReminderScheduler.cancel(getApplication(), task.id)
                            }
                        }
                    }
                }
            }
        }
        viewModelScope.launch { repo.knowledgeCount.collect { count -> _state.update { it.copy(stats = it.stats.copy(knowledgeCount = count)) } } }
        viewModelScope.launch {
            _state.update { it.copy(knowledgeImporting = true, knowledgeReady = false) }
            try {
                val seededCount = repo.seedBuiltInKnowledge { progress ->
                    _state.update { it.copy(knowledgeProgress = progress.coerceIn(0f, 1f)) }
                }
                knowledge = repo.allKnowledge()
                rebuildKnowledgeIndex()
                _state.update { it.copy(knowledgeReady = true, knowledgeProgress = 1f) }
                refreshWorkspaceSnapshot()
                if (seededCount > 0) notify("قاعدة المعرفة جاهزة: $seededCount زوجاً من الأسئلة والأجوبة")
            } catch (error: Exception) {
                notify("تعذر تجهيز قاعدة المعرفة: ${error.message ?: "خطأ غير معروف"}")
            } finally {
                _state.update { it.copy(knowledgeImporting = false, knowledgeProgress = if (it.knowledgeReady) 1f else it.knowledgeProgress) }
                knowledgeReady.complete(Unit)
            }
        }
    }

    private fun toConversation(item: ConversationEntity) = Conversation(item.id, item.title, item.createdAt, item.updatedAt, item.archived, item.pinned, item.projectId)
    private fun toChatMessage(item: com.sidra.fox.data.MessageEntity) = ChatMessage(
        item.id, item.sender, item.text, item.timestamp, item.pinned, item.feedback,
        item.conversationId, item.editedAt, item.replyToMessageId, item.attachmentUri
    )

    fun setSearch(value: String) { _state.update { it.copy(searchQuery = value) } }
    fun saveDraft(conversationId: String, value: String) {
        // A single debounced collector replaces creating/cancelling a coroutine for every keypress.
        draftUpdates.value = conversationId to value
    }
    fun loadDraft(conversationId: String, onLoaded: (String) -> Unit) {
        viewModelScope.launch { onLoaded(repo.loadDraft(conversationId)) }
    }
    fun clearToast() { _state.update { it.copy(toast = null) } }
    private fun notify(text: String) { _state.update { it.copy(toast = text) } }

    private fun logActivity(action: String, detail: String = "") {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { repo.addActivity(WorkspaceActivity(action = action, detail = detail.take(240))) }
        }
    }

    fun selectConversation(id: String) {
        if (id.isBlank()) return
        if (id != selectedId.value) {
            generationJob?.cancel()
        }
        selectedId.value = id
        _state.update { it.copy(selectedConversationId = id, searchQuery = "", typing = false, presenceConnecting = false, busy = false, streamingReply = null) }
    }

    fun newConversation(projectId: String? = null) {
        viewModelScope.launch {
            generationJob?.cancelAndJoin()
            val id = repo.createConversation(projectId)
            logActivity("محادثة جديدة", if (projectId.isNullOrBlank()) "محادثة عامة" else "ضمن مشروع")
            selectConversation(id)
        }
    }

    fun createProject(title: String) {
        if (title.isBlank()) return
        viewModelScope.launch { repo.createProject(title); logActivity("إنشاء مشروع", title.trim().take(180)); notify("تم إنشاء المشروع") }
    }

    fun deleteProject(project: SidraProject) {
        viewModelScope.launch { repo.deleteProject(project.id); logActivity("حذف مشروع", project.title); notify("تم حذف المشروع مع إبقاء محادثاته") }
    }

    fun renameConversation(conversation: Conversation, title: String) {
        if (title.isBlank()) return
        viewModelScope.launch { repo.renameConversation(conversation.id, title); notify("تم تغيير اسم المحادثة") }
    }

    fun archiveConversation(conversation: Conversation) {
        viewModelScope.launch {
            repo.archiveConversation(conversation.id, !conversation.archived)
            if (conversation.id == selectedId.value && !conversation.archived) newConversation()
            notify(if (conversation.archived) "تمت استعادة المحادثة" else "تمت أرشفة المحادثة")
        }
    }

    fun pinConversation(conversation: Conversation) {
        viewModelScope.launch { repo.pinConversation(conversation.id, !conversation.pinned) }
    }

    fun deleteConversation(conversation: Conversation) {
        viewModelScope.launch {
            repo.deleteConversation(conversation.id)
            if (conversation.id == selectedId.value) newConversation()
            notify("تم حذف المحادثة")
        }
    }

    fun moveConversation(conversation: Conversation, projectId: String?) {
        viewModelScope.launch { repo.moveConversation(conversation.id, projectId); notify("تم تحديث المشروع") }
    }

    fun sendMessage(raw: String, attachmentUri: Uri? = null, replyToMessageId: Long? = null): Boolean {
        val text = raw.trim()
        if ((text.isEmpty() && attachmentUri == null) || generationInProgress || _state.value.busy || _state.value.typing || _state.value.streamingReply != null) return false
        generationInProgress = true
        val conversationId = selectedId.value
        activeGenerationConversationId = conversationId
        draftUpdates.value = null
        generationJob = viewModelScope.launch {
            try {
                repo.addMessage(conversationId, "user", text, replyToMessageId, attachmentUri?.toString())
                logActivity("رسالة جديدة", if (attachmentUri != null && text.isBlank()) "مرفق صورة" else "")
                repo.saveDraft(conversationId, "")
                repo.updateStats(questionDelta = 1)
                _state.update { it.copy(typing = false, presenceConnecting = true, busy = true, streamingReply = null) }
                delay(3_000L)
                // Show the requested green "متصل" state briefly before the typing indicator.
                _state.update { it.copy(presenceConnecting = false, typing = false) }
                delay(650L)
                _state.update { it.copy(typing = true) }
                val reply = try {
                    withTimeoutOrNull(60_000) { buildReply(conversationId, text, attachmentUri) } ?: "تأخر إنشاء الرد. أعد المحاولة أو تحقق من جاهزية النموذج المحلي."
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: LinkageError) {
                    val detail = error.message?.take(400) ?: error.javaClass.simpleName
                    _state.update { it.copy(localModelError = "مكتبة تشغيل Qwen غير متوافقة أو لم تُحمّل: $detail") }
                    "تعذر تشغيل محرك Qwen على هذا الإصدار من التطبيق. افتح الإعدادات ثم قسم Qwen وانسخ رسالة الخطأ."
                } catch (error: Exception) {
                    "تعذر إكمال الطلب: ${error.message ?: "خطأ غير معروف"}"
                }
                _state.update { it.copy(typing = false, presenceConnecting = false, streamingReply = null, busy = false) }
                repo.addMessage(conversationId, "bot", reply)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                notify("تعذر إرسال الرسالة: ${error.message ?: "خطأ غير معروف"}")
            } finally {
                generationInProgress = false
                activeGenerationConversationId = null
                _state.update { it.copy(typing = false, presenceConnecting = false, busy = false, streamingReply = null) }
            }
        }
        return true
    }

    fun stopGeneration() {
        val conversationId = activeGenerationConversationId ?: selectedId.value
        val partial = _state.value.streamingReply.orEmpty()
        generationJob?.cancel()
        if (partial.isNotBlank()) viewModelScope.launch { repo.addMessage(conversationId, "bot", partial) }
        _state.update { it.copy(typing = false, presenceConnecting = false, busy = false, streamingReply = null) }
        notify("تم إيقاف إنشاء الرد")
    }

    private suspend fun buildReply(conversationId: String, input: String, imageUri: Uri?): String {
        val norm = repo.normalize(input)
        pendingCorrection?.let { pending ->
            if (pending.startsWith("GAME:")) {
                val expected = pending.removePrefix("GAME:")
                pendingCorrection = null
                return if (repo.normalize(expected) == norm) "🎉 إجابة صحيحة! أحسنت."
                else "❌ ليست الإجابة المطلوبة. الإجابة الصحيحة: $expected"
            }
            if (pending.isNotBlank()) {
                val learningScope = _state.value.conversations.firstOrNull { it.id == conversationId }?.projectId.orEmpty()
                repo.importText("سؤال: $pending\nجواب: $input", "تصحيح يدوي", learningScope)
                knowledge = repo.allKnowledge()
                rebuildKnowledgeIndex()
                pendingCorrection = null
                return "✅ تم حفظ الإجابة الجديدة في الذاكرة."
            }
        }

        // Fast local intents must not wait for the first-run import of the 22.9k+ knowledge records.
        when {
            norm in listOf("هلو", "هلا", "مرحبا", "اهلا", "اهلين", "السلام عليكم", "سلام") ->
                return if (norm == "السلام عليكم" || norm == "سلام") "وعليكم السلام ورحمة الله وبركاته! كيف أساعدك؟"
                else listOf("هلا بيك! شلون أگدر أساعدك؟", "أهلاً! أنا سيدرا، تفضل اسألني.", "يا هلا! شنو حاب تعرف؟").random()
            norm.contains("نكت") || norm.contains("اضحكني") ->
                return listOf("لماذا ذهب الكتاب إلى الطبيب؟ لأنه كان يعاني من مشكلة في الفصول! 📚", "مرة حاسوب دخل مطعم، طلب وجبة سريعة لأن عنده معالجة كثيرة.").random()
            norm.contains("لغز") -> return "ما الشيء الذي كلما أخذت منه كبر؟ 🤔"
            norm.contains("شعر") || norm.contains("قصيده") -> return "إذا غامرتَ في شرفٍ مرومِ\nفلا تقنعْ بما دونَ النجومِ"
            norm.contains("علمني") || norm.contains("احفظ") || norm.contains("سجل") -> {
                pendingCorrection = input
                return "اكتب الإجابة في رسالتك التالية، وسأحفظ السؤال والجواب في الذاكرة."
            }
        }

        if (imageUri != null) {
            return "وصلتني الصورة، لكن نموذج Qwen المحلي النصي الحالي لا يحلل الصور. يمكنك إرسال وصف الصورة نصياً."
        }

        // Don't hold the chat hostage while the initial bundled knowledge base is imported.
        val knowledgeLoaded = knowledgeReady.isCompleted || withTimeoutOrNull(20_000) { knowledgeReady.await(); true } == true
        if (knowledgeLoaded) {
            if (knowledge.isEmpty()) {
                knowledge = withContext(Dispatchers.IO) { repo.allKnowledge() }
                rebuildKnowledgeIndex()
            }
            val projectScope = _state.value.conversations.firstOrNull { it.id == conversationId }?.projectId.orEmpty()
            bestMatch(input, projectScope)?.let { return it.answer }
        }

        // Automatic free web search runs only after a local knowledge miss.
        val currentSettings = repo.settings.first()
        val modeInstruction = assistantModeInstruction(currentSettings.assistantMode)
        if (currentSettings.webSearchEnabled) {
            try {
                // Count automatic lookups without storing the user's query in the activity log.
                runCatching { repo.incrementWebSearchCount() }
                logActivity("بحث ويب تلقائي")
                // A blank custom URL means automatic public-instance discovery; users do not need to configure a server.
                val results = freeWebSearch.search(currentSettings.searxngBaseUrl, input)
                if (results.isNotEmpty()) {
                    val sourceText = results.mapIndexed { index, result ->
                        "${index + 1}. ${result.title}\n${result.content.ifBlank { "لا يوجد مقتطف متاح." }}\nالمصدر: ${result.url}"
                    }.joinToString("\n\n")
                    if (currentSettings.localQwenEnabled && localQwen.isModelReady()) {
                        return generateWithLocalQwen(conversationId, "$modeInstruction\n\nأجب بالعربية اعتماداً حصراً على نتائج البحث التالية. إذا لم تكفِ المعلومات فصرّح بذلك، ولا تخترع حقائق. أدرج روابط المصادر كما هي.\n\nالسؤال: $input\n\nنتائج البحث:\n$sourceText")
                    }
                    return "وجدت هذه النتائج على الإنترنت، لكن لا يتوفر نموذج صياغة مفعّل. هذه مقتطفات المصادر كما وردت من محرك البحث:\n\n$sourceText"
                }
                if (currentSettings.localQwenEnabled && localQwen.isModelReady()) {
                    return generateWithLocalQwen(conversationId, input)
                }
                return "لم تُرجع مصادر البحث نتائج لهذا السؤال. جرّب صياغة أخرى لاحقاً."
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (currentSettings.localQwenEnabled && localQwen.isModelReady()) {
                    return generateWithLocalQwen(conversationId, "$modeInstruction\n\n$input")
                }
                return "تعذر الوصول إلى مصادر البحث المجانية حالياً. لم أستخدم معلومات غير متحقق منها. تحقق من اتصال الإنترنت وحاول مرة أخرى لاحقاً."
            }
        }

        // Qwen remains optional and disabled by default.
        if (currentSettings.localQwenEnabled && localQwen.isModelReady()) {
            return try { generateWithLocalQwen(conversationId, "$modeInstruction\n\n$input") }
            catch (error: Exception) {
                val detail = error.message?.take(500) ?: error.javaClass.simpleName
                _state.update { state -> state.copy(localModelError = "تعذر تشغيل محرك Qwen المحلي: $detail") }
                "تعذر تشغيل Qwen المحلي: $detail"
            }
        }
        if (!knowledgeLoaded) return "ما زالت قاعدة المعرفة تُجهّز لأول تشغيل. لم أتمكن من إنهاء تجهيزها خلال المهلة؛ أعد إرسال السؤال بعد قليل."
        return "لم أجد إجابة مطابقة في قاعدة المعرفة المحلية. يمكنك إضافة السؤال والجواب إلى الذاكرة ليصبح متاحاً لاحقاً. نموذج Qwen اختياري فقط، ولا يلزم لتشغيل المحادثة."
    }

    private suspend fun generateWithLocalQwen(conversationId: String, prompt: String): String {
        val historyRows = repo.messagesForConversation(conversationId).takeLast(9)
        val history = historyRows.dropLast(if (historyRows.lastOrNull()?.sender == "user") 1 else 0)
            .takeLast(8).map(::toChatMessage)
        return localQwen.generate(prompt, history).also {
            _state.update { state -> state.copy(localModelError = null) }
        }
    }

    fun regenerateLastReply() {
        if (generationInProgress || _state.value.busy || _state.value.typing || _state.value.streamingReply != null) return
        generationInProgress = true
        val conversationId = selectedId.value
        activeGenerationConversationId = conversationId
        _state.update { it.copy(typing = true, busy = true, streamingReply = null) }
        generationJob = viewModelScope.launch {
            try {
                val items = repo.messagesForConversation(conversationId)
                val lastUser = items.lastOrNull { it.sender == "user" }
                if (lastUser == null) {
                    notify("لا توجد رسالة مستخدم لإعادة الرد عليها")
                    return@launch
                }
                // Keep prior assistant answers as alternatives; the new generation is appended.
                val started = System.currentTimeMillis()
                val reply = try {
                    withTimeoutOrNull(60_000) { buildReply(conversationId, lastUser.text, lastUser.attachmentUri?.let(Uri::parse)) } ?: "تأخر إنشاء الرد. أعد المحاولة أو تحقق من جاهزية النموذج المحلي."
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: LinkageError) {
                    val detail = error.message?.take(400) ?: error.javaClass.simpleName
                    _state.update { it.copy(localModelError = "مكتبة تشغيل Qwen غير متوافقة أو لم تُحمّل: $detail") }
                    "تعذر تشغيل محرك Qwen على هذا الإصدار من التطبيق. افتح الإعدادات ثم قسم Qwen وانسخ رسالة الخطأ."
                } catch (error: Exception) {
                    "تعذر إعادة إنشاء الرد: ${error.message ?: "خطأ غير معروف"}"
                }
                val remaining = 3_000L - (System.currentTimeMillis() - started)
                if (remaining > 0) delay(remaining)
                _state.update { it.copy(typing = false, streamingReply = null, busy = false) }
                repo.addMessage(conversationId, "bot", "نسخة بديلة\n\n$reply")
                notify("تم إنشاء نسخة بديلة مع الاحتفاظ بالرد السابق")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                notify("تعذرت إعادة إنشاء الرد: ${error.message ?: "خطأ غير معروف"}")
            } finally {
                generationInProgress = false
                activeGenerationConversationId = null
                _state.update { it.copy(typing = false, presenceConnecting = false, busy = false, streamingReply = null) }
            }
        }
    }

    private suspend fun rebuildKnowledgeIndex() {
        val items = knowledge
        val indexes = withContext(Dispatchers.Default) {
            val exact = items.groupBy { repo.normalize(it.question) }
            val tokensById = items.associate { item -> item.id to repo.normalize(item.question).split(' ').filter { it.length > 1 }.toSet() }
            val mutable = HashMap<String, MutableList<KnowledgeEntity>>()
            items.forEach { item -> tokensById[item.id].orEmpty().forEach { token -> mutable.getOrPut(token) { mutableListOf() }.add(item) } }
            Triple(exact, mutable.mapValues { it.value.toList() }, tokensById)
        }
        exactKnowledge = indexes.first
        tokenKnowledge = indexes.second
        questionTokens = indexes.third
    }

    private fun bestMatch(input: String, projectId: String): KnowledgeEntity? {
        val query = repo.normalize(input)
        fun visible(item: KnowledgeEntity): Boolean = item.projectId.isBlank() || (projectId.isNotBlank() && item.projectId == projectId)
        fun scopeRank(item: KnowledgeEntity): Int = if (projectId.isNotBlank() && item.projectId == projectId) 0 else 1
        exactKnowledge[query].orEmpty().filter(::visible).minByOrNull(::scopeRank)?.let { return it }
        val words = query.split(' ').filter { it.length > 1 }.toSet()
        if (words.isEmpty()) return null
        val candidates = linkedSetOf<KnowledgeEntity>()
        words.forEach { token -> tokenKnowledge[token]?.let(candidates::addAll) }
        return candidates.asSequence().filter(::visible).mapNotNull { item ->
            val itemWords = questionTokens[item.id].orEmpty()
            val overlap = words.intersect(itemWords).size
            val union = words.size + itemWords.size - overlap
            val score = overlap.toFloat() / union.coerceAtLeast(1)
            if (overlap >= minOf(2, words.size) && score >= .38f) item to score else null
        }.maxWithOrNull(compareBy<Pair<KnowledgeEntity, Float>> { it.second }.thenBy { -scopeRank(it.first) })?.first
    }

    fun like(message: ChatMessage) {
        viewModelScope.launch {
            val next = if (message.feedback == 1) 0 else 1
            repo.feedback(message.id, next)
            repo.updateStats(likeDelta = if (next == 1) 1 else -1)
            notify(if (next == 1) "تم تسجيل إعجابك" else "تم إلغاء الإعجاب")
        }
    }
    fun dislike(message: ChatMessage) {
        viewModelScope.launch {
            val next = if (message.feedback == -1) 0 else -1
            repo.feedback(message.id, next)
            repo.updateStats(dislikeDelta = if (next == -1) 1 else -1)
            pendingCorrection = if (next == -1) state.value.messages.lastOrNull { it.sender == "user" }?.text else null
            notify(if (next == -1) "يمكنك إرسال الإجابة الصحيحة لتحديث الذاكرة" else "تم إلغاء التقييم السلبي")
        }
    }
    fun pin(message: ChatMessage) { viewModelScope.launch { repo.pinMessage(message.id, !message.pinned); notify(if (message.pinned) "تم إلغاء التثبيت" else "تم تثبيت الرسالة") } }
    fun deleteMessage(message: ChatMessage) { viewModelScope.launch { repo.deleteMessage(message.id); notify("تم حذف الرسالة") } }
    fun editAndRemoveFollowing(message: ChatMessage) { viewModelScope.launch { repo.deleteMessagesFrom(message.conversationId, message.id); notify("تم تحميل الرسالة للتعديل") } }
    fun clearChat() {
        viewModelScope.launch {
            generationJob?.cancelAndJoin()
            generationInProgress = false
            activeGenerationConversationId = null
            repo.clearMessages(selectedId.value)
            _state.update { it.copy(typing = false, presenceConnecting = false, busy = false, streamingReply = null) }
            notify("تم مسح المحادثة الحالية")
        }
    }

    fun readDocumentForChat(uri: Uri, name: String, onReady: (String) -> Unit) {
        viewModelScope.launch {
            runCatching { repo.readDocumentText(uri, name) }
                .onSuccess { text ->
                    if (text.isBlank()) notify("لم يتم العثور على نص داخل الملف")
                    else onReady("\n\n[محتوى الملف: $name]\n${text.take(18000)}\n[نهاية الملف]")
                }
                .onFailure { notify("تعذرت قراءة الملف: ${it.message}") }
        }
    }

    fun importUri(uri: Uri, name: String) {
        viewModelScope.launch {
            val projectScope = _state.value.conversations.firstOrNull { it.id == selectedId.value }?.projectId.orEmpty()
            runCatching { repo.importUri(uri, name, projectScope) }.onSuccess { count ->
                knowledge = repo.allKnowledge(); rebuildKnowledgeIndex(); refreshWorkspaceSnapshot()
                val scopeLabel = if (projectScope.isBlank()) "الذاكرة العامة" else "ذاكرة المشروع الحالي"
                logActivity("استيراد معرفة", "$name · $scopeLabel · $count سجل")
                notify(if (count > 0) "تمت إضافة $count زوج سؤال/جواب إلى $scopeLabel" else "لم يتم العثور على صيغة سؤال/جواب معروفة")
            }.onFailure { notify("تعذرت قراءة الملف: ${it.message ?: "خطأ غير معروف"}") }
        }
    }
    fun clearKnowledge() { viewModelScope.launch { repo.clearKnowledge(); knowledge = emptyList(); rebuildKnowledgeIndex(); refreshWorkspaceSnapshot(); notify("تم مسح الذاكرة المحلية") } }
    fun deleteKnowledgeEntry(id: Long) {
        if (id <= 0L) return
        viewModelScope.launch {
            repo.deleteKnowledge(id)
            logActivity("حذف سجل ذاكرة", "رقم السجل $id")
            knowledge = repo.allKnowledge()
            rebuildKnowledgeIndex()
            refreshWorkspaceSnapshot()
            notify("تم حذف السجل من الذاكرة")
        }
    }

    fun addKnowledgeEntry(question: String, answer: String) {
        val cleanQuestion = question.trim().take(2_000)
        val cleanAnswer = answer.trim().take(12_000)
        if (cleanQuestion.length < 2 || cleanAnswer.length < 2) {
            notify("السؤال والإجابة مطلوبان، ويجب أن يحتوي كل منهما على حرفين على الأقل.")
            return
        }
        viewModelScope.launch {
            val projectScope = _state.value.conversations
                .firstOrNull { it.id == selectedId.value }?.projectId.orEmpty()
            runCatching { repo.addKnowledge(cleanQuestion, cleanAnswer, projectScope) }
                .onSuccess {
                    knowledge = repo.allKnowledge()
                    rebuildKnowledgeIndex()
                    refreshWorkspaceSnapshot()
                    val scopeLabel = if (projectScope.isBlank()) "الذاكرة العامة" else "ذاكرة المشروع الحالي"
                    logActivity("إضافة سؤال يدوي", "$cleanQuestion · $scopeLabel")
                    notify("تمت إضافة السؤال والإجابة إلى $scopeLabel")
                }
                .onFailure { error ->
                    val message = error.message.orEmpty()
                    notify(if (message.contains("UNIQUE", true) || message.contains("unique", true)) "يوجد سؤال مطابق بالفعل في نطاق الذاكرة نفسه." else "تعذرت إضافة السؤال: ${message.ifBlank { "خطأ غير معروف" }}")
                }
        }
    }

    fun updateKnowledgeEntry(id: Long, question: String, answer: String) {
        val cleanQuestion = question.trim().take(2_000)
        val cleanAnswer = answer.trim().take(12_000)
        if (id <= 0L || cleanQuestion.length < 2 || cleanAnswer.length < 2) {
            notify("السؤال والإجابة مطلوبان، ويجب أن يحتوي كل منهما على حرفين على الأقل.")
            return
        }
        viewModelScope.launch {
            runCatching { repo.updateKnowledge(id, cleanQuestion, cleanAnswer) }
                .onSuccess {
                    knowledge = repo.allKnowledge()
                    rebuildKnowledgeIndex()
                    refreshWorkspaceSnapshot()
                    logActivity("تعديل ذاكرة", cleanQuestion)
                    notify("تم تحديث سجل الذاكرة")
                }
                .onFailure { notify("تعذر تحديث السجل: ${it.message ?: "قد يوجد سؤال مطابق في النطاق نفسه."}") }
        }
    }


    fun updateSettings(transform: (UserSettings) -> UserSettings) { viewModelScope.launch { repo.updateSettings(transform) } }
    fun chooseTheme(theme: String) = updateSettings { it.copy(theme = theme) }
    fun setFont(font: String) = updateSettings { it.copy(font = font) }
    fun setWebSearchEnabled(enabled: Boolean) = updateSettings { it.copy(webSearchEnabled = enabled) }
    fun setSearxngBaseUrl(url: String) = updateSettings { it.copy(searxngBaseUrl = url.take(300)) }
    fun setLocalQwenEnabled(enabled: Boolean) = updateSettings { it.copy(localQwenEnabled = enabled) }
    fun setFontSize(size: Int) = updateSettings { it.copy(fontSize = size.coerceIn(12, 24)) }
    fun setLineHeight(value: Float) = updateSettings { it.copy(lineHeight = value.coerceIn(1.2f, 2f)) }
    fun setBubble(radius: Int) = updateSettings { it.copy(bubbleRadius = radius.coerceIn(8, 32)) }
    fun setMessageStyle(style: String) = updateSettings { it.copy(messageStyle = style, userMessageStyle = style, assistantMessageStyle = style) }
    fun setUserMessageStyle(style: String) = updateSettings { it.copy(userMessageStyle = style) }
    fun setAssistantMessageStyle(style: String) = updateSettings { it.copy(assistantMessageStyle = style) }
    fun setUserBubbleTint(tint: String) = updateSettings { it.copy(userBubbleTint = tint) }
    fun setAssistantBubbleTint(tint: String) = updateSettings { it.copy(assistantBubbleTint = tint) }
    fun setWeather(weather: String) = updateSettings { it.copy(weather = weather) }
    fun setAccent(accent: String) = updateSettings { it.copy(accent = accent, customAccentHex = "") }
    fun setDensity(value: String) = updateSettings { it.copy(density = value) }
    fun setStreamSpeed(value: Float) = updateSettings { it.copy(streamSpeed = value) }
    fun setVoiceSpeed(value: Float) = updateSettings { it.copy(voiceSpeed = value) }
    fun setReduceMotion(value: Boolean) = updateSettings { it.copy(reduceMotion = value) }
    fun setWallpaper(value: String) = updateSettings { it.copy(wallpaper = value) }
    fun reverseMessages() = updateSettings { it.copy(reverseMessages = !it.reverseMessages) }
    fun setProfileImage(uri: String) = updateSettings { it.copy(profileImageUri = uri.take(2048)) }
    fun clearProfileImage() = updateSettings { it.copy(profileImageUri = "") }
    fun setChatWallpaper(uri: String) = updateSettings { it.copy(chatWallpaperUri = uri.take(2048)) }
    fun clearChatWallpaper() = updateSettings { it.copy(chatWallpaperUri = "") }

    fun setAssistantMode(mode: String) {
        val valid = setOf("general", "coding", "research", "teacher", "writer", "deep")
        if (mode !in valid) return
        updateSettings { it.copy(assistantMode = mode) }
        notify("تم تغيير وضع سيدرا")
    }

    fun setCustomAccent(hex: String) {
        val normalized = hex.trim().removePrefix("#").uppercase()
        if (normalized.matches(Regex("[0-9A-F]{6}"))) {
            updateSettings { it.copy(customAccentHex = "#$normalized") }
            notify("تم حفظ اللون المخصص")
        } else {
            notify("أدخل لون HEX صحيحاً مثل #B06BFF")
        }
    }

    fun setInterfaceStyle(style: String) {
        if (style !in setOf("glass", "flat", "classic")) return
        updateSettings { it.copy(interfaceStyle = style) }
    }

    fun setAutoReadReplies(enabled: Boolean) = updateSettings { it.copy(autoReadReplies = enabled) }
    fun setSpeechLanguage(language: String) {
        if (language !in setOf("ar-IQ", "ar-SA", "en-US")) return
        updateSettings { it.copy(speechLanguage = language) }
    }

    fun setTaskRemindersEnabled(enabled: Boolean) {
        viewModelScope.launch {
            repo.updateSettings { it.copy(taskRemindersEnabled = enabled) }
            val tasks = repo.workspace.first().tasks
            if (!enabled) {
                tasks.forEach { WorkspaceReminderScheduler.cancel(getApplication(), it.id) }
            } else {
                tasks.filter { !it.completed && (it.dueAt ?: 0L) > System.currentTimeMillis() }
                    .forEach { WorkspaceReminderScheduler.schedule(getApplication(), it) }
            }
            notify(if (enabled) "تم تفعيل تذكيرات المهام" else "تم إيقاف تذكيرات المهام")
        }
    }

    fun savePromptTemplate(title: String, prompt: String, category: String = "مخصص") {
        if (title.isBlank() || prompt.isBlank()) { notify("اكتب عنوان القالب ونص الأمر"); return }
        viewModelScope.launch {
            repo.savePrompt(PromptTemplate(title = title.trim().take(100), prompt = prompt.trim().take(12_000), category = category.take(40)))
            logActivity("حفظ قالب", title.trim())
            notify("تم حفظ قالب الأمر")
        }
    }

    fun deletePromptTemplate(id: String) { viewModelScope.launch { repo.deletePrompt(id); notify("تم حذف القالب") } }

    fun saveWorkspaceTask(title: String, details: String = "", dueAt: Long? = null) {
        if (title.isBlank()) { notify("عنوان المهمة مطلوب"); return }
        viewModelScope.launch {
            val task = WorkspaceTask(title = title.trim().take(180), details = details.trim().take(2_000), dueAt = dueAt)
            repo.saveTask(task)
            logActivity("إضافة مهمة", task.title)
            val remindersEnabled = repo.settings.first().taskRemindersEnabled
            val scheduled = dueAt == null || (remindersEnabled && WorkspaceReminderScheduler.schedule(getApplication(), task))
            notify(
                when {
                    dueAt != null && !remindersEnabled -> "تم حفظ المهمة، لكن تذكيرات المهام متوقفة من الإعدادات."
                    dueAt != null && !scheduled -> "تم حفظ المهمة. تحقق من إذن الإشعارات وأن الموعد في المستقبل."
                    else -> "تمت إضافة المهمة${if (dueAt != null) " مع تذكير محلي" else ""}"
                }
            )
        }
    }

    fun toggleWorkspaceTask(task: WorkspaceTask) {
        viewModelScope.launch {
            val updated = task.copy(completed = !task.completed)
            repo.saveTask(updated)
            if (updated.completed || !_state.value.settings.taskRemindersEnabled) WorkspaceReminderScheduler.cancel(getApplication(), task.id)
            else if (updated.dueAt != null) WorkspaceReminderScheduler.schedule(getApplication(), updated)
        }
    }

    fun deleteWorkspaceTask(id: String) {
        viewModelScope.launch {
            WorkspaceReminderScheduler.cancel(getApplication(), id)
            repo.deleteTask(id)
            notify("تم حذف المهمة")
        }
    }

    fun saveWorkspaceNote(title: String, body: String, existingId: String? = null) {
        if (title.isBlank() || body.isBlank()) { notify("عنوان الملاحظة ومحتواها مطلوبان"); return }
        viewModelScope.launch {
            repo.saveNote(WorkspaceNote(id = existingId ?: UUID.randomUUID().toString(), title = title.trim().take(180), body = body.trim().take(20_000)))
            logActivity(if (existingId == null) "إضافة ملاحظة" else "تعديل ملاحظة", title.trim())
            notify("تم حفظ الملاحظة")
        }
    }

    fun deleteWorkspaceNote(id: String) { viewModelScope.launch { repo.deleteNote(id); notify("تم حذف الملاحظة") } }

    fun saveCodeSnippet(title: String, language: String, code: String) {
        if (title.isBlank() || code.isBlank()) { notify("عنوان المقتطف والكود مطلوبان"); return }
        viewModelScope.launch {
            repo.saveSnippet(WorkspaceSnippet(title = title.trim().take(180), language = language.trim().take(32).ifBlank { "text" }, code = code.take(30_000)))
            logActivity("حفظ مقتطف برمجي", title.trim())
            notify("تم حفظ المقتطف البرمجي")
        }
    }

    fun deleteCodeSnippet(id: String) { viewModelScope.launch { repo.deleteSnippet(id); notify("تم حذف المقتطف") } }

    fun branchFromMessage(message: ChatMessage) {
        viewModelScope.launch {
            runCatching { repo.cloneConversationThrough(message.conversationId, message.id) }
                .onSuccess { id -> selectConversation(id); logActivity("إنشاء فرع محادثة"); notify("تم إنشاء فرع مستقل من الرسالة") }
                .onFailure { notify("تعذر إنشاء الفرع: ${it.message ?: "خطأ غير معروف"}") }
        }
    }

    fun searchEverywhere(query: String) {
        val clean = query.trim().take(180)
        globalSearchJob?.cancel()
        globalSearchSequence += 1L
        val searchSequence = globalSearchSequence
        if (clean.isBlank()) { _state.update { it.copy(searchResults = emptyList()) }; return }
        globalSearchJob = viewModelScope.launch(Dispatchers.IO) {
            delay(220)
            val rows = repo.allMessages()
            val matchingConversationIds = _state.value.conversations
                .filter { it.title.contains(clean, ignoreCase = true) }.mapTo(HashSet()) { it.id }
            val results = rows.asSequence()
                .filter { it.text.contains(clean, ignoreCase = true) || it.conversationId in matchingConversationIds }
                .sortedByDescending { it.timestamp }
                .take(200)
                .map(::toChatMessage).toList()
            if (searchSequence == globalSearchSequence) _state.update { it.copy(searchResults = results) }
        }
    }

    fun clearGlobalSearch() {
        globalSearchSequence += 1L
        globalSearchJob?.cancel()
        globalSearchJob = null
        _state.update { it.copy(searchResults = emptyList()) }
    }

    fun searchKnowledgeEntries(query: String) {
        memorySearchJob?.cancel()
        memorySearchSequence += 1L
        val sequence = memorySearchSequence
        val clean = query.trim().take(160)
        memorySearchQuery = clean
        memorySearchJob = viewModelScope.launch(Dispatchers.IO) {
            delay(160)
            val projectId = _state.value.conversations.firstOrNull { it.id == _state.value.selectedConversationId }?.projectId
            val results = runCatching { repo.searchKnowledge(projectId, clean) }.getOrDefault(emptyList())
            if (sequence == memorySearchSequence) {
                _state.update { current -> current.copy(knowledgePreview = results.map { KnowledgePair(it.id, it.question, it.answer, it.source, it.projectId) }) }
            }
        }
    }

    fun searchWebNow(query: String) {
        val clean = query.trim().take(500)
        if (clean.isBlank()) { notify("اكتب عبارة البحث أولاً"); return }
        viewModelScope.launch {
            val settings = repo.settings.first()
            if (!settings.webSearchEnabled) {
                _state.update { it.copy(webSearchResults = emptyList(), webSearchError = "البحث عبر الإنترنت متوقف من الإعدادات.", webSearchBusy = false) }
                return@launch
            }
            _state.update { it.copy(webSearchBusy = true, webSearchError = null, webSearchResults = emptyList()) }
            runCatching { repo.incrementWebSearchCount() }
            logActivity("بحث ويب")
            runCatching { withTimeoutOrNull(35_000) { freeWebSearch.search(settings.searxngBaseUrl, clean) } ?: error("انتهت مهلة البحث.") }
                .onSuccess { results ->
                    _state.update { it.copy(webSearchBusy = false, webSearchResults = results, webSearchError = if (results.isEmpty()) "لم تُرجع المصادر نتائج." else null) }
                }
                .onFailure { error ->
                    _state.update { it.copy(webSearchBusy = false, webSearchError = error.message?.take(240) ?: "تعذر إجراء البحث حالياً.") }
                }
        }
    }

    fun refreshWorkspaceSnapshot() {
        viewModelScope.launch(Dispatchers.IO) {
            val messages = repo.allMessages()
            val conversations = repo.allConversations()
            val activeProjectId = _state.value.conversations.firstOrNull { it.id == _state.value.selectedConversationId }?.projectId
            val knowledgeRows = repo.searchKnowledge(activeProjectId, memorySearchQuery)
            val sources = repo.knowledgeSources(activeProjectId).sorted()
            _state.update { current ->
                current.copy(
                    savedMessages = messages.filter { it.pinned }.sortedByDescending { it.timestamp }.map(::toChatMessage),
                    allMessageCount = messages.size,
                    allConversationCount = conversations.size,
                    knowledgePreview = knowledgeRows.map { com.sidra.fox.data.KnowledgePair(it.id, it.question, it.answer, it.source, it.projectId) },
                    knowledgeSources = sources,
                    stats = current.stats.copy(filesCount = sources.size)
                )
            }
        }
    }

    private fun assistantModeInstruction(mode: String): String = when (mode) {
        "coding" -> "أنت مساعد برمجي خبير. حلل المتطلبات، اكتب حلولاً صحيحة قابلة للصيانة، اذكر الافتراضات، وقدم كوداً كاملاً مع معالجة الأخطاء. لا تخترع واجهات أو مكتبات."
        "research" -> "أنت باحث دقيق. افصل الحقائق عن الاستنتاجات، تحقق من المصادر المتاحة، اعرض نقاط عدم اليقين، ولا تختلق مراجع."
        "teacher" -> "أنت معلم واضح. اشرح بالتدرج، عرّف المصطلحات، ثم قدم مثالاً عملياً وسؤال تحقق قصيراً عند الحاجة."
        "writer" -> "أنت محرر وكاتب. حافظ على مقصد المستخدم، ونظم النص، واضبط النبرة وفق المطلوب دون إضافة حقائق غير معطاة."
        "deep" -> "استخدم تحليلاً منظماً متعدد المراحل داخلياً، وافحص البدائل والحالات الحدية، ثم قدم نتيجة موجزة مدعومة بالأسباب والقيود. لا تعرض ادعاءً غير موثوق."
        else -> "أنت سيدرا، مساعد عربي دقيق ومفيد. أجب مباشرة واطلب التوضيح فقط عندما يكون ضرورياً."
    }

    fun downloadLocalQwen() {
        if (_state.value.localModelDownloading || localQwen.isModelReady()) return
        viewModelScope.launch {
            _state.update { it.copy(localModelDownloading = true, localModelProgress = 0f, localModelError = null) }
            try {
                localQwen.download { progress -> _state.update { it.copy(localModelProgress = progress) } }
                _state.update { it.copy(localModelReady = true, localModelPartialBytes = 0L, localModelProgress = 1f, localModelError = null) }
                notify("اكتمل تنزيل Qwen2.5 المحلي. أصبح جاهزاً للعمل دون إنترنت.")
            } catch (error: Exception) {
                val detail = error.message?.take(500) ?: error.javaClass.simpleName
                _state.update { it.copy(localModelError = detail) }
                notify("تعذر تنزيل Qwen2.5: $detail")
            } finally {
                _state.update {
                    it.copy(localModelDownloading = false, localModelPartialBytes = localQwen.partialModelBytes())
                }
            }
        }
    }

    fun deleteLocalQwen() {
        viewModelScope.launch {
            runCatching {
                check(localQwen.deleteModel()) { "تعذر حذف ملف النموذج أو التنزيل الجزئي من مساحة التطبيق." }
            }
                .onSuccess {
                    _state.update { it.copy(localModelReady = false, localModelPartialBytes = 0L, localModelProgress = 0f, localModelError = null) }
                    notify("تم حذف نموذج Qwen2.5 وملف التنزيل الجزئي")
                }
                .onFailure { notify("تعذر حذف النموذج: ${it.message}") }
        }
    }

    fun translate(text: String) {
        viewModelScope.launch {
            _state.update { it.copy(busy = true) }
            val translated = runCatching { kotlinx.coroutines.withTimeout(15_000) { com.sidra.fox.data.TranslationClient.service.translate(text).responseData?.translatedText } }
                .getOrNull() ?: "تعذر الاتصال بخدمة الترجمة."
            repo.addMessage(selectedId.value, "bot", "🌐 EN: $translated")
            _state.update { it.copy(busy = false) }
        }
    }

    fun startGame(type: String) {
        viewModelScope.launch {
            knowledgeReady.await()
            if (knowledge.isEmpty()) { knowledge = repo.allKnowledge(); rebuildKnowledgeIndex() }
            val item = knowledge.randomOrNull()
            if (item == null) repo.addMessage(selectedId.value, "bot", "أضف أسئلة إلى الذاكرة أولاً.")
            else {
                pendingCorrection = "GAME:${item.answer}"
                val prompt = if (type == "challenge") "⚡ تحدي الأسئلة!\n${item.question}" else "🎮 لعبة الأسئلة!\n\n${item.question}\n\nاكتب إجابتك."
                repo.addMessage(selectedId.value, "bot", prompt)
            }
        }
    }

    suspend fun exportBackup(): String = repo.exportBackup()
    fun importBackup(json: String) {
        viewModelScope.launch {
            runCatching { repo.importBackup(json); knowledge = repo.allKnowledge(); rebuildKnowledgeIndex() }
                .onSuccess { notify("تم استيراد النسخة الاحتياطية") }
                .onFailure { notify("ملف النسخة الاحتياطية غير صالح: ${it.message ?: ""}") }
        }
    }
}
