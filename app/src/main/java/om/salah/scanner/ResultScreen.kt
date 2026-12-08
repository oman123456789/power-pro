package om.salah.scanner

import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private enum class Tab(val label: String) { Text("النص"), Both("مع الصورة"), Image("الصورة") }

@Composable
fun ResultScreen(id: String, back: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val docs by Store.docs.collectAsState()
    val doc = docs.firstOrNull { it.id == id }
    if (doc == null) { androidx.compose.runtime.LaunchedEffect(Unit) { back() }; return }
    var index by remember { mutableIntStateOf(0) }
    if (index > doc.pages.lastIndex) index = doc.pages.lastIndex.coerceAtLeast(0)
    var tab by remember { mutableStateOf(Tab.Text) }
    var editing by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    val page = doc.pages.getOrNull(index)

    Column(Modifier.fillMaxSize().background(Paper).statusBarsPadding().navigationBarsPadding().imePadding()) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).clip(CircleShape).background(Color.White).border(1.dp, Line, CircleShape).clickable(onClick = back),
                contentAlignment = Alignment.Center) { Icon(Icons.back, Ink, 20.dp) }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(doc.name, color = Ink, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${ar(doc.pages.size)} صفحة · في الجهاز", color = Muted, fontSize = 12.sp)
            }
            Box(Modifier.size(44.dp).clip(CircleShape).background(Color.White).border(1.dp, Line, CircleShape)
                .clickable { scope.launch { Store.delete(ctx, doc.id); back() } }, contentAlignment = Alignment.Center) { Icon(Icons.trash, Color(0xFFB4442E), 19.dp) }
        }

        Row(Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(13.dp)).background(Tint).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Tab.entries.forEach { t ->
                Box(Modifier.weight(1f).height(38.dp).clip(RoundedCornerShape(10.dp)).background(if (t == tab) Ink else Color.Transparent).clickable { tab = t },
                    contentAlignment = Alignment.Center) {
                    Text(t.label, color = if (t == tab) Color.White else Color(0xFF3D4A46), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            PagerButton(Icons.back, enabled = index > 0) { index--; editing = false }
            Text("صفحة ${ar(index + 1)} من ${ar(doc.pages.size)}", color = Ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            PagerButton(Icons.next, enabled = index < doc.pages.lastIndex) { index++; editing = false }
        }

        Column(
            Modifier.weight(1f).padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Color.White)
                .border(1.dp, Line, RoundedCornerShape(20.dp)).verticalScroll(rememberScrollState()).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (page == null) return@Column
            if (tab != Tab.Text && page.image != null) {
                val img by produceState<ImageBitmap?>(null, doc.id, page.image) {
                    value = withContext(Dispatchers.IO) {
                        BitmapFactory.decodeFile(File(Store.dir(ctx, doc.id), page.image).absolutePath, BitmapFactory.Options().apply { inSampleSize = 2 })?.asImageBitmap()
                    }
                }
                img?.let { Image(it, null, Modifier.fillMaxWidth().heightIn(max = if (tab == Tab.Image) 2000.dp else 220.dp).clip(RoundedCornerShape(10.dp)), contentScale = ContentScale.Fit) }
            }
            if (tab != Tab.Image) when (page.state) {
                PageState.Pending, PageState.Working -> Text("جارٍ استخراج هذه الصفحة…", color = Muted, fontSize = 14.sp)
                PageState.Failed -> Text("تعذّر استخراج هذه الصفحة: ${page.error ?: ""}", color = Color(0xFFB4442E), fontSize = 14.sp)
                PageState.Done -> if (editing) {
                    BasicTextField(draft, { draft = it }, textStyle = TextStyle(fontFamily = FontFamily.Serif, fontSize = 19.sp, lineHeight = 36.sp, color = Ink),
                        modifier = Modifier.fillMaxWidth())
                } else {
                    SelectionContainer {
                        Text(highlight(page.text, page.suspects), fontFamily = FontFamily.Serif, fontSize = 19.sp, lineHeight = 36.sp, color = Color(0xFF1B2B27))
                    }
                    if (page.source == Source.PdfText) Note("نُقل من طبقة النص في الملف مباشرة، دون تعرّف ضوئي.")
                    else if (page.accurate) Note("قراءة دقيقة ✓")
                    else if (page.needsRefine && QariModel.ready(ctx) && Settings.accurate(ctx)) Note("قراءة سريعة · تنتظر القراءة الدقيقة في الخلفية")
                    else if (page.suspects.isNotEmpty()) Note("${ar(page.suspects.size)} كلمة تحتاج مراجعة (مظلّلة). صححها بـ«تحرير»، ويتعلّم التطبيق تصحيحك.")
                }
            }
        }

        val actions = buildList {
            if (editing) {
                add(Action("حفظ", true) {
                    val old = page?.text.orEmpty()
                    Learn.learn(ctx, old, draft)
                    val newText = draft
                    scope.launch { Store.updatePage(ctx, doc.id, index) { it.copy(text = newText, edited = true, suspects = it.suspects.filter { s -> s in newText }) } }
                    editing = false
                    Toast.makeText(ctx, "حُفظ، وتعلّم التطبيق تصحيحاتك", Toast.LENGTH_SHORT).show()
                })
                add(Action("إلغاء") { editing = false })
            } else {
                add(Action("نسخ الكل", true) { Export.copy(ctx, doc.fullText()); Toast.makeText(ctx, "نُسخ النص كله", Toast.LENGTH_SHORT).show() })
                add(Action("مشاركة") { Export.shareText(ctx, doc.fullText()) })
                add(Action("TXT") { Export.shareFile(ctx, Export.txt(ctx, doc), "text/plain") })
                add(Action("Word") { Export.shareFile(ctx, Export.docx(ctx, doc), "application/vnd.openxmlformats-officedocument.wordprocessingml.document") })
                add(Action("PDF") { scope.launch { val f = withContext(Dispatchers.IO) { Export.pdf(ctx, doc) }; Export.shareFile(ctx, f, "application/pdf") } })
                add(Action("تحرير") { if (page?.state == PageState.Done) { draft = page.text; editing = true; if (tab == Tab.Image) tab = Tab.Text } })
                add(Action("نسخ الصفحة") { page?.let { Export.copy(ctx, it.text); Toast.makeText(ctx, "نُسخت الصفحة", Toast.LENGTH_SHORT).show() } })
                if (page?.source == Source.Ocr && QariModel.ready(ctx)) add(Action("قراءة دقيقة") {
                    scope.launch {
                        Store.updatePage(ctx, doc.id, index) { it.copy(accurate = false, edited = false) }
                        Refine.start(ctx)
                        Toast.makeText(ctx, "تُقرأ بدقة في الخلفية", Toast.LENGTH_SHORT).show()
                    }
                })
                add(Action("إعادة الصفحة") {
                    scope.launch {
                        Store.updatePage(ctx, doc.id, index) { it.copy(state = PageState.Pending) }
                        Extract.start(ctx)
                    }
                })
            }
        }
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            actions.chunked(4).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { a ->
                        Box(
                            Modifier.weight(1f).height(52.dp).clip(RoundedCornerShape(14.dp)).background(if (a.primary) Ink else Color.White)
                                .border(1.dp, if (a.primary) Ink else Line, RoundedCornerShape(14.dp)).clickable(onClick = a.run),
                            contentAlignment = Alignment.Center,
                        ) { Text(a.label, color = if (a.primary) Color.White else Ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
                    }
                    repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

private class Action(val label: String, val primary: Boolean = false, val run: () -> Unit)

@Composable
private fun PagerButton(icon: String, enabled: Boolean, onClick: () -> Unit) {
    Box(Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(Color.White).border(1.dp, Line, RoundedCornerShape(14.dp))
        .clickable(enabled = enabled, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, if (enabled) Ink else Line, 18.dp)
    }
}

@Composable
private fun Note(t: String) {
    Text(t, color = Color(0xFF6B4A12), fontSize = 12.sp, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Warn).padding(10.dp))
}

/** يظلّل الكلمات التي شكّ فيها المحرك. */
private fun highlight(text: String, suspects: List<String>): AnnotatedString = buildAnnotatedString {
    append(text)
    val style = SpanStyle(background = Color(0xFFFCE7B8))
    for (w in suspects) {
        var i = text.indexOf(w)
        while (i >= 0) {
            val end = i + w.length
            val startOk = i == 0 || text[i - 1].isWhitespace()
            val endOk = end == text.length || text[end].isWhitespace() || !text[end].isLetter()
            if (startOk && endOk) addStyle(style, i, end)
            i = text.indexOf(w, end)
        }
    }
}
