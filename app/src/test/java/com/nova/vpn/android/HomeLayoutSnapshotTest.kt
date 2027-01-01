package com.nova.vpn.android

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import com.nova.vpn.android.data.*
import java.io.File
import java.time.Duration
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-mdpi", application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeLayoutSnapshotTest {
    @Test fun dualExitThemes() {
        val dir = File("build/ux-snapshots").apply { mkdirs() }
        val primary = ImportedProfile(id="fr", name="France · Nice", protocol="vless", server="preview.invalid", port=443, outboundJson="{}")
        val profiles = listOf(primary, primary.copy(id="us", outboundJson="""{"server":"us.invalid"}""", name="United States · Очень длинное название второго сервера"))
        val routing = AppRoutingSettings(multiServer=MultiServerSettings(1,"fr",emptyList(),"us"))
        val vpn = VpnUiState(connected=true, sessionRevision=3, trafficCheckFailed=true,
            appliedConfiguration=AppliedConfiguration("r","fr",policy=RoutePolicyIdentity(1,setOf("fr","us"),slots=mapOf(2 to "us"))),
            exitNames=profiles.associate { it.id to it.name },
            exitChecks=mapOf("fr" to ExitCheckState(ExitCheckStatus.VERIFIED, RouteExitBindings.profileHash(primary),42,System.currentTimeMillis()),
                "us" to ExitCheckState(ExitCheckStatus.FAILED,RouteExitBindings.profileHash(profiles.last()))))
        for (style in listOf(DesignStyle.MATERIAL_YOU,DesignStyle.WINDOWS_11)) for (mode in ThemeMode.entries) {
          for (font in listOf(1f, 1.45f, 2f)) for (page in 0..3) {
            val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
            try {
                val host = controller.get()
                val appearance = Appearance(style,mode)
                val colors = designColorScheme(style,host,appearance.isDark)
                host.setContent {
                    NovaTheme(appearance,colors) {
                        CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(1f, font),
                            LocalHomeExits provides {
                            DualModeControl(routing,false,{}, {}, profiles,vpn) {}
                        }) {
                            val titles = listOf("Главная", "Серверы", "Маршрутизация", "Настройки")
                            val icons = listOf(Icons.Rounded.Home, Icons.Rounded.Shield, Icons.Rounded.Router, Icons.Rounded.Settings)
                            NovaRootScaffold(4,colors.background,tab = { index ->
                                NovaNavigationItem(page == index, true, {}, icons[index], titles[index])
                            }) { insets ->
                                Box(Modifier.fillMaxSize().padding(insets)) {
                                    when (page) {
                                        0 -> HomePage(profiles,"fr",primary,vpn,null,{}, {}, {})
                                        1 -> ServersPage(profiles,"fr",vpn,ServerCheckState(),{}, {}, {},null,null,null,false,{}, {}, {}, {}, {}, {}, {}, {}, null)
                                        2 -> RoutingPage(emptyList(),false,false,routing,{},profiles)
                                        3 -> SettingsPage({}, {}, false, appearance, true, false, null, null, {}, {}, {}, {}, {}, {})
                                    }
                                }
                            }
                        }
                    }
                }
                val root = host.window.decorView
                repeat(4) {
                    root.measure(View.MeasureSpec.makeMeasureSpec(390,View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(844,View.MeasureSpec.EXACTLY))
                    root.layout(0,0,390,844)
                    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(80))
                }
                val bitmap = Bitmap.createBitmap(390,844,Bitmap.Config.ARGB_8888)
                root.draw(Canvas(bitmap))
                check((0 until 844 step 5).map { bitmap.getPixel(110,it) }.distinct().size > 4)
                File(dir,"$style-$mode-$page-$font.png").outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG,100,it)) }
                bitmap.recycle()
            } finally { controller.pause().stop().destroy() }
          }
        }
    }
}