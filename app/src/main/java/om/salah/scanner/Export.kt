package om.salah.scanner

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.FileProvider
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** التصدير: نسخ، مشاركة، TXT، Word (docx)، PDF نصي. كله في الجهاز. */
object Export {
    fun copy(ctx: Context, text: String) {
        ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("النص", text))
    }

    fun shareText(ctx: Context, text: String) {
        ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "مشاركة النص"))
    }

    private fun out(ctx: Context, name: String) = File(File(ctx.cacheDir, "exports").apply { mkdirs() }, safe(name))
    private fun safe(n: String) = n.replace(Regex("[\\\\/:*?\"<>|#&']"), " ").trim().ifEmpty { "نص" }

    fun shareFile(ctx: Context, f: File, mime: String) {
        val u = FileProvider.getUriForFile(ctx, "om.salah.scanner.files", f)
        ctx.startActivity(Intent.createChooser(
            Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
            f.name,
        ))
    }

    fun txt(ctx: Context, doc: Doc): File = out(ctx, doc.name + ".txt").apply { writeText(doc.fullText()) }

    /** ملف Word بسيط صحيح البنية، فقراته من اليمين لليسار. */
    fun docx(ctx: Context, doc: Doc): File {
        val f = out(ctx, doc.name + ".docx")
        fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        val paras = doc.pages.filter { it.state == PageState.Done }.mapIndexed { pi, p ->
            val lines = p.text.trim().split('\n')
            val body = lines.joinToString("") { l ->
                "<w:p><w:pPr><w:bidi/><w:jc w:val=\"both\"/></w:pPr><w:r><w:rPr><w:rtl/><w:sz w:val=\"28\"/><w:szCs w:val=\"28\"/></w:rPr><w:t xml:space=\"preserve\">${esc(l)}</w:t></w:r></w:p>"
            }
            (if (pi > 0) "<w:p><w:r><w:br w:type=\"page\"/></w:r></w:p>" else "") + body
        }.joinToString("")
        val document = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>$paras<w:sectPr><w:bidi/></w:sectPr></w:body></w:document>"""
        val types = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/></Types>"""
        val rels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/></Relationships>"""
        ZipOutputStream(f.outputStream()).use { z ->
            fun put(n: String, s: String) { z.putNextEntry(ZipEntry(n)); z.write(s.toByteArray()); z.closeEntry() }
            put("[Content_Types].xml", types); put("_rels/.rels", rels); put("word/document.xml", document)
        }
        return f
    }

    /** PDF نصي (A4) بخط النظام، يُبحث فيه ويُنسخ منه. */
    fun pdf(ctx: Context, doc: Doc): File {
        val f = out(ctx, doc.name + ".pdf")
        val w = 595; val h = 842; val m = 48
        val paint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply { textSize = 13f; typeface = Typeface.SERIF }
        val pdf = PdfDocument()
        var n = 0
        for (p in doc.pages.filter { it.state == PageState.Done }) {
            val layout = StaticLayout.Builder.obtain(p.text.trim(), 0, p.text.trim().length, paint, w - 2 * m)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL).setLineSpacing(4f, 1f)
                .setTextDirection(android.text.TextDirectionHeuristics.FIRSTSTRONG_RTL).build()
            var line = 0
            while (line < layout.lineCount || line == 0) {
                val page = pdf.startPage(PdfDocument.PageInfo.Builder(w, h, ++n).create())
                val c = page.canvas
                val top = layout.getLineTop(line)
                var last = line
                while (last < layout.lineCount && layout.getLineBottom(last) - top <= h - 2 * m) last++
                c.save(); c.translate(m.toFloat(), (m - top).toFloat())
                c.clipRect(0, top, w - 2 * m, layout.getLineTop(last).coerceAtLeast(top + 1))
                layout.draw(c); c.restore()
                pdf.finishPage(page)
                if (last == line) break
                line = last
            }
        }
        f.outputStream().use { pdf.writeTo(it) }
        pdf.close()
        return f
    }
}
