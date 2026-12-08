package om.salah.scanner

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import com.googlecode.tesseract.android.TessBaseAPI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

class OcrResult(val text: String, val suspects: List<String>)

/** محرك تعرّف ضوئي. اليوم: Tesseract في الجهاز؛ وتُضاف المحركات الأدق (في الجهاز والسحابية) بنفس الواجهة. */
interface OcrEngine {
    suspend fun recognize(ctx: Context, bitmap: Bitmap): OcrResult
}

/**
 * نموذج العربية الأدق من Tesseract (tessdata_best، الخط العربي كاملًا: script/Arabic).
 * يُنزَّل مرة واحدة (١٧ م.ب) ويُتحقق من بصمته قبل استعماله.
 */
object ArabicModel {
    private const val URL_ = "https://github.com/tesseract-ocr/tessdata_best/raw/main/script/Arabic.traineddata"
    private const val SHA = "a80454f72df35c6f52550551dd69b8521ea6a62d834396d1c7dce4c35493902e"
    const val SIZE = 17_095_279L
    const val LANG = "Arabic"

    /** null = غير منزّل، ٠..١ = جارٍ، ١ = جاهز. */
    private val _progress = MutableStateFlow<Float?>(null)
    val progress: StateFlow<Float?> = _progress
    private val lock = Mutex()

    fun dataPath(ctx: Context) = File(ctx.filesDir, "tess")
    private fun file(ctx: Context) = File(dataPath(ctx), "tessdata/$LANG.traineddata")

    fun ready(ctx: Context): Boolean = (file(ctx).length() == SIZE).also { if (it) _progress.value = 1f }

    suspend fun ensure(ctx: Context) = withContext(Dispatchers.IO) {
        lock.withLock {
            if (ready(ctx)) return@withLock
            val f = file(ctx).apply { parentFile?.mkdirs() }
            val tmp = File(f.parentFile, f.name + ".part")
            _progress.value = 0f
            try {
                var url = URL(URL_)
                var c: HttpURLConnection
                // GitHub يحوّل إلى خادم الملفات: يُتبع التحويل يدويًا (قد يغيّر النطاق)
                var hops = 0
                while (true) {
                    c = url.openConnection() as HttpURLConnection
                    c.instanceFollowRedirects = false
                    c.connectTimeout = 20_000; c.readTimeout = 60_000
                    val code = c.responseCode
                    if (code in 300..399 && hops++ < 5) { url = URL(url, c.getHeaderField("Location")); c.disconnect(); continue }
                    if (code != 200) throw java.io.IOException("HTTP $code")
                    break
                }
                val md = MessageDigest.getInstance("SHA-256")
                c.inputStream.use { i ->
                    tmp.outputStream().use { o ->
                        val b = ByteArray(64 * 1024); var n: Int; var got = 0L
                        while (i.read(b).also { n = it } >= 0) {
                            o.write(b, 0, n); md.update(b, 0, n); got += n
                            _progress.value = (got.toFloat() / SIZE).coerceAtMost(0.99f)
                        }
                    }
                }
                c.disconnect()
                val sha = md.digest().joinToString("") { String.format(java.util.Locale.ROOT, "%02x", it) }
                if (sha != SHA) { tmp.delete(); throw java.io.IOException("بصمة النموذج لا تطابق") }
                tmp.renameTo(f)
                _progress.value = 1f
            } catch (e: Exception) {
                tmp.delete(); _progress.value = null; throw e
            }
        }
    }
}

/** Tesseract 5 (LSTM) بنموذج العربية الأدق، مع تحسين الصورة قبل القراءة. */
object TesseractEngine : OcrEngine {
    private val lock = Mutex()
    private var api: TessBaseAPI? = null

    override suspend fun recognize(ctx: Context, bitmap: Bitmap): OcrResult = withContext(Dispatchers.Default) {
        ArabicModel.ensure(ctx)
        lock.withLock {
            val t = api ?: TessBaseAPI().also {
                if (!it.init(ArabicModel.dataPath(ctx).absolutePath, ArabicModel.LANG, TessBaseAPI.OEM_LSTM_ONLY)) {
                    throw IllegalStateException("تعذّر تشغيل المحرك")
                }
                it.pageSegMode = TessBaseAPI.PageSegMode.PSM_AUTO
                it.setVariable("preserve_interword_spaces", "1")
                api = it
            }
            val img = prepare(bitmap)
            t.setImage(img)
            val text = t.utF8Text.orEmpty()
            val suspects = mutableListOf<String>()
            t.resultIterator?.let { it ->
                it.begin()
                do {
                    val w = it.getUTF8Text(TessBaseAPI.PageIteratorLevel.RIL_WORD)?.trim().orEmpty()
                    val conf = it.confidence(TessBaseAPI.PageIteratorLevel.RIL_WORD)
                    if (w.isNotEmpty() && conf < 75f) suspects += w
                } while (it.next(TessBaseAPI.PageIteratorLevel.RIL_WORD))
                it.delete()
            }
            t.clear()
            if (img !== bitmap) img.recycle()
            OcrResult(text.trim(), suspects.distinct())
        }
    }

    /** رمادي بتباين أعلى، وتكبير الصور الصغيرة (Tesseract أدق حين يكون ارتفاع الحرف ٢٠–٣٠ نقطة). */
    private fun prepare(src: Bitmap): Bitmap {
        val scale = when {
            src.width < 1200 -> 2f
            src.width > 4000 -> 4000f / src.width
            else -> 1f
        }
        val w = (src.width * scale).toInt(); val h = (src.height * scale).toInt()
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val cm = ColorMatrix().apply { setSaturation(0f) }
        val contrast = 1.35f; val shift = (-0.5f * contrast + 0.5f) * 255f
        cm.postConcat(ColorMatrix(floatArrayOf(
            contrast, 0f, 0f, 0f, shift,
            0f, contrast, 0f, 0f, shift,
            0f, 0f, contrast, 0f, shift,
            0f, 0f, 0f, 1f, 0f,
        )))
        Canvas(out).apply {
            drawColor(android.graphics.Color.WHITE)
            scale(scale, scale)
            drawBitmap(src, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = ColorMatrixColorFilter(cm) })
        }
        return out
    }
}
