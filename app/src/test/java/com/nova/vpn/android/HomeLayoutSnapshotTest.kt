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
import androidx.compose.ui.graphics.toArgb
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
    @Test fun readableTextPairs() {
        for (style in listOf(DesignStyle.MATERIAL_YOU, DesignStyle.WINDOWS_11)) {
            for (dark in listOf(true,false)) for (hue in 0 until 360 step 15) {
                val c = designColorScheme(style, org.robolectric.RuntimeEnvironment.getApplication(), dark, hue.toFloat())
                listOf(c.onSurface to c.surface, c.onSurfaceVariant to c.surfaceVariant, c.onBackground to c.background,
                    c.primary to c.surface, c.onPrimary to c.primary, c.onPrimaryContainer to c.primaryContainer,
                    c.onSecondaryContainer to c.secondaryContainer, c.error to c.surface).forEachIndexed { index, pair ->
                    val ratio = androidx.core.graphics.ColorUtils.calculateContrast(pair.first.toArgb(), pair.second.toArgb())
                    check(ratio >= 4.5) { "$style dark=$dark hue=$hue pair=$index contrast=$ratio" }
                }
            }
        }
    }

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
        val extended = System.getProperty("nova.ux.extended") == "true"
        val widths = if (extended) listOf(320,360,412,600,840) else listOf(390)
        for (width in widths) {
          org.robolectric.RuntimeEnvironment.setQualifiers("w${width}dp-h844dp-mdpi")
          val styles = if (extended) DesignStyle.entries else listOf(DesignStyle.MATERIAL_YOU,DesignStyle.WINDOWS_11)
          for (style in styles) for (mode in ThemeMode.entries) {
          for (font in listOf(1f, 1.3f, 2f)) for (page in 0..3) {
            if (style in listOf(DesignStyle.ONE_UI,DesignStyle.IOS_LIQUID_GLASS) && (width != 360 || font != 1f)) continue
            val count = if (!extended) 2 else when (width) { 320 -> 0; 360 -> 1; 412 -> 50; 600 -> 1000; else -> 2 }
            val catalog = if (page != 1) profiles else List(count) { i ->
                profiles.getOrNull(i) ?: primary.copy(id="demo-$i", name="France · Test $i",
                    outboundJson="""{"server":"demo-$i.invalid"}""")
            }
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
                                        1 -> ServersPage(catalog,if (catalog.isEmpty()) "" else "fr",if (catalog.isEmpty()) VpnUiState() else vpn,ServerCheckState(),{}, {}, {},null,null,null,false,{}, {}, {}, {}, {}, {}, {}, {}, null)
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
                    root.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(844,View.MeasureSpec.EXACTLY))
                    root.layout(0,0,width,844)
                    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(80))
                }
                val bitmap = Bitmap.createBitmap(width,844,Bitmap.Config.ARGB_8888)
                root.draw(Canvas(bitmap))
                check((0 until width step 13).any { x -> (0 until 844 step 5).map { bitmap.getPixel(x,it) }.distinct().size > 4 }) { "$style $mode $page $width $font" }
                File(dir,"$style-$mode-$page-$font-$width.png").outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG,100,it)) }
                bitmap.recycle()
            } finally { controller.pause().stop().destroy() }
          }
          }
        }
    }
}