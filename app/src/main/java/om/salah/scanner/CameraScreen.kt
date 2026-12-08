package om.salah.scanner

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import kotlinx.coroutines.launch
import java.io.File

private val CamBg = Color(0xFF0D1715)

/** تصوير متتابع: كل لقطة صفحة، و«تم» تُنشئ مستندًا وتبدأ الاستخراج. */
@Composable
fun CameraScreen(onDone: (String?) -> Unit) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    var granted by remember { mutableStateOf(ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it; if (!it) onDone(null) }
    val shots = remember { mutableStateListOf<File>() }
    var flash by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val capture = remember { ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY).build() }
    val shotsDir = remember { File(ctx.cacheDir, "shots").apply { deleteRecursively(); mkdirs() } }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
        if (uris.isNotEmpty()) scope.launch { onDone(Importer.images(ctx, uris)) }
    }

    if (!granted) { DisposableEffect(Unit) { ask.launch(Manifest.permission.CAMERA); onDispose {} }; return }

    fun finish() {
        if (shots.isEmpty()) { onDone(null); return }
        scope.launch { onDone(Importer.images(ctx, shots.map { Uri.fromFile(it) }, "تصوير · ${ar(shots.size)} صفحة")) }
    }

    Column(Modifier.fillMaxSize().background(CamBg).statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            RoundIcon(Icons.close, "إغلاق") { onDone(null) }
            Spacer(Modifier.weight(1f))
            Text("تصوير متتابع", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            RoundIcon(Icons.flash, "الفلاش", if (flash) Gold else Color.White) {
                flash = !flash
                capture.flashMode = if (flash) ImageCapture.FLASH_MODE_ON else ImageCapture.FLASH_MODE_OFF
            }
        }
        Box(Modifier.weight(1f).padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Color(0xFF26302D))) {
            AndroidView(
                factory = { c ->
                    PreviewView(c).also { pv ->
                        val f = ProcessCameraProvider.getInstance(c)
                        f.addListener({
                            val p = f.get()
                            val preview = Preview.Builder().build().also { it.setSurfaceProvider(pv.surfaceProvider) }
                            p.unbindAll()
                            p.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, capture)
                        }, ContextCompat.getMainExecutor(c))
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
            Text("ضع الصفحة كاملة داخل الإطار، في إضاءة جيدة", color = Gold, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 14.dp).clip(RoundedCornerShape(10.dp)).background(CamBg.copy(alpha = .78f)).padding(horizontal = 12.dp, vertical = 6.dp))
        }
        LazyRow(Modifier.fillMaxWidth().height(80.dp).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            itemsIndexed(shots, key = { _, f -> f.name }) { i, f ->
                Box(Modifier.size(width = 44.dp, height = 58.dp)) {
                    val bmp = remember(f) { android.graphics.BitmapFactory.decodeFile(f.absolutePath, android.graphics.BitmapFactory.Options().apply { inSampleSize = 16 })?.asImageBitmap() }
                    if (bmp != null) androidx.compose.foundation.Image(bmp, null, Modifier.fillMaxSize().clip(RoundedCornerShape(8.dp)), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                    Box(Modifier.offset((-6).dp, (-6).dp).size(20.dp).clip(CircleShape).background(Gold).clickable { shots.remove(f) }, contentAlignment = Alignment.Center) {
                        Text(ar(i + 1), color = Ink, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(52.dp).clip(RoundedCornerShape(16.dp)).border(1.dp, Color.White.copy(alpha = .22f), RoundedCornerShape(16.dp))
                .clickable { gallery.launch(arrayOf("image/*")) }, contentAlignment = Alignment.Center) { Icon(Icons.gallery, Color.White, 22.dp) }
            Spacer(Modifier.weight(1f))
            Box(
                Modifier.size(80.dp).clip(CircleShape).border(4.dp, Color.White, CircleShape).clickable(enabled = !busy) {
                    busy = true
                    val f = File(shotsDir, "s${System.currentTimeMillis()}.jpg")
                    capture.takePicture(ImageCapture.OutputFileOptions.Builder(f).build(), ContextCompat.getMainExecutor(ctx),
                        object : ImageCapture.OnImageSavedCallback {
                            override fun onImageSaved(r: ImageCapture.OutputFileResults) { shots += f; busy = false }
                            override fun onError(e: ImageCaptureException) { busy = false; Toast.makeText(ctx, "تعذّر الالتقاط", Toast.LENGTH_SHORT).show() }
                        })
                }.padding(6.dp),
            ) { Box(Modifier.fillMaxSize().clip(CircleShape).background(if (busy) Color.White.copy(alpha = .5f) else Color.White)) }
            Spacer(Modifier.weight(1f))
            Row(Modifier.height(52.dp).clip(RoundedCornerShape(16.dp)).background(Gold).clickable { finish() }.padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(if (shots.isEmpty()) "إلغاء" else "تم (${ar(shots.size)})", color = Ink, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun RoundIcon(icon: String, label: String, tint: Color = Color.White, onClick: () -> Unit) {
    Box(Modifier.size(44.dp).clip(CircleShape).background(Color.White.copy(alpha = .10f)).clickable(onClickLabel = label, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, tint, 20.dp)
    }
}

