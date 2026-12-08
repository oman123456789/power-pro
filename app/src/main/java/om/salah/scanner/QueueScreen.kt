package om.salah.scanner

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** المعالجة: التقدّم العام وتقدّم كل ملف. الاستخراج يستمر في الخلفية. */
@Composable
fun QueueScreen(go: (Screen) -> Unit) {
    val docs by Store.docs.collectAsState()
    val model by ArabicModel.progress.collectAsState()
    // ما يُعرض هنا: ما لم ينتهِ، ومعه ما انتهى في آخر ساعة
    val now = System.currentTimeMillis()
    val shown = docs.filter { !it.finished || now - it.created < 3_600_000 }
    val all = shown.sumOf { it.pages.size }
    val done = shown.sumOf { it.done }
    val pct = if (all == 0) 0f else done.toFloat() / all

    Column(Modifier.fillMaxSize().background(Paper).statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).clip(CircleShape).background(Color.White).border(1.dp, Line, CircleShape).clickable { go(Screen.Home) },
                contentAlignment = Alignment.Center) { Icon(Icons.back, Ink, 20.dp) }
            Spacer(Modifier.width(10.dp))
            Column {
                Text(if (done < all) "جارٍ الاستخراج" else "انتهى الاستخراج", color = Ink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text("${ar(shown.size)} ملفات · ${ar(all)} صفحة · في الجهاز", color = Muted, fontSize = 12.sp)
            }
        }

        Column(Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Ink).padding(16.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text("${ar((pct * 100).toInt())}٪", color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Text("${ar(done)} من ${ar(all)} صفحة", color = Color(0xFFC9D6D1), fontSize = 12.sp)
            }
            LinearProgressIndicator(progress = { pct }, color = Gold, trackColor = Color.White.copy(alpha = .14f),
                modifier = Modifier.padding(top = 10.dp).fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)))
            val acc = shown.sumOf { it.refined }; val accAll = acc + shown.sumOf { it.refinable }
            if (accAll > 0) Text("القراءة الدقيقة: ${ar(acc)} من ${ar(accAll)} صفحة" + if (Settings.chargingOnly(androidx.compose.ui.platform.LocalContext.current)) " · أثناء الشحن" else "",
                color = Gold, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp))
            Text(
                when {
                    model != null && model!! < 1f -> "يُنزَّل محرك العربية أولًا (${ar((model!! * 100).toInt())}٪)…"
                    else -> "يمكنك إغلاق التطبيق، ويكمل الاستخراج في الخلفية"
                },
                color = Color(0xFFC9D6D1), fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp),
            )
        }

        Text("الملفات", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 8.dp))
        LazyColumn(Modifier.weight(1f).padding(horizontal = 16.dp)) {
            items(shown, key = { it.id }) { d -> FileCard(d) { if (d.done > 0) go(Screen.Result(d.id)) } }
            item {
                Text(
                    "ملفات PDF النصية يُقرأ نصها مباشرة فيخرج كما هو بلا أخطاء، والممسوحة تمرّ على المحرك صفحة صفحة.",
                    color = Color(0xFF6B4A12), fontSize = 12.sp, lineHeight = 20.sp,
                    modifier = Modifier.padding(vertical = 6.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Warn).padding(12.dp),
                )
            }
        }
    }
}

@Composable
private fun FileCard(d: Doc, onClick: () -> Unit) {
    val failed = d.pages.count { it.state == PageState.Failed }
    val working = d.pages.any { it.state == PageState.Working }
    val (label, color) = when {
        d.finished && failed == 0 -> "تم" to Good
        d.finished -> "تم · ${ar(failed)} تعذّرت" to Color(0xFFB4442E)
        working || d.done > 0 -> "${ar(d.done)} / ${ar(d.pages.size)}" to GoldDeep
        else -> "بالانتظار" to Muted
    }
    val direct = d.pages.count { it.source == Source.PdfText && it.state == PageState.Done }
    Column(
        Modifier.padding(bottom = 10.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Color.White)
            .border(1.dp, Line, RoundedCornerShape(18.dp)).clickable(onClick = onClick).padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(width = 42.dp, height = 52.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFFF1EEE6)).border(1.dp, Line, RoundedCornerShape(8.dp)),
                contentAlignment = Alignment.Center) {
                Text(if (d.pdf != null) "PDF" else ar(d.pages.size), color = Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(d.name, color = Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    "${ar(d.pages.size)} صفحة" + if (direct > 0) " · ${ar(direct)} استخراج مباشر" else "",
                    color = Muted, fontSize = 12.sp,
                )
            }
            Text(label, color = color, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
        LinearProgressIndicator(
            progress = { if (d.pages.isEmpty()) 0f else d.done.toFloat() / d.pages.size },
            color = if (d.finished) Color(0xFF2E8B62) else Gold, trackColor = Color(0xFFEFEBE1),
            modifier = Modifier.padding(top = 10.dp).fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
        )
    }
}
