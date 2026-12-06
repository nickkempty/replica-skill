package app.relay.photodrop

import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.work.ExistingWorkPolicy
import androidx.work.WorkInfo
import androidx.work.WorkManager
import coil.Coil
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.decode.VideoFrameDecoder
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
        Coil.setImageLoader(ImageLoader.Builder(this).components { add(VideoFrameDecoder.Factory()) }.crossfade(true).build())
        val prefs = Prefs(this)
        if (prefs.autoScreenshots) ScreenshotWorker.arm(this, ExistingWorkPolicy.KEEP)
        ShareShortcut.sync(this, prefs)
        setContent { RelayTheme { RelayApp(prefs) } }
    }
}

@Composable
fun RelayApp(prefs: Prefs) {
    var paired by remember { mutableStateOf(prefs.isPaired) }
    var adding by remember { mutableStateOf(false) }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        when {
            !paired -> PairScreen(prefs, onPaired = { paired = true }, onCancel = null)
            adding -> PairScreen(prefs, onPaired = { adding = false }, onCancel = { adding = false })
            else -> HomeScreen(prefs, onAddPc = { adding = true }, onUnpairedAll = { paired = false })
        }
    }
}

// ---------- pairing ----------

@Composable
fun PairScreen(prefs: Prefs, onPaired: () -> Unit, onCancel: (() -> Unit)?) {
    val ctx = LocalContext.current
    var manual by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    fun pair(link: String) {
        val pc = prefs.applyPairing(link)
        if (pc != null) {
            ShareShortcut.sync(ctx, prefs)
            Toast.makeText(ctx, "จับคู่กับ ${pc.name} แล้ว", Toast.LENGTH_SHORT).show()
            onPaired()
        } else {
            error = "รหัสนี้ไม่ใช่รหัสจับคู่ของ YeetFlip ลองสแกน QR บนหน้าจอ PC อีกครั้ง"
        }
    }
    val scanner = rememberLauncherForActivityResult(ScanContract()) { r -> r.contents?.let { pair(it) } }

    Column(
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp),
    ) {
        Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
            if (onCancel != null) TextButton(onClick = onCancel) { Text("ยกเลิก") }
        }
        Spacer(Modifier.height(40.dp))
        Image(painterResource(R.drawable.brand_mark), contentDescription = null, modifier = Modifier.height(96.dp))
        Spacer(Modifier.height(24.dp))
        if (onCancel == null) {
            Text("ยินดีต้อนรับสู่", style = MaterialTheme.typography.displaySmall)
            Spacer(Modifier.height(6.dp))
            Image(painterResource(R.drawable.brand_wordmark), contentDescription = "YeetFlip", modifier = Modifier.height(48.dp))
        } else {
            Text("เพิ่ม PC", style = MaterialTheme.typography.displaySmall)
        }
        Spacer(Modifier.height(10.dp))
        Text(
            "ส่งรูป วิดีโอ เสียง และ PDF ไป PC ได้ในแตะเดียว และแปลงไฟล์ได้ทั้งบนโทรศัพท์และ PC",
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Normal),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(32.dp))
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                listOf(
                    "ติดตั้ง YeetFlip และ Tailscale บน PC",
                    "ล็อกอิน Tailscale บัญชีเดียวกันทั้ง PC และโทรศัพท์",
                    "บน PC กดการ์ดอุปกรณ์มุมล่างซ้าย แล้วสแกน QR",
                ).forEachIndexed { i, s ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(28.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
                            Text("${i + 1}", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        }
                        Spacer(Modifier.size(14.dp))
                        Text(s, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
        GradientButton(
            "สแกน QR จาก PC",
            onClick = {
                scanner.launch(ScanOptions().apply {
                    setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                    setPrompt("สแกน QR บนหน้าจอ YeetFlip ใน PC")
                    setBeepEnabled(false)
                    setOrientationLocked(false)
                })
            },
            modifier = Modifier.fillMaxWidth().height(56.dp),
        )
        Spacer(Modifier.height(20.dp))
        OutlinedTextField(
            value = manual,
            onValueChange = { manual = it; error = null },
            label = { Text("หรือวางลิงก์จับคู่ (relay://pair…)") },
            singleLine = true,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth(),
        )
        TextButton(onClick = { pair(manual) }, enabled = manual.isNotBlank()) { Text("จับคู่ด้วยลิงก์") }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
        Spacer(Modifier.height(24.dp))
    }
}

// ---------- home ----------

private fun duration(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

private fun kindLabel(k: Kind) = when (k) {
    Kind.IMAGE -> "รูป"; Kind.VIDEO -> "วิดีโอ"; Kind.AUDIO -> "เสียง"; Kind.PDF -> "PDF"; Kind.OTHER -> "ไฟล์"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    prefs: Prefs,
    onAddPc: () -> Unit,
    onUnpairedAll: () -> Unit,
    demo: List<Media.Entry>? = null, // screenshot tests only
    demoSelected: Int = 0,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val wm = remember { WorkManager.getInstance(ctx) }
    val density = LocalDensity.current.density

    var pcs by remember { mutableStateOf(prefs.pcs) }
    var selectedPc by remember { mutableStateOf(prefs.selectedPc?.id) }
    val online = remember { mutableStateMapOf<String, Boolean?>() }
    LaunchedEffect(Unit) {
        if (demo != null) { prefs.pcs.forEachIndexed { i, pc -> online[pc.id] = i == 0 }; return@LaunchedEffect }
        while (true) {
            for (pc in prefs.pcs) {
                online[pc.id] = withContext(Dispatchers.IO) { PcClient(prefs, pc).ping() != null }
            }
            pcs = prefs.pcs
            delay(15_000)
        }
    }
    val target = pcs.firstOrNull { it.id == selectedPc } ?: pcs.firstOrNull()

    var hasMedia by remember { mutableStateOf(demo != null || Perms.anyMedia(ctx)) }
    var fullMedia by remember { mutableStateOf(Perms.fullMedia(ctx)) }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        hasMedia = Perms.anyMedia(ctx)
        fullMedia = Perms.fullMedia(ctx)
    }
    LaunchedEffect(Unit) { if (demo == null) permLauncher.launch(Perms.request()) }

    var entries by remember { mutableStateOf(demo ?: emptyList()) }
    var reload by remember { mutableStateOf(0) }
    LaunchedEffect(hasMedia, reload) { if (hasMedia && demo == null) entries = withContext(Dispatchers.IO) { Media.recent(ctx) } }
    var filter by remember { mutableStateOf(0) }
    val shown = when (filter) {
        1 -> entries.filter { it.kind == Kind.IMAGE }
        2 -> entries.filter { it.kind == Kind.VIDEO }
        else -> entries
    }
    val kinds = remember(entries) { entries.associate { it.uri to it.kind } }

    val selected = remember { mutableStateListOf<Uri>().apply { demo?.take(demoSelected)?.forEach { add(it.uri) } } }
    var category by remember { mutableStateOf(prefs.lastCategory) }
    var showSettings by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf<List<Uri>>(emptyList()) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { picked = it }

    // the job the bar follows (send or convert)
    var job by remember { mutableStateOf<UUID?>(null) }
    var jobLabel by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Uri>>(emptyList()) } // last conversion's files
    val flow = remember(job) { job?.let { wm.getWorkInfoByIdFlow(it) } ?: flowOf(null) }
    val info by flow.collectAsState(initial = null)
    val running = info?.state == WorkInfo.State.RUNNING || info?.state == WorkInfo.State.ENQUEUED
    LaunchedEffect(info?.state) {
        val msg = when (info?.state) {
            WorkInfo.State.SUCCEEDED -> "เสร็จแล้ว ✓"
            WorkInfo.State.CANCELLED -> "ยกเลิกแล้ว"
            WorkInfo.State.FAILED -> "ไม่สำเร็จ ดูรายละเอียดในการแจ้งเตือน"
            else -> null
        }
        if (msg != null) {
            Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
            if (info?.state == WorkInfo.State.SUCCEEDED) {
                reload++
                results = info?.outputData?.getStringArray(Jobs.OUT_URIS)?.map(Uri::parse).orEmpty()
            }
            job = null
        }
    }

    // wheel
    var origin by remember { mutableStateOf(Offset.Zero) }
    var screen by remember { mutableStateOf(Offset.Zero) } // width, height in px
    var wheel by remember { mutableStateOf<WheelState?>(null) }
    fun openWheel(uris: List<Uri>, kind: Kind, at: Offset, dragging: Boolean) {
        val same = uris.filter { (kinds[it] ?: kind) == kind }
        val targets = Targets.forItem(kind, "")
        if (same.isEmpty() || targets.isEmpty()) return
        wheel = WheelState(same, same.size, kindLabel(kind), targets, at).also { it.dragging = dragging }
    }
    fun convert(t: Target) {
        val w = wheel ?: return
        wheel = null
        val needsPc = !Targets.isLocal(kinds[w.uris.first()] ?: Kind.IMAGE, t.id)
        if (needsPc && target == null) {
            Toast.makeText(ctx, "วิดีโอแปลงผ่าน PC จับคู่ PC ก่อน", Toast.LENGTH_LONG).show(); return
        }
        job = Jobs.convert(ctx, w.uris, t.id, target?.id.orEmpty())
        jobLabel = "แปลง ${w.count} ${w.source} → ${t.label}${if (t.sub.isNotEmpty()) " " + t.sub else ""}" + if (needsPc) " ผ่าน ${target?.name}" else ""
        selected.clear()
    }

    val barState = rememberTopAppBarState()
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(barState)

    Box(Modifier.fillMaxSize().onGloballyPositioned {
        origin = it.positionInRoot()
        screen = Offset(it.size.width.toFloat(), it.size.height.toFloat())
    }) {
        Scaffold(
            modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                LargeTopAppBar(
                    title = {
                        Image(painterResource(R.drawable.brand_wordmark), contentDescription = "YeetFlip", modifier = Modifier.height(32.dp))
                    },
                    actions = { TextButton(onClick = { showSettings = true }) { Text("ตั้งค่า", fontSize = 16.sp) } },
                    scrollBehavior = scroll,
                    colors = TopAppBarDefaults.largeTopAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background,
                        scrolledContainerColor = MaterialTheme.colorScheme.background,
                    ),
                )
            },
        ) { pad ->
            LazyVerticalGrid(
                columns = GridCells.Adaptive(112.dp),
                contentPadding = PaddingValues(top = pad.calculateTopPadding(), bottom = 210.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column(Modifier.padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Text(
                            "ส่งไปที่", style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 24.dp),
                        )
                        DeviceStrip(pcs, target?.id, online, onSelect = { selectedPc = it.id; prefs.selectedPcId = it.id }, onAdd = onAddPc)
                        Segmented(listOf("ทั้งหมด", "รูปภาพ", "วิดีโอ"), filter, { filter = it }, Modifier.padding(horizontal = 16.dp).fillMaxWidth())
                    }
                }
                if (!hasMedia) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Column(Modifier.padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("YeetFlip ต้องเข้าถึงรูปและวิดีโอเพื่อแสดงและส่ง", textAlign = TextAlign.Center)
                            Spacer(Modifier.height(12.dp))
                            Button(onClick = { permLauncher.launch(Perms.request()) }) { Text("อนุญาตการเข้าถึง") }
                        }
                    }
                }
                items(shown, key = { it.uri.toString() }) { e ->
                    Tile(
                        e, e.uri in selected, origin,
                        onTap = { if (e.uri in selected) selected.remove(e.uri) else selected.add(e.uri) },
                        onLongPress = { at ->
                            val set = if (e.uri in selected) selected.toList() else listOf(e.uri)
                            openWheel(set, e.kind, at, dragging = true)
                        },
                        onDrag = { at -> wheel?.let { it.hover = it.pick(at, density) } },
                        onRelease = {
                            wheel?.let { w ->
                                w.dragging = false
                                w.targets.getOrNull(w.hover)?.let { convert(it) }
                            }
                        },
                    )
                }
            }
        }

        // floating action bar
        Surface(
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(12.dp).fillMaxWidth(),
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surface,
            shadowElevation = 12.dp,
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when {
                    running -> {
                        val done = info?.progress?.getInt(Jobs.P_DONE, 0) ?: 0
                        val total = info?.progress?.getInt(Jobs.P_TOTAL, 0) ?: 0
                        Text(jobLabel, style = MaterialTheme.typography.titleSmall)
                        LinearProgressIndicator(
                            progress = { if (total > 0) done / total.toFloat() else 0f },
                            modifier = Modifier.fillMaxWidth().clip(CircleShape),
                        )
                        TextButton(onClick = { job?.let { wm.cancelWorkById(it) } }, modifier = Modifier.align(Alignment.End)) { Text("ยกเลิก") }
                    }
                    results.isNotEmpty() && selected.isEmpty() -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    if (results.size == 1) "แปลงเสร็จแล้ว" else "แปลงเสร็จ ${results.size} ไฟล์",
                                    style = MaterialTheme.typography.titleMedium,
                                )
                                Text(
                                    "บันทึกที่ ${Results.folderOf(ctx, results.first())}",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            TextButton(onClick = { results = emptyList() }) { Text("ปิด") }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            GradientButton("เปิด", onClick = {
                                if (!Results.open(ctx, results.first())) Toast.makeText(ctx, "ไม่มีแอปที่เปิดไฟล์ชนิดนี้ได้", Toast.LENGTH_SHORT).show()
                            }, modifier = Modifier.weight(1f).height(48.dp))
                            Button(
                                onClick = { ctx.startActivity(Results.shareIntent(ctx, results)) },
                                modifier = Modifier.weight(1f).height(48.dp), shape = RoundedCornerShape(16.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.surfaceVariant, contentColor = MaterialTheme.colorScheme.onSurface),
                            ) { Text("แชร์", fontWeight = FontWeight.SemiBold) }
                            Button(
                                onClick = {
                                    val pc = target ?: return@Button
                                    job = Jobs.send(ctx, results, category, pc.id)
                                    jobLabel = "ส่ง ${results.size} ไฟล์ไป ${pc.name}"
                                    results = emptyList()
                                },
                                enabled = target != null,
                                modifier = Modifier.weight(1.3f).height(48.dp), shape = RoundedCornerShape(16.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.surfaceVariant, contentColor = MaterialTheme.colorScheme.primary),
                            ) { Text("ส่งไป PC", fontWeight = FontWeight.SemiBold, maxLines = 1) }
                        }
                    }
                    selected.isEmpty() -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("แตะเพื่อเลือก", style = MaterialTheme.typography.titleSmall)
                                Text("กดค้างที่ไฟล์เพื่อแปลง", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Button(
                                onClick = { picker.launch(arrayOf("image/*", "video/*", "audio/*", "application/pdf")) },
                                shape = RoundedCornerShape(16.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.surfaceVariant, contentColor = MaterialTheme.colorScheme.primary),
                            ) { Text("ไฟล์ · เสียง · PDF") }
                        }
                    }
                    else -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("เลือก ${selected.size} รายการ", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                            TextButton(onClick = { selected.clear() }) { Text("ล้าง") }
                        }
                        CategoryChips(category, { category = it; prefs.lastCategory = it })
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(
                                onClick = {
                                    val first = selected.first()
                                    openWheel(selected.toList(), kinds[first] ?: Kind.IMAGE, Offset(screen.x / 2, screen.y * 0.42f), dragging = false)
                                },
                                modifier = Modifier.weight(1f).height(52.dp),
                                shape = RoundedCornerShape(16.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.surfaceVariant, contentColor = MaterialTheme.colorScheme.onSurface),
                            ) { Text("แปลง", fontWeight = FontWeight.SemiBold) }
                            GradientButton(
                                "ส่งไป ${target?.name ?: "PC"}",
                                onClick = {
                                    val pc = target ?: return@GradientButton
                                    job = Jobs.send(ctx, selected.toList(), category, pc.id)
                                    jobLabel = "ส่ง ${selected.size} รายการไป ${pc.name}"
                                    selected.clear()
                                },
                                enabled = target != null,
                                modifier = Modifier.weight(2f).height(52.dp),
                            )
                        }
                    }
                }
            }
        }

        wheel?.let { w -> ConvertWheel(w, onPick = { convert(it) }, onDismiss = { wheel = null }) }
    }

    if (picked.isNotEmpty()) {
        ShareSheet(picked, prefs, onDone = { picked = emptyList(); reload++ })
    }

    if (showSettings) {
        SettingsSheet(
            prefs, pcs, online, fullMedia,
            onChanged = { pcs = prefs.pcs; selectedPc = prefs.selectedPc?.id; if (pcs.isEmpty()) onUnpairedAll() },
            onAdd = { showSettings = false; onAddPc() },
            onDismiss = { showSettings = false },
        )
    }
}

@Composable
private fun Tile(
    e: Media.Entry,
    isSel: Boolean,
    origin: Offset,
    onTap: () -> Unit,
    onLongPress: (Offset) -> Unit,
    onDrag: (Offset) -> Unit,
    onRelease: () -> Unit,
) {
    var pos by remember { mutableStateOf(Offset.Zero) }
    var suppressTap by remember { mutableStateOf(false) }
    Box(
        Modifier.aspectRatio(1f)
            .onGloballyPositioned { pos = it.positionInRoot() - origin }
            .pointerInput(e.uri) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { off -> suppressTap = true; onLongPress(pos + off) },
                    onDrag = { change, _ -> change.consume(); onDrag(pos + change.position) },
                    onDragEnd = onRelease,
                    onDragCancel = onRelease,
                )
            }
            .pointerInput(e.uri) {
                detectTapGestures(onTap = { if (suppressTap) suppressTap = false else onTap() })
            }
    ) {
        AsyncImage(
            model = e.uri,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize().then(if (isSel) Modifier.padding(6.dp).clip(RoundedCornerShape(12.dp)) else Modifier)
                .background(MaterialTheme.colorScheme.surfaceVariant),
        )
        if (e.kind == Kind.VIDEO) {
            Text(
                "▶ " + duration(e.durationMs), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.align(Alignment.BottomStart).padding(6.dp).clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.5f)).padding(horizontal = 7.dp, vertical = 2.dp),
            )
        }
        Box(
            Modifier.align(Alignment.TopEnd).padding(7.dp).size(24.dp).clip(CircleShape)
                .then(if (isSel) Modifier.background(Brand) else Modifier.background(Color.Black.copy(alpha = 0.16f)))
                .border(1.5.dp, Color.White, CircleShape),
            contentAlignment = Alignment.Center,
        ) { if (isSel) Text("✓", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsSheet(
    prefs: Prefs,
    pcs: List<Pc>,
    online: Map<String, Boolean?>,
    fullMedia: Boolean,
    onChanged: () -> Unit,
    onAdd: () -> Unit,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    var auto by remember { mutableStateOf(prefs.autoScreenshots) }
    val scope = rememberCoroutineScope()
    var diagFor by remember { mutableStateOf<String?>(null) }
    var diag by remember { mutableStateOf<Diagnosis?>(null) }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.background) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 32.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("ตั้งค่า", style = MaterialTheme.typography.headlineMedium)
            Text("PC ที่จับคู่", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Card(Modifier.fillMaxWidth()) {
                Column {
                    pcs.forEachIndexed { i, pc ->
                        if (i > 0) HorizontalDivider(Modifier.padding(start = 64.dp), color = MaterialTheme.colorScheme.outlineVariant)
                        Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(36.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
                                PcGlyph(MaterialTheme.colorScheme.onSurface, Modifier.size(20.dp))
                            }
                            Spacer(Modifier.size(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(pc.name, style = MaterialTheme.typography.titleMedium)
                                val st = when (online[pc.id]) { true -> "ออนไลน์"; false -> "ออฟไลน์"; null -> "กำลังตรวจ…" }
                                val ts = if (pc.hosts.any { isTailscale(it) }) "Tailscale" else "Wi‑Fi เท่านั้น"
                                Text("$st · $ts", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            TextButton(onClick = {
                                diagFor = pc.id
                                diag = null
                                scope.launch {
                                    val phoneIp = withContext(Dispatchers.IO) { phoneTailscaleIp() }
                                    val checks = withContext(Dispatchers.IO) { PcClient(prefs, pc).checkAll() }
                                    diag = diagnose(checks, phoneIp)
                                    onChanged()
                                }
                            }) { Text("ทดสอบ") }
                            TextButton(onClick = {
                                prefs.remove(pc.id)
                                ShareShortcut.sync(ctx, prefs)
                                onChanged()
                            }) { Text("ลบ", color = MaterialTheme.colorScheme.error) }
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    TextButton(onClick = onAdd, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("+ เพิ่ม PC", fontSize = 16.sp) }
                }
            }
            if (diagFor != null) {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val d = diag
                        val name = pcs.firstOrNull { it.id == diagFor }?.name ?: "PC"
                        if (d == null) {
                            Text("กำลังทดสอบการเชื่อมต่อกับ $name…", style = MaterialTheme.typography.titleMedium)
                            LinearProgressIndicator(Modifier.fillMaxWidth().clip(CircleShape))
                        } else {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    Modifier.size(26.dp).clip(CircleShape).background(if (d.anywhere) Green else Orange),
                                    contentAlignment = Alignment.Center,
                                ) { Text(if (d.anywhere) "✓" else "!", color = Color.White, fontWeight = FontWeight.Bold) }
                                Spacer(Modifier.size(10.dp))
                                Text(d.title, style = MaterialTheme.typography.titleMedium)
                            }
                            Text(d.advice, style = MaterialTheme.typography.bodyMedium)
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            Text(
                                "Tailscale บนโทรศัพท์: " + (d.phoneIp?.let { "เปิดอยู่ ($it)" } ?: "ไม่ได้เปิด"),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            d.checks.forEach { c ->
                                Text(
                                    (if (c.ok) "✓ " else "✗ ") + c.host + (if (c.tailscale) " (Tailscale)" else " (Wi‑Fi)") +
                                        if (c.ok) " · ${c.ms} ms" else " · ติดต่อไม่ได้",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (c.ok) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            TextButton(onClick = { diagFor = null }, modifier = Modifier.align(Alignment.End)) { Text("ปิด") }
                        }
                    }
                }
            }
            if (pcs.any { pc -> pc.hosts.none { isTailscale(it) } }) {
                Text(
                    "PC ที่ขึ้นว่า “Wi‑Fi เท่านั้น” ยังไม่มีที่อยู่ Tailscale เปิด Tailscale บน PC แล้วต่อ Wi‑Fi เดียวกันครั้งหนึ่ง แอปจะอัปเดตให้เอง",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text("อัตโนมัติ", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Card(Modifier.fillMaxWidth()) {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("ส่งภาพหน้าจออัตโนมัติ", style = MaterialTheme.typography.titleMedium)
                        Text(
                            if (auto && !fullMedia) "ต้องอนุญาตให้เข้าถึงรูปทั้งหมด" else "ไปที่ ${prefs.selectedPc?.name ?: "PC ที่เลือก"} · หมวดภาพหน้าจอ",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (auto && !fullMedia) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = auto, onCheckedChange = {
                        auto = it
                        if (it) ScreenshotWorker.enable(ctx) else ScreenshotWorker.disable(ctx)
                    })
                }
            }
            Text(
                "ไฟล์ที่แปลงบนโทรศัพท์อยู่ในโฟลเดอร์ YeetFlip ของรูปภาพ วิดีโอ เพลง หรือดาวน์โหลด",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
