package app.relay.photodrop

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.IntentCompat
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Opens from Android's share sheet (or a PC's direct-share shortcut): send or convert. */
class ShareActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uris = sharedUris(intent)
        val prefs = Prefs(this)
        val pcFromShortcut = intent.getStringExtra(ShareShortcut.EXTRA_PC)
            ?: intent.getStringExtra(Intent.EXTRA_SHORTCUT_ID)?.removePrefix("pc-")
        setContent { RelayTheme { ShareSheet(uris, prefs, pcFromShortcut, onDone = { finish() }) } }
    }

    private fun sharedUris(intent: Intent): List<Uri> = when (intent.action) {
        Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
        Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
        else -> emptyList()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShareSheet(uris: List<Uri>, prefs: Prefs, initialPc: String? = null, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val items by produceState(initialValue = emptyList<Item>(), uris) {
        value = withContext(Dispatchers.IO) { uris.map { Media.describe(ctx, it) } }
    }
    val pcs = remember { prefs.pcs }
    var pcId by remember { mutableStateOf(prefs.pc(initialPc)?.id) }
    val online = remember { mutableStateMapOf<String, Boolean?>() }
    LaunchedEffect(Unit) {
        for (pc in pcs) online[pc.id] = withContext(Dispatchers.IO) { PcClient(prefs, pc).ping() != null }
    }
    var category by remember { mutableStateOf(prefs.lastCategory) }
    var busy by remember { mutableStateOf(false) }
    var wheel by remember { mutableStateOf<WheelState?>(null) }
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val pc = pcs.firstOrNull { it.id == pcId }

    fun send() {
        val target = pc ?: return
        busy = true
        scope.launch {
            val copies = withContext(Dispatchers.IO) { Media.copyToCache(ctx, uris) }
            prefs.lastCategory = category
            prefs.selectedPcId = target.id
            Jobs.send(ctx, copies, category, target.id)
            Toast.makeText(ctx, "กำลังส่งไป ${target.name}", Toast.LENGTH_SHORT).show()
            onDone()
        }
    }

    fun convert(t: Target) {
        val w = wheel ?: return
        wheel = null
        val kind = items.firstOrNull()?.kind ?: Kind.OTHER
        if (!Targets.isLocal(kind, t.id) && pc == null) {
            Toast.makeText(ctx, "วิดีโอและเสียงแปลงผ่าน PC จับคู่ PC ก่อน", Toast.LENGTH_LONG).show()
            return
        }
        busy = true
        scope.launch {
            val copies = withContext(Dispatchers.IO) { Media.copyToCache(ctx, w.uris) }
            Jobs.convert(ctx, copies, t.id, pc?.id.orEmpty())
            Toast.makeText(ctx, "กำลังแปลงเป็น ${t.label}${if (t.sub.isNotEmpty()) " " + t.sub else ""}", Toast.LENGTH_SHORT).show()
            onDone()
        }
    }

    val w = wheel
    if (w != null) {
        Dialog(onDismissRequest = { wheel = null }, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                LaunchedEffect(w) { w.center = Offset(constraints.maxWidth / 2f, constraints.maxHeight * 0.45f) }
                ConvertWheel(w, onPick = { convert(it) }, onDismiss = { wheel = null })
            }
        }
        return
    }

    ModalBottomSheet(onDismissRequest = onDone, sheetState = sheet, containerColor = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxWidth().padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            val kinds = items.map { it.kind }.distinct()
            val what = if (kinds.size == 1) when (kinds[0]) {
                Kind.IMAGE -> "รูป"; Kind.VIDEO -> "วิดีโอ"; Kind.AUDIO -> "ไฟล์เสียง"; Kind.PDF -> "PDF"; Kind.OTHER -> "ไฟล์"
            } else "ไฟล์"
            Text(
                "${uris.size} $what", style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.padding(horizontal = 24.dp),
            )
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 20.dp)) {
                items(items.take(20)) { it ->
                    Box(Modifier.size(84.dp).clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
                        if (it.kind == Kind.IMAGE || it.kind == Kind.VIDEO) {
                            AsyncImage(model = it.uri, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        } else {
                            Text(it.name.substringAfterLast('.', "").uppercase(), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            if (pcs.isNotEmpty()) {
                Text("ส่งไปที่", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 24.dp))
                DeviceStrip(pcs, pcId, online, onSelect = { pcId = it.id }, onAdd = null)
                CategoryChips(category, { category = it }, Modifier.padding(horizontal = 18.dp))
            } else {
                Text(
                    "ยังไม่ได้จับคู่กับ PC เปิดแอป Relay เพื่อจับคู่ ระหว่างนี้แปลงรูปและ PDF บนโทรศัพท์ได้",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 24.dp),
                )
            }
            Row(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = {
                        val first = items.firstOrNull() ?: return@Button
                        val same = items.filter { it.kind == first.kind }
                        val targets = Targets.forItem(first.kind, first.name)
                        if (targets.isEmpty()) {
                            Toast.makeText(ctx, "ไฟล์ชนิดนี้ยังแปลงไม่ได้", Toast.LENGTH_SHORT).show(); return@Button
                        }
                        wheel = WheelState(same.map { it.uri }, same.size, first.name.substringAfterLast('.', "").uppercase(), targets, Offset.Zero)
                            .also { it.dragging = false }
                    },
                    enabled = !busy && items.isNotEmpty(),
                    modifier = Modifier.weight(1f).height(54.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.surfaceVariant, contentColor = MaterialTheme.colorScheme.onSurface),
                ) { Text("แปลง", fontWeight = FontWeight.SemiBold) }
                Button(
                    onClick = { send() },
                    enabled = !busy && pc != null && uris.isNotEmpty(),
                    modifier = Modifier.weight(2f).height(54.dp),
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Text(if (busy) "กำลังเตรียม…" else "ส่งไป ${pc?.name ?: "PC"}", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
            }
        }
    }
}
