package app.relay.photodrop

import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.work.ExistingWorkPolicy
import androidx.work.WorkInfo
import androidx.work.WorkManager
import coil.compose.AsyncImage
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        Notifier.ensureChannel(this)
        val prefs = Prefs(this)
        if (prefs.autoScreenshots) ScreenshotWorker.arm(this, ExistingWorkPolicy.KEEP)
        setContent { RelayTheme { RelayApp(prefs) } }
    }
}

@Composable
fun RelayApp(prefs: Prefs) {
    var paired by remember { mutableStateOf(prefs.isPaired) }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        if (paired) HomeScreen(prefs, onUnpair = { paired = false })
        else PairScreen(prefs, onPaired = { paired = true })
    }
}

@Composable
fun PairScreen(prefs: Prefs, onPaired: () -> Unit) {
    val ctx = LocalContext.current
    var manual by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    fun pair(link: String) {
        if (prefs.applyPairing(link)) {
            ShareShortcut.publish(ctx, prefs)
            Toast.makeText(ctx, "จับคู่กับ ${prefs.pcName} แล้ว", Toast.LENGTH_SHORT).show()
            onPaired()
        } else {
            error = "รหัสนี้ไม่ใช่รหัสจับคู่ของ Relay ลองสแกน QR บนหน้าจอ PC อีกครั้ง"
        }
    }

    val scanner = rememberLauncherForActivityResult(ScanContract()) { r -> r.contents?.let { pair(it) } }

    Column(
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 28.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text("Relay", fontSize = 48.sp, fontWeight = FontWeight.Bold, letterSpacing = (-1).sp)
        Spacer(Modifier.height(8.dp))
        Text(
            "ถ่ายแล้วส่ง แตะครั้งเดียว รูปไปถึง PC ที่ทำงานทันที",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(40.dp))
        Text("เปิด Relay บน PC แล้วสแกน QR ที่หน้า “จับคู่โทรศัพท์”", style = MaterialTheme.typography.bodyLarge)
        Spacer(Modifier.height(16.dp))
        Button(
            onClick = {
                scanner.launch(ScanOptions().apply {
                    setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                    setPrompt("สแกน QR บนหน้าจอ Relay ใน PC")
                    setBeepEnabled(false)
                    setOrientationLocked(false)
                })
            },
            modifier = Modifier.fillMaxWidth().height(56.dp),
            shape = RoundedCornerShape(16.dp),
        ) { Text("สแกน QR จาก PC", fontSize = 17.sp, fontWeight = FontWeight.SemiBold) }
        Spacer(Modifier.height(28.dp))
        OutlinedTextField(
            value = manual,
            onValueChange = { manual = it; error = null },
            label = { Text("หรือวางลิงก์จับคู่ (relay://pair…)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        TextButton(onClick = { pair(manual) }, enabled = manual.isNotBlank()) { Text("จับคู่ด้วยลิงก์") }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(prefs: Prefs, onUnpair: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val wm = remember { WorkManager.getInstance(ctx) }

    var hasMedia by remember { mutableStateOf(Perms.anyMedia(ctx)) }
    var fullMedia by remember { mutableStateOf(Perms.fullMedia(ctx)) }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        hasMedia = Perms.anyMedia(ctx)
        fullMedia = Perms.fullMedia(ctx)
    }
    LaunchedEffect(Unit) { permLauncher.launch(Perms.request()) }

    var photos by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var reload by remember { mutableStateOf(0) }
    LaunchedEffect(hasMedia, reload) {
        if (hasMedia) photos = withContext(Dispatchers.IO) { Media.recent(ctx) }
    }

    val selected = remember { mutableStateListOf<Uri>() }
    var category by remember { mutableStateOf(prefs.lastCategory) }
    var online by remember { mutableStateOf<Boolean?>(null) }
    var pcName by remember { mutableStateOf(prefs.pcName) }
    LaunchedEffect(Unit) {
        while (true) {
            online = withContext(Dispatchers.IO) { PcClient(prefs).ping() != null }
            pcName = prefs.pcName
            delay(15_000)
        }
    }

    var auto by remember { mutableStateOf(prefs.autoScreenshots) }
    var showSettings by remember { mutableStateOf(false) }
    var workId by remember { mutableStateOf<UUID?>(null) }
    val workFlow = remember(workId) { workId?.let { wm.getWorkInfoByIdFlow(it) } ?: flowOf(null) }
    val work by workFlow.collectAsState(initial = null)
    val sending = work?.state == WorkInfo.State.RUNNING || work?.state == WorkInfo.State.ENQUEUED

    LaunchedEffect(work?.state) {
        when (work?.state) {
            WorkInfo.State.SUCCEEDED -> {
                Toast.makeText(ctx, "ส่งแล้ว ✓", Toast.LENGTH_SHORT).show(); workId = null
            }
            WorkInfo.State.CANCELLED -> {
                Toast.makeText(ctx, "ยกเลิกการส่งแล้ว", Toast.LENGTH_SHORT).show(); workId = null
            }
            WorkInfo.State.FAILED -> {
                Toast.makeText(ctx, "ส่งไม่สำเร็จ", Toast.LENGTH_LONG).show(); workId = null
            }
            else -> {}
        }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        // Header
        Row(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("รูปล่าสุด", fontSize = 30.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(8.dp).clip(CircleShape).background(
                            when (online) {
                                true -> Color(0xFF1F9D55); false -> Color(0xFFB45309); null -> Color.Gray
                            }
                        )
                    )
                    Spacer(Modifier.size(6.dp))
                    Text(
                        when (online) {
                            true -> "เชื่อมต่อ $pcName"; false -> "$pcName ออฟไลน์ · รูปจะรอส่ง"; null -> "กำลังหา $pcName…"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            TextButton(onClick = { showSettings = true }, modifier = Modifier.heightIn(min = 44.dp)) { Text("ตั้งค่า") }
        }

        // Auto screenshot switch
        Row(
            Modifier.padding(horizontal = 16.dp).fillMaxWidth().heightIn(min = 52.dp)
                .clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceVariant)
                .clickable(role = Role.Switch) {
                    auto = !auto
                    if (auto) ScreenshotWorker.enable(ctx) else ScreenshotWorker.disable(ctx)
                }
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("ส่งภาพหน้าจออัตโนมัติ", style = MaterialTheme.typography.bodyLarge)
                if (auto && !fullMedia) {
                    Text(
                        "ต้องอนุญาตให้เข้าถึงรูปทั้งหมด",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            Switch(checked = auto, onCheckedChange = null)
        }
        Spacer(Modifier.height(10.dp))

        // Grid
        Box(Modifier.weight(1f)) {
            if (!hasMedia) {
                Column(
                    Modifier.fillMaxSize().padding(32.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text("Relay ต้องเข้าถึงรูปเพื่อแสดงและส่งรูป", textAlign = TextAlign.Center)
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = { permLauncher.launch(Perms.request()) }) { Text("อนุญาตการเข้าถึงรูป") }
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    contentPadding = PaddingValues(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    items(photos, key = { it.toString() }) { uri ->
                        val isSel = uri in selected
                        Box(
                            Modifier.aspectRatio(1f)
                                .clickable(role = Role.Checkbox) { if (isSel) selected.remove(uri) else selected.add(uri) }
                        ) {
                            AsyncImage(
                                model = uri,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                                    .then(if (isSel) Modifier.padding(8.dp) else Modifier)
                                    .clip(RoundedCornerShape(if (isSel) 10.dp else 3.dp)),
                            )
                            Box(
                                Modifier.align(Alignment.BottomEnd).padding(8.dp).size(24.dp).clip(CircleShape)
                                    .background(if (isSel) MaterialTheme.colorScheme.primary else Color.Black.copy(alpha = 0.18f))
                                    .border(2.dp, Color.White, CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (isSel) Text("✓", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }

        // Send bar
        Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 0.dp) {
            Column(Modifier.navigationBarsPadding()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                Column(
                    Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (sending) {
                        val done = work?.progress?.getInt(Uploads.P_DONE, 0) ?: 0
                        val total = work?.progress?.getInt(Uploads.P_TOTAL, 0) ?: 0
                        Text(
                            if (total > 0) "กำลังส่ง ${minOf(done + 1, total)}/$total รูปไป $pcName" else "รอส่งไป $pcName…",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        LinearProgressIndicator(
                            progress = { if (total > 0) done / total.toFloat() else 0f },
                            modifier = Modifier.fillMaxWidth().clip(CircleShape),
                        )
                        OutlinedButton(
                            onClick = { workId?.let { wm.cancelWorkById(it) } },
                            modifier = Modifier.fillMaxWidth().height(52.dp),
                            shape = RoundedCornerShape(14.dp),
                        ) { Text("ยกเลิกการส่ง") }
                    } else {
                        CategoryChips(category, { category = it; prefs.lastCategory = it })
                        Button(
                            onClick = {
                                val batch = selected.toList()
                                selected.clear()
                                workId = Uploads.enqueue(ctx, batch, category)
                            },
                            enabled = selected.isNotEmpty(),
                            modifier = Modifier.fillMaxWidth().height(52.dp),
                            shape = RoundedCornerShape(14.dp),
                        ) {
                            Text(
                                if (selected.isEmpty()) "เลือกรูปที่จะส่ง" else "ส่ง ${selected.size} รูปไป PC",
                                fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        }
    }

    if (showSettings) {
        ModalBottomSheet(onDismissRequest = { showSettings = false }) {
            Column(
                Modifier.padding(horizontal = 24.dp).padding(bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("ตั้งค่า", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text("จับคู่กับ: $pcName", style = MaterialTheme.typography.bodyLarge)
                Text(
                    "ที่อยู่: ${prefs.hosts.joinToString(", ")} · พอร์ต ${prefs.port}",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (prefs.hosts.none { isTailscale(it) }) {
                    Text(
                        "ยังไม่มีที่อยู่ Tailscale ของ PC จึงส่งได้เฉพาะ Wi‑Fi เดียวกัน " +
                            "เปิด Tailscale บน PC แล้วต่อ Wi‑Fi เดียวกันครั้งหนึ่ง แอปจะอัปเดตที่อยู่ให้เอง",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
                    )
                }
                OutlinedButton(onClick = {
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) { PcClient(prefs).ping() != null }
                        online = ok
                        Toast.makeText(ctx, if (ok) "เชื่อมต่อ ${prefs.pcName} ได้" else "ติดต่อ PC ไม่ได้", Toast.LENGTH_SHORT).show()
                    }
                }, modifier = Modifier.fillMaxWidth().height(48.dp)) { Text("ทดสอบการเชื่อมต่อ") }
                OutlinedButton(onClick = { reload++; showSettings = false }, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                    Text("โหลดรูปใหม่")
                }
                TextButton(onClick = {
                    ScreenshotWorker.disable(ctx)
                    ShareShortcut.remove(ctx)
                    prefs.clearPairing()
                    showSettings = false
                    onUnpair()
                }, modifier = Modifier.fillMaxWidth()) {
                    Text("ยกเลิกการจับคู่", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}
