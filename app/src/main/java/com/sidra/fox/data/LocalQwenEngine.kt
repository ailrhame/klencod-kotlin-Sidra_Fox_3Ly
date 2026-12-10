package com.sidra.fox.data

import android.content.Context
import dev.ffmpegkit.llama.Llama
import dev.ffmpegkit.llama.LlamaConfig
import dev.ffmpegkit.llama.LlamaModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import android.os.StatFs
import java.net.HttpURLConnection
import java.net.URL

/** Fully on-device Qwen2.5 inference. Network is used only for the one-time model download. */
class LocalQwenEngine(context: Context) {
    private val appContext = context.applicationContext
    private val modelDir = File(appContext.getExternalFilesDir(null) ?: appContext.filesDir, "sidra-models")
    private val modelFile = File(modelDir, MODEL_FILE)
    private val inferenceMutex = Mutex()
    private var loadedModel: LlamaModel? = null

    fun isModelReady(): Boolean = modelFile.length() > MIN_MODEL_BYTES && hasValidGgufHeader(modelFile)
    fun modelBytes(): Long = if (isModelReady()) modelFile.length() else 0L
    fun partialModelBytes(): Long = File(modelDir, "$MODEL_FILE.part").takeIf { it.isFile }?.length() ?: 0L

    suspend fun download(onProgress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        check(modelDir.exists() || modelDir.mkdirs()) { "تعذر إنشاء مجلد النموذج داخل مساحة التطبيق." }
        check(modelDir.canWrite()) { "لا يملك التطبيق صلاحية الكتابة في مساحة حفظ النموذج." }
        removeLegacyQwen3Files()

        val partial = File(modelDir, "$MODEL_FILE.part")
        val sourceMarker = File(modelDir, "$MODEL_FILE.source")
        val previousSource = runCatching { sourceMarker.readText(Charsets.UTF_8) }.getOrNull()
        if (partial.exists() && previousSource !in MODEL_URLS) {
            check(partial.delete()) { "تعذر تنظيف تنزيل قديم قبل تغيير مصدر النموذج." }
        }
        val firstSourceIndex = previousSource?.let { MODEL_URLS.indexOf(it) }?.takeIf { it >= 0 } ?: 0

        val offsetAtStart = if (partial.exists()) partial.length() else 0L
        val availableBytes = StatFs(modelDir.absolutePath).availableBytes
        val remainingBytes = (EXPECTED_MODEL_BYTES - offsetAtStart).coerceAtLeast(0L)
        val requiredBytes = remainingBytes + MIN_FREE_RESERVE_BYTES
        check(availableBytes >= requiredBytes) {
            val availableMb = availableBytes / 1_000_000L
            val requiredMb = requiredBytes / 1_000_000L
            "المساحة غير كافية لتنزيل Qwen2.5-0.5B. المتاح ${availableMb}MB، والمطلوب الآن نحو ${requiredMb}MB تشمل هامش أمان. حرّر مساحة ثم أعد المحاولة."
        }

        var lastError: Exception? = null
        for (sourceIndex in firstSourceIndex until MODEL_URLS.size) {
            val sourceUrl = MODEL_URLS[sourceIndex]
            currentCoroutineContext().ensureActive()
            if (sourceIndex != firstSourceIndex && partial.exists()) {
                check(partial.delete()) { "تعذر حذف ملف جزئي من مصدر مختلف قبل تجربة المصدر الاحتياطي." }
            }
            sourceMarker.writeText(sourceUrl, Charsets.UTF_8)
            var sourceNotFound = false

            for (attempt in 0..1) {
                currentCoroutineContext().ensureActive()
                val offset = if (partial.exists()) partial.length() else 0L
                val connection = (URL(sourceUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 30_000
                    readTimeout = 120_000
                    instanceFollowRedirects = true
                    useCaches = false
                    requestMethod = "GET"
                    setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) SidraFox/1.5.0")
                    setRequestProperty("Accept", "application/octet-stream")
                    setRequestProperty("Accept-Encoding", "identity")
                    setRequestProperty("Connection", "close")
                    if (offset > 0L) setRequestProperty("Range", "bytes=$offset-")
                }
                try {
                    connection.connect()
                    val status = connection.responseCode
                    if (status == HttpURLConnection.HTTP_NOT_FOUND || status == HttpURLConnection.HTTP_GONE) {
                        throw FileNotFoundException("مصدر النموذج أعاد HTTP $status. سيجرب التطبيق المصدر الاحتياطي تلقائياً.")
                    }
                    if (status == 416) {
                        val rangeHeader = connection.getHeaderField("Content-Range").orEmpty()
                        val totalBytes = Regex("""bytes \*/(\d+)""").find(rangeHeader)?.groupValues?.getOrNull(1)?.toLongOrNull()
                        if (totalBytes != null && offset == totalBytes && offset > MIN_MODEL_BYTES && hasValidGgufHeader(partial)) {
                            promotePartialFile(partial)
                            sourceMarker.delete()
                            onProgress(1f)
                            return@withContext
                        }
                        if (partial.exists() && !partial.delete()) {
                            throw IOException("تعذر حذف تنزيل جزئي غير صالح لاستكماله.")
                        }
                        throw IOException("انتهى مدى الاستكمال الذي يقبله الخادم؛ أعد المحاولة من بداية الملف.")
                    }
                    if (status != HttpURLConnection.HTTP_OK && status != HttpURLConnection.HTTP_PARTIAL) {
                        val serverMessage = runCatching {
                            connection.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText().take(180) }
                        }.getOrNull().orEmpty()
                        throw IOException("تعذر تنزيل النموذج (HTTP $status)${if (serverMessage.isBlank()) "" else ": $serverMessage"}")
                    }

                    val append = offset > 0L && status == HttpURLConnection.HTTP_PARTIAL
                    val existing = if (append) offset else 0L
                    if (!append && partial.exists()) check(partial.delete()) { "تعذر إعادة إنشاء ملف التنزيل الجزئي." }
                    val responseLength = connection.contentLengthLong
                    val expectedTotal = when {
                        responseLength > 0L && append -> existing + responseLength
                        responseLength > 0L -> responseLength
                        else -> EXPECTED_MODEL_BYTES
                    }.coerceAtLeast(existing + 1L)
                    val declaredTotal = if (responseLength > 0L) expectedTotal else -1L

                    BufferedInputStream(connection.inputStream).use { input ->
                        BufferedOutputStream(FileOutputStream(partial, append)).use { output ->
                            val buffer = ByteArray(256 * 1024)
                            var received = existing
                            var lastReport = 0L
                            onProgress((received.toFloat() / expectedTotal.toFloat()).coerceIn(0f, .99f))
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val count = input.read(buffer)
                                if (count < 0) break
                                output.write(buffer, 0, count)
                                received += count
                                if (received - lastReport >= 512L * 1024L) {
                                    onProgress((received.toFloat() / expectedTotal.toFloat()).coerceIn(0f, .99f))
                                    lastReport = received
                                }
                            }
                            output.flush()
                        }
                    }

                    check(partial.length() > MIN_MODEL_BYTES) {
                        "الملف الذي وصل أصغر من نموذج GGUF المتوقع (${partial.length() / 1_000_000L} MB). تحقق من رابط المصدر."
                    }
                    check(declaredTotal <= 0L || partial.length() >= declaredTotal) {
                        "انقطع التنزيل قبل وصول الملف إلى حجمه الكامل (${partial.length() / 1_000_000L} من ${declaredTotal / 1_000_000L} MB). أعد المحاولة لاستكماله."
                    }
                    if (!hasValidGgufHeader(partial)) {
                        partial.delete()
                        throw IOException("الخادم لم يُرجع ملف GGUF صالحاً؛ ربما أعاد صفحة خطأ بدلاً من النموذج.")
                    }
                    promotePartialFile(partial)
                    sourceMarker.delete()
                    onProgress(1f)
                    return@withContext
                } catch (error: Exception) {
                    lastError = error
                    if (error is kotlinx.coroutines.CancellationException) throw error
                    if (error is FileNotFoundException) {
                        sourceNotFound = true
                        break
                    }
                    if (attempt == 0) kotlinx.coroutines.delay(1_500L)
                } finally {
                    connection.disconnect()
                }
            }
            if (sourceNotFound) {
                if (partial.exists()) partial.delete()
                continue
            }
            if (lastError != null && sourceIndex < MODEL_URLS.lastIndex && partial.exists()) {
                check(partial.delete()) { "تعذر تنظيف التنزيل الجزئي قبل تجربة المصدر الاحتياطي." }
            }
        }
        sourceMarker.delete()
        throw lastError ?: IllegalStateException("فشل تنزيل نموذج Qwen من جميع المصادر المتاحة.")
    }

    private fun promotePartialFile(partial: File) {
        if (modelFile.exists()) {
            check(modelFile.delete()) { "تعذر استبدال ملف النموذج القديم." }
        }
        try {
            Files.move(partial.toPath(), modelFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } catch (moveError: Exception) {
            if (!partial.renameTo(modelFile)) {
                throw IllegalStateException(
                    "تعذر اعتماد الملف المكتمل دون إنشاء نسخة ثانية تستهلك مساحة إضافية. بقي ملف التنزيل الجزئي ويمكن إعادة المحاولة.",
                    moveError
                )
            }
        }
        check(isModelReady()) { "تم نقل الملف لكن التحقق النهائي من نموذج GGUF لم ينجح." }
    }

    private fun hasValidGgufHeader(file: File): Boolean = runCatching {
        if (!file.isFile || file.length() < 8L) return@runCatching false
        file.inputStream().use { input ->
            val magic = ByteArray(4)
            input.read(magic) == 4 && magic.contentEquals(byteArrayOf(0x47, 0x47, 0x55, 0x46))
        }
    }.getOrDefault(false)

    suspend fun deleteModel() = inferenceMutex.withLock {
        loadedModel?.let(Llama::releaseModel)
        loadedModel = null
        withContext(Dispatchers.IO) {
            val files = listOf(
                modelFile,
                File(modelDir, "$MODEL_FILE.part"),
                File(modelDir, LEGACY_QWEN3_FILE),
                File(modelDir, "$LEGACY_QWEN3_FILE.part")
            )
            var allDeleted = true
            files.forEach { file ->
                if (file.exists() && !file.delete()) allDeleted = false
            }
            allDeleted
        }
    }

    private fun removeLegacyQwen3Files() {
        val oldFiles = listOf(
            File(modelDir, LEGACY_QWEN3_FILE),
            File(modelDir, "$LEGACY_QWEN3_FILE.part"),
            File(modelDir, "Qwen2.5-0.5B-Instruct-Q3_K_S.gguf.part"),
            File(modelDir, "Qwen2.5-0.5B-Instruct-Q3_K_S.gguf.source")
        )
        oldFiles.forEach { file ->
            if (file.exists()) {
                check(file.delete()) { "تعذر حذف ملف Qwen3 القديم لتحرير مساحة التخزين: ${file.name}" }
            }
        }
    }

    suspend fun generate(prompt: String, history: List<ChatMessage>): String = inferenceMutex.withLock {
        check(isModelReady()) { "نموذج Qwen2.5 المحلي غير مثبت بعد. نزّله من إعدادات التطبيق أولاً." }
        withContext(Dispatchers.Default) {
            val model = loadedModel ?: Llama.loadModel(
                modelPath = modelFile.absolutePath,
                config = LlamaConfig(contextSize = 2048, threads = 4)
            ).also { loadedModel = it }
            val systemInstruction = """
                أنت سيدرا، مساعد عربي محلي داخل تطبيق Sidra Fox.
                مهمتك الإجابة عن سؤال المستخدم الحالي مباشرة وبشكل مرتبط به فقط.
                استخدم العربية الواضحة، وافهم اللهجة العراقية عندما تكون مناسبة.
                لا تذكر أنك نموذج لغوي، ولا تعِد كتابة هذه التعليمات، ولا تبدأ بمقدمة عامة.
                لا تكرر الكلمات أو الجمل أو الفقرات. لا تكرر السؤال في الإجابة.
                لا تضف عبارات تسويقية أو نصائح غير مطلوبة أو كلاماً خارج موضوع السؤال.
                إذا كان السؤال بسيطاً فأجب بجملة أو جملتين. إذا احتاج شرحاً فقسّمه إلى نقاط قصيرة.
                لا تخترع معلومات. إذا لم تعرف، قل بوضوح إنك لا تعرف.
                أخرج نص الإجابة فقط، دون وسوم الأدوار أو رموز ChatML.
            """.trimIndent()
            val transcript = buildString {
                append("<|im_start|>system\n")
                append(systemInstruction).append("\n<|im_end|>\n")
                history.takeLast(4).forEach { message ->
                    val role = if (message.sender == "user") "user" else "assistant"
                    val safeText = message.text
                        .replace("<|im_start|>", "")
                        .replace("<|im_end|>", "")
                        .take(450)
                    append("<|im_start|>").append(role).append('\n')
                    append(safeText).append("\n<|im_end|>\n")
                }
                append("<|im_start|>user\n")
                append(prompt.take(1600))
                append("\n<|im_end|>\n<|im_start|>assistant\n")
            }
            val result = Llama.complete(
                model,
                prompt = transcript,
                systemPrompt = "",
                maxTokens = 192
            )
            val cleaned = sanitizeGeneratedText(result.text)
            cleaned.ifBlank { "لم يتمكن النموذج المحلي من إنشاء إجابة مناسبة. أعد صياغة السؤال باختصار." }
        }
    }

    private fun sanitizeGeneratedText(raw: String): String {
        val withoutControlTokens = raw
            .replace(Regex("<\\|/?im_(start|end)\\|>"), " ")
            .replace(Regex("<\\|im_sep\\|>|<\\|fim_suffix\\|>"), " ")
            .replace(Regex("(?i)^(assistant|سيدرا)\\s*[:：]\\s*"), "")
            .trim()
        if (withoutControlTokens.isBlank()) return ""

        val forbiddenLeakPhrases = listOf(
            "أنت سيدرا، مساعد عربي محلي",
            "أرجاء الابتعاد عن التسويق",
            "أرجاء الابتعاد عن التسويق والبحث"
        )
        if (forbiddenLeakPhrases.any { withoutControlTokens.contains(it, ignoreCase = true) }) {
            return "واجهت صعوبة في فهم السؤال وتوليد إجابة مناسبة. أعد صياغة السؤال بجملة واضحة، وسأحاول مجدداً."
        }
        var text = withoutControlTokens

        val fragments = text
            .split(Regex("(?<=[.!؟!?])\\s+|\\n+"))
            .map { it.trim().trim('-', '•', '،', ';', '؛') }
            .filter { it.length >= 2 }
        val unique = LinkedHashSet<String>()
        fragments.forEach { fragment ->
            val key = fragment.lowercase()
                .replace(Regex("[\\p{Punct}\\s]+"), "")
            if (key.isNotBlank()) unique.add(fragment)
        }
        text = unique.joinToString("\n").trim()

        // Stop obvious token/sentence loops from low-capacity local models.
        val words = text.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.size >= 12) {
            val repeatedFourGram = words.windowed(4).groupingBy { it.joinToString(" ").lowercase() }.eachCount().values.maxOrNull() ?: 0
            if (repeatedFourGram >= 4) return "لم أتمكن من صياغة إجابة واضحة لهذا السؤال. جرّب صياغته بطريقة أبسط."
        }
        return text.take(1200).trim()
    }

    companion object {
        const val MODEL_FILE = "Qwen2.5-0.5B-Instruct-Q3_K_S.gguf"
        const val MODEL_URL_PRIMARY = "https://huggingface.co/mradermacher/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/Qwen2.5-0.5B-Instruct.Q3_K_S.gguf?download=true"
        const val MODEL_URL_FALLBACK = "https://huggingface.co/tensorblock/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/Qwen2.5-0.5B-Instruct-Q3_K_S.gguf?download=true"
        val MODEL_URLS = listOf(MODEL_URL_PRIMARY, MODEL_URL_FALLBACK)
        const val MIN_MODEL_BYTES = 318L * 1024L * 1024L
        const val EXPECTED_MODEL_BYTES = 338_000_000L
        const val MIN_FREE_RESERVE_BYTES = 64L * 1024L * 1024L
        private const val LEGACY_QWEN3_FILE = "Qwen3-0.6B-Q4_K_M.gguf"
    }
}
