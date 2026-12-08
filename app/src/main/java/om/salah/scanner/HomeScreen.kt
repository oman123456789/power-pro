package om.salah.scanner

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun HomeScreen(go: (Screen) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val docs by Store.docs.collectAsState()
    val model by ArabicModel.progress.collectAsState()

    val pickImages = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
        if (uris.isNotEmpty()) scope.launch { Importer.images(ctx, uris); go(Screen.Queue) }
    }
    val pickPdf = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
        if (uris.isNotEmpty()) scope.launch { uris.forEach { Importer.pdf(ctx, it) }; go(Screen.Queue) }
    }

    Column(Modifier.fillMaxSize().background(Paper).statusBarsPadding().navigationBarsPadding()) {
        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp)) {
            Text("قارئ النصوص", color = Ink, fontSize = 26.sp, fontWeight = FontWeight.Bold)
            Text("استخراج النص العربي من الصور وملفات PDF", color = Muted, fontSize = 13.sp)
        }

        // المحرك: في الجهاز الآن، والسحابي (الأدق) بعد اختيار الخدمة
        Row(
            Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Tint).padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Box(Modifier.weight(1f).height(40.dp).clip(RoundedCornerShape(11.dp))
                .clickable { Toast.makeText(ctx, "المحرك السحابي يُضاف بعد اختيار الخدمة", Toast.LENGTH_SHORT).show() },
                contentAlignment = Alignment.Center) {
                Text("دقة عالية جدًا · قريبًا", color = Muted, fontSize = 13.sp)
            }
            Box(Modifier.weight(1f).height(40.dp).clip(RoundedCornerShape(11.dp)).background(Ink), contentAlignment = Alignment.Center) {
                Text("في الجهاز · بدون إنترنت", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }

        if (model == null || model!! < 1f) ModelCard(model)

        // الكاميرا
        Box(
            Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp).fillMaxWidth().height(160.dp).clip(RoundedCornerShape(24.dp))
                .background(Ink).clickable { go(Screen.Camera) }.padding(20.dp),
        ) {
            Box(Modifier.align(Alignment.BottomStart).offset((-50).dp, 60.dp).size(170.dp).border(28.dp, Gold.copy(alpha = .14f), CircleShape))
            Box(Modifier.size(48.dp).clip(RoundedCornerShape(16.dp)).background(Gold), contentAlignment = Alignment.Center) { Icon(Icons.camera, Ink, 24.dp) }
            Column(Modifier.align(Alignment.BottomStart)) {
                Text("صوّر بالكاميرا", color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                Text("صفحة أو عدة صفحات متتابعة", color = Color(0xFFC9D6D1), fontSize = 13.sp)
            }
        }

        Row(Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SourceTile("رفع صور", "مئات الصور دفعة واحدة", Icons.images, Modifier.weight(1f)) { pickImages.launch(arrayOf("image/*")) }
            SourceTile("ملفات PDF", "ممسوحة أو نصية", Icons.pdf, Modifier.weight(1f)) { pickPdf.launch(arrayOf("application/pdf")) }
        }

        Row(Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("المستندات", color = Ink, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            if (docs.any { !it.finished }) Text("جارٍ الاستخراج", color = GoldDeep, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { go(Screen.Queue) }.padding(6.dp))
        }
        if (docs.isEmpty()) {
            Text("لا مستندات بعد. صوّر صفحة أو ارفع صورًا أو ملف PDF.", color = Muted, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 20.dp))
        }
        LazyColumn(Modifier.weight(1f).padding(horizontal = 20.dp)) {
            items(docs, key = { it.id }) { d -> DocRow(d) { go(if (d.finished) Screen.Result(d.id) else Screen.Queue) } }
            item { Spacer(Modifier.height(16.dp)) }
        }
    }
}

@Composable
private fun ModelCard(p: Float?) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    Column(
        Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Warn)
            .border(1.dp, Color(0xFFEFD9AE), RoundedCornerShape(16.dp)).padding(12.dp),
    ) {
        Text("محرك العربية في الجهاز", color = Ink, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        Text("يُنزَّل مرة واحدة (١٧ ميغابايت)، ثم يعمل بدون إنترنت.", color = Color(0xFF6B4A12), fontSize = 12.sp)
        if (p != null) {
            LinearProgressIndicator(progress = { p }, color = GoldDeep, trackColor = Color.White, modifier = Modifier.padding(top = 8.dp).fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)))
        } else {
            Text("نزّله الآن", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(top = 8.dp).clip(RoundedCornerShape(10.dp)).background(Ink)
                    .clickable { scope.launch { runCatching { ArabicModel.ensure(ctx) }.onFailure { Toast.makeText(ctx, "تعذّر التنزيل، تحقق من الاتصال", Toast.LENGTH_LONG).show() } } }
                    .padding(horizontal = 14.dp, vertical = 8.dp))
        }
    }
}

@Composable
private fun SourceTile(title: String, sub: String, icon: String, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.height(120.dp).clip(RoundedCornerShape(20.dp)).background(Color.White).border(1.dp, Line, RoundedCornerShape(20.dp))
            .clickable(onClick = onClick).padding(16.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Icon(icon, Color(0xFFB0711A), 26.dp)
        Column {
            Text(title, color = Ink, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Text(sub, color = Muted, fontSize = 12.sp)
        }
    }
}

@Composable
fun DocRow(d: Doc, onClick: () -> Unit) {
    Row(
        Modifier.padding(bottom = 8.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color.White)
            .border(1.dp, Line, RoundedCornerShape(16.dp)).clickable(onClick = onClick).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(width = 40.dp, height = 48.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFFF1EEE6)).border(1.dp, Line, RoundedCornerShape(8.dp)),
            contentAlignment = Alignment.Center) {
            Text(if (d.pdf != null) "PDF" else d.pages.size.toString(), color = Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(d.name, color = Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val when_ = SimpleDateFormat("d MMM", Locale("ar")).format(Date(d.created))
            Text(
                "${d.pages.size} صفحة · " + (if (d.finished) when_ else "${d.done} من ${d.pages.size}"),
                color = Muted, fontSize = 12.sp,
            )
        }
    }
}
