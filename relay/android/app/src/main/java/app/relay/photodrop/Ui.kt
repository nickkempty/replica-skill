package app.relay.photodrop

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sin

// ---------- theme: iOS system palette, One UI shapes ----------

// YeetFlip: sky blue → periwinkle → lavender (sampled from the logo)
val BrandBlue = Color(0xFF419FED)
val BrandPeri = Color(0xFF7F84EC)
val BrandPurple = Color(0xFFAB6CEB)
val Brand = Brush.linearGradient(listOf(BrandBlue, BrandPeri, BrandPurple))
val Indigo = BrandPeri
val Green = Color(0xFF34C759)
val Orange = Color(0xFFFF9500)

private val Light = lightColorScheme(
    primary = Color(0xFF5B67E6), onPrimary = Color.White,
    background = Color(0xFFF7F6FB), onBackground = Color(0xFF1D1B2B),
    surface = Color.White, onSurface = Color(0xFF1D1B2B),
    surfaceVariant = Color(0xFFECEAF5), onSurfaceVariant = Color(0xFF6D6A86),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color.White, surfaceContainer = Color.White,
    surfaceContainerHigh = Color.White, surfaceContainerHighest = Color(0xFFECEAF5),
    secondaryContainer = Color(0xFF1D1B2B), onSecondaryContainer = Color.White,
    outline = Color(0xFFD5D2E6), outlineVariant = Color(0xFFE6E3F2),
    error = Color(0xFFFF3B5C),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF95A2FF), onPrimary = Color(0xFF0E0D14),
    background = Color(0xFF0E0D14), onBackground = Color(0xFFF4F3FA),
    surface = Color(0xFF1C1A27), onSurface = Color(0xFFF4F3FA),
    surfaceVariant = Color(0xFF2A2738), onSurfaceVariant = Color(0xFF9C99B5),
    surfaceContainerLowest = Color(0xFF0E0D14), surfaceContainerLow = Color(0xFF1C1A27), surfaceContainer = Color(0xFF1C1A27),
    surfaceContainerHigh = Color(0xFF1C1A27), surfaceContainerHighest = Color(0xFF2A2738),
    secondaryContainer = Color(0xFFF4F3FA), onSecondaryContainer = Color(0xFF0E0D14),
    outline = Color(0xFF3A3650), outlineVariant = Color(0xFF2A2738),
    error = Color(0xFFFF4D6D),
)

/** The main call to action: brand gradient, white text. */
@Composable
fun GradientButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Box(
        modifier.heightIn(min = 52.dp).clip(RoundedCornerShape(16.dp))
            .background(if (enabled) Brand else Brush.linearGradient(listOf(Color(0xFFB9BBD8), Color(0xFFC9BEDD))))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 18.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
}

@Composable
fun RelayTheme(content: @Composable () -> Unit) {
    val base = Typography()
    val type = base.copy(
        displaySmall = base.displaySmall.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp),
        headlineMedium = base.headlineMedium.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp),
        titleLarge = base.titleLarge.copy(fontWeight = FontWeight.SemiBold),
        titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    )
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, typography = type, content = content)
}

/** A grouped, rounded container (One UI card / iOS inset group). */
@Composable
fun Card(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Surface(modifier = modifier, shape = RoundedCornerShape(26.dp), color = MaterialTheme.colorScheme.surface, content = content)
}

// ---------- pickers ----------

/** Category picker: 44dp chips that sit under the thumb. */
@Composable
fun CategoryChips(selected: String, onSelect: (String) -> Unit, modifier: Modifier = Modifier) {
    LazyRow(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(horizontal = 2.dp)) {
        items(CATEGORIES) { c ->
            val on = c == selected
            Box(
                Modifier.heightIn(min = 40.dp).clip(CircleShape)
                    .background(if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.surfaceVariant)
                    .clickable(role = Role.RadioButton) { onSelect(c) }
                    .padding(horizontal = 16.dp, vertical = 9.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(c, color = if (on) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

/** iOS-style segmented control. */
@Composable
fun Segmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        options.forEachIndexed { i, label ->
            val on = i == selected
            Box(
                Modifier.weight(1f).height(34.dp).clip(RoundedCornerShape(10.dp))
                    .background(if (on) MaterialTheme.colorScheme.surface else Color.Transparent)
                    .clickable(role = Role.Tab) { onSelect(i) },
                contentAlignment = Alignment.Center,
            ) {
                Text(label, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, fontSize = 14.sp)
            }
        }
    }
}

/** A simple monitor glyph, so we don't need an icon library. */
@Composable
fun PcGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(26.dp)) {
        val s = size.minDimension
        val w = 1.8.dp.toPx()
        drawRoundRect(color, topLeft = Offset(s * .08f, s * .14f), size = Size(s * .84f, s * .56f), cornerRadius = androidx.compose.ui.geometry.CornerRadius(s * .08f), style = Stroke(w))
        drawLine(color, Offset(s * .5f, s * .7f), Offset(s * .5f, s * .84f), w, StrokeCap.Round)
        drawLine(color, Offset(s * .32f, s * .86f), Offset(s * .68f, s * .86f), w, StrokeCap.Round)
    }
}

/** AirDrop-like row of paired PCs. `online` maps PC id to true/false/null (checking). */
@Composable
fun DeviceStrip(
    pcs: List<Pc>,
    selectedId: String?,
    online: Map<String, Boolean?>,
    onSelect: (Pc) -> Unit,
    onAdd: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    LazyRow(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(18.dp), contentPadding = PaddingValues(horizontal = 20.dp)) {
        items(pcs, key = { it.id }) { pc ->
            val on = pc.id == selectedId
            Column(
                Modifier.width(72.dp).clip(RoundedCornerShape(16.dp)).clickable(role = Role.RadioButton) { onSelect(pc) }.padding(vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(Modifier.size(60.dp)) {
                    Box(
                        Modifier.fillMaxSize().clip(CircleShape)
                            .then(if (on) Modifier.background(Brand) else Modifier.background(MaterialTheme.colorScheme.surfaceVariant)),
                        contentAlignment = Alignment.Center,
                    ) { PcGlyph(if (on) Color.White else MaterialTheme.colorScheme.onSurface) }
                    val state = online[pc.id]
                    Box(
                        Modifier.align(Alignment.BottomEnd).size(16.dp).clip(CircleShape)
                            .background(MaterialTheme.colorScheme.background).padding(2.5.dp).clip(CircleShape)
                            .background(when (state) { true -> Green; false -> Orange; null -> Color.Gray })
                    )
                }
                Text(
                    pc.name, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                )
            }
        }
        if (onAdd != null) {
            item {
                Column(
                    Modifier.width(72.dp).clip(RoundedCornerShape(16.dp)).clickable { onAdd() }.padding(vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        Modifier.size(60.dp).clip(CircleShape).border(1.5.dp, MaterialTheme.colorScheme.outline, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) { Text("+", fontSize = 26.sp, color = MaterialTheme.colorScheme.primary) }
                    Text("เพิ่ม PC", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

// ---------- conversion wheel ----------

/** Pastel wheel (YeetFlip design): sky cyan at the top, through periwinkle and lavender, to pink. */
private val WheelStops = listOf(Color(0xFF9EDCF8), Color(0xFFB4C4F6), Color(0xFFC4BBF5), Color(0xFFD8BFF3), Color(0xFFF0C6F1))
private val WheelInk = Color(0xFF1D1B3A)
private val WheelSub = Color(0xFF5E5482)
private val WheelRing = Color(0xFF6C5CE7)

fun wheelColor(i: Int, n: Int): Color {
    val t = if (n <= 1) 0f else i.toFloat() / (n - 1)
    val f = t * (WheelStops.size - 1)
    val k = minOf(f.toInt(), WheelStops.size - 2)
    return lerp(WheelStops[k], WheelStops[k + 1], f - k)
}

/**
 * A ring sector shrunk by gap/2 + corner on every side. Filling it and stroking it 2×corner wide
 * with round joins gives a slice with rounded corners and an even gap to its neighbours.
 */
private fun roundedSector(c: Offset, i: Int, n: Int, ro: Float, ri: Float, gap: Float, corner: Float): Path {
    val a0 = -Math.PI / 2 - Math.PI / n + i * 2 * Math.PI / n
    val a1 = a0 + 2 * Math.PI / n
    val d = gap / 2 + corner
    val rO = ro - corner
    val rI = ri + corner
    fun at(a: Double, r: Float, side: Int): Offset {
        val ux = cos(a).toFloat(); val uy = sin(a).toFloat()
        val nx = -uy * side; val ny = ux * side
        val t = kotlin.math.sqrt(maxOf(r * r - d * d, 0f))
        return Offset(c.x + d * nx + t * ux, c.y + d * ny + t * uy)
    }
    fun deg(p: Offset) = Math.toDegrees(atan2((p.y - c.y).toDouble(), (p.x - c.x).toDouble())).toFloat()
    fun sweep(from: Offset, to: Offset): Float { var s = deg(to) - deg(from); while (s < 0) s += 360f; while (s >= 360f) s -= 360f; return s }
    val iS = at(a0, rI, 1); val oS = at(a0, rO, 1); val oE = at(a1, rO, -1); val iE = at(a1, rI, -1)
    return Path().apply {
        moveTo(iS.x, iS.y)
        lineTo(oS.x, oS.y)
        arcTo(Rect(c, rO), deg(oS), sweep(oS, oE), forceMoveTo = false)
        lineTo(iE.x, iE.y)
        arcTo(Rect(c, rI), deg(iE), -sweep(iS, iE), forceMoveTo = false)
        close()
    }
}

/** What the wheel converts and where it sits (root coordinates, px). */
class WheelState(val uris: List<Uri>, val count: Int, val source: String, val targets: List<Target>, center: Offset) {
    var center by mutableStateOf(center)
    var hover by mutableIntStateOf(-1)
    var dragging by mutableStateOf(true)
}

private val R_OUT = 150.dp
private val R_IN = 56.dp

/** Slice under [p], or -1. Used for both finger-drag and taps. */
fun WheelState.pick(p: Offset, density: Float): Int {
    val d = hypot(p.x - center.x, p.y - center.y)
    if (d < R_IN.value * density || d > (R_OUT.value + 14) * density) return -1
    val n = targets.size
    var a = atan2(p.y - center.y, p.x - center.x) + Math.PI / 2 + Math.PI / n
    a = ((a % (2 * Math.PI)) + 2 * Math.PI) % (2 * Math.PI)
    return floor(a / (2 * Math.PI / n)).toInt()
}

/**
 * Full-screen wheel overlay. Long-press opens it; slide a finger onto a slice and lift to
 * convert, or tap a slice. Tapping outside closes it.
 */
@Composable
fun ConvertWheel(state: WheelState, onPick: (Target) -> Unit, onDismiss: () -> Unit) {
    val density = LocalDensity.current.density
    val haptics = LocalHapticFeedback.current
    val measurer = rememberTextMeasurer()
    val pop = remember { Animatable(0.6f) }
    LaunchedEffect(Unit) { pop.animateTo(1f, spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessMediumLow)) }
    var lastHover by remember { mutableIntStateOf(-1) }
    LaunchedEffect(state.hover) {
        if (state.hover >= 0 && state.hover != lastHover) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        lastHover = state.hover
    }

    BoxWithConstraints(
        Modifier.fillMaxSize().background(Color(0xFF1D1B3A).copy(alpha = 0.22f)).pointerInput(state) {
            detectTapGestures { p ->
                val i = state.pick(p, density)
                if (i >= 0) onPick(state.targets[i]) else if (hypot(p.x - state.center.x, p.y - state.center.y) > (R_OUT.value + 14) * density) onDismiss()
            }
        }
    ) {
        // keep the whole wheel on screen
        val margin = (R_OUT.value + 10) * density
        val cx = state.center.x.coerceIn(margin, constraints.maxWidth - margin)
        val cy = state.center.y.coerceIn(margin + 40 * density, constraints.maxHeight - margin)
        if (cx != state.center.x || cy != state.center.y) state.center = Offset(cx, cy)

        val mark = ImageBitmap.imageResource(R.drawable.brand_mark)
        Canvas(Modifier.fillMaxSize()) {
            val c = state.center
            val ro = R_OUT.toPx() * pop.value
            val ri = R_IN.toPx() * pop.value
            val n = state.targets.size
            val gap = 6 * density * pop.value
            val corner = 10 * density * pop.value
            // white rim with a soft lavender shadow
            for (k in 3 downTo 1) drawCircle(Color(0xFF503CA0).copy(alpha = 0.035f), radius = ro + (8 + k * 5) * density, center = c + Offset(0f, 10 * density))
            drawCircle(Color.White, radius = ro + 8 * density, center = c)
            for (i in 0 until n) {
                val t = state.targets[i]
                val path = roundedSector(c, i, n, ro, ri, gap, corner)
                val color = wheelColor(i, n)
                if (state.hover == i) {
                    drawPath(path, WheelRing.copy(alpha = 0.18f), style = Stroke(corner * 2 + 18 * density, join = StrokeJoin.Round))
                    drawPath(path, WheelRing, style = Stroke(corner * 2 + 6 * density, join = StrokeJoin.Round))
                }
                drawPath(path, color)
                drawPath(path, color, style = Stroke(corner * 2, join = StrokeJoin.Round))
                val mid = -Math.PI / 2 + i * 2 * Math.PI / n
                val r = (ro + ri) / 2 + 2 * density
                val at = Offset(c.x + (r * cos(mid)).toFloat(), c.y + (r * sin(mid)).toFloat())
                val lbl = measurer.measure(t.label, TextStyle(color = WheelInk, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold))
                val dy = if (t.sub.isNotEmpty()) -8 * density else 0f
                drawText(lbl, topLeft = Offset(at.x - lbl.size.width / 2, at.y - lbl.size.height / 2 + dy))
                if (t.sub.isNotEmpty()) {
                    val sub = measurer.measure(t.sub, TextStyle(color = WheelSub, fontSize = 12.sp, fontWeight = FontWeight.Bold))
                    drawText(sub, topLeft = Offset(at.x - sub.size.width / 2, at.y + 5 * density))
                }
            }
            // centre: white disc, the YeetFlip mark, count and target
            drawCircle(Color(0xFF503CA0).copy(alpha = 0.08f), radius = ri + 1 * density, center = c + Offset(0f, 3 * density))
            drawCircle(Color.White, radius = ri - 2 * density, center = c)
            drawCircle(Color(0xFFF5F3FB), radius = ri - 6 * density, center = c)
            val mw = (ri * 0.95f).toInt()
            val mh = (mw * mark.height / mark.width.toFloat()).toInt()
            drawImage(mark, dstOffset = IntOffset((c.x - mw / 2).toInt(), (c.y - mh - 6 * density).toInt()), dstSize = IntSize(mw, mh))
            val head = measurer.measure("${state.count} ${state.source}", TextStyle(color = WheelInk, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold))
            drawText(head, topLeft = Offset(c.x - head.size.width / 2, c.y - 4 * density))
            val h = state.targets.getOrNull(state.hover)
            val hint = when {
                h != null -> "→ " + h.label + if (h.sub.isNotEmpty()) " ${h.sub}" else ""
                state.dragging -> "ลากไปที่รูปแบบ"
                else -> "แตะรูปแบบ"
            }
            val sub = measurer.measure(
                hint,
                TextStyle(brush = Brush.linearGradient(listOf(Color(0xFF4A6CF0), Color(0xFF8A5CE8))), fontSize = 14.sp, fontWeight = FontWeight.Bold),
            )
            drawText(sub, topLeft = Offset(c.x - sub.size.width / 2, c.y + head.size.height - 6 * density))
        }
    }
}

object Perms {
    fun request(): Array<String> = buildList {
        if (Build.VERSION.SDK_INT >= 33) {
            add(Manifest.permission.READ_MEDIA_IMAGES)
            add(Manifest.permission.READ_MEDIA_VIDEO)
            add(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            add(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        if (Build.VERSION.SDK_INT >= 34) add(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        if (Build.VERSION.SDK_INT < 29) add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
    }.toTypedArray()

    private fun has(ctx: Context, p: String) = ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED

    /** Full photo access (needed to see new screenshots). */
    fun fullMedia(ctx: Context) =
        if (Build.VERSION.SDK_INT >= 33) has(ctx, Manifest.permission.READ_MEDIA_IMAGES)
        else has(ctx, Manifest.permission.READ_EXTERNAL_STORAGE)

    fun anyMedia(ctx: Context) = fullMedia(ctx) ||
        (Build.VERSION.SDK_INT >= 34 && has(ctx, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED))
}
