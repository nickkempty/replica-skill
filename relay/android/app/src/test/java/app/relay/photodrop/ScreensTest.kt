package app.relay.photodrop

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Renders the main screens as PNGs under app/build/screens for a design check. Run: ./gradlew testDebugUnitTest */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-xxhdpi")
class ScreensTest {
    @get:Rule val rule = createComposeRule()

    private fun prefs(): Prefs {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        WorkManagerTestInitHelper.initializeTestWorkManager(ctx)
        return Prefs(ctx).apply {
            pcs = listOf(
                Pc("a", "WORK-PC", listOf("100.64.1.2"), 47800, "a".repeat(32)),
                Pc("b", "HOME-PC", listOf("192.168.1.5"), 47800, "b".repeat(32)),
            )
            selectedPcId = "a"
        }
    }

    private val demo = (0 until 18).map { i ->
        Media.Entry(Uri.parse("content://demo/$i"), if (i % 5 == 2) Kind.VIDEO else Kind.IMAGE, 83_000L)
    }

    private fun home(name: String, selected: Int) {
        val p = prefs()
        rule.setContent { RelayTheme { HomeScreen(p, {}, {}, demo = demo, demoSelected = selected) } }
        rule.onRoot().captureRoboImage("build/screens/$name.png")
    }

    @Test fun home() = home("home", 0)

    @Test fun homeSelected() = home("home-selected", 3)

    @Test @Config(qualifiers = "+night") fun homeDark() = home("home-dark", 3)

    @Test fun pair() {
        val p = Prefs(ApplicationProvider.getApplicationContext())
        rule.setContent { RelayTheme { PairScreen(p, {}, null) } }
        rule.onRoot().captureRoboImage("build/screens/pair.png")
    }

    @Test fun wheel() {
        val state = WheelState(listOf(Uri.EMPTY), 1, "HEIC", Targets.forItem(Kind.IMAGE, "a.heic"), Offset(618f, 1250f))
            .apply { hover = 1; dragging = true }
        rule.setContent {
            RelayTheme {
                Box(Modifier.fillMaxSize().background(Color(0xFFDDDDE3))) { ConvertWheel(state, {}, {}) }
            }
        }
        rule.mainClock.advanceTimeBy(1000)
        rule.onRoot().captureRoboImage("build/screens/wheel.png")
    }
}
