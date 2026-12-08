package om.salah.scanner

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.core.app.NotificationCompat
import androidx.exifinterface.media.ExifInterface
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy.KEEP
import androidx.work.ExistingWorkPolicy.REPLACE
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.text.Normalizer
import kotlin.coroutines.coroutineContext

/** إدخال الملفات: الصور تُنسخ (مصحّحة الاتجاه ومصغّرة إلى حدّ معقول)، وPDF يُنسخ وتُعدّ صفحاته. */
object Importer {
    private const val MAX_SIDE = 4000

    suspend fun images(ctx: Context, uris: List<Uri>, name: String? = null): String = withContext(Dispatchers.IO) {
        val id = Store.newId()
        val dir = Store.dir(ctx, id)
        val pages = uris.mapIndexedNotNull { i, u ->
            runCatching {
                val f = File(dir, "p%04d.jpg".format(java.util.Locale.ROOT, i + 1))
                saveImage(ctx, u, f); Page(image = f.name)
            }.getOrNull()
        }
        val title = name ?: if (uris.size == 1) displayName(ctx, uris[0]) ?: "صورة" else "${uris.size} صور"
        Store.put(ctx, Doc(id, title, System.currentTimeMillis(), pages = pages))
        Extract.start(ctx)
        id
    }

    suspend fun pdf(ctx: Context, uri: Uri): String = withContext(Dispatchers.IO) {
        val id = Store.newId()
        val dir = Store.dir(ctx, id)
        val f = File(dir, "source.pdf")
        ctx.contentResolver.openInputStream(uri)!!.use { i -> f.outputStream().use { i.copyTo(it) } }
        val n = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { PdfRenderer(it).use { r -> r.pageCount } }
        val pages = (0 until n).map { Page(image = null, pdfPage = it) }
        Store.put(ctx, Doc(id, displayName(ctx, uri)?.removeSuffix(".pdf") ?: "ملف PDF", System.currentTimeMillis(), pdf = f.name, pages = pages))
        Extract.start(ctx)
        id
    }

    /** ملفات مختلطة (من «مشاركة» أو اختيار): كل PDF مستند، والصور كلها مستند واحد. */
    suspend fun mixed(ctx: Context, uris: List<Uri>): String? {
        val (pdfs, imgs) = uris.partition { ctx.contentResolver.getType(it) == "application/pdf" }
        var last: String? = null
        pdfs.forEach { last = pdf(ctx, it) }
        if (imgs.isNotEmpty()) last = images(ctx, imgs)
        return last
    }

    fun displayName(ctx: Context, u: Uri): String? = runCatching {
        ctx.contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    fun saveImage(ctx: Context, u: Uri, out: File) {
        val cr = ctx.contentResolver
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        cr.openInputStream(u)!!.use { BitmapFactory.decodeStream(it, null, o) }
        var sample = 1
        while (maxOf(o.outWidth, o.outHeight) / sample > MAX_SIDE) sample *= 2
        var b = cr.openInputStream(u)!!.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
            ?: throw IllegalArgumentException("ليست صورة")
        val rot = runCatching {
            cr.openInputStream(u)!!.use { ExifInterface(it).rotationDegrees }
        }.getOrDefault(0)
        if (rot != 0) b = Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postRotate(rot.toFloat()) }, true)
        out.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        b.recycle()
    }
}

/** ذاكرة التصحيح: كل كلمة يصححها المستخدم تُطبَّق تلقائيًا على ما يُستخرج بعدها. */
object Learn {
    private const val P = "learn"

    fun all(ctx: Context): Map<String, String> =
        ctx.getSharedPreferences(P, Context.MODE_PRIVATE).all.mapNotNull { (k, v) -> (v as? String)?.let { k to it } }.toMap()

    fun count(ctx: Context) = ctx.getSharedPreferences(P, Context.MODE_PRIVATE).all.size

    /** يقارن النص قبل التحرير وبعده كلمةً كلمة، ويحفظ ما استُبدل. */
    fun learn(ctx: Context, before: String, after: String) {
        val a = before.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val b = after.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (a.size != b.size) return    // أُضيفت كلمات أو حُذفت: لا يُستنتج منه استبدال موثوق
        val e = ctx.getSharedPreferences(P, Context.MODE_PRIVATE).edit()
        for (i in a.indices) if (a[i] != b[i] && a[i].length > 1) e.putString(a[i], b[i])
        e.apply()
    }

    fun apply(ctx: Context, text: String): String {
        val m = all(ctx)
        if (m.isEmpty()) return text
        return Regex("[^\\s]+").replace(text) { r -> m[r.value] ?: r.value }
    }

    fun clear(ctx: Context) = ctx.getSharedPreferences(P, Context.MODE_PRIVATE).edit().clear().apply()
}

/** الاستخراج في الخلفية: صفحة صفحة، ويستمر لو أُغلق التطبيق. */
object Extract {
    fun start(ctx: Context) {
        WorkManager.getInstance(ctx).enqueueUniqueWork(
            "extract", ExistingWorkPolicy.APPEND_OR_REPLACE,
            OneTimeWorkRequestBuilder<ExtractWorker>().build(),
        )
    }

    /** يقرأ صفحة واحدة: من طبقة نص PDF إن وُجدت، وإلا بالتعرّف الضوئي. */
    suspend fun page(ctx: Context, doc: Doc, i: Int) {
        Store.updatePage(ctx, doc.id, i) { it.copy(state = PageState.Working, error = null) }
        val p = doc.pages[i]
        try {
            val dir = Store.dir(ctx, doc.id)
            if (doc.pdf != null && p.pdfPage >= 0) {
                val pdfFile = File(dir, doc.pdf)
                val layer = withContext(Dispatchers.IO) { pdfTextLayer(ctx, pdfFile, p.pdfPage) }
                if (layer != null) {
                    Store.updatePage(ctx, doc.id, i) { it.copy(state = PageState.Done, source = Source.PdfText, text = layer, suspects = emptyList()) }
                    return
                }
                // صفحة ممسوحة: تُرسم صورتها وتُقرأ
                val img = withContext(Dispatchers.IO) { renderPdfPage(pdfFile, p.pdfPage, File(dir, "pdf%04d.jpg".format(java.util.Locale.ROOT, p.pdfPage + 1))) }
                Store.updatePage(ctx, doc.id, i) { it.copy(image = img.name) }
                ocrFile(ctx, doc.id, i, img)
            } else {
                ocrFile(ctx, doc.id, i, File(dir, p.image ?: error("لا صورة")))
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            Store.updatePage(ctx, doc.id, i) { it.copy(state = PageState.Pending) }
            throw e
        } catch (e: Exception) {
            Store.updatePage(ctx, doc.id, i) { it.copy(state = PageState.Failed, error = e.message ?: "خطأ") }
        }
    }

    private suspend fun ocrFile(ctx: Context, id: String, i: Int, f: File) {
        val bmp = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(f.absolutePath) } ?: error("تعذّرت قراءة الصورة")
        val r = try { TesseractEngine.recognize(ctx, bmp) } finally { bmp.recycle() }
        val text = Learn.apply(ctx, r.text)
        Store.updatePage(ctx, id, i) { it.copy(state = PageState.Done, source = Source.Ocr, text = text, suspects = r.suspects.filter { s -> s in text }) }
    }

    @Volatile private var pdfboxReady = false

    /** نص الصفحة من طبقة PDF، أو null إن كانت ممسوحة (لا نص يُعتدّ به). */
    private fun pdfTextLayer(ctx: Context, f: File, page: Int): String? {
        if (!pdfboxReady) { PDFBoxResourceLoader.init(ctx.applicationContext); pdfboxReady = true }
        PDDocument.load(f).use { d ->
            val s = PDFTextStripper().apply { startPage = page + 1; endPage = page + 1; sortByPosition = true }
            // أشكال الحروف المتصلة (Presentation Forms) تُعاد إلى حروفها الأصلية
            val t = Normalizer.normalize(s.getText(d), Normalizer.Form.NFKC).trim()
            val letters = t.count { it.isLetter() }
            return if (letters >= 30) t else null
        }
    }

    /** ترسم الصفحة بدقة ٣٠٠ نقطة في البوصة تقريبًا (بحدّ أقصى ٤٠٠٠ نقطة للضلع). */
    private fun renderPdfPage(f: File, page: Int, out: File): File {
        ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { r ->
                r.openPage(page).use { pg ->
                    val scale = minOf(300f / 72f, 4000f / maxOf(pg.width, pg.height))
                    val b = Bitmap.createBitmap((pg.width * scale).toInt(), (pg.height * scale).toInt(), Bitmap.Config.ARGB_8888)
                    b.eraseColor(android.graphics.Color.WHITE)
                    pg.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                    out.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 92, it) }
                    b.recycle()
                }
            }
        }
        return out
    }
}

class ExtractWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        Store.load(ctx)
        runCatching { setForeground(info(ctx, 0, 0)) }
        while (true) {
            val (doc, i) = Store.nextPending() ?: break
            val all = Store.docs.value.sumOf { it.pages.size }
            val done = Store.docs.value.sumOf { it.done }
            runCatching { setForeground(info(ctx, done, all)) }
            Extract.page(ctx, Store.get(doc.id) ?: continue, i)
        }
        Refine.start(ctx)
        return Result.success()
    }

    override suspend fun getForegroundInfo(): ForegroundInfo = info(applicationContext, 0, 0)

    private fun info(ctx: Context, done: Int, all: Int): ForegroundInfo {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("extract", "الاستخراج", NotificationManager.IMPORTANCE_LOW))
        val n = NotificationCompat.Builder(ctx, "extract")
            .setSmallIcon(android.R.drawable.ic_menu_search)
            .setContentTitle("جاري استخراج النص")
            .setContentText(if (all > 0) "$done من $all صفحة" else "")
            .setProgress(all, done, all == 0)
            .setOngoing(true).setSilent(true)
            .build()
        return if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(71, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else ForegroundInfo(71, n)
    }
}


/** إعدادات القراءة الدقيقة. */
object Settings {
    private fun p(ctx: Context) = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
    fun accurate(ctx: Context) = p(ctx).getBoolean("accurate", true)
    fun setAccurate(ctx: Context, v: Boolean) { p(ctx).edit().putBoolean("accurate", v).apply(); Refine.start(ctx, restart = true) }
    fun chargingOnly(ctx: Context) = p(ctx).getBoolean("charging_only", false)
    fun setChargingOnly(ctx: Context, v: Boolean) { p(ctx).edit().putBoolean("charging_only", v).apply(); Refine.start(ctx, restart = true) }
}

/**
 * المرحلة الثانية: بعد القراءة السريعة يمرّ نموذج Qari على الصفحات في الخلفية ويستبدل نصها بالأدق.
 * لا يمسّ صفحة صححها المستخدم بيده، ويرتاح إن سخن الهاتف، ويمكن قصره على وقت الشحن.
 */
object Refine {
    fun start(ctx: Context, restart: Boolean = false) {
        if (!Settings.accurate(ctx) || !QariModel.ready(ctx)) { if (restart) WorkManager.getInstance(ctx).cancelUniqueWork("refine"); return }
        val req = OneTimeWorkRequestBuilder<RefineWorker>()
            .setConstraints(Constraints.Builder().setRequiresCharging(Settings.chargingOnly(ctx)).build())
            .build()
        WorkManager.getInstance(ctx).enqueueUniqueWork("refine", if (restart) REPLACE else KEEP, req)
    }

    /** يقرأ صفحة واحدة بالنموذج الدقيق (يُستعمل أيضًا لزر «اقرأ بدقة» في صفحة النتيجة). */
    suspend fun page(ctx: Context, id: String, i: Int) {
        val d = Store.get(id) ?: return
        val p = d.pages.getOrNull(i) ?: return
        val f = File(Store.dir(ctx, id), p.image ?: return)
        val bmp = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(f.absolutePath) } ?: return
        val r = try { QariEngine.recognize(ctx, bmp) } finally { bmp.recycle() }
        val text = Learn.apply(ctx, r.text)
        if (text.isBlank()) return
        Store.updatePage(ctx, id, i) { if (it.edited) it else it.copy(text = text, accurate = true, suspects = emptyList()) }
    }
}

class RefineWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        Store.load(ctx)
        coroutineContext[Job]?.invokeOnCompletion { if (it != null) QariEngine.cancel() }
        val pm = ctx.getSystemService(android.os.PowerManager::class.java)
        try {
            while (Settings.accurate(ctx) && QariModel.ready(ctx)) {
                val (doc, i) = Store.nextRefine() ?: break
                runCatching { setForeground(info(ctx, doc)) }
                // الهاتف ساخن: راحة قبل الصفحة التالية
                if (Build.VERSION.SDK_INT >= 29) {
                    while (pm.currentThermalStatus >= android.os.PowerManager.THERMAL_STATUS_SEVERE) delay(60_000)
                    if (pm.currentThermalStatus >= android.os.PowerManager.THERMAL_STATUS_MODERATE) delay(15_000)
                }
                try { Refine.page(ctx, doc.id, i) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                    // صفحة تعذّرت قراءتها بدقة: يبقى نصها السريع، وتُعلَّم حتى لا تتكرر المحاولة بلا نهاية
                    Store.updatePage(ctx, doc.id, i) { it.copy(edited = it.edited, accurate = false, error = "القراءة الدقيقة: ${e.message}", source = it.source) }
                    break
                }
            }
        } finally {
            QariEngine.release()
        }
        return Result.success()
    }

    override suspend fun getForegroundInfo(): ForegroundInfo = info(applicationContext, null)

    private fun info(ctx: Context, d: Doc?): ForegroundInfo {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("refine", "القراءة الدقيقة", NotificationManager.IMPORTANCE_LOW))
        val n = NotificationCompat.Builder(ctx, "refine")
            .setSmallIcon(android.R.drawable.ic_menu_search)
            .setContentTitle("القراءة الدقيقة")
            .setContentText(d?.let { "${it.name}: ${it.refined} من ${it.pages.size}" } ?: "")
            .setProgress(d?.pages?.size ?: 0, d?.refined ?: 0, d == null)
            .setOngoing(true).setSilent(true)
            .build()
        return if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(72, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else ForegroundInfo(72, n)
    }
}

/** تنزيل نموذج القراءة الدقيقة (٢٫٣ غيغابايت) في الخلفية بإشعار، ويستأنف إن انقطع. */
class ModelWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    companion object {
        fun start(ctx: Context) = WorkManager.getInstance(ctx).enqueueUniqueWork(
            "model", KEEP,
            OneTimeWorkRequestBuilder<ModelWorker>().setConstraints(
                Constraints.Builder().setRequiredNetworkType(androidx.work.NetworkType.CONNECTED).build(),
            ).build(),
        )
    }

    override suspend fun doWork(): Result {
        val ctx = applicationContext
        runCatching { setForeground(info(ctx)) }
        return try {
            QariModel.download(ctx)
            Refine.start(ctx)
            Result.success()
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
            Result.retry()
        }
    }

    override suspend fun getForegroundInfo(): ForegroundInfo = info(applicationContext)

    private fun info(ctx: Context): ForegroundInfo {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("model", "تنزيل النموذج", NotificationManager.IMPORTANCE_LOW))
        val n = NotificationCompat.Builder(ctx, "model")
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("تنزيل نموذج القراءة الدقيقة")
            .setProgress(100, ((QariModel.progress.value ?: 0f) * 100).toInt(), QariModel.progress.value == null)
            .setOngoing(true).setSilent(true)
            .build()
        return if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(73, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else ForegroundInfo(73, n)
    }
}
