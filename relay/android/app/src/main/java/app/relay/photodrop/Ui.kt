package app.relay.photodrop

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat

private val Light = lightColorScheme(
    primary = Color(0xFF0A6CFF), onPrimary = Color.White,
    background = Color(0xFFF5F5F7), onBackground = Color(0xFF1D1D1F),
    surface = Color.White, onSurface = Color(0xFF1D1D1F),
    surfaceVariant = Color(0xFFEEEEF1), onSurfaceVariant = Color(0xFF5F5F67),
    surfaceContainerLow = Color.White, surfaceContainer = Color.White,
    secondaryContainer = Color(0xFF1D1D1F), onSecondaryContainer = Color.White,
    outline = Color(0xFFDCDCE2), outlineVariant = Color(0xFFDCDCE2),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF4C93FF), onPrimary = Color.White,
    background = Color(0xFF0B0B0D), onBackground = Color(0xFFF2F2F4),
    surface = Color(0xFF17171A), onSurface = Color(0xFFF2F2F4),
    surfaceVariant = Color(0xFF222226), onSurfaceVariant = Color(0xFFB4B4BD),
    surfaceContainerLow = Color(0xFF17171A), surfaceContainer = Color(0xFF17171A),
    secondaryContainer = Color(0xFFF2F2F4), onSecondaryContainer = Color(0xFF0B0B0D),
    outline = Color(0xFF2E2E34), outlineVariant = Color(0xFF2E2E34),
)

@Composable
fun RelayTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
}

/** Category picker: 44dp tall chips that sit under the thumb. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CategoryChips(selected: String, onSelect: (String) -> Unit, modifier: Modifier = Modifier) {
    LazyRow(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(CATEGORIES) { c ->
            FilterChip(
                selected = c == selected,
                onClick = { onSelect(c) },
                label = { Text(c, style = MaterialTheme.typography.bodyLarge) },
                shape = CircleShape,
                modifier = Modifier.heightIn(min = 44.dp),
            )
        }
    }
}

object Perms {
    fun request(): Array<String> = buildList {
        if (Build.VERSION.SDK_INT >= 33) {
            add(Manifest.permission.READ_MEDIA_IMAGES)
            add(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            add(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        if (Build.VERSION.SDK_INT >= 34) add(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
    }.toTypedArray()

    private fun has(ctx: Context, p: String) =
        ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED

    /** Full photo access (needed to see new screenshots). */
    fun fullMedia(ctx: Context) =
        if (Build.VERSION.SDK_INT >= 33) has(ctx, Manifest.permission.READ_MEDIA_IMAGES)
        else has(ctx, Manifest.permission.READ_EXTERNAL_STORAGE)

    fun anyMedia(ctx: Context) = fullMedia(ctx) ||
        (Build.VERSION.SDK_INT >= 34 && has(ctx, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED))
}
