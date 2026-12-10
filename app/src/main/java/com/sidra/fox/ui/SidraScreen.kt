package com.sidra.fox.ui

import android.app.Activity
import android.net.Uri
import android.content.Intent
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.sidra.fox.data.ChatMessage
import com.sidra.fox.data.Conversation
import com.sidra.fox.data.ConversationPdfExporter
import com.sidra.fox.data.SidraProject
import com.sidra.fox.data.SidraState
import com.sidra.fox.data.UserSettings
import com.sidra.fox.data.PromptTemplate
import com.sidra.fox.data.WorkspaceTask
import com.sidra.fox.data.WorkspaceNote
import com.sidra.fox.data.WorkspaceSnippet
import com.sidra.fox.ui.theme.SidraPalette
import com.sidra.fox.ui.theme.palettes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Calendar
import java.util.Locale
import kotlin.math.roundToInt

private val themes = listOf(
    "night" to "ليلي", "day" to "نهاري", "midnight" to "منتصف الليل", "forest" to "الغابة",
    "sunset" to "الغروب", "ocean" to "المحيط", "mono" to "أحادي", "sakura" to "ساكورا",
    "cyberpunk" to "سايبربانك", "coffee" to "القهوة", "blackgold" to "أسود وذهبي",
    "silver" to "فضي", "cyberpurple" to "بنفسجي سايبري", "emerald" to "زمردي"
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SidraApp(vm: SidraViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()
    val currentConversationTitle = state.conversations.firstOrNull { it.id == state.selectedConversationId }?.title ?: "Sidra Fox"
    val systemDarkTheme = isSystemInDarkTheme()
    val effectiveTheme = if (state.settings.theme == "system") if (systemDarkTheme) "night" else "day" else state.settings.theme
    val rawPalette = palettes[effectiveTheme] ?: palettes.getValue("night")
    val basePalette = when (state.settings.interfaceStyle) {
        "flat" -> rawPalette.copy(panel = rawPalette.background, surface = rawPalette.background, surface2 = rawPalette.panel)
        "classic" -> rawPalette.copy(panel = rawPalette.surface2, surface = rawPalette.surface, surface2 = rawPalette.panel)
        else -> rawPalette.copy(panel = rawPalette.panel.copy(alpha = .96f), surface = rawPalette.surface.copy(alpha = .98f))
    }
    val accentColor = when (state.settings.accent) {
        "violet" -> Color(0xFFB06BFF)
        "pink" -> Color(0xFFFF6BB0)
        "blue" -> Color(0xFF4D7CFF)
        "green" -> Color(0xFF3FB87A)
        "gold" -> Color(0xFFD4A574)
        "cyan" -> Color(0xFF22D3EE)
        else -> basePalette.primary
    }
    val customAccent = remember(state.settings.customAccentHex) {
        runCatching { Color(android.graphics.Color.parseColor(state.settings.customAccentHex)) }.getOrNull()
    }
    val palette = basePalette.copy(primary = customAccent ?: accentColor)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    var input by remember { mutableStateOf("") }
    var selectedImage by remember { mutableStateOf<android.net.Uri?>(null) }
    var replyingTo by remember { mutableStateOf<ChatMessage?>(null) }
    var showSettings by remember { mutableStateOf(false) }
    var activeTab by rememberSaveable { mutableStateOf("chat") }
    var showSearch by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf("") }
    var toast by remember { mutableStateOf<String?>(null) }
    var showProjectDialog by remember { mutableStateOf(false) }
    var showRenameDialog by remember { mutableStateOf<Conversation?>(null) }
    var projectTitle by remember { mutableStateOf("") }
    var renameText by remember { mutableStateOf("") }
    var tts by remember { mutableStateOf<TextToSpeech?>(null) }
    var ttsReady by remember { mutableStateOf(false) }

    val documentPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let {
            runCatching { context.contentResolver.takePersistableUriPermission(it, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            val name = context.contentResolver.query(it, null, null, null, null)?.use { cursor ->
                val index = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (cursor.moveToFirst() && index >= 0) cursor.getString(index) else "import.txt"
            } ?: "import.txt"
            vm.importUri(it, name)
        }
    }
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let {
            runCatching { context.contentResolver.takePersistableUriPermission(it, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            selectedImage = it
        }
    }
    val profileImagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let {
            runCatching { context.contentResolver.takePersistableUriPermission(it, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            vm.setProfileImage(it.toString())
            toast = "تم تحديث الصورة الشخصية"
        }
    }
    val chatWallpaperPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let {
            runCatching { context.contentResolver.takePersistableUriPermission(it, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            vm.setChatWallpaper(it.toString())
            toast = "تم تعيين خلفية المحادثة"
        }
    }

    val chatDocumentPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { selected ->
            runCatching { context.contentResolver.takePersistableUriPermission(selected, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            val name = context.contentResolver.query(selected, null, null, null, null)?.use { cursor ->
                val index = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (cursor.moveToFirst() && index >= 0) cursor.getString(index) else "document.txt"
            } ?: "document.txt"
            vm.readDocumentForChat(selected, name) { extracted -> input = input + extracted; vm.saveDraft(state.selectedConversationId, input); toast = "تم إرفاق نص الملف بالرسالة" }
        }
    }
    val backupPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { selected ->
            scope.launch {
                val json = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(selected)?.bufferedReader()?.use { it.readText() }
                }
                if (!json.isNullOrBlank()) vm.importBackup(json) else toast = "تعذرت قراءة ملف النسخة الاحتياطية"
            }
        }
    }
    val exportPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri?.let { selected ->
            scope.launch {
                runCatching {
                    val json = vm.exportBackup()
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(selected)?.use { it.write(json.toByteArray(Charsets.UTF_8)) }
                            ?: error("تعذر إنشاء ملف النسخة الاحتياطية")
                    }
                }.onSuccess { toast = "تم حفظ النسخة الاحتياطية" }
                    .onFailure { toast = "تعذر التصدير: ${it.message}" }
            }
        }
    }
    val exportTextPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        uri?.let { selected ->
            val content = buildConversationText(currentConversationTitle, state.messages)
            scope.launch {
                runCatching {
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(selected)?.use { it.write(content.toByteArray(Charsets.UTF_8)) }
                            ?: error("تعذر إنشاء ملف النص")
                    }
                }.onSuccess { toast = "تم تصدير المحادثة TXT" }
                    .onFailure { toast = "تعذر تصدير TXT: ${it.message}" }
            }
        }
    }
    val exportPdfPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        uri?.let { selected ->
            scope.launch {
                runCatching {
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(selected)?.use { output ->
                            ConversationPdfExporter.write(currentConversationTitle, state.messages, output)
                        } ?: error("تعذر إنشاء ملف PDF")
                    }
                }.onSuccess { toast = "تم تصدير المحادثة PDF" }
                    .onFailure { toast = "تعذر تصدير PDF: ${it.message}" }
            }
        }
    }
    val speechPicker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val spoken = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
            if (!spoken.isNullOrBlank()) input = listOf(input, spoken).filter { it.isNotBlank() }.joinToString(" ")
        }
    }

    DisposableEffect(context) {
        val holder = arrayOfNulls<TextToSpeech>(1)
        val engine = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                holder[0]?.language = Locale("ar")
                ttsReady = true
            } else ttsReady = false
        }
        holder[0] = engine
        tts = engine
        onDispose { engine.stop(); engine.shutdown(); holder[0] = null; tts = null; ttsReady = false }
    }
    LaunchedEffect(state.settings.voiceSpeed) { tts?.setSpeechRate(state.settings.voiceSpeed) }
    LaunchedEffect(state.messages.lastOrNull()?.id, state.settings.autoReadReplies, ttsReady) {
        val latest = state.messages.lastOrNull()
        if (ttsReady && state.settings.autoReadReplies && latest != null && latest.sender != "user" && latest.text.isNotBlank()) {
            tts?.speak(latest.text, TextToSpeech.QUEUE_FLUSH, null, "sidra-auto-${latest.id}")
        }
    }
    LaunchedEffect(state.selectedConversationId) {
        search = ""
        showSearch = false
        vm.loadDraft(state.selectedConversationId) { input = it }
    }
    LaunchedEffect(activeTab) {
        if (activeTab == "library" || activeTab == "memory") vm.refreshWorkspaceSnapshot()
    }
    LaunchedEffect(state.toast) { if (state.toast != null) toast = state.toast }
    LaunchedEffect(toast) {
        if (toast != null) {
            kotlinx.coroutines.delay(2400)
            toast = null
            vm.clearToast()
        }
    }

    Box(Modifier.fillMaxSize().background(palette.background).windowInsetsPadding(WindowInsets.safeDrawing)) {
    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(drawerContainerColor = palette.panel, drawerContentColor = palette.text) {
                NavigationPanel(
                    state = state,
                    palette = palette,
                    onNewChat = { vm.newConversation(); scope.launch { drawerState.close() } },
                    onSelect = { vm.selectConversation(it); activeTab = "chat"; scope.launch { drawerState.close() } },
                    onCreateProject = { showProjectDialog = true },
                    onNewInProject = { vm.newConversation(it); scope.launch { drawerState.close() } },
                    onDeleteProject = vm::deleteProject,
                    onArchive = vm::archiveConversation,
                    onPin = vm::pinConversation,
                    onDelete = vm::deleteConversation,
                    onRename = { showRenameDialog = it; renameText = it.title },
                    onMove = vm::moveConversation,
                    onSettings = { showSettings = true; scope.launch { drawerState.close() } }
                )
            }
        }
    ) {
        Surface(Modifier.fillMaxSize(), color = palette.background) {
            Column(Modifier.fillMaxSize()) {
                TopBar(
                    title = when (activeTab) {
                        "library" -> "المكتبة والمشاريع"
                        "discover" -> "اكتشف أدوات سيدرا"
                        "memory" -> "الذاكرة الشخصية"
                        else -> currentConversationTitle
                    },
                    palette = palette,
                    lastMessageAt = state.messages.lastOrNull()?.timestamp,
                    typing = state.typing,
                    connecting = state.presenceConnecting,
                    profileImageUri = state.settings.profileImageUri,
                    onMenu = { scope.launch { drawerState.open() } },
                    onNewChat = { vm.newConversation(); activeTab = "chat" },
                    onSearch = { if (activeTab == "chat") showSearch = !showSearch else activeTab = "library" },
                    onSettings = { showSettings = true }
                )
                if (activeTab == "chat") {
                    AnimatedVisibility(showSearch) {
                        Row(
                            Modifier.fillMaxWidth().background(palette.panel).padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            BasicTextField(
                                value = search,
                                onValueChange = { search = it; vm.setSearch(it) },
                                modifier = Modifier.weight(1f).clip(RoundedCornerShape(18.dp)).background(palette.surface).padding(12.dp),
                                singleLine = true,
                                textStyle = androidx.compose.ui.text.TextStyle(color = palette.text, fontSize = 14.sp),
                                decorationBox = { inner -> Box { if (search.isEmpty()) Text("ابحث في هذه المحادثة...", color = palette.muted); inner() } }
                            )
                            IconButton(onClick = { search = ""; vm.setSearch(""); showSearch = false }) { Icon(Icons.Default.Close, null, tint = palette.dim) }
                        }
                    }
                    val filtered = state.messages.filter { state.searchQuery.isBlank() || it.text.contains(state.searchQuery, true) }
                    if (state.messages.any { it.pinned }) {
                        Row(Modifier.fillMaxWidth().background(palette.panel).padding(horizontal = 10.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            state.messages.filter { it.pinned }.take(3).forEach { pinned ->
                                Surface(color = palette.surface, shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f).clickable { search = pinned.text.take(20); vm.setSearch(search); showSearch = true }) {
                                    Text(pinned.text.take(26), Modifier.padding(7.dp), color = palette.text, fontSize = 10.sp, maxLines = 1)
                                }
                            }
                        }
                    }
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        if (state.settings.chatWallpaperUri.isNotBlank()) {
                            AsyncImage(
                                model = state.settings.chatWallpaperUri,
                                contentDescription = "خلفية المحادثة",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                            Box(Modifier.fillMaxSize().background(palette.background.copy(alpha = .58f)))
                        }
                        WallpaperLayer(state.settings.wallpaper, palette, Modifier.fillMaxSize())
                        WeatherLayer(state.settings.weather, palette, Modifier.fillMaxSize())
                        ChatArea(
                            messages = filtered,
                            streamingReply = state.streamingReply,
                            typing = state.typing,
                            settings = state.settings,
                            palette = palette,
                            onPin = vm::pin,
                            onLike = vm::like,
                            onDislike = vm::dislike,
                            onTranslate = vm::translate,
                            onSpeak = { text -> tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "sidra-${text.hashCode()}") },
                            onCopy = { clipboard.setText(AnnotatedString(it)); toast = "تم نسخ النص" },
                            onShare = { sharedText ->
                                runCatching {
                                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_TEXT, sharedText)
                                    }
                                    context.startActivity(Intent.createChooser(shareIntent, "مشاركة الرسالة"))
                                }.onFailure { toast = "تعذرت مشاركة النص" }
                            },
                            onReply = { replyingTo = it },
                            onEdit = { message ->
                                input = message.text
                                selectedImage = message.attachmentUri?.let { android.net.Uri.parse(it) }
                                vm.saveDraft(state.selectedConversationId, message.text)
                                replyingTo = null
                                vm.editAndRemoveFollowing(message)
                            },
                            onDelete = vm::deleteMessage,
                            onRegenerate = vm::regenerateLastReply,
                            onBranch = vm::branchFromMessage,
                            onFollowUp = { instruction -> vm.sendMessage(instruction) }
                        )
                    }
                    Composer(
                        input = input,
                        onInput = { input = it; vm.saveDraft(state.selectedConversationId, it) },
                        selectedImage = selectedImage,
                        onRemoveImage = { selectedImage = null },
                        replyingTo = replyingTo,
                        onClearReply = { replyingTo = null },
                        palette = palette,
                        canSend = !state.busy && !state.typing && state.streamingReply == null,
                        isGenerating = state.typing || state.streamingReply != null,
                        onSend = { messageText ->
                            val sent = vm.sendMessage(messageText, selectedImage, replyingTo?.id)
                            if (sent) {
                                input = ""
                                vm.saveDraft(state.selectedConversationId, "")
                                selectedImage = null
                                replyingTo = null
                            }
                            sent
                        },
                        onStop = vm::stopGeneration,
                        onAttach = { imagePicker.launch(arrayOf("image/*")) },
                        onAttachFile = { chatDocumentPicker.launch(arrayOf("text/plain", "application/pdf", "application/octet-stream")) },
                        onEmoji = { input += " 😊" },
                        onMic = {
                            if (SpeechRecognizer.isRecognitionAvailable(context)) {
                                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, state.settings.speechLanguage)
                                    putExtra(RecognizerIntent.EXTRA_PROMPT, "تحدث الآن")
                                }
                                speechPicker.launch(intent)
                            } else toast = "خدمة التعرف الصوتي غير متاحة على هذا الجهاز"
                        }
                    )
                } else {
                    WorkspaceHub(
                        tab = activeTab,
                        state = state,
                        palette = palette,
                        onOpenConversation = { id -> vm.selectConversation(id); activeTab = "chat" },
                        onNewConversation = { vm.newConversation(); activeTab = "chat" },
                        onSearch = vm::searchEverywhere,
                        onClearSearch = vm::clearGlobalSearch,
                        onRunPrompt = { prompt -> input = prompt; vm.saveDraft(state.selectedConversationId, prompt); activeTab = "chat" },
                        onMode = vm::setAssistantMode,
                        onSavePrompt = vm::savePromptTemplate,
                        onDeletePrompt = vm::deletePromptTemplate,
                        onSaveTask = vm::saveWorkspaceTask,
                        onToggleTask = vm::toggleWorkspaceTask,
                        onDeleteTask = vm::deleteWorkspaceTask,
                        onSaveNote = vm::saveWorkspaceNote,
                        onDeleteNote = vm::deleteWorkspaceNote,
                        onSaveSnippet = vm::saveCodeSnippet,
                        onDeleteSnippet = vm::deleteCodeSnippet,
                        onCopy = { text -> clipboard.setText(AnnotatedString(text)); toast = "تم النسخ" },
                        onBranch = { vm.branchFromMessage(it) },
                        onImportKnowledge = { documentPicker.launch(arrayOf("text/plain", "application/pdf", "application/octet-stream")) },
                        onClearKnowledge = vm::clearKnowledge,
                        onDeleteKnowledge = vm::deleteKnowledgeEntry,
                        onAddKnowledge = vm::addKnowledgeEntry,
                        onUpdateKnowledge = vm::updateKnowledgeEntry,
                        onSearchKnowledge = vm::searchKnowledgeEntries,
                        onTranslate = { text -> vm.translate(text); activeTab = "chat" },
                        onSearchWeb = vm::searchWebNow
                    )
                }
                NavigationBar(
                    modifier = Modifier.height(64.dp),
                    containerColor = palette.panel,
                    tonalElevation = 0.dp
                ) {
                    NavigationBarItem(
                        selected = activeTab == "chat" && !showSettings,
                        onClick = { activeTab = "chat"; showSettings = false },
                        icon = { Icon(Icons.Default.ChatBubbleOutline, null) },
                        label = { Text("الرئيسية", fontSize = 9.sp) }
                    )
                    NavigationBarItem(
                        selected = activeTab == "library",
                        onClick = { activeTab = "library"; showSettings = false },
                        icon = { Icon(Icons.Default.FolderOpen, null) },
                        label = { Text("المكتبة", fontSize = 9.sp) }
                    )
                    NavigationBarItem(
                        selected = activeTab == "discover",
                        onClick = { activeTab = "discover"; showSettings = false },
                        icon = { Icon(Icons.Default.Explore, null) },
                        label = { Text("اكتشف", fontSize = 9.sp) }
                    )
                    NavigationBarItem(
                        selected = activeTab == "memory",
                        onClick = { activeTab = "memory"; showSettings = false },
                        icon = { Icon(Icons.Default.Psychology, null) },
                        label = { Text("الذاكرة", fontSize = 9.sp) }
                    )
                    NavigationBarItem(
                        selected = showSettings,
                        onClick = { showSettings = true },
                        icon = { Icon(Icons.Default.Tune, null) },
                        label = { Text("الإعدادات", fontSize = 9.sp) }
                    )
                }
            }
        }
    }

    if (showSettings) {
        SettingsSheet(
            state = state,
            palette = palette,
            onClose = { showSettings = false },
            onTheme = vm::chooseTheme,
            onFont = vm::setFont,
            onFontSize = vm::setFontSize,
            onLineHeight = vm::setLineHeight,
            onBubble = vm::setBubble,
            onWeather = vm::setWeather,
            onAccent = vm::setAccent,
            onUserMessageStyle = vm::setUserMessageStyle,
            onAssistantMessageStyle = vm::setAssistantMessageStyle,
            onUserBubbleTint = vm::setUserBubbleTint,
            onAssistantBubbleTint = vm::setAssistantBubbleTint,
            onDensity = vm::setDensity,
            onVoiceSpeed = vm::setVoiceSpeed,
            onReduceMotion = vm::setReduceMotion,
            onWallpaper = vm::setWallpaper,
            onReverse = vm::reverseMessages,
            onClearChat = vm::clearChat,
            onClearMemory = vm::clearKnowledge,
            onImport = { documentPicker.launch(arrayOf("text/plain", "application/pdf", "application/octet-stream")) },
            onImportBackup = { backupPicker.launch(arrayOf("application/json", "text/plain")) },
            onExportBackup = { exportPicker.launch("Sidra-Fox-backup.json") },
            onExportText = { exportTextPicker.launch("Sidra-Fox-chat.txt") },
            onExportPdf = { exportPdfPicker.launch("Sidra-Fox-chat.pdf") },
            onGame = vm::startGame,
            onDownloadLocalModel = vm::downloadLocalQwen,
            onDeleteLocalModel = vm::deleteLocalQwen,
            onPickProfileImage = { profileImagePicker.launch(arrayOf("image/*")) },
            onClearProfileImage = vm::clearProfileImage,
            onPickChatWallpaper = { chatWallpaperPicker.launch(arrayOf("image/*")) },
            onClearChatWallpaper = vm::clearChatWallpaper,
            onWebSearchEnabled = vm::setWebSearchEnabled,
            onSearxngBaseUrl = vm::setSearxngBaseUrl,
            onLocalQwenEnabled = vm::setLocalQwenEnabled,
            onCustomAccent = vm::setCustomAccent,
            onInterfaceStyle = vm::setInterfaceStyle,
            onAssistantMode = vm::setAssistantMode,
            onAutoReadReplies = vm::setAutoReadReplies,
            onSpeechLanguage = vm::setSpeechLanguage,
            onTaskReminders = vm::setTaskRemindersEnabled
        )
    }
    if (showProjectDialog) {
        TextEntryDialog("مشروع جديد", "اسم المشروع", projectTitle, onValueChange = { projectTitle = it }, onDismiss = { showProjectDialog = false }) {
            vm.createProject(projectTitle); projectTitle = ""; showProjectDialog = false
        }
    }
    showRenameDialog?.let { conversation ->
        TextEntryDialog("إعادة تسمية المحادثة", "اسم المحادثة", renameText, onValueChange = { renameText = it }, onDismiss = { showRenameDialog = null }) {
            vm.renameConversation(conversation, renameText); showRenameDialog = null
        }
    }
    toast?.let { message ->
        Surface(
            Modifier.align(Alignment.BottomCenter).padding(18.dp), color = palette.surface, shape = RoundedCornerShape(22.dp), shadowElevation = 12.dp
        ) {
            Text(message, Modifier.padding(horizontal = 18.dp, vertical = 12.dp), color = palette.text, fontSize = 13.sp)
        }
    }
    }
}


@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WorkspaceHub(
    tab: String,
    state: SidraState,
    palette: SidraPalette,
    onOpenConversation: (String) -> Unit,
    onNewConversation: () -> Unit,
    onSearch: (String) -> Unit,
    onClearSearch: () -> Unit,
    onRunPrompt: (String) -> Unit,
    onMode: (String) -> Unit,
    onSavePrompt: (String, String, String) -> Unit,
    onDeletePrompt: (String) -> Unit,
    onSaveTask: (String, String, Long?) -> Unit,
    onToggleTask: (WorkspaceTask) -> Unit,
    onDeleteTask: (String) -> Unit,
    onSaveNote: (String, String, String?) -> Unit,
    onDeleteNote: (String) -> Unit,
    onSaveSnippet: (String, String, String) -> Unit,
    onDeleteSnippet: (String) -> Unit,
    onCopy: (String) -> Unit,
    onBranch: (ChatMessage) -> Unit,
    onImportKnowledge: () -> Unit,
    onClearKnowledge: () -> Unit,
    onDeleteKnowledge: (Long) -> Unit,
    onAddKnowledge: (String, String) -> Unit,
    onUpdateKnowledge: (Long, String, String) -> Unit,
    onSearchKnowledge: (String) -> Unit,
    onTranslate: (String) -> Unit,
    onSearchWeb: (String) -> Unit
) {
    var globalQuery by rememberSaveable { mutableStateOf("") }
    var showTaskDialog by rememberSaveable { mutableStateOf(false) }
    var taskTitle by rememberSaveable { mutableStateOf("") }
    var taskDetails by rememberSaveable { mutableStateOf("") }
    var selectedDueAt by rememberSaveable { mutableStateOf<Long?>(null) }
    val localContext = LocalContext.current
    val notificationPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    var showNoteDialog by rememberSaveable { mutableStateOf(false) }
    var editingNoteId by rememberSaveable { mutableStateOf<String?>(null) }
    var memoryQuery by rememberSaveable { mutableStateOf("") }
    var editingKnowledgeId by rememberSaveable { mutableStateOf<Long?>(null) }
    var showAddKnowledgeDialog by rememberSaveable { mutableStateOf(false) }
    var editingKnowledgeQuestion by rememberSaveable { mutableStateOf("") }
    var editingKnowledgeAnswer by rememberSaveable { mutableStateOf("") }
    var noteTitle by rememberSaveable { mutableStateOf("") }
    var noteBody by rememberSaveable { mutableStateOf("") }
    var showPromptDialog by rememberSaveable { mutableStateOf(false) }
    var promptTitle by rememberSaveable { mutableStateOf("") }
    var promptBody by rememberSaveable { mutableStateOf("") }
    var showSnippetDialog by rememberSaveable { mutableStateOf(false) }
    var snippetTitle by rememberSaveable { mutableStateOf("") }
    var snippetLanguage by rememberSaveable { mutableStateOf("kotlin") }
    var snippetCode by rememberSaveable { mutableStateOf("") }
    var translationText by rememberSaveable { mutableStateOf("") }
    var webQuery by rememberSaveable { mutableStateOf("") }

    LaunchedEffect(memoryQuery, state.selectedConversationId) {
        onSearchKnowledge(memoryQuery)
    }

    val builtInPrompts = remember {
        listOf(
            PromptTemplate(id = "builtin-code", title = "مراجع الكود", category = "برمجة", description = "تحليل الأخطاء والبنية", prompt = "راجع الكود التالي مراجعة هندسية. حدد الأخطاء ومسبباتها، ثم قدم نسخة مصححة كاملة مع التحقق من الحالات الحدية:\n\n[ضع الكود هنا]"),
            PromptTemplate(id = "builtin-research", title = "بحث موثق", category = "بحث", description = "تجميع ومقارنة المعلومات", prompt = "حلل الموضوع التالي. افصل الحقائق المؤكدة عن الاستنتاجات، وقارن الجوانب الرئيسية، واذكر حدود المعلومات المتاحة:\n\n[الموضوع]"),
            PromptTemplate(id = "builtin-teach", title = "مدرس خطوة بخطوة", category = "تعليم", description = "شرح مع مثال وتمرين", prompt = "اشرح الموضوع التالي خطوة بخطوة باللغة العربية. عرّف المصطلحات، قدم مثالاً عملياً، ثم تمريناً قصيراً مع إجابته:\n\n[الموضوع]"),
            PromptTemplate(id = "builtin-write", title = "محرر النصوص", category = "كتابة", description = "تحسين النص مع الحفاظ على معناه", prompt = "حرر النص التالي لغوياً وأسلوبياً. حافظ على المعنى والمعلومات الأصلية، ولا تضف حقائق جديدة:\n\n[النص]"),
            PromptTemplate(id = "builtin-summary", title = "تلخيص منظم", category = "تحليل", description = "الأفكار والقرارات والنقاط المفتوحة", prompt = "لخص المحتوى التالي إلى: الفكرة الأساسية، أهم النقاط، القرارات، المخاطر، والأسئلة التي ما زالت بلا إجابة:\n\n[المحتوى]"),
            PromptTemplate(id = "builtin-plan", title = "خطة تنفيذ", category = "تخطيط", description = "خطة مراحل ومخرجات قابلة للقياس", prompt = "أنشئ خطة تنفيذ عملية للهدف التالي، تتضمن المراحل والمهام والاعتماديات ومعايير القبول والمخاطر:\n\n[الهدف]")
        )
    }

    Column(Modifier.fillMaxSize().background(palette.background)) {
        when (tab) {
            "library" -> {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    WorkspaceHero(
                        title = "مساحتك المنظمة",
                        subtitle = "المحادثات والمشاريع والإجابات المحفوظة في مكان واحد.",
                        palette = palette,
                        icon = Icons.Default.FolderOpen
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        WorkspaceMetric("المحادثات", state.allConversationCount.toString(), Icons.Default.ChatBubbleOutline, palette, Modifier.weight(1f))
                        WorkspaceMetric("الرسائل", state.allMessageCount.toString(), Icons.Default.Forum, palette, Modifier.weight(1f))
                        WorkspaceMetric("المثبتة", state.savedMessages.size.toString(), Icons.Default.PushPin, palette, Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        WorkspaceMetric("قوالب", state.workspace.prompts.size.toString(), Icons.Default.AutoAwesome, palette, Modifier.weight(1f))
                        WorkspaceMetric("المهام", state.workspace.tasks.count { !it.completed }.toString(), Icons.Default.Checklist, palette, Modifier.weight(1f))
                        WorkspaceMetric("المقتطفات", state.workspace.snippets.size.toString(), Icons.Default.Code, palette, Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        WorkspaceMetric("عمليات البحث", state.stats.searches.toString(), Icons.Default.Search, palette, Modifier.weight(1f))
                        WorkspaceMetric("مصادر الذاكرة", state.stats.filesCount.toString(), Icons.Default.Folder, palette, Modifier.weight(1f))
                        WorkspaceMetric("تقييمات إيجابية", state.stats.likes.toString(), Icons.Default.ThumbUp, palette, Modifier.weight(1f))
                    }
                    if (state.workspace.activities.isNotEmpty()) {
                        SectionTitle("سجل النشاط الأخير", palette)
                        state.workspace.activities.takeLast(8).asReversed().forEach { activity ->
                            Row(Modifier.fillMaxWidth().background(palette.panel, RoundedCornerShape(11.dp)).padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.History, null, tint = palette.primary, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(8.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(activity.action, color = palette.text, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                                    if (activity.detail.isNotBlank()) Text(activity.detail, color = palette.dim, fontSize = 9.sp, maxLines = 1)
                                }
                                Text(SimpleDateFormat("MM/dd HH:mm", Locale.getDefault()).format(Date(activity.timestamp)), color = palette.muted, fontSize = 8.sp)
                            }
                        }
                    }
                    OutlinedTextField(
                        value = globalQuery,
                        onValueChange = { globalQuery = it; onSearch(it) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("بحث في كل المحادثات") },
                        leadingIcon = { Icon(Icons.Default.Search, null) },
                        trailingIcon = { if (globalQuery.isNotBlank()) IconButton(onClick = { globalQuery = ""; onClearSearch() }) { Icon(Icons.Default.Close, null) } }
                    )
                    if (globalQuery.isNotBlank()) {
                        SectionTitle("نتائج البحث", palette)
                        if (state.searchResults.isEmpty()) {
                            WorkspaceEmpty("لا توجد نتائج مطابقة حتى الآن.", palette)
                        } else {
                            state.searchResults.forEach { message ->
                                Surface(color = palette.panel, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth().clickable { onOpenConversation(message.conversationId) }) {
                                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(if (message.sender == "user") "أنت" else "سيدرا", color = palette.primary, fontWeight = FontWeight.Bold, fontSize = 10.sp)
                                        Text(message.text.take(600), color = palette.text, fontSize = 12.sp, maxLines = 5)
                                        Text(SimpleDateFormat("yyyy/MM/dd · HH:mm", Locale.getDefault()).format(Date(message.timestamp)), color = palette.muted, fontSize = 9.sp)
                                    }
                                }
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SectionTitle("المشاريع", palette, Modifier.weight(1f))
                        Text("${state.projects.size} مشروع", color = palette.dim, fontSize = 10.sp)
                    }
                    if (state.projects.isEmpty()) WorkspaceEmpty("لا توجد مشاريع بعد. أنشئ مشروعاً من القائمة الجانبية لتنظيم محادثاتك.", palette)
                    state.projects.forEach { project ->
                        val count = state.conversations.count { it.projectId == project.id }
                        Surface(color = palette.panel, shape = RoundedCornerShape(15.dp), modifier = Modifier.fillMaxWidth()) {
                            Row(Modifier.padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Folder, null, tint = palette.primary)
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(project.title, color = palette.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                    Text("$count محادثة", color = palette.dim, fontSize = 10.sp)
                                }
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SectionTitle("المحادثات", palette, Modifier.weight(1f))
                        TextButton(onClick = onNewConversation) { Icon(Icons.Default.Add, null); Text("جديدة") }
                    }
                    state.conversations.sortedByDescending { it.updatedAt }.forEach { conversation ->
                        Surface(
                            color = if (conversation.id == state.selectedConversationId) palette.primary.copy(alpha = .12f) else palette.panel,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, if (conversation.id == state.selectedConversationId) palette.primary.copy(alpha = .45f) else palette.dim.copy(alpha = .10f)),
                            modifier = Modifier.fillMaxWidth().clickable { onOpenConversation(conversation.id) }
                        ) {
                            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(if (conversation.archived) Icons.Default.Archive else Icons.Default.Chat, null, tint = palette.primary)
                                Spacer(Modifier.width(9.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(conversation.title, color = palette.text, fontSize = 12.sp, maxLines = 1, fontWeight = FontWeight.SemiBold)
                                    Text(SimpleDateFormat("yyyy/MM/dd", Locale.getDefault()).format(Date(conversation.updatedAt)), color = palette.muted, fontSize = 9.sp)
                                }
                                if (conversation.pinned) Icon(Icons.Default.PushPin, null, tint = palette.warning, modifier = Modifier.size(15.dp))
                                Icon(Icons.Default.ChevronLeft, null, tint = palette.dim)
                            }
                        }
                    }
                    SectionTitle("الإجابات المثبتة", palette)
                    if (state.savedMessages.isEmpty()) WorkspaceEmpty("ثبّت أي إجابة من أدوات الرسالة لتظهر هنا.", palette)
                    state.savedMessages.forEach { message ->
                        Surface(color = palette.panel, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                Text(message.text.take(900), color = palette.text, fontSize = 12.sp, maxLines = 6)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    TextButton(onClick = { onOpenConversation(message.conversationId) }) { Text("فتح المحادثة") }
                                    TextButton(onClick = { onCopy(message.text) }) { Icon(Icons.Default.ContentCopy, null); Text("نسخ") }
                                    TextButton(onClick = { onBranch(message) }) { Icon(Icons.Default.CallSplit, null); Text("إنشاء فرع") }
                                }
                            }
                        }
                    }
                }
            }
            "discover" -> {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    WorkspaceHero("مركز الأدوات", "اختر طريقة عمل سيدرا، واستخدم القوالب والأدوات المدمجة.", palette, Icons.Default.Explore)
                    SectionTitle("أوضاع المساعد", palette)
                    val modes = listOf(
                        Triple("general", "عام", "محادثة متوازنة"),
                        Triple("coding", "مبرمج", "تحليل وهندسة الأكواد"),
                        Triple("research", "باحث", "دقة المصادر والمقارنة"),
                        Triple("teacher", "معلم", "شرح متدرج وأمثلة"),
                        Triple("writer", "كاتب", "تحرير وصياغة"),
                        Triple("deep", "تحليل عميق", "فحص البدائل والحالات الحدية")
                    )
                    modes.chunked(2).forEach { group ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            group.forEach { (id, title, subtitle) ->
                                Surface(
                                    color = if (state.settings.assistantMode == id) palette.primary.copy(alpha = .18f) else palette.panel,
                                    shape = RoundedCornerShape(15.dp),
                                    border = BorderStroke(1.dp, if (state.settings.assistantMode == id) palette.primary else palette.dim.copy(alpha = .16f)),
                                    modifier = Modifier.weight(1f).clickable { onMode(id) }
                                ) {
                                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(title, Modifier.weight(1f), color = palette.text, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                            if (state.settings.assistantMode == id) Icon(Icons.Default.CheckCircle, null, tint = palette.primary, modifier = Modifier.size(16.dp))
                                        }
                                        Text(subtitle, color = palette.dim, fontSize = 9.sp)
                                    }
                                }
                            }
                            if (group.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                    Text("تؤثر تعليمات الوضع على توليد Qwen المحلي عند تفعيله. لا تتحول الأوضاع وحدها إلى نموذج سحابي.", color = palette.muted, fontSize = 10.sp, lineHeight = 15.sp)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SectionTitle("مكتبة الأوامر", palette, Modifier.weight(1f))
                        TextButton(onClick = { showPromptDialog = true }) { Icon(Icons.Default.Add, null); Text("قالب جديد") }
                    }
                    (builtInPrompts + state.workspace.prompts).forEach { prompt ->
                        Surface(color = palette.panel, shape = RoundedCornerShape(15.dp), modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(prompt.title, Modifier.weight(1f), color = palette.text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                    Text(prompt.category, color = palette.primary, fontSize = 9.sp)
                                }
                                Text(prompt.description, color = palette.dim, fontSize = 10.sp)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(onClick = { onRunPrompt(prompt.prompt) }, modifier = Modifier.weight(1f)) { Icon(Icons.Default.PlayArrow, null); Text("استخدام") }
                                    OutlinedButton(onClick = { onCopy(prompt.prompt) }) { Icon(Icons.Default.ContentCopy, null); Text("نسخ") }
                                    if (!prompt.id.startsWith("builtin-")) IconButton(onClick = { onDeletePrompt(prompt.id) }) { Icon(Icons.Default.DeleteOutline, null, tint = palette.warning) }
                                }
                            }
                        }
                    }
                    SectionTitle("البحث المباشر عبر الويب", palette)
                    OutlinedTextField(
                        value = webQuery,
                        onValueChange = { webQuery = it.take(500) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("ابحث في المصادر العامة المجانية") },
                        trailingIcon = {
                            IconButton(onClick = { if (webQuery.isNotBlank()) onSearchWeb(webQuery) }, enabled = webQuery.isNotBlank() && !state.webSearchBusy) {
                                Icon(Icons.Default.Search, null, tint = palette.primary)
                            }
                        }
                    )
                    if (state.webSearchBusy) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text("يجري فحص مثيلات SearXNG العامة المتاحة. قد تختلف سرعة وتوفر المصادر.", color = palette.dim, fontSize = 9.sp)
                    }
                    state.webSearchError?.let { Text(it, color = palette.warning, fontSize = 10.sp, lineHeight = 15.sp) }
                    state.webSearchResults.forEach { result ->
                        Surface(color = palette.panel, shape = RoundedCornerShape(13.dp), modifier = Modifier.fillMaxWidth().clickable {
                            runCatching { localContext.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(result.url))) }
                        }) {
                            Column(Modifier.padding(11.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                Text(result.title, color = palette.primary, fontWeight = FontWeight.SemiBold, fontSize = 11.sp)
                                Text(result.content.ifBlank { "لا يتوفر مقتطف من المصدر." }, color = palette.text, fontSize = 10.sp, maxLines = 4)
                                Text(result.url, color = palette.muted, fontSize = 8.sp, maxLines = 1)
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SectionTitle("مختبر البرمجة", palette, Modifier.weight(1f))
                        TextButton(onClick = { showSnippetDialog = true }) { Icon(Icons.Default.Add, null); Text("مقتطف") }
                    }
                    Text("مساحة لحفظ مقتطفاتك البرمجية وتصنيفها ونسخها. لا يتم تنفيذ الأكواد داخل التطبيق.", color = palette.dim, fontSize = 10.sp)
                    if (state.workspace.snippets.isEmpty()) WorkspaceEmpty("لم تحفظ مقتطفات بعد.", palette)
                    state.workspace.snippets.sortedByDescending { it.createdAt }.forEach { snippet ->
                        Surface(color = palette.panel, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(11.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(snippet.title, Modifier.weight(1f), color = palette.text, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                                    Text(snippet.language, color = palette.primary, fontSize = 9.sp)
                                    IconButton(onClick = { onDeleteSnippet(snippet.id) }) { Icon(Icons.Default.DeleteOutline, null, tint = palette.dim) }
                                }
                                Text(snippet.code.take(900), color = palette.dim, fontSize = 10.sp, maxLines = 7)
                                OutlinedButton(onClick = { onCopy(snippet.code) }, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.ContentCopy, null); Text("نسخ الكود") }
                            }
                        }
                    }
                    SectionTitle("الترجمة", palette)
                    OutlinedTextField(value = translationText, onValueChange = { translationText = it.take(4_000) }, modifier = Modifier.fillMaxWidth(), label = { Text("النص العربي للترجمة إلى الإنجليزية") }, minLines = 3)
                    Button(onClick = { if (translationText.isNotBlank()) { onTranslate(translationText); translationText = "" } }, enabled = translationText.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.Translate, null); Spacer(Modifier.width(7.dp)); Text("ترجمة وإرسال النتيجة إلى المحادثة")
                    }
                    SectionTitle("استوديو الملفات", palette)
                    Text("استيراد TXT وPDF إلى قاعدة المعرفة المحلية، أو إرفاق ملف بالمحادثة لقراءة محتواه.", color = palette.dim, fontSize = 10.sp, lineHeight = 15.sp)
                    OutlinedButton(onClick = onImportKnowledge, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.UploadFile, null); Text("استيراد ملف إلى الذاكرة") }
                }
            }
            "memory" -> {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
                    val activeConversation = state.conversations.firstOrNull { it.id == state.selectedConversationId }
                    val activeProject = activeConversation?.projectId?.let { id -> state.projects.firstOrNull { it.id == id } }
                    WorkspaceHero(
                        "ذاكرة سيدرا",
                        if (activeProject == null) "الذاكرة العامة والملاحظات والمهام المحفوظة على هذا الجهاز." else "أنت تعمل ضمن ذاكرة المشروع: ${activeProject.title}، مع إتاحة المعرفة العامة أيضاً.",
                        palette,
                        Icons.Default.Psychology
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        WorkspaceMetric("معرفة", state.stats.knowledgeCount.toString(), Icons.Default.MenuBook, palette, Modifier.weight(1f))
                        WorkspaceMetric("ملاحظات", state.workspace.notes.size.toString(), Icons.Default.StickyNote2, palette, Modifier.weight(1f))
                        WorkspaceMetric("مهام مفتوحة", state.workspace.tasks.count { !it.completed }.toString(), Icons.Default.Checklist, palette, Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onImportKnowledge, modifier = Modifier.weight(1f)) { Icon(Icons.Default.UploadFile, null); Text("استيراد") }
                        OutlinedButton(onClick = onClearKnowledge, modifier = Modifier.weight(1f)) { Icon(Icons.Default.DeleteOutline, null); Text("مسح المعرفة") }
                    }
                    if (state.knowledgeSources.isNotEmpty()) {
                        SectionTitle("مصادر الملفات والمعرفة", palette)
                        state.knowledgeSources.forEach { source ->
                            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(palette.panel).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.InsertDriveFile, null, tint = palette.primary)
                                Spacer(Modifier.width(8.dp))
                                Text(source, color = palette.text, fontSize = 10.sp, maxLines = 2)
                            }
                        }
                    }
                    Text("تستعرض سيدرا المعرفة العامة ومعرفة المشروع النشط معاً، وتُفضّل إجابات المشروع عند وجود تطابق. يعرض النظام أحدث 100 سجل أو أحدث 100 نتيجة مطابقة؛ قاعدة المعرفة الكاملة تبقى محفوظة محلياً ويبحث الاستعلام داخل النطاق كاملاً.", color = palette.muted, fontSize = 10.sp, lineHeight = 15.sp)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SectionTitle("إدارة الذاكرة المحلية", palette, Modifier.weight(1f))
                        Button(onClick = {
                            editingKnowledgeQuestion = ""
                            editingKnowledgeAnswer = ""
                            showAddKnowledgeDialog = true
                        }) {
                            Icon(Icons.Default.Add, null)
                            Spacer(Modifier.width(5.dp))
                            Text("إضافة سؤال")
                        }
                    }
                    OutlinedTextField(
                        value = memoryQuery,
                        onValueChange = { memoryQuery = it.take(160) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("تصفية عينة الذاكرة") },
                        leadingIcon = { Icon(Icons.Default.Search, null) }
                    )
                    Text(if (memoryQuery.isBlank()) "أحدث 100 سجل ضمن ذاكرة المشروع الحالي والذاكرة العامة. اكتب كلمة للبحث في كامل النطاق." else "نتائج البحث في كامل ذاكرة المشروع الحالي والذاكرة العامة، بحد أقصى 100 نتيجة.", color = palette.muted, fontSize = 10.sp)
                    val visibleKnowledge = state.knowledgePreview
                    if (visibleKnowledge.isEmpty()) WorkspaceEmpty("لا توجد سجلات مطابقة ضمن العينة المعروضة.", palette)
                    visibleKnowledge.forEach { pair ->
                        Surface(color = palette.panel, shape = RoundedCornerShape(13.dp), modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(11.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                Text(pair.question, color = palette.primary, fontWeight = FontWeight.SemiBold, fontSize = 11.sp)
                                Text(pair.answer.take(500), color = palette.text, fontSize = 11.sp, maxLines = 5)
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(pair.source, Modifier.weight(1f), color = palette.muted, fontSize = 9.sp)
                                    IconButton(onClick = {
                                        editingKnowledgeId = pair.id
                                        editingKnowledgeQuestion = pair.question
                                        editingKnowledgeAnswer = pair.answer
                                    }, modifier = Modifier.size(30.dp)) {
                                        Icon(Icons.Default.Edit, "تعديل سجل الذاكرة", tint = palette.primary, modifier = Modifier.size(16.dp))
                                    }
                                    IconButton(onClick = { onDeleteKnowledge(pair.id) }, modifier = Modifier.size(30.dp)) {
                                        Icon(Icons.Default.DeleteOutline, "حذف سجل الذاكرة", tint = palette.warning, modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SectionTitle("المهام اليومية", palette, Modifier.weight(1f))
                        TextButton(onClick = { showTaskDialog = true }) { Icon(Icons.Default.Add, null); Text("إضافة") }
                    }
                    if (state.workspace.tasks.isEmpty()) WorkspaceEmpty("أضف مهامك لتتابع المنجز والمتبقي.", palette)
                    state.workspace.tasks.sortedWith(compareBy<WorkspaceTask> { it.completed }.thenBy { it.dueAt ?: Long.MAX_VALUE }).forEach { task ->
                        Surface(color = palette.panel, shape = RoundedCornerShape(13.dp), modifier = Modifier.fillMaxWidth()) {
                            Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = task.completed, onCheckedChange = { onToggleTask(task) })
                                Column(Modifier.weight(1f)) {
                                    Text(task.title, color = if (task.completed) palette.muted else palette.text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                    if (task.details.isNotBlank()) Text(task.details, color = palette.dim, fontSize = 9.sp)
                                    task.dueAt?.let { Text("موعد: ${SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.getDefault()).format(Date(it))}", color = palette.warning, fontSize = 9.sp) }
                                }
                                IconButton(onClick = { onDeleteTask(task.id) }) { Icon(Icons.Default.DeleteOutline, null, tint = palette.dim) }
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SectionTitle("الملاحظات", palette, Modifier.weight(1f))
                        TextButton(onClick = { showNoteDialog = true }) { Icon(Icons.Default.Add, null); Text("ملاحظة") }
                    }
                    if (state.workspace.notes.isEmpty()) WorkspaceEmpty("احفظ الأفكار والمعلومات التي تحتاج الرجوع إليها.", palette)
                    state.workspace.notes.sortedByDescending { it.updatedAt }.forEach { note ->
                        Surface(color = palette.panel, shape = RoundedCornerShape(13.dp), modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(11.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(note.title, Modifier.weight(1f).clickable {
                                        noteTitle = note.title
                                        noteBody = note.body
                                        editingNoteId = note.id
                                        showNoteDialog = true
                                    }, color = palette.text, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                                    IconButton(onClick = {
                                        noteTitle = note.title
                                        noteBody = note.body
                                        editingNoteId = note.id
                                        showNoteDialog = true
                                    }) { Icon(Icons.Default.Edit, "تعديل الملاحظة", tint = palette.primary) }
                                    IconButton(onClick = { onDeleteNote(note.id) }) { Icon(Icons.Default.DeleteOutline, null, tint = palette.dim) }
                                }
                                Text(note.body.take(900), color = palette.dim, fontSize = 10.sp, maxLines = 7)
                                TextButton(onClick = { onCopy(note.body) }) { Icon(Icons.Default.ContentCopy, null); Text("نسخ الملاحظة") }
                            }
                        }
                    }
                }
            }
            else -> WorkspaceEmpty("القسم غير معروف.", palette)
        }
    }

    if (showAddKnowledgeDialog) {
        AlertDialog(
            onDismissRequest = { showAddKnowledgeDialog = false },
            title = { Text("إضافة سؤال وإجابة") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = editingKnowledgeQuestion,
                        onValueChange = { editingKnowledgeQuestion = it.take(2_000) },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("السؤال") },
                        minLines = 2,
                        maxLines = 5
                    )
                    OutlinedTextField(
                        value = editingKnowledgeAnswer,
                        onValueChange = { editingKnowledgeAnswer = it.take(12_000) },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("الإجابة") },
                        minLines = 4,
                        maxLines = 10
                    )
                    Text(
                        "سيُحفظ السجل في ذاكرة المشروع النشط، أو في الذاكرة العامة إذا لم تكن داخل مشروع.",
                        color = palette.muted,
                        fontSize = 10.sp
                    )
                    Text(
                        "لا يمكن تكرار السؤال نفسه داخل نطاق الذاكرة نفسه.",
                        color = palette.muted,
                        fontSize = 10.sp
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onAddKnowledge(editingKnowledgeQuestion, editingKnowledgeAnswer)
                        showAddKnowledgeDialog = false
                    },
                    enabled = editingKnowledgeQuestion.trim().length >= 2 && editingKnowledgeAnswer.trim().length >= 2
                ) { Text("حفظ في الذاكرة") }
            },
            dismissButton = { TextButton(onClick = { showAddKnowledgeDialog = false }) { Text("إلغاء") } }
        )
    }

    editingKnowledgeId?.let { knowledgeId ->
        AlertDialog(
            onDismissRequest = { editingKnowledgeId = null },
            title = { Text("تعديل سجل المعرفة") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = editingKnowledgeQuestion,
                        onValueChange = { editingKnowledgeQuestion = it.take(2_000) },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("السؤال") },
                        minLines = 2
                    )
                    OutlinedTextField(
                        value = editingKnowledgeAnswer,
                        onValueChange = { editingKnowledgeAnswer = it.take(12_000) },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("الإجابة") },
                        minLines = 4
                    )
                    Text("إذا كان هناك سؤال مطابق في نطاق الذاكرة نفسه، سيُرفض التعديل للحفاظ على عدم التكرار.", color = palette.muted, fontSize = 10.sp)
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onUpdateKnowledge(knowledgeId, editingKnowledgeQuestion, editingKnowledgeAnswer)
                        editingKnowledgeId = null
                    },
                    enabled = editingKnowledgeQuestion.trim().length >= 2 && editingKnowledgeAnswer.trim().length >= 2
                ) { Text("حفظ التعديل") }
            },
            dismissButton = { TextButton(onClick = { editingKnowledgeId = null }) { Text("إلغاء") } }
        )
    }

    if (showTaskDialog) {
        AlertDialog(
            onDismissRequest = { showTaskDialog = false },
            title = { Text("مهمة جديدة") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(taskTitle, { taskTitle = it.take(180) }, label = { Text("عنوان المهمة") }, singleLine = true)
                    OutlinedTextField(taskDetails, { taskDetails = it.take(2_000) }, label = { Text("تفاصيل (اختياري)") }, minLines = 2)
                    OutlinedButton(
                        onClick = {
                            val now = java.util.Calendar.getInstance()
                            android.app.DatePickerDialog(
                                localContext,
                                { _, year, month, day ->
                                    val base = java.util.Calendar.getInstance().apply {
                                        set(java.util.Calendar.YEAR, year)
                                        set(java.util.Calendar.MONTH, month)
                                        set(java.util.Calendar.DAY_OF_MONTH, day)
                                    }
                                    android.app.TimePickerDialog(
                                        localContext,
                                        { _, hour, minute ->
                                            base.set(java.util.Calendar.HOUR_OF_DAY, hour)
                                            base.set(java.util.Calendar.MINUTE, minute)
                                            base.set(java.util.Calendar.SECOND, 0)
                                            base.set(java.util.Calendar.MILLISECOND, 0)
                                            selectedDueAt = base.timeInMillis
                                            if (android.os.Build.VERSION.SDK_INT >= 33 &&
                                                androidx.core.content.ContextCompat.checkSelfPermission(localContext, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
                                            ) notificationPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                                        },
                                        now.get(java.util.Calendar.HOUR_OF_DAY),
                                        now.get(java.util.Calendar.MINUTE),
                                        true
                                    ).show()
                                },
                                now.get(java.util.Calendar.YEAR),
                                now.get(java.util.Calendar.MONTH),
                                now.get(java.util.Calendar.DAY_OF_MONTH)
                            ).show()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Icon(Icons.Default.Event, null); Spacer(Modifier.width(6.dp)); Text(selectedDueAt?.let { SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.getDefault()).format(Date(it)) } ?: "تحديد موعد وتذكير محلي") }
                    if (selectedDueAt != null) Text("قد يتأخر التنبيه حسب قيود توفير الطاقة في Android.", color = palette.muted, fontSize = 9.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = { onSaveTask(taskTitle, taskDetails, selectedDueAt); taskTitle = ""; taskDetails = ""; selectedDueAt = null; showTaskDialog = false }, enabled = taskTitle.isNotBlank()) { Text("حفظ") }
            },
            dismissButton = { TextButton(onClick = { showTaskDialog = false }) { Text("إلغاء") } }
        )
    }
    if (showNoteDialog) {
        AlertDialog(
            onDismissRequest = { showNoteDialog = false },
            title = { Text(if (editingNoteId == null) "ملاحظة جديدة" else "تعديل الملاحظة") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(noteTitle, { noteTitle = it.take(180) }, label = { Text("العنوان") }, singleLine = true)
                    OutlinedTextField(noteBody, { noteBody = it.take(20_000) }, label = { Text("المحتوى") }, minLines = 4)
                }
            },
            confirmButton = {
                TextButton(onClick = { onSaveNote(noteTitle, noteBody, editingNoteId); noteTitle = ""; noteBody = ""; editingNoteId = null; showNoteDialog = false }, enabled = noteTitle.isNotBlank() && noteBody.isNotBlank()) { Text("حفظ") }
            },
            dismissButton = { TextButton(onClick = { showNoteDialog = false; editingNoteId = null; noteTitle = ""; noteBody = "" }) { Text("إلغاء") } }
        )
    }
    if (showPromptDialog) {
        AlertDialog(
            onDismissRequest = { showPromptDialog = false },
            title = { Text("قالب أمر جديد") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(promptTitle, { promptTitle = it.take(100) }, label = { Text("اسم القالب") }, singleLine = true)
                    OutlinedTextField(promptBody, { promptBody = it.take(12_000) }, label = { Text("نص الأمر") }, minLines = 5)
                }
            },
            confirmButton = {
                TextButton(onClick = { onSavePrompt(promptTitle, promptBody, "مخصص"); promptTitle = ""; promptBody = ""; showPromptDialog = false }, enabled = promptTitle.isNotBlank() && promptBody.isNotBlank()) { Text("حفظ") }
            },
            dismissButton = { TextButton(onClick = { showPromptDialog = false }) { Text("إلغاء") } }
        )
    }
    if (showSnippetDialog) {
        AlertDialog(
            onDismissRequest = { showSnippetDialog = false },
            title = { Text("حفظ مقتطف برمجي") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(snippetTitle, { snippetTitle = it.take(180) }, label = { Text("اسم المقتطف") }, singleLine = true)
                    OutlinedTextField(snippetLanguage, { snippetLanguage = it.take(32) }, label = { Text("اللغة") }, singleLine = true)
                    OutlinedTextField(snippetCode, { snippetCode = it.take(30_000) }, label = { Text("الكود") }, minLines = 6)
                }
            },
            confirmButton = {
                TextButton(onClick = { onSaveSnippet(snippetTitle, snippetLanguage, snippetCode); snippetTitle = ""; snippetCode = ""; showSnippetDialog = false }, enabled = snippetTitle.isNotBlank() && snippetCode.isNotBlank()) { Text("حفظ") }
            },
            dismissButton = { TextButton(onClick = { showSnippetDialog = false }) { Text("إلغاء") } }
        )
    }
}

@Composable
private fun WorkspaceHero(title: String, subtitle: String, palette: SidraPalette, icon: androidx.compose.ui.graphics.vector.ImageVector) {
    Surface(
        color = palette.panel,
        shape = RoundedCornerShape(22.dp),
        border = BorderStroke(1.dp, palette.primary.copy(alpha = .28f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(48.dp).clip(RoundedCornerShape(16.dp)).background(Brush.linearGradient(listOf(palette.secondary, palette.primary))), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = Color.White, modifier = Modifier.size(25.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, color = palette.text, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold)
                Text(subtitle, color = palette.dim, fontSize = 10.sp, lineHeight = 15.sp)
            }
        }
    }
}

@Composable
private fun WorkspaceMetric(label: String, value: String, icon: androidx.compose.ui.graphics.vector.ImageVector, palette: SidraPalette, modifier: Modifier = Modifier) {
    Surface(color = palette.panel, shape = RoundedCornerShape(14.dp), modifier = modifier) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Icon(icon, null, tint = palette.primary, modifier = Modifier.size(18.dp))
            Text(value, color = palette.text, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Text(label, color = palette.dim, fontSize = 9.sp)
        }
    }
}

@Composable
private fun WorkspaceEmpty(message: String, palette: SidraPalette) {
    Surface(color = palette.panel.copy(alpha = .72f), shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
        Text(message, Modifier.padding(14.dp), color = palette.dim, fontSize = 10.sp, lineHeight = 16.sp)
    }
}

@Composable
private fun TopBar(
    title: String,
    palette: SidraPalette,
    lastMessageAt: Long?,
    typing: Boolean,
    connecting: Boolean,
    profileImageUri: String,
    onMenu: () -> Unit,
    onNewChat: () -> Unit,
    onSearch: () -> Unit,
    onSettings: () -> Unit
) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(lastMessageAt, typing, connecting) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1_000L)
        }
    }
    val elapsed = if (lastMessageAt == null) 0L else (now - lastMessageAt).coerceAtLeast(0L)
    val activeWindow = 8L * 60L * 1_000L
    val presenceText = when {
        connecting -> "يتصل..."
        typing -> "يكتب..."
        lastMessageAt == null || elapsed < activeWindow -> "متصل"
        else -> "منذ ${formatPresenceElapsed(elapsed)}"
    }
    val presenceColor = when {
        connecting -> palette.warning
        typing || lastMessageAt == null || elapsed < activeWindow -> palette.success
        else -> palette.warning
    }
    Row(
        Modifier.fillMaxWidth().height(62.dp).background(palette.panel).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onMenu) { Icon(Icons.Default.Menu, null, tint = palette.text) }
        Box(Modifier.size(38.dp).clip(CircleShape).background(Brush.linearGradient(listOf(palette.secondary, palette.primary))), contentAlignment = Alignment.Center) {
            if (profileImageUri.isNotBlank()) {
                AsyncImage(model = profileImageUri, contentDescription = "الصورة الشخصية", modifier = Modifier.fillMaxSize().clip(CircleShape))
            } else {
                Icon(Icons.Default.Pets, null, tint = Color.White)
            }
        }
        Spacer(Modifier.width(9.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = palette.text, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(6.dp).clip(CircleShape).background(presenceColor))
                Spacer(Modifier.width(5.dp))
                Text(presenceText, color = presenceColor, fontSize = 10.sp, fontWeight = FontWeight.Medium)
            }
        }
        IconButton(onClick = onNewChat) { Icon(Icons.Default.AddComment, null, tint = palette.text) }
        IconButton(onClick = onSearch) { Icon(Icons.Default.Search, null, tint = palette.text) }
        IconButton(onClick = onSettings) { Icon(Icons.Default.Tune, null, tint = palette.text) }
    }
}

private fun formatPresenceElapsed(elapsedMillis: Long): String {
    val minutes = (elapsedMillis / 60_000L).coerceAtLeast(1L)
    fun count(value: Long, one: String, two: String, few: String): String = when {
        value == 1L -> one
        value == 2L -> two
        value in 3L..10L -> "$value $few"
        else -> "$value $one"
    }
    return when {
        minutes < 60L -> count(minutes, "دقيقة", "دقيقتان", "دقائق")
        minutes < 1_440L -> count(minutes / 60L, "ساعة", "ساعتان", "ساعات")
        else -> count(minutes / 1_440L, "يوم", "يومان", "أيام")
    }
}

@Composable
private fun NavigationPanel(
    state: SidraState,
    palette: SidraPalette,
    onNewChat: () -> Unit,
    onSelect: (String) -> Unit,
    onCreateProject: () -> Unit,
    onNewInProject: (String) -> Unit,
    onDeleteProject: (SidraProject) -> Unit,
    onArchive: (Conversation) -> Unit,
    onPin: (Conversation) -> Unit,
    onDelete: (Conversation) -> Unit,
    onRename: (Conversation) -> Unit,
    onMove: (Conversation, String?) -> Unit,
    onSettings: () -> Unit
) {
    val active = state.conversations.filter { !it.archived }
    val archived = state.conversations.filter { it.archived }
    var drawerQuery by rememberSaveable { mutableStateOf("") }
    val filteredActive = active.filter { drawerQuery.isBlank() || it.title.contains(drawerQuery, ignoreCase = true) }
        .sortedWith(compareByDescending<Conversation> { it.pinned }.thenByDescending { it.updatedAt })
    val filteredArchived = archived.filter { drawerQuery.isBlank() || it.title.contains(drawerQuery, ignoreCase = true) }
    Column(Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 14.dp)) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = palette.panel,
            border = BorderStroke(1.dp, palette.primary.copy(alpha = .28f))
        ) {
            Row(Modifier.padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(46.dp).clip(RoundedCornerShape(15.dp)).background(Brush.linearGradient(listOf(palette.secondary, palette.primary))), contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.AutoAwesome, null, tint = Color.White, modifier = Modifier.size(25.dp))
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("Sidra Fox", color = palette.text, fontSize = 19.sp, fontWeight = FontWeight.ExtraBold)
                    Text("مساحة المحادثات الذكية", color = palette.dim, fontSize = 11.sp)
                    Text("N5CR4 Edition", color = palette.primary, fontSize = 9.sp, fontWeight = FontWeight.SemiBold)
                }
                Icon(Icons.Default.Forum, null, tint = palette.primary.copy(alpha = .8f), modifier = Modifier.size(22.dp))
            }
        }
        Spacer(Modifier.height(12.dp))
        Button(onClick = onNewChat, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(15.dp)) {
            Icon(Icons.Default.Add, null); Spacer(Modifier.width(7.dp)); Text("محادثة جديدة")
        }
        OutlinedButton(onClick = onSettings, modifier = Modifier.fillMaxWidth().padding(top = 8.dp), shape = RoundedCornerShape(12.dp)) {
            Icon(Icons.Default.Tune, null, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("الإعدادات", fontSize = 11.sp)
        }
        Spacer(Modifier.height(10.dp))
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(palette.surface).padding(horizontal = 11.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Default.Search, null, tint = palette.dim, modifier = Modifier.size(18.dp))
            BasicTextField(
                value = drawerQuery,
                onValueChange = { drawerQuery = it },
                modifier = Modifier.weight(1f).padding(horizontal = 8.dp, vertical = 9.dp),
                singleLine = true,
                textStyle = androidx.compose.ui.text.TextStyle(color = palette.text, fontSize = 12.sp),
                decorationBox = { inner -> Box { if (drawerQuery.isBlank()) Text("ابحث عن محادثة أو مشروع...", color = palette.muted, fontSize = 11.sp); inner() } }
            )
            if (drawerQuery.isNotBlank()) IconButton(onClick = { drawerQuery = "" }, modifier = Modifier.size(26.dp)) { Icon(Icons.Default.Close, null, tint = palette.dim, modifier = Modifier.size(15.dp)) }
        }
        Row(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("المشاريع", color = palette.primary, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            IconButton(onClick = onCreateProject, modifier = Modifier.size(30.dp)) { Icon(Icons.Default.CreateNewFolder, null, tint = palette.primary) }
        }
        if (state.projects.isNotEmpty()) {
            state.projects.forEach { project ->
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Folder, null, tint = palette.secondary, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(project.title, Modifier.weight(1f), color = palette.text, fontSize = 13.sp, maxLines = 1)
                    IconButton(onClick = { onNewInProject(project.id) }, modifier = Modifier.size(28.dp)) { Icon(Icons.Default.Add, null, tint = palette.primary, modifier = Modifier.size(16.dp)) }
                    IconButton(onClick = { onDeleteProject(project) }, modifier = Modifier.size(28.dp)) { Icon(Icons.Default.DeleteOutline, null, tint = palette.muted, modifier = Modifier.size(15.dp)) }
                }
                state.conversations.filter { it.projectId == project.id && !it.archived && (drawerQuery.isBlank() || it.title.contains(drawerQuery, true)) }.forEach { conversation ->
                    ConversationRow(conversation, state.selectedConversationId, palette, state.projects, onSelect, onArchive, onPin, onDelete, onRename, onMove, indented = true)
                }
            }
        } else {
            Text("أنشئ مشروعاً لتنظيم المحادثات حسب الموضوع.", color = palette.muted, fontSize = 11.sp, modifier = Modifier.padding(vertical = 6.dp))
        }
        Text("المحادثات", color = palette.primary, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 14.dp, bottom = 6.dp))
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            items(filteredActive.filter { it.projectId == null }, key = { it.id }) { item ->
                ConversationRow(item, state.selectedConversationId, palette, state.projects, onSelect, onArchive, onPin, onDelete, onRename, onMove)
            }
            if (filteredArchived.isNotEmpty()) {
                item { Text("الأرشيف", color = palette.dim, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 14.dp, bottom = 5.dp)) }
                items(filteredArchived, key = { "archived-${it.id}" }) { item ->
                    ConversationRow(item, state.selectedConversationId, palette, state.projects, onSelect, onArchive, onPin, onDelete, onRename, onMove)
                }
            }
            if (drawerQuery.isNotBlank() && filteredActive.isEmpty() && filteredArchived.isEmpty()) {
                item { Text("لا توجد محادثة مطابقة لبحثك.", color = palette.muted, fontSize = 11.sp, modifier = Modifier.padding(vertical = 12.dp)) }
            }
        }
        Divider(color = palette.dim.copy(alpha = .2f))
        Row(Modifier.fillMaxWidth().clickable(onClick = onSettings).padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Settings, null, tint = palette.dim)
            Spacer(Modifier.width(9.dp)); Text("الإعدادات", color = palette.text, fontSize = 13.sp)
        }
        Text("𝙋𝙧𝙤𝙜𝙧𝙖𝙢𝙢𝙚𝙧: 𝙉5𝘾𝙍4", color = palette.muted, fontSize = 9.sp, modifier = Modifier.align(Alignment.CenterHorizontally))
        Text("𝘾𝙤𝙪𝙣𝙩𝙧𝙮: 𝙈𝙚𝙨𝙤𝙥𝙤𝙩𝙖𝙢𝙞𝙖 (𝙄𝙧𝙖𝙦)", color = palette.muted.copy(alpha = .72f), fontSize = 9.sp, modifier = Modifier.align(Alignment.CenterHorizontally))
        Text("𝙂𝙤𝙫𝙚𝙧𝙣𝙤𝙧𝙖𝙩𝙚: 𝙐𝙣𝙞𝙩𝙚𝙙 𝙆𝙞𝙣𝙜𝙙𝙤𝙢 𝙤𝙛 𝙈𝙖𝙮𝙨𝙖𝙣", color = palette.muted.copy(alpha = .72f), fontSize = 9.sp, modifier = Modifier.align(Alignment.CenterHorizontally))
    }
}

@Composable
private fun ConversationRow(
    conversation: Conversation,
    selectedId: String,
    palette: SidraPalette,
    projects: List<SidraProject>,
    onSelect: (String) -> Unit,
    onArchive: (Conversation) -> Unit,
    onPin: (Conversation) -> Unit,
    onDelete: (Conversation) -> Unit,
    onRename: (Conversation) -> Unit,
    onMove: (Conversation, String?) -> Unit,
    indented: Boolean = false
) {
    var expanded by remember(conversation.id) { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().padding(start = if (indented) 18.dp else 0.dp).clip(RoundedCornerShape(12.dp))
            .background(if (selectedId == conversation.id) palette.primary.copy(alpha = .14f) else Color.Transparent)
            .clickable { onSelect(conversation.id) }.padding(start = 10.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(if (conversation.archived) Icons.Default.Archive else Icons.Default.ChatBubbleOutline, null, tint = if (selectedId == conversation.id) palette.primary else palette.dim, modifier = Modifier.size(17.dp))
        Spacer(Modifier.width(8.dp))
        Text(conversation.title, Modifier.weight(1f), color = palette.text, fontSize = 12.sp, maxLines = 1)
        if (conversation.pinned) Icon(Icons.Default.PushPin, null, tint = palette.warning, modifier = Modifier.size(12.dp))
        Box {
            IconButton(onClick = { expanded = true }, modifier = Modifier.size(26.dp)) { Icon(Icons.Default.MoreVert, null, tint = palette.dim, modifier = Modifier.size(17.dp)) }
            DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
                DropdownMenuItem(text = { Text("إعادة تسمية") }, onClick = { expanded = false; onRename(conversation) }, leadingIcon = { Icon(Icons.Default.Edit, null) })
                DropdownMenuItem(text = { Text(if (conversation.pinned) "إلغاء التثبيت" else "تثبيت") }, onClick = { expanded = false; onPin(conversation) }, leadingIcon = { Icon(Icons.Default.PushPin, null) })
                DropdownMenuItem(text = { Text(if (conversation.archived) "استعادة" else "أرشفة") }, onClick = { expanded = false; onArchive(conversation) }, leadingIcon = { Icon(Icons.Default.Archive, null) })
                if (conversation.projectId != null) DropdownMenuItem(text = { Text("إزالة من المشروع") }, onClick = { expanded = false; onMove(conversation, null) }, leadingIcon = { Icon(Icons.Default.FolderOpen, null) })
                projects.filter { it.id != conversation.projectId }.forEach { project ->
                    DropdownMenuItem(text = { Text("نقل إلى ${project.title}") }, onClick = { expanded = false; onMove(conversation, project.id) }, leadingIcon = { Icon(Icons.Default.Folder, null) })
                }
                DropdownMenuItem(text = { Text("حذف") }, onClick = { expanded = false; onDelete(conversation) }, leadingIcon = { Icon(Icons.Default.Delete, null) })
            }
        }
    }
}

@Composable
private fun ChatArea(
    messages: List<ChatMessage>,
    streamingReply: String?,
    typing: Boolean,
    settings: UserSettings,
    palette: SidraPalette,
    onPin: (ChatMessage) -> Unit,
    onLike: (ChatMessage) -> Unit,
    onDislike: (ChatMessage) -> Unit,
    onTranslate: (String) -> Unit,
    onSpeak: (String) -> Unit,
    onCopy: (String) -> Unit,
    onShare: (String) -> Unit,
    onReply: (ChatMessage) -> Unit,
    onEdit: (ChatMessage) -> Unit,
    onDelete: (ChatMessage) -> Unit,
    onRegenerate: () -> Unit,
    onBranch: (ChatMessage) -> Unit,
    onFollowUp: (String) -> Unit
) {
    val listState = rememberLazyListState()
    val gap = when (settings.density) { "spacious" -> 18.dp; "balanced" -> 12.dp; else -> 7.dp }
    val latestAssistantId = messages.lastOrNull()?.takeIf { it.sender != "user" }?.id
    // Animate only when a new message/typing row appears. During streamed text, use
    // a cheap direct scroll instead of restarting an animated scroll for every chunk.
    LaunchedEffect(messages.lastOrNull()?.id, typing, streamingReply == null) {
        val lastIndex = messages.size + if (streamingReply != null || typing) 1 else 0
        if (lastIndex > 0) {
            if (settings.reduceMotion) listState.scrollToItem(lastIndex - 1)
            else listState.animateScrollToItem(lastIndex - 1)
        }
    }
    LaunchedEffect(streamingReply?.length) {
        if (streamingReply != null) {
            val lastIndex = messages.size
            if (lastIndex > 0) listState.scrollToItem(lastIndex)
        }
    }
    if (messages.isEmpty() && streamingReply == null && !typing) {
        EmptyWelcome(palette)
    } else {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(gap)
        ) {
            items(messages, key = { it.id }) { message ->
                val reply = messages.firstOrNull { it.id == message.replyToMessageId }?.text
                MessageBubble(
                    message, reply, settings, palette,
                    onPin, onLike, onDislike, onTranslate, onSpeak, onCopy, onShare, onReply, onEdit, onDelete,
                    canRegenerate = message.id == latestAssistantId,
                    onRegenerate = onRegenerate,
                    onBranch = onBranch,
                    onFollowUp = onFollowUp
                )
            }
            if (typing) item(key = "sidra-typing") { TypingIndicator(palette, settings.reduceMotion) }
            if (streamingReply != null) item(key = "sidra-streaming") { StreamingBubble(streamingReply, settings, palette, onCopy) }
        }
    }
}

@Composable
private fun EmptyWelcome(palette: SidraPalette) {
    Column(Modifier.fillMaxSize().padding(horizontal = 25.dp, vertical = 30.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(88.dp).clip(RoundedCornerShape(30.dp)).background(Brush.linearGradient(listOf(palette.secondary, palette.primary))), contentAlignment = Alignment.Center) {
            Icon(Icons.Default.AutoAwesome, null, tint = Color.White, modifier = Modifier.size(42.dp))
        }
        Spacer(Modifier.height(22.dp))
        Text("أهلاً، أنا سيدرا", color = palette.text, fontSize = 25.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(7.dp))
        Text("مساعدتك للمعرفة والتعلّم وتنظيم الأفكار", color = palette.dim, fontSize = 13.sp)
        Spacer(Modifier.height(25.dp))
        listOf("اشرح لي فكرة بطريقة مبسطة", "ساعدني في كتابة نص", "ابحث عن معلومة لا تعرفها قاعدة المعرفة").forEachIndexed { index, label ->
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(15.dp)).background(palette.surface.copy(alpha = .72f)).border(1.dp, palette.muted.copy(alpha = .35f), RoundedCornerShape(15.dp)).padding(horizontal = 14.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(listOf(Icons.Default.Lightbulb, Icons.Default.EditNote, Icons.Default.Public)[index], null, tint = palette.primary, modifier = Modifier.size(19.dp))
                Spacer(Modifier.width(11.dp))
                Text(label, color = palette.text, fontSize = 12.sp)
                Spacer(Modifier.weight(1f))
                Icon(Icons.Default.ArrowBackIosNew, null, tint = palette.muted, modifier = Modifier.size(13.dp))
            }
        }
    }
}

@Composable
private fun TypingIndicator(palette: SidraPalette, reduceMotion: Boolean) {
    val alphas = if (reduceMotion) {
        listOf(.8f, .8f, .8f)
    } else {
        val transition = rememberInfiniteTransition(label = "sidra-typing")
        val a by transition.animateFloat(.2f, 1f, infiniteRepeatable(tween(450), RepeatMode.Reverse), label = "a")
        val b by transition.animateFloat(.2f, 1f, infiniteRepeatable(tween(450, delayMillis = 120), RepeatMode.Reverse), label = "b")
        val c by transition.animateFloat(.2f, 1f, infiniteRepeatable(tween(450, delayMillis = 240), RepeatMode.Reverse), label = "c")
        listOf(a, b, c)
    }
    Surface(color = palette.surface, shape = RoundedCornerShape(18.dp), shadowElevation = 2.dp) {
        Row(Modifier.padding(horizontal = 13.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
            alphas.forEach { alpha -> Box(Modifier.size(6.dp).clip(CircleShape).background(palette.primary.copy(alpha = alpha))) }
            Spacer(Modifier.width(9.dp))
            Text("سيدرا تكتب…", color = palette.dim, fontSize = 12.sp)
        }
    }
}

@Composable
private fun MessageBubble(
    message: ChatMessage,
    replyText: String?,
    settings: UserSettings,
    palette: SidraPalette,
    onPin: (ChatMessage) -> Unit,
    onLike: (ChatMessage) -> Unit,
    onDislike: (ChatMessage) -> Unit,
    onTranslate: (String) -> Unit,
    onSpeak: (String) -> Unit,
    onCopy: (String) -> Unit,
    onShare: (String) -> Unit,
    onReply: (ChatMessage) -> Unit,
    onEdit: (ChatMessage) -> Unit,
    onDelete: (ChatMessage) -> Unit,
    canRegenerate: Boolean,
    onRegenerate: () -> Unit,
    onBranch: (ChatMessage) -> Unit,
    onFollowUp: (String) -> Unit
) {
    val user = message.sender == "user"
    var menuExpanded by remember(message.id) { mutableStateOf(false) }
    var confirmDelete by remember(message.id) { mutableStateOf(false) }
    val style = if (user) settings.userMessageStyle else settings.assistantMessageStyle
    val radius = if (style == "minimal") 18 else settings.bubbleRadius
    val shape = RoundedCornerShape(
        topStart = radius.dp, topEnd = radius.dp,
        bottomStart = if (user) 6.dp else radius.dp,
        bottomEnd = if (user) radius.dp else 6.dp
    )
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val maxBubble = if (user) maxWidth * .84f else maxWidth
        Column(
            horizontalAlignment = if (user xor settings.reverseMessages) Alignment.End else Alignment.Start,
            modifier = Modifier.fillMaxWidth()
        ) {
            if (!user) {
                Row(
                    modifier = Modifier.padding(start = 2.dp, bottom = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(Modifier.size(27.dp).clip(RoundedCornerShape(9.dp)).background(Brush.linearGradient(listOf(palette.secondary, palette.primary))), contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = Color.White, modifier = Modifier.size(15.dp))
                    }
                    Text("سيدرا", color = palette.text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Surface(color = palette.primary.copy(alpha = .12f), shape = RoundedCornerShape(20.dp)) {
                        Text("مساعدة ذكية", Modifier.padding(horizontal = 8.dp, vertical = 3.dp), color = palette.primary, fontSize = 9.sp)
                    }
                }
            }
            Column(
                // Both user and assistant bubbles measure to their content width,
                // while widthIn keeps long messages inside a predictable screen bound.
                Modifier.widthIn(max = maxBubble).wrapContentWidth()
                    .then(if (style == "outline" || !user) Modifier.border(1.dp, if (user) bubbleTintColor(settings.userBubbleTint, palette, true).copy(alpha = .35f) else palette.muted.copy(alpha = .35f), shape) else Modifier)
                    .shadow(if (user && style != "minimal") 3.dp else 0.dp, shape)
                    .clip(shape)
                    .background(if (user) bubbleBrush(true, style, palette, settings.userBubbleTint) else Brush.linearGradient(listOf(palette.surface.copy(alpha = .82f), palette.surface2.copy(alpha = .65f))), shape)
                    .padding(horizontal = if (settings.density == "spacious") 17.dp else 14.dp, vertical = if (settings.density == "spacious") 13.dp else 11.dp)
            ) {
                if (!replyText.isNullOrBlank()) {
                    Surface(color = palette.primary.copy(alpha = .12f), shape = RoundedCornerShape(9.dp), modifier = Modifier.wrapContentWidth()) {
                        Text(replyText.take(110), Modifier.padding(8.dp), color = if (user) Color.White.copy(alpha = .9f) else palette.dim, fontSize = 10.sp, maxLines = 2)
                    }
                    Spacer(Modifier.height(8.dp))
                }
                message.attachmentUri?.let { uri ->
                    AsyncImage(model = android.net.Uri.parse(uri), contentDescription = "المرفق", modifier = Modifier.fillMaxWidth().heightIn(max = 230.dp).clip(RoundedCornerShape(13.dp)))
                    Spacer(Modifier.height(8.dp))
                }
                SelectionContainer {
                    if (user) Text(message.text, color = Color.White, fontSize = settings.fontSize.sp, lineHeight = (settings.fontSize * settings.lineHeight).sp, fontFamily = nativeFont(settings.font))
                    else MarkdownBody(message.text, settings, palette)
                }
                Row(Modifier.wrapContentWidth().padding(top = 7.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                    if (message.editedAt != null) Text("معدلة · ", color = if (user) Color.White.copy(alpha = .65f) else palette.muted, fontSize = 9.sp)
                    Text(SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(message.timestamp)), color = if (user) Color.White.copy(alpha = .7f) else palette.muted, fontSize = 9.sp)
                    if (message.pinned) { Spacer(Modifier.width(4.dp)); Icon(Icons.Default.PushPin, null, tint = palette.warning, modifier = Modifier.size(12.dp)) }
                    Box {
                        IconButton(onClick = { menuExpanded = true }, modifier = Modifier.size(25.dp)) { Icon(Icons.Default.MoreHoriz, null, tint = if (user) Color.White.copy(alpha = .8f) else palette.muted, modifier = Modifier.size(18.dp)) }
                        DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                            DropdownMenuItem(text = { Text("نسخ") }, leadingIcon = { Icon(Icons.Default.ContentCopy, null) }, onClick = { menuExpanded = false; onCopy(message.text) })
                            DropdownMenuItem(text = { Text("مشاركة") }, leadingIcon = { Icon(Icons.Default.Share, null) }, onClick = { menuExpanded = false; onShare(message.text) })
                            DropdownMenuItem(text = { Text("اقتباس والرد") }, leadingIcon = { Icon(Icons.Default.Reply, null) }, onClick = { menuExpanded = false; onReply(message) })
                            DropdownMenuItem(text = { Text("إنشاء فرع من هنا") }, leadingIcon = { Icon(Icons.Default.CallSplit, null) }, onClick = { menuExpanded = false; onBranch(message) })
                            if (!user) {
                                DropdownMenuItem(text = { Text("اشرح بطريقة مبسطة") }, leadingIcon = { Icon(Icons.Default.Lightbulb, null) }, onClick = { menuExpanded = false; onFollowUp("اشرح إجابتك السابقة بطريقة مبسطة وبمثال واضح:\n\n${message.text}") })
                                DropdownMenuItem(text = { Text("شرح تقني وتفصيلي") }, leadingIcon = { Icon(Icons.Default.MenuBook, null) }, onClick = { menuExpanded = false; onFollowUp("قدّم شرحاً تقنياً وتفصيلياً لإجابتك السابقة، وعرّف المصطلحات وناقش الحالات الحدية:\n\n${message.text}") })
                                DropdownMenuItem(text = { Text("أمثلة عملية") }, leadingIcon = { Icon(Icons.Default.Code, null) }, onClick = { menuExpanded = false; onFollowUp("قدّم أمثلة عملية إضافية مرتبطة بإجابتك السابقة، مع شرح كيفية تطبيق كل مثال:\n\n${message.text}") })
                            }
                            if (user) DropdownMenuItem(text = { Text("تعديل وإعادة الإرسال") }, leadingIcon = { Icon(Icons.Default.Edit, null) }, onClick = { menuExpanded = false; onEdit(message) })
                            DropdownMenuItem(text = { Text(if (message.pinned) "إلغاء التثبيت" else "تثبيت") }, leadingIcon = { Icon(Icons.Default.PushPin, null) }, onClick = { menuExpanded = false; onPin(message) })
                            if (!user && canRegenerate) DropdownMenuItem(text = { Text("إعادة إنشاء الرد") }, leadingIcon = { Icon(Icons.Default.Refresh, null) }, onClick = { menuExpanded = false; onRegenerate() })
                            DropdownMenuItem(text = { Text("حذف") }, leadingIcon = { Icon(Icons.Default.DeleteOutline, null) }, onClick = { menuExpanded = false; confirmDelete = true })
                        }
                    }
                }
            }
            if (!user) {
                Row(Modifier.fillMaxWidth().padding(start = 2.dp, top = 5.dp), horizontalArrangement = Arrangement.Start, verticalAlignment = Alignment.CenterVertically) {
                    CompactAction("نسخ", palette, Icons.Default.ContentCopy) { onCopy(message.text) }
                    CompactAction(if (message.feedback == 1) "مفيد ✓" else "مفيد", palette, Icons.Default.ThumbUp) { onLike(message) }
                    CompactAction(if (message.feedback == -1) "غير مفيد ✓" else "تقييم", palette, Icons.Default.ThumbDown) { onDislike(message) }
                    CompactAction("ترجمة", palette, Icons.Default.Translate) { onTranslate(message.text) }
                    CompactAction("استماع", palette, Icons.Default.VolumeUp) { onSpeak(message.text) }
                }
            }
        }
    }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("حذف الرسالة؟") },
        text = { Text("سيتم حذف هذه الرسالة من المحادثة الحالية.") },
        confirmButton = { TextButton(onClick = { confirmDelete = false; onDelete(message) }) { Text("حذف") } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("إلغاء") } }
    )
}

private fun bubbleTintColor(id: String, palette: SidraPalette, user: Boolean): Color = when (id) {
    "violet" -> Color(0xFF7650C8)
    "blue" -> Color(0xFF2864B8)
    "green" -> Color(0xFF237B5A)
    "gold" -> Color(0xFF8A6732)
    "rose" -> Color(0xFF9B426B)
    "cyan" -> Color(0xFF176F83)
    "slate" -> Color(0xFF4A5568)
    else -> if (user) palette.userBubbleEnd else palette.botBubble
}

private fun bubbleBrush(user: Boolean, style: String, palette: SidraPalette, tint: String = "default"): Brush {
    val base = bubbleTintColor(tint, palette, user)
    return when {
        style == "gradient" && user -> Brush.linearGradient(listOf(if (tint == "default") palette.userBubbleStart else base.copy(alpha = .88f), base))
        style == "gradient" && !user -> Brush.linearGradient(listOf(base, palette.surface2))
        style == "classic" && user -> Brush.linearGradient(listOf(base, base))
        style == "classic" && !user -> Brush.linearGradient(listOf(base, base))
        style == "minimal" && user -> Brush.linearGradient(listOf(base.copy(alpha = .16f), base.copy(alpha = .16f)))
        style == "minimal" && !user -> Brush.linearGradient(listOf(Color.Transparent, Color.Transparent))
        else -> Brush.linearGradient(listOf(base.copy(alpha = .20f), base.copy(alpha = .20f)))
    }
}

@Composable
private fun CompactAction(label: String, palette: SidraPalette, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    TextButton(onClick = onClick, contentPadding = PaddingValues(horizontal = 5.dp, vertical = 0.dp), modifier = Modifier.height(28.dp)) {
        Icon(icon, null, tint = palette.dim, modifier = Modifier.size(12.dp))
        Spacer(Modifier.width(3.dp))
        Text(label, color = palette.dim, fontSize = 9.sp)
    }
}

@Composable
private fun StreamingBubble(text: String, settings: UserSettings, palette: SidraPalette, onCopy: (String) -> Unit) {
    val style = settings.assistantMessageStyle
    val shape = RoundedCornerShape(if (style == "minimal") 14.dp else settings.bubbleRadius.dp)
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.Start) {
        Column(Modifier.widthIn(max = 340.dp)
            .then(if (style == "outline") Modifier.border(1.dp, palette.dim, shape) else Modifier)
            .shadow(if (style == "minimal") 0.dp else 1.dp, shape).clip(shape)
            .background(bubbleBrush(false, style, palette, settings.assistantBubbleTint), shape).padding(horizontal = 14.dp, vertical = 11.dp)) {
            if (text.isEmpty()) Text("▍", color = palette.primary, fontSize = 16.sp)
            else MarkdownBody(text, settings, palette)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("سيدرا · تكتب الرد", Modifier.padding(start = 7.dp, top = 3.dp), color = palette.muted, fontSize = 10.sp)
            if (text.isNotBlank()) TextButton(onClick = { onCopy(text) }, contentPadding = PaddingValues(4.dp)) { Text("نسخ", fontSize = 9.sp) }
        }
    }
}

@Composable
private fun MarkdownBody(text: String, settings: UserSettings, palette: SidraPalette) {
    val blocks = text.split("```")
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        blocks.forEachIndexed { index, block ->
            if (index % 2 == 1) {
                Surface(color = palette.background.copy(alpha = .75f), shape = RoundedCornerShape(9.dp), modifier = Modifier.fillMaxWidth()) {
                    Text(block.trim(), Modifier.padding(10.dp), color = palette.text, fontSize = (settings.fontSize - 1).sp, fontFamily = FontFamily.Monospace, lineHeight = (settings.fontSize * 1.4f).sp)
                }
            } else {
                block.lines().forEach { line ->
                    val clean = line.trimEnd()
                    if (clean.isBlank()) Spacer(Modifier.height(2.dp))
                    else {
                        val isHeading = clean.startsWith("#")
                        val isBullet = clean.startsWith("- ") || clean.startsWith("* ")
                        val shown = when {
                            clean.startsWith("### ") -> clean.removePrefix("### ")
                            clean.startsWith("## ") -> clean.removePrefix("## ")
                            clean.startsWith("# ") -> clean.removePrefix("# ")
                            isBullet -> "•  ${clean.drop(2)}"
                            clean.startsWith("> ") -> "❝ ${clean.drop(2)}"
                            else -> clean
                        }
                        Text(
                            inlineMarkdown(shown), color = if (isHeading) palette.primary else palette.text,
                            fontSize = if (isHeading) (settings.fontSize + 1).sp else settings.fontSize.sp,
                            fontWeight = if (isHeading) FontWeight.Bold else FontWeight.Normal,
                            lineHeight = (settings.fontSize * settings.lineHeight).sp,
                            fontFamily = nativeFont(settings.font)
                        )
                    }
                }
            }
        }
    }
}

private fun inlineMarkdown(source: String): AnnotatedString {
    val pattern = Regex("(\\*\\*.+?\\*\\*|`.+?`|\\*.+?\\*)")
    return buildAnnotatedString {
        var current = 0
        pattern.findAll(source).forEach { match ->
            append(source.substring(current, match.range.first))
            val token = match.value
            when {
                token.startsWith("**") -> { pushStyle(SpanStyle(fontWeight = FontWeight.Bold)); append(token.removePrefix("**").removeSuffix("**")); pop() }
                token.startsWith("`") -> { pushStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = Color(0x223F8BE8))); append(token.removePrefix("`").removeSuffix("`")); pop() }
                else -> { pushStyle(SpanStyle(fontWeight = FontWeight.Medium)); append(token.removePrefix("*").removeSuffix("*")); pop() }
            }
            current = match.range.last + 1
        }
        append(source.substring(current))
    }
}

@Composable
private fun Composer(
    input: String,
    onInput: (String) -> Unit,
    selectedImage: android.net.Uri?,
    onRemoveImage: () -> Unit,
    replyingTo: ChatMessage?,
    onClearReply: () -> Unit,
    palette: SidraPalette,
    canSend: Boolean,
    isGenerating: Boolean,
    onSend: (String) -> Boolean,
    onStop: () -> Unit,
    onAttach: () -> Unit,
    onAttachFile: () -> Unit,
    onEmoji: () -> Unit,
    onMic: () -> Unit
) {
    val submitCurrent = {
        if (canSend && (input.isNotBlank() || selectedImage != null)) {
            val accepted = onSend(input)
            if (accepted) onInput("")
        }
    }
    Column(Modifier.fillMaxWidth().background(palette.panel).padding(start = 10.dp, end = 10.dp, top = 7.dp, bottom = 8.dp)) {
        if (replyingTo != null) {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(palette.surface).padding(horizontal = 9.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Reply, null, tint = palette.primary, modifier = Modifier.size(15.dp))
                Text("الرد على: ${replyingTo.text.take(65)}", Modifier.weight(1f), color = palette.dim, fontSize = 10.sp, maxLines = 1)
                IconButton(onClick = onClearReply, modifier = Modifier.size(24.dp)) { Icon(Icons.Default.Close, null, tint = palette.dim, modifier = Modifier.size(14.dp)) }
            }
            Spacer(Modifier.height(5.dp))
        }
        if (selectedImage != null) {
            Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                AsyncImage(selectedImage, null, modifier = Modifier.size(46.dp).clip(RoundedCornerShape(9.dp)))
                Text("صورة مرفقة · سيتم تحليلها عبر مزود الذكاء الاصطناعي", Modifier.weight(1f).padding(horizontal = 8.dp), color = palette.dim, fontSize = 10.sp)
                IconButton(onClick = onRemoveImage) { Icon(Icons.Default.Close, null, tint = palette.dim) }
            }
        }
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                Modifier.weight(1f).clip(RoundedCornerShape(23.dp)).background(palette.surface)
                    .border(1.dp, palette.text.copy(alpha = .07f), RoundedCornerShape(23.dp)).padding(horizontal = 5.dp, vertical = 5.dp),
                verticalAlignment = Alignment.Bottom
            ) {
                IconButton(onClick = onAttach, modifier = Modifier.size(34.dp)) { Icon(Icons.Default.AddPhotoAlternate, null, tint = palette.dim, modifier = Modifier.size(19.dp)) }
                IconButton(onClick = onAttachFile, modifier = Modifier.size(34.dp)) { Icon(Icons.Default.AttachFile, null, tint = palette.dim, modifier = Modifier.size(17.dp)) }
                BasicTextField(
                    value = input, onValueChange = onInput,
                    modifier = Modifier.weight(1f).heightIn(min = 36.dp, max = 128.dp).padding(horizontal = 4.dp, vertical = 8.dp),
                    textStyle = androidx.compose.ui.text.TextStyle(color = palette.text, fontSize = 14.sp, lineHeight = 20.sp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { submitCurrent() }),
                    decorationBox = { inner -> Box { if (input.isEmpty()) Text("اكتب رسالتك...", color = palette.muted, fontSize = 13.sp); inner() } }
                )
                IconButton(onClick = onEmoji, modifier = Modifier.size(34.dp)) { Icon(Icons.Default.EmojiEmotions, null, tint = palette.dim, modifier = Modifier.size(18.dp)) }
                IconButton(onClick = onMic, modifier = Modifier.size(34.dp)) { Icon(Icons.Default.Mic, null, tint = palette.dim, modifier = Modifier.size(18.dp)) }
            }
            if (isGenerating) {
                FilledIconButton(onClick = onStop, modifier = Modifier.size(44.dp), colors = IconButtonDefaults.filledIconButtonColors(containerColor = palette.danger)) {
                    Icon(Icons.Default.Stop, null, tint = Color.White)
                }
            } else {
                FilledIconButton(
                    onClick = { submitCurrent() },
                    enabled = canSend && (input.isNotBlank() || selectedImage != null),
                    modifier = Modifier.size(44.dp),
                    colors = IconButtonDefaults.filledIconButtonColors(containerColor = palette.primary, disabledContainerColor = palette.surface2)
                ) { Icon(Icons.Default.Send, null, tint = Color.White) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsSheet(
    state: SidraState,
    palette: SidraPalette,
    onClose: () -> Unit,
    onTheme: (String) -> Unit,
    onFont: (String) -> Unit,
    onFontSize: (Int) -> Unit,
    onLineHeight: (Float) -> Unit,
    onBubble: (Int) -> Unit,
    onWeather: (String) -> Unit,
    onAccent: (String) -> Unit,
    onUserMessageStyle: (String) -> Unit,
    onAssistantMessageStyle: (String) -> Unit,
    onUserBubbleTint: (String) -> Unit,
    onAssistantBubbleTint: (String) -> Unit,
    onDensity: (String) -> Unit,
    onVoiceSpeed: (Float) -> Unit,
    onReduceMotion: (Boolean) -> Unit,
    onWallpaper: (String) -> Unit,
    onReverse: () -> Unit,
    onClearChat: () -> Unit,
    onClearMemory: () -> Unit,
    onImport: () -> Unit,
    onImportBackup: () -> Unit,
    onExportBackup: () -> Unit,
    onExportText: () -> Unit,
    onExportPdf: () -> Unit,
    onGame: (String) -> Unit,
    onDownloadLocalModel: () -> Unit,
    onDeleteLocalModel: () -> Unit,
    onPickProfileImage: () -> Unit,
    onClearProfileImage: () -> Unit,
    onPickChatWallpaper: () -> Unit,
    onClearChatWallpaper: () -> Unit,
    onWebSearchEnabled: (Boolean) -> Unit,
    onSearxngBaseUrl: (String) -> Unit,
    onLocalQwenEnabled: (Boolean) -> Unit,
    onCustomAccent: (String) -> Unit,
    onInterfaceStyle: (String) -> Unit,
    onAssistantMode: (String) -> Unit,
    onAutoReadReplies: (Boolean) -> Unit,
    onSpeechLanguage: (String) -> Unit,
    onTaskReminders: (Boolean) -> Unit
) {
    val systemDarkTheme = isSystemInDarkTheme()
    var settingsSearch by rememberSaveable { mutableStateOf("") }
    var settingsCategory by rememberSaveable { mutableStateOf("all") }
    fun matchesSettings(vararg terms: String): Boolean = settingsSearch.isBlank() || terms.any { it.contains(settingsSearch.trim(), ignoreCase = true) }
    val showAppearance = (settingsCategory == "all" || settingsCategory == "appearance") && matchesSettings("المظهر", "الهوية البصرية", "شكل الرسائل", "الألوان", "الخلفية", "الخط")
    val showInteraction = (settingsCategory == "all" || settingsCategory == "interaction") && matchesSettings("الحركة", "الصوت", "القراءة", "الرسائل", "الإشعارات", "التذكيرات", "اللغة")
    val showAI = (settingsCategory == "all" || settingsCategory == "ai") && matchesSettings("البحث", "الذكاء الاصطناعي", "Qwen", "الوضع", "النموذج", "الإنترنت")
    val showData = (settingsCategory == "all" || settingsCategory == "data") && matchesSettings("الذاكرة", "الملفات", "النسخ الاحتياطي", "البيانات", "الإحصائيات", "الاختبارات")
    ModalBottomSheet(onDismissRequest = onClose, containerColor = palette.surface, contentColor = palette.text, dragHandle = { BottomSheetDefaults.DragHandle(color = palette.dim) }) {
        LazyColumn(Modifier.fillMaxWidth().padding(horizontal = 17.dp), verticalArrangement = Arrangement.spacedBy(9.dp), contentPadding = PaddingValues(bottom = 32.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (state.settings.profileImageUri.isNotBlank()) {
                        AsyncImage(model = state.settings.profileImageUri, contentDescription = "الصورة الشخصية", modifier = Modifier.size(58.dp).clip(CircleShape))
                    } else {
                        Box(Modifier.size(58.dp).clip(CircleShape).background(palette.panel).border(1.dp, palette.primary.copy(alpha = .6f), CircleShape), contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.Person, null, tint = palette.primary, modifier = Modifier.size(30.dp))
                        }
                    }
                    Column(Modifier.weight(1f)) {
                        Text("Sidra Fox · مركز التحكم", color = palette.primary, fontSize = 19.sp, fontWeight = FontWeight.ExtraBold)
                        Text("المظهر، المحادثات، الذكاء الاصطناعي، والبيانات", color = palette.dim, fontSize = 11.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            TextButton(onClick = onPickProfileImage, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)) { Text("اختيار صورة", fontSize = 11.sp) }
                            if (state.settings.profileImageUri.isNotBlank()) TextButton(onClick = onClearProfileImage, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)) { Text("إزالة", fontSize = 11.sp, color = palette.warning) }
                        }
                    }
                }
            }
            item {
                OutlinedTextField(
                    value = settingsSearch,
                    onValueChange = { settingsSearch = it.take(60) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("ابحث عن إعداد") },
                    leadingIcon = { Icon(Icons.Default.Search, null) },
                    trailingIcon = { if (settingsSearch.isNotBlank()) IconButton(onClick = { settingsSearch = "" }) { Icon(Icons.Default.Close, null) } }
                )
                ChoiceChips(
                    listOf("all" to "الكل", "appearance" to "المظهر", "interaction" to "التفاعل", "ai" to "الذكاء", "data" to "البيانات"),
                    settingsCategory
                ) { settingsCategory = it }
            }
            item {
                Surface(color = palette.panel, shape = RoundedCornerShape(18.dp), border = BorderStroke(1.dp, palette.dim.copy(alpha = .16f))) {
                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("معاينة مباشرة", color = palette.primary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            Box(Modifier.clip(RoundedCornerShape(state.settings.bubbleRadius.dp)).background(bubbleBrush(true, state.settings.userMessageStyle, palette, state.settings.userBubbleTint)).padding(horizontal = 12.dp, vertical = 8.dp)) {
                                Text("مرحباً سيدرا", color = if (state.settings.userMessageStyle == "classic" || state.settings.userMessageStyle == "gradient") Color.White else palette.text, fontSize = 12.sp)
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
                            Box(Modifier.clip(RoundedCornerShape(state.settings.bubbleRadius.dp)).background(bubbleBrush(false, state.settings.assistantMessageStyle, palette, state.settings.assistantBubbleTint)).padding(horizontal = 12.dp, vertical = 8.dp)) {
                                Text("أهلاً بك! كيف أساعدك؟", color = palette.text, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
            item {
                Surface(color = palette.panel, shape = RoundedCornerShape(15.dp)) {
                    Column(Modifier.fillMaxWidth().padding(11.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text("تخصيص متكامل", color = palette.primary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        Text("يمكنك معاينة الفقاعات وتغيير الثيم والخلفية والخط والألوان من هذه الصفحة. تُحفظ الاختيارات تلقائياً.", color = palette.dim, fontSize = 10.sp, lineHeight = 15.sp)
                    }
                }
            }
            if (showAppearance) {
            item { SectionTitle("الهوية البصرية", palette) }
            item {
                Surface(
                    color = if (state.settings.theme == "system") palette.primary.copy(alpha = .16f) else palette.panel,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, if (state.settings.theme == "system") palette.primary else palette.dim.copy(alpha = .18f)),
                    modifier = Modifier.fillMaxWidth().clickable { onTheme("system") }
                ) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Settings, null, tint = palette.primary)
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text("اتباع مظهر الجهاز تلقائياً", color = palette.text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Text(if (systemDarkTheme) "النظام يستخدم المظهر الداكن حالياً" else "النظام يستخدم المظهر الفاتح حالياً", color = palette.dim, fontSize = 9.sp)
                        }
                        if (state.settings.theme == "system") Icon(Icons.Default.CheckCircle, null, tint = palette.primary)
                    }
                }
                themes.chunked(2).forEach { pair ->
                    Row(horizontalArrangement = Arrangement.spacedBy(7.dp), modifier = Modifier.padding(bottom = 6.dp)) {
                        pair.forEach { (id, title) ->
                            val themePalette = palettes.getValue(id)
                            Surface(
                                modifier = Modifier.weight(1f).height(48.dp).clickable { onTheme(id) },
                                color = themePalette.background, shape = RoundedCornerShape(12.dp),
                                border = if (state.settings.theme == id) BorderStroke(2.dp, palette.primary) else BorderStroke(1.dp, palette.dim.copy(alpha = .18f))
                            ) {
                                Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.size(12.dp).clip(CircleShape).background(themePalette.primary))
                                    Spacer(Modifier.width(7.dp)); Text(title, color = themePalette.text, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                }
            }
            item { SectionTitle("شكل الرسائل", palette) }
            item {
                Text("فقاعة رسائلك", color = palette.dim, fontSize = 11.sp)
                ChoiceChips(listOf("classic" to "كلاسيكي", "minimal" to "بسيط", "outline" to "محدد", "gradient" to "متدرج"), state.settings.userMessageStyle, onUserMessageStyle)
                Spacer(Modifier.height(6.dp))
                Text("فقاعة ردود سيدرا", color = palette.dim, fontSize = 11.sp)
                ChoiceChips(listOf("classic" to "كلاسيكي", "minimal" to "بسيط", "outline" to "محدد", "gradient" to "متدرج"), state.settings.assistantMessageStyle, onAssistantMessageStyle)
                Spacer(Modifier.height(6.dp))
                Text("لون فقاعاتك", color = palette.dim, fontSize = 11.sp)
                ChoiceChips(listOf("default" to "حسب السمة", "violet" to "بنفسجي", "blue" to "أزرق", "green" to "أخضر", "gold" to "ذهبي", "rose" to "وردي", "cyan" to "سماوي", "slate" to "رمادي"), state.settings.userBubbleTint, onUserBubbleTint)
                Spacer(Modifier.height(6.dp))
                Text("لون ردود سيدرا", color = palette.dim, fontSize = 11.sp)
                ChoiceChips(listOf("default" to "حسب السمة", "violet" to "بنفسجي", "blue" to "أزرق", "green" to "أخضر", "gold" to "ذهبي", "rose" to "وردي", "cyan" to "سماوي", "slate" to "رمادي"), state.settings.assistantBubbleTint, onAssistantBubbleTint)
                Spacer(Modifier.height(7.dp))
                ChoiceChips(listOf("compact" to "مضغوط", "balanced" to "متوازن", "spacious" to "واسع"), state.settings.density, onDensity)
                Spacer(Modifier.height(7.dp))
                Text("حجم الخط: ${state.settings.fontSize}", color = palette.dim, fontSize = 12.sp)
                Slider(value = state.settings.fontSize.toFloat(), onValueChange = { onFontSize(it.roundToInt()) }, valueRange = 12f..24f, steps = 11)
                Text("استدارة الفقاعة: ${state.settings.bubbleRadius}dp", color = palette.dim, fontSize = 12.sp)
                Slider(value = state.settings.bubbleRadius.toFloat(), onValueChange = { onBubble(it.roundToInt()) }, valueRange = 8f..32f, steps = 11)
                Text("ارتفاع السطر: ${"%.2f".format(Locale.US, state.settings.lineHeight)}×", color = palette.dim, fontSize = 12.sp)
                Slider(value = state.settings.lineHeight, onValueChange = onLineHeight, valueRange = 1.2f..2f)
                Text("الخط", color = palette.dim, fontSize = 12.sp)
                ChoiceChips(listOf("cairo" to "افتراضي", "serif" to "سيريف", "sans" to "بلا زوائد", "jetbrains" to "أحادي"), state.settings.font, onFont)
            }
            item { SectionTitle("الألوان والخلفية", palette) }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    listOf("default", "violet", "pink", "blue", "green", "gold", "cyan").forEach { id ->
                        val color = when (id) { "pink" -> Color(0xFFFF6BB0); "blue" -> Color(0xFF4D7CFF); "green" -> Color(0xFF3FB87A); "gold" -> Color(0xFFD4A574); "cyan" -> Color(0xFF22D3EE); "violet" -> Color(0xFFB06BFF); else -> palette.primary }
                        Box(Modifier.size(29.dp).clip(CircleShape).background(color).border(if (state.settings.accent == id) 3.dp else 0.dp, palette.text, CircleShape).clickable { onAccent(id) })
                    }
                }
                Spacer(Modifier.height(8.dp))
                var customAccentField by rememberSaveable(state.settings.customAccentHex) { mutableStateOf(state.settings.customAccentHex) }
                OutlinedTextField(
                    value = customAccentField,
                    onValueChange = { customAccentField = it.take(9) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("لون رئيسي مخصص HEX") },
                    placeholder = { Text("#B06BFF") },
                    trailingIcon = { TextButton(onClick = { onCustomAccent(customAccentField) }) { Text("تطبيق") } }
                )
                Text("نمط البطاقات", color = palette.dim, fontSize = 11.sp)
                ChoiceChips(listOf("glass" to "زجاجي", "flat" to "مسطح", "classic" to "كلاسيكي"), state.settings.interfaceStyle, onInterfaceStyle)
                Spacer(Modifier.height(8.dp))
                ChoiceChips(listOf("plain" to "سادة", "dots" to "نقاط", "grid" to "شبكة"), state.settings.wallpaper, onWallpaper)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = onPickChatWallpaper, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.Image, null); Spacer(Modifier.width(5.dp)); Text("اختيار صورة من الاستوديو")
                    }
                    if (state.settings.chatWallpaperUri.isNotBlank()) OutlinedButton(onClick = onClearChatWallpaper) { Text("إزالة") }
                }
                if (state.settings.chatWallpaperUri.isNotBlank()) {
                    AsyncImage(model = state.settings.chatWallpaperUri, contentDescription = "معاينة خلفية المحادثة", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxWidth().height(100.dp).clip(RoundedCornerShape(13.dp)))
                }
                Spacer(Modifier.height(6.dp))
                ChoiceChips(listOf("none" to "بدون", "rain" to "مطر", "snow" to "ثلج", "stars" to "نجوم", "leaves" to "أوراق"), state.settings.weather, onWeather)
            }
            }
            if (showInteraction) {
            item { SectionTitle("الحركة والصوت", palette) }
            item {
                Text("يظهر الرد كاملاً دفعة واحدة بعد تجهيز الإجابة، مع انتظار لا يقل عن 3 ثوانٍ.", color = palette.dim, fontSize = 11.sp, lineHeight = 16.sp)
                Text("سرعة القراءة الصوتية: ${"%.1f".format(Locale.US, state.settings.voiceSpeed)}×", color = palette.dim, fontSize = 12.sp)
                Slider(value = state.settings.voiceSpeed, onValueChange = onVoiceSpeed, valueRange = .7f..1.5f)
                ToggleSetting("تقليل الحركات والمؤثرات", state.settings.reduceMotion, palette, onReduceMotion)
                ToggleSetting("عكس جهة الرسائل", state.settings.reverseMessages, palette) { onReverse() }
                ToggleSetting("قراءة ردود سيدرا تلقائياً", state.settings.autoReadReplies, palette, onAutoReadReplies)
                Text("لغة الإدخال الصوتي", color = palette.dim, fontSize = 11.sp)
                ChoiceChips(listOf("ar-IQ" to "العربية العراقية", "ar-SA" to "العربية الفصحى", "en-US" to "الإنجليزية"), state.settings.speechLanguage, onSpeechLanguage)
                Spacer(Modifier.height(7.dp))
                SectionTitle("الإشعارات والتذكيرات", palette)
                val reminderPermissionContext = LocalContext.current
                val reminderPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
                    onTaskReminders(granted)
                }
                ToggleSetting("تذكيرات المهام المحلية", state.settings.taskRemindersEnabled, palette) { enabled ->
                    if (enabled && android.os.Build.VERSION.SDK_INT >= 33 &&
                        androidx.core.content.ContextCompat.checkSelfPermission(reminderPermissionContext, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
                    ) {
                        reminderPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        onTaskReminders(enabled)
                    }
                }
                Text("تعمل التذكيرات محلياً عبر منبهات Android، وتتطلب إذن الإشعارات. قد يتغير وقتها بسبب قيود توفير الطاقة، ويعيد التطبيق جدولتها بعد إعادة تشغيل الهاتف.", color = palette.muted, fontSize = 10.sp, lineHeight = 15.sp)
            }
            }
            if (showAI) {
            item { SectionTitle("وضع المساعد", palette) }
            item {
                Text("الوضع الحالي يحدد تعليمات المهمة التي تُرسل إلى Qwen المحلي عند تفعيله.", color = palette.dim, fontSize = 10.sp, lineHeight = 15.sp)
                ChoiceChips(listOf("general" to "عام", "coding" to "مبرمج", "research" to "باحث", "teacher" to "معلم", "writer" to "كاتب", "deep" to "عميق"), state.settings.assistantMode, onAssistantMode)
            }
            item { SectionTitle("البحث التلقائي المجاني عبر الإنترنت", palette) }
            item {
                Text("تبحث سيدرا أولاً في قاعدة المعرفة المحلية. عند غياب الإجابة، تحاول اكتشاف مصادر SearXNG عامة ومجانية تلقائياً، ثم تنتقل إلى مصادر بديلة عند تعطل أحدها. لا يلزم إدخال عنوان خادم.", color = palette.dim, fontSize = 11.sp, lineHeight = 17.sp)
                ToggleSetting("تفعيل البحث التلقائي عند غياب الإجابة", state.settings.webSearchEnabled, palette, onWebSearchEnabled)
                ToggleSetting("وضع عدم الاتصال (إيقاف البحث عبر الإنترنت)", !state.settings.webSearchEnabled, palette) { offline -> onWebSearchEnabled(!offline) }
                var endpoint by rememberSaveable(state.settings.searxngBaseUrl) { mutableStateOf(state.settings.searxngBaseUrl) }
                OutlinedTextField(
                    value = endpoint,
                    onValueChange = { endpoint = it.take(300) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("خادم مخصص (اختياري)") },
                    placeholder = { Text("اتركه فارغاً للاكتشاف التلقائي") },
                    supportingText = { Text("يجب أن يدعم المسار /search?format=json وأن يستخدم HTTPS.") }
                )
                OutlinedButton(onClick = { onSearxngBaseUrl(endpoint.trim()) }, modifier = Modifier.fillMaxWidth(), enabled = endpoint.isBlank() || endpoint.trim().startsWith("https://")) {
                    Icon(Icons.Default.Save, null); Spacer(Modifier.width(6.dp)); Text(if (endpoint.isBlank()) "استخدام المصادر التلقائية" else "حفظ الخادم المخصص")
                }
                if (state.settings.searxngBaseUrl.isBlank()) {
                    Text("الحالة: اكتشاف تلقائي لمصادر البحث المجانية. لا يلزم إعداد عنوان.", color = palette.success, fontSize = 10.sp, lineHeight = 15.sp)
                } else {
                    Text("الخادم المحفوظ: ${state.settings.searxngBaseUrl}", color = palette.success, fontSize = 10.sp)
                }
            }
            item { SectionTitle("ذكاء Qwen2.5 المحلي", palette) }
            item {
                Text("يعمل النموذج داخل الهاتف باستخدام المعالج، ولا يرسل رسائلك إلى API أو خادم محادثة. يحتاج اتصالاً بالإنترنت للتنزيل الأول فقط.", color = palette.dim, fontSize = 11.sp, lineHeight = 17.sp)
                ToggleSetting("السماح لـ Qwen بصياغة الإجابات (اختياري)", state.settings.localQwenEnabled, palette, onLocalQwenEnabled)
                Text("Qwen2.5-0.5B-Instruct · Q3_K_S · حجم الملف نحو 338 MB. احتفظ بنحو 405 MB مساحة حرة (قرابة 386 MiB) شاملة هامش الأمان. يدعم العربية، لكن دقته وقدرته أقل من النماذج الأكبر.", color = palette.muted, fontSize = 10.sp, lineHeight = 15.sp)
                state.localModelError?.takeIf { it.isNotBlank() }?.let { errorText ->
                    Text("آخر خطأ في Qwen: $errorText", color = palette.warning, fontSize = 11.sp, lineHeight = 16.sp)
                }
                if (state.localModelReady) {
                    Text("النموذج مثبت وجاهز للعمل دون إنترنت.", color = palette.success, fontSize = 12.sp)
                    OutlinedButton(onClick = onDeleteLocalModel, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.Delete, null); Spacer(Modifier.width(6.dp)); Text("حذف نموذج Qwen2.5 من الجهاز")
                    }
                } else if (state.localModelDownloading) {
                    Text("جارٍ تنزيل النموذج: ${(state.localModelProgress * 100).toInt()}%", color = palette.primary, fontSize = 12.sp)
                    LinearProgressIndicator(progress = { state.localModelProgress }, modifier = Modifier.fillMaxWidth())
                } else {
                    if (state.localModelPartialBytes > 0L) {
                        val partialMb = state.localModelPartialBytes / (1024L * 1024L)
                        Text("يوجد تنزيل سابق غير مكتمل بحجم ${partialMb} MB. سيحاول التطبيق استكماله عند التنزيل مجدداً.", color = palette.warning, fontSize = 10.sp, lineHeight = 15.sp)
                        OutlinedButton(onClick = onDeleteLocalModel, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Default.Delete, null); Spacer(Modifier.width(6.dp)); Text("حذف التنزيل الجزئي وتحرير المساحة")
                        }
                    }
                    Button(onClick = onDownloadLocalModel, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.Download, null); Spacer(Modifier.width(6.dp)); Text("تنزيل Qwen2.5 وتشغيله محلياً")
                    }
                }
            }
            }
            if (showData) {
            item { SectionTitle("الذاكرة والملفات", palette) }
            item {
                Text("عدد أزواج الأسئلة والأجوبة: ${state.stats.knowledgeCount}", color = palette.dim, fontSize = 12.sp)
                Text(
                    when {
                        state.knowledgeImporting -> "جارٍ تجهيز قاعدة المعرفة: ${(state.knowledgeProgress * 100).toInt()}%"
                        state.knowledgeReady && state.stats.knowledgeCount > 0 -> "قاعدة المعرفة جاهزة للاستخدام دون إنترنت."
                        else -> "تعذر تجهيز القاعدة. راجع رسالة الخطأ ثم أعد تشغيل التطبيق."
                    },
                    color = if (state.knowledgeReady) palette.success else palette.warning,
                    fontSize = 10.sp
                )
                if (state.knowledgeImporting) {
                    LinearProgressIndicator(progress = { state.knowledgeProgress }, modifier = Modifier.fillMaxWidth())
                }
                Button(onClick = onImport, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.UploadFile, null); Spacer(Modifier.width(6.dp)); Text("استيراد ملف TXT أو PDF") }
                OutlinedButton(onClick = onClearMemory, modifier = Modifier.fillMaxWidth()) { Text("مسح قاعدة المعرفة المحلية") }
            }
            item { SectionTitle("النسخ الاحتياطي وإدارة البيانات", palette) }
            item {
                Button(onClick = onExportBackup, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.SaveAlt, null); Spacer(Modifier.width(6.dp)); Text("تصدير نسخة احتياطية") }
                Text("تشمل المحادثات والمشاريع والإعدادات وقاعدة المعرفة. ملفات الصور المرفقة لا تُنسخ داخل ملف JSON وتبقى على الجهاز الأصلي.", color = palette.muted, fontSize = 10.sp, lineHeight = 15.sp)
                OutlinedButton(onClick = onImportBackup, modifier = Modifier.fillMaxWidth()) { Text("استيراد نسخة احتياطية") }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onExportText, modifier = Modifier.weight(1f)) { Icon(Icons.Default.TextSnippet, null); Spacer(Modifier.width(4.dp)); Text("تصدير TXT") }
                    OutlinedButton(onClick = onExportPdf, modifier = Modifier.weight(1f)) { Icon(Icons.Default.PictureAsPdf, null); Spacer(Modifier.width(4.dp)); Text("تصدير PDF") }
                }
                OutlinedButton(onClick = onClearChat, modifier = Modifier.fillMaxWidth()) { Text("مسح رسائل المحادثة الحالية") }
            }
            item { SectionTitle("الاختبارات والإحصائيات", palette) }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { onGame("quiz") }, modifier = Modifier.weight(1f)) { Text("لعبة الأسئلة") }
                    OutlinedButton(onClick = { onGame("challenge") }, modifier = Modifier.weight(1f)) { Text("تحدي السرعة") }
                }
                Text("الأسئلة: ${state.stats.questions}  ·  الإعجابات: ${state.stats.likes}  ·  التقييمات السلبية: ${state.stats.dislikes}", color = palette.dim, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(palette.panel).padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("𝙋𝙧𝙤𝙜𝙧𝙖𝙢𝙢𝙚𝙧: 𝙉5𝘾𝙍4", color = palette.text, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    Text("𝘾𝙤𝙪𝙣𝙩𝙧𝙮: 𝙈𝙚𝙨𝙤𝙥𝙤𝙩𝙖𝙢𝙞𝙖 (𝙄𝙧𝙖𝙦)", color = palette.dim, fontSize = 10.sp)
                    Text("𝙂𝙤𝙫𝙚𝙧𝙣𝙤𝙧𝙖𝙩𝙚: 𝙈𝙖𝙮𝙨𝙖𝙣 · 𝙄𝙧𝙖𝙦", color = palette.dim, fontSize = 10.sp)
                }
                Spacer(Modifier.height(12.dp))
            }
            }
            if (!showAppearance && !showInteraction && !showAI && !showData) {
                item { WorkspaceEmpty("لم نعثر على إعداد يطابق عبارة البحث.", palette) }
            }
        }
    }
}

@Composable
private fun ChoiceChips(options: List<Pair<String, String>>, selected: String, onChoose: (String) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
        options.forEach { (id, label) ->
            FilterChip(selected = selected == id, onClick = { onChoose(id) }, label = { Text(label, fontSize = 10.sp) })
        }
    }
}

@Composable
private fun ToggleSetting(label: String, checked: Boolean, palette: SidraPalette, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), color = palette.text, fontSize = 12.sp)
        Switch(checked, onCheckedChange = onChange)
    }
}

@Composable
private fun TextEntryDialog(title: String, label: String, value: String, onValueChange: (String) -> Unit, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(value, onValueChange, label = { Text(label) }, singleLine = true) },
        confirmButton = { TextButton(onClick = onConfirm, enabled = value.isNotBlank()) { Text("حفظ") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("إلغاء") } }
    )
}

private fun buildConversationText(title: String, messages: List<ChatMessage>): String = buildString {
    append("Sidra Fox\n")
    append(title)
    append("\n\n")
    val timeFormat = SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.getDefault())
    messages.forEach { message ->
        append(if (message.sender == "user") "أنت" else "سيدرا")
        append(" · ")
        append(timeFormat.format(Date(message.timestamp)))
        append('\n')
        if (!message.attachmentUri.isNullOrBlank()) append("[صورة مرفقة]\n")
        append(message.text)
        if (message.editedAt != null) append("\n(تم التعديل)")
        append("\n\n")
    }
}

@Composable
private fun nativeFont(id: String): FontFamily = when (id) {
    "serif" -> FontFamily.Serif
    "jetbrains" -> FontFamily.Monospace
    "sans" -> FontFamily.SansSerif
    else -> FontFamily.Default
}

@Composable
private fun SectionTitle(title: String, palette: SidraPalette, modifier: Modifier = Modifier) {
    Text(title, color = palette.primary, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, modifier = modifier.padding(top = 10.dp))
}

@Composable
private fun WallpaperLayer(wallpaper: String, palette: SidraPalette, modifier: Modifier = Modifier) {
    if (wallpaper == "plain") return
    Canvas(modifier) {
        val tint = palette.primary.copy(alpha = .055f)
        when (wallpaper) {
            "dots" -> {
                val step = 24.dp.toPx()
                var y = 0f
                while (y < size.height) {
                    var x = 0f
                    while (x < size.width) {
                        drawCircle(tint, 1.1.dp.toPx(), Offset(x, y))
                        x += step
                    }
                    y += step
                }
            }
            "grid" -> {
                val step = 32.dp.toPx()
                var x = 0f
                while (x < size.width) { drawLine(tint, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx()); x += step }
                var y = 0f
                while (y < size.height) { drawLine(tint, Offset(0f, y), Offset(size.width, y), 1.dp.toPx()); y += step }
            }
        }
    }
}

@Composable
private fun WeatherLayer(weather: String, palette: SidraPalette, modifier: Modifier = Modifier) {
    if (weather == "none") return
    Canvas(modifier) {
        val tint = when (weather) {
            "rain" -> Color(0x887AB6FF)
            "snow" -> Color(0x99FFFFFF)
            "stars" -> Color(0x99FFD86B)
            "leaves" -> Color(0x99D4A574)
            else -> palette.primary.copy(alpha = .15f)
        }
        val count = if (weather == "rain") 70 else 34
        repeat(count) { i ->
            val x = i * 73f % size.width
            val y = i * 137f % size.height
            when (weather) {
                "rain" -> drawLine(tint, Offset(x, y), Offset(x - 5.dp.toPx(), y + 15.dp.toPx()), 1.dp.toPx(), cap = StrokeCap.Round)
                "snow", "stars" -> drawCircle(tint, if (i % 3 == 0) 2.dp.toPx() else 1.2.dp.toPx(), Offset(x, y))
                "leaves" -> drawOval(tint, Offset(x, y), androidx.compose.ui.geometry.Size(4.dp.toPx(), 8.dp.toPx()))
            }
        }
    }
}
