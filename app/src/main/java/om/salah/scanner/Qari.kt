package om.salah.scanner

import android.content.Context
import android.graphics.Bitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

/** جسر المكتبة الأصلية (llama.cpp + mtmd). */
object QariNative {
    init { System.loadLibrary("qari") }
    external fun init(libDir: String, model: String, mmproj: String, threads: Int, nCtx: Int): Long
    external fun read(handle: Long, rgb: ByteArray, w: Int, h: Int, prompt: String, maxTokens: Int): String?
    external fun cancel(handle: Long)
    external fun free(handle: Long)
}

/**
 * نموذج «القراءة الدقيقة»: Qari-OCR 0.2.2.1 (مبني على Qwen2-VL-2B، مخصص للعربية بالتشكيل)،
 * بدقة 8-bit كما يوصي أصحابه. ملفان (٢٫٣ غيغابايت) يُنزَّلان مرة واحدة ويُتحقق من بصمتيهما.
 * جُرِّب في CI على صفحة عربية مشكولة قبل اعتماده.
 */
object QariModel {
    class Part(val name: String, val size: Long, val sha: String)
    private const val BASE = "https://huggingface.co/mradermacher/Qari-OCR-0.2.2.1-VL-2B-Instruct-merged-GGUF/resolve/main/"
    val model = Part("Qari-OCR-0.2.2.1-VL-2B-Instruct-merged.Q8_0.gguf", 1_646_571_616L, "f66e0e4d52868548583b522fe1b8f899b452db99588ce7599d09e834b305186b")
    val mmproj = Part("Qari-OCR-0.2.2.1-VL-2B-Instruct-merged.mmproj-Q8_0.gguf", 709_882_976L, "10f8b220a75439c2ca4ddd7528a3a3890c1f7b9b821898aa955ad1c9ef8e8d0b")
    private val parts = listOf(model, mmproj)
    val TOTAL = parts.sumOf { it.size }

    /** null = غير منزّل، ٠..١ = جارٍ، ١ = جاهز. */
    private val _progress = MutableStateFlow<Float?>(null)
    val progress: StateFlow<Float?> = _progress
    var error = MutableStateFlow<String?>(null)
    private val lock = Mutex()

    fun dir(ctx: Context) = File(ctx.filesDir, "qari").apply { mkdirs() }
    fun file(ctx: Context, p: Part) = File(dir(ctx), p.name)

    /** جاهز = الملفان كاملان وتحقّقت بصمتاهما (تُسجَّل علامة بعد التحقق). */
    fun ready(ctx: Context): Boolean =
        (parts.all { file(ctx, it).length() == it.size } && File(dir(ctx), "verified").exists()).also { if (it) _progress.value = 1f }

    fun delete(ctx: Context) { dir(ctx).deleteRecursively(); _progress.value = null }

    suspend fun download(ctx: Context) = withContext(Dispatchers.IO) {
        lock.withLock {
            if (ready(ctx)) return@withLock
            error.value = null
            File(dir(ctx), "verified").delete()
            try {
                var before = 0L
                for (p in parts) {
                    fetch(ctx, p) { got -> _progress.value = ((before + got).toFloat() / TOTAL).coerceAtMost(0.995f) }
                    before += p.size
                }
                for (p in parts) {
                    if (sha(file(ctx, p)) != p.sha) { file(ctx, p).delete(); throw java.io.IOException("بصمة ${p.name} لا تطابق") }
                }
                File(dir(ctx), "verified").writeText("ok")
                _progress.value = 1f
            } catch (e: Exception) {
                _progress.value = null
                error.value = e.message
                throw e
            }
        }
    }

    /** تنزيل قابل للاستئناف: إن انقطع يكمل من حيث توقف. */
    private suspend fun fetch(ctx: Context, p: Part, onProgress: (Long) -> Unit) {
        val f = file(ctx, p)
        if (f.length() == p.size) { onProgress(p.size); return }
        val part = File(f.parentFile, f.name + ".part")
        var have = part.length()
        var url = URL(BASE + p.name)
        var c: HttpURLConnection
        var hops = 0
        while (true) {
            c = url.openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 20_000; c.readTimeout = 60_000
            if (have > 0) c.setRequestProperty("Range", "bytes=$have-")
            val code = c.responseCode
            if (code in 300..399 && hops++ < 8) { url = URL(url, c.getHeaderField("Location")); c.disconnect(); continue }
            if (code == 200) { have = 0 } else if (code != 206) throw java.io.IOException("HTTP $code")
            break
        }
        RandomAccessFile(part, "rw").use { raf ->
            raf.setLength(have); raf.seek(have)
            c.inputStream.use { i ->
                val b = ByteArray(256 * 1024); var n: Int
                while (i.read(b).also { n = it } >= 0) {
                    if (!coroutineContext.isActive) throw kotlinx.coroutines.CancellationException()
                    raf.write(b, 0, n); have += n; onProgress(have)
                }
            }
        }
        c.disconnect()
        if (part.length() != p.size) throw java.io.IOException("انقطع التنزيل")
        part.renameTo(f)
    }

    private fun sha(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { i -> val b = ByteArray(1 shl 20); var n: Int; while (i.read(b).also { n = it } >= 0) md.update(b, 0, n) }
        return md.digest().joinToString("") { String.format(java.util.Locale.ROOT, "%02x", it) }
    }
}

/** القراءة الدقيقة في الجهاز بنموذج Qari. أبطأ (دقيقة تقريبًا للصفحة) وأدق بكثير، ويعرف التشكيل. */
object QariEngine : OcrEngine {
    private const val PROMPT = "Below is the image of one page of a document, as well as some raw textual content that was previously extracted for it. " +
        "Just return the plain text representation of this document as if you were reading it naturally. Do not hallucinate."
    private val lock = Mutex()
    private var handle = 0L

    private fun load(ctx: Context): Long {
        if (handle != 0L) return handle
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
        handle = QariNative.init(
            ctx.applicationInfo.nativeLibraryDir,
            QariModel.file(ctx, QariModel.model).absolutePath,
            QariModel.file(ctx, QariModel.mmproj).absolutePath,
            threads, 6144,
        )
        if (handle == 0L) throw IllegalStateException("تعذّر تشغيل نموذج القراءة الدقيقة")
        return handle
    }

    override suspend fun recognize(ctx: Context, bitmap: Bitmap): OcrResult = withContext(Dispatchers.Default) {
        lock.withLock {
            val h = load(ctx)
            // المحرك يصغّر الصورة لحدّ رموزه؛ نسبق ذلك حتى لا نحمل صورة ضخمة في الذاكرة
            val max = 1800
            val s = minOf(1f, max.toFloat() / maxOf(bitmap.width, bitmap.height))
            val img = if (s < 1f) Bitmap.createScaledBitmap(bitmap, (bitmap.width * s).toInt(), (bitmap.height * s).toInt(), true) else bitmap
            val px = IntArray(img.width * img.height)
            img.getPixels(px, 0, img.width, 0, 0, img.width, img.height)
            val rgb = ByteArray(px.size * 3)
            for (i in px.indices) { val c = px[i]; rgb[i * 3] = (c shr 16).toByte(); rgb[i * 3 + 1] = (c shr 8).toByte(); rgb[i * 3 + 2] = c.toByte() }
            val w = img.width; val hh = img.height
            if (img !== bitmap) img.recycle()
            val text = QariNative.read(h, rgb, w, hh, PROMPT, 2048) ?: throw IllegalStateException("توقفت القراءة")
            OcrResult(text.trim(), emptyList())
        }
    }

    fun cancel() { if (handle != 0L) QariNative.cancel(handle) }

    /** يحرّر الذاكرة (نحو ٣٫٥ غيغابايت) حين لا يُحتاج. */
    suspend fun release() = lock.withLock { if (handle != 0L) { QariNative.free(handle); handle = 0L } }
}
