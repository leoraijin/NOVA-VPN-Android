package com.nova.vpn.android
import com.nova.vpn.android.data.*

import com.nova.vpn.android.data.Appearance
import com.nova.vpn.android.data.DesignStyle
import com.nova.vpn.android.data.ThemeMode
import android.os.Bundle
import android.Manifest
import android.provider.Settings
import android.app.Activity
import android.app.StatusBarManager
import android.content.Intent
import android.content.ComponentName
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.net.Uri
import android.net.VpnService
import android.widget.Toast
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import com.nova.vpn.android.NovaAlertDialog as AlertDialog
import com.nova.vpn.android.NovaButton as Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import com.nova.vpn.android.NovaOutlinedButton as OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import com.nova.vpn.android.NovaSwitch as Switch
import androidx.compose.material3.Text
import androidx.compose.material3.OutlinedTextField
import com.nova.vpn.android.NovaTextButton as TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.runtime.produceState
import com.nova.vpn.android.data.AppIconCache
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.rememberScrollState
import com.nova.vpn.android.data.ImportedProfile
import com.nova.vpn.android.data.ProfileLinkParser
import com.nova.vpn.android.data.ProfileImportFileReader
import com.nova.vpn.android.data.ProfileVault
import com.nova.vpn.android.data.AppRoutingMode
import com.nova.vpn.android.data.AppRoutingSettings
import com.nova.vpn.android.data.AppRoutingStore
import com.nova.vpn.android.data.RoutingPresets
import com.nova.vpn.android.data.AppListEntry
import com.nova.vpn.android.data.filterAppList
import com.nova.vpn.android.data.AppPreferencesStore
import com.nova.vpn.android.data.SiteDomain
import com.nova.vpn.android.data.SiteRuleEditor
import androidx.compose.runtime.saveable.rememberSaveable
import com.nova.vpn.android.data.SiteRoutingRule
import com.nova.vpn.android.data.SiteRoutingTarget
import com.nova.vpn.android.data.AndroidRelease
import com.nova.vpn.android.data.AndroidReleaseChecker
import com.nova.vpn.android.data.SelectedProfileStore
import com.nova.vpn.android.data.SingBoxConfigFactory
import com.nova.vpn.android.data.SubscriptionFetcher
import com.nova.vpn.android.wear.WearStatusSync
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.Job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import androidx.compose.animation.core.tween
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Memory only. Never put shared credentials into a SavedStateHandle or a Bundle.
internal class ImportInbox : androidx.lifecycle.ViewModel() {
    val waiting = androidx.compose.runtime.mutableStateListOf<String>()
    val draft = mutableStateOf("")
    val visible = mutableStateOf(false)
    var received by mutableStateOf(false)
    fun offer(value: String): Boolean {
        if (value.isBlank()) return false
        if (waiting.size >= 8) return false
        received = true
        waiting.add(value)
        return true
    }
    fun presentIfIdle(busy: Boolean): Boolean {
        if (busy || visible.value || waiting.isEmpty()) return false
        draft.value = waiting.removeAt(0)
        visible.value = true
        return true
    }
}

class MainActivity : ComponentActivity() {
    private val inbox by lazy { androidx.lifecycle.ViewModelProvider(this)[ImportInbox::class.java] }
    private fun receiveShare(source: Intent) {
        val text = source.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString() ?: return
        source.removeExtra(Intent.EXTRA_TEXT)
        if (!inbox.offer(text)) Toast.makeText(this, "Не удалось принять текст. Завершите текущий импорт и отправьте ещё раз.", Toast.LENGTH_LONG).show()
    }
    private var tileConnectRequested by mutableStateOf(false)
    private var tileRequestToken by mutableStateOf<String?>(null)
    private val profileVault by lazy(LazyThreadSafetyMode.NONE) { ProfileVault(applicationContext) }
    private val appRoutingStore by lazy(LazyThreadSafetyMode.NONE) { AppRoutingStore(applicationContext) }
    private val appPreferencesStore by lazy(LazyThreadSafetyMode.NONE) { AppPreferencesStore(applicationContext) }
    private val selectedProfileStore by lazy(LazyThreadSafetyMode.NONE) { SelectedProfileStore(applicationContext) }

    override fun onStart() {
        super.onStart()
        VpnRuntime.clientVisible = true
        sendBroadcast(Intent(NovaVpnService.ACTION_PROBE_VISIBILITY).setPackage(packageName))
    }

    override fun onStop() {
        VpnRuntime.clientVisible = false
        sendBroadcast(Intent(NovaVpnService.ACTION_PROBE_VISIBILITY).setPackage(packageName))
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        VpnRuntime.attach(applicationContext)
        tileConnectRequested = com.nova.vpn.android.data.RestoreRecoveryState.problem.value == null && intent?.action == NovaVpnTileService.ACTION_CONNECT_FROM_TILE
        if (tileConnectRequested) tileRequestToken = intent?.getStringExtra(VpnUserRequests.EXTRA_REQUEST) ?: VpnUserRequests.gate.begin()
        if (savedInstanceState == null) receiveShare(intent)
        setContent {
            val recoveryProblem by com.nova.vpn.android.data.RestoreRecoveryState.problem.collectAsStateWithLifecycle()
            if (recoveryProblem != null) RestoreRecoveryScreen(this, recoveryProblem!!)
            else NovaAndroidApp(
                profileVault, appRoutingStore, appPreferencesStore, selectedProfileStore, inbox,
                tileConnectRequested = tileConnectRequested,
                tileRequestToken = tileRequestToken,
                onTileConnectHandled = { tileConnectRequested = false }
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        receiveShare(intent)
        if (com.nova.vpn.android.data.RestoreRecoveryState.problem.value != null) {
            tileConnectRequested = false
            return
        }
        if (intent.action == NovaVpnTileService.ACTION_CONNECT_FROM_TILE) {
            tileRequestToken = intent.getStringExtra(VpnUserRequests.EXTRA_REQUEST) ?: VpnUserRequests.gate.begin()
            tileConnectRequested = true
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ||
            level == android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) AppIconCache.clear()
        else if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN ||
            level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) AppIconCache.trim()
    }
}

internal data class ImportSummary(val received: Int, val distinct: Int, val existing: Int,
    val warnings: Int, val protocols: Map<String, Int>) {
    fun describe(): String = buildString {
        append("Распознано ").append(received).append(" · уникальных ").append(distinct)
        append("\nУже в каталоге ").append(existing).append(" · повторов в источнике ").append(received - distinct)
        append("\nЗамечаний при разборе ").append(warnings)
        if (warnings > 0) append(" · возможны пропуски")
        append("\n").append(protocols.entries.joinToString(" · ") { "${it.key} × ${it.value}" })
    }
    companion object {
        fun from(saved: List<ImportedProfile>, report: ProfileLinkParser.ImportResult): ImportSummary {
            val present = saved.mapTo(hashSetOf(), SubscriptionReconciler::matchingKey)
            val unique = report.profiles.associateBy(SubscriptionReconciler::matchingKey)
            val protocols = unique.values.groupingBy {
                when (val type = it.protocol.lowercase()) {
                    "vless","vmess","shadowsocks","trojan","hysteria","hysteria2","tuic","wireguard","socks","http","anytls" -> type.uppercase()
                    else -> "Другие"
                }
            }.eachCount()
            return ImportSummary(report.profiles.size, unique.size, unique.keys.count { it in present }, report.warnings.size, protocols)
        }
    }
}

internal fun importRecipient(input: String): String? = runCatching {
    val url = java.net.URI(input.trim())
    url.host?.takeIf { url.scheme.equals("https", true) && url.rawUserInfo == null }
}.getOrNull()

private enum class Page(val title: String, val icon: ImageVector) {
    Home("Главная", Icons.Rounded.Home),
    Servers("Серверы", Icons.Rounded.Shield),
    Routing("Маршрутизация", Icons.Rounded.Router),
    Settings("Настройки", Icons.Rounded.Settings)
}

private fun loadInstalledApps(packageManager: PackageManager, ownPackage: String): List<AppListEntry> {
    val installed = if (Build.VERSION.SDK_INT >= 33) {
        packageManager.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0L))
    } else {
        @Suppress("DEPRECATION")
        packageManager.getInstalledApplications(0)
    }
    return installed
        .asSequence()
        .filter { it.packageName != ownPackage }
        .filter { packageManager.getLaunchIntentForPackage(it.packageName) != null }
        .map { info ->
            AppListEntry(info.packageName, packageManager.getApplicationLabel(info).toString())
        }
        .sortedBy { it.label.lowercase() }
        .toList()
}

@Composable
private fun NovaAndroidApp(
    vault: ProfileVault,
    routingStore: AppRoutingStore,
    preferencesStore: AppPreferencesStore,
    selectedProfileStore: SelectedProfileStore,
    inbox: ImportInbox,
    tileConnectRequested: Boolean,
    tileRequestToken: String?,
    onTileConnectHandled: () -> Unit
) {
    val context = LocalContext.current
    var page by rememberSaveable { mutableStateOf(Page.Home) }
    var showIdentities by remember { mutableStateOf(false) }
    if (showIdentities) IdentityDialog { showIdentities = false }
    var tutorialIndex by rememberSaveable { mutableStateOf(if (preferencesStore.tutorialDismissed()) -1 else 0) }
    val tutorialStep = TutorialStep.at(tutorialIndex)
    val scope = rememberCoroutineScope()
    var tutorialClosing by remember { mutableStateOf(false) }
    fun finishTutorial() {
        if (tutorialClosing) return
        tutorialClosing = true
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { preferencesStore.dismissTutorial() } }
                .onSuccess { tutorialIndex = -1 }
                .onFailure { Toast.makeText(context, "Не удалось сохранить обучение. Повторите попытку.", Toast.LENGTH_LONG).show() }
            tutorialClosing = false
        }
    }
    BackHandler(enabled = tutorialStep != null) {
        if (!tutorialClosing) {
            if (tutorialIndex > 0) tutorialIndex-- else finishTutorial()
        }
    }
    LaunchedEffect(tutorialStep) {
        page = when (tutorialStep) {
            TutorialStep.Import, TutorialStep.Servers -> Page.Servers
            TutorialStep.Apps, TutorialStep.Sites -> Page.Routing
            TutorialStep.Updates -> Page.Settings
            TutorialStep.Connect -> Page.Home
            null -> return@LaunchedEffect
        }
    }
    var profiles by remember { mutableStateOf(emptyList<ImportedProfile>()) }
    var showSubscriptions by remember { mutableStateOf(false) }
    var profilesLoaded by remember { mutableStateOf(false) }
    var tileConnectFlow by remember { mutableStateOf(false) }
    var selectedProfileId by remember { mutableStateOf("") }
    var showImport by inbox.visible
    var importText by inbox.draft
    var review by remember { mutableStateOf<Pair<ImportSummary,kotlinx.coroutines.CompletableDeferred<Boolean>>?>(null) }
    var readingImport by remember { mutableStateOf<Job?>(null) }
    var savingImport by remember { mutableStateOf(false) }
    fun cancelImport() {
        if (savingImport) return
        review?.second?.complete(false)
        readingImport?.cancel()
        review = null
        showImport = false
        importText = ""
    }
    var sendSubscriptionDeviceId by remember { mutableStateOf(false) }
    var importError by remember { mutableStateOf<String?>(null) }
    var profileError by remember { mutableStateOf<String?>(null) }
    var profileShareStatus by remember { mutableStateOf<String?>(null) }
    var profileShareId by remember { mutableStateOf<String?>(null) }
    var profileTransferBusy by remember { mutableStateOf(false) }
    var profileToDelete by remember { mutableStateOf<ImportedProfile?>(null) }
    var showDeleteAll by remember { mutableStateOf(false) }
    var deletingAll by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    var showCustomDns by remember { mutableStateOf(false) }
    var routing by remember { mutableStateOf(routingStore.load()) }
    var routingDocument by remember { mutableStateOf(routingStore.loadPresets()) }
    var editingRoutingId by remember { mutableStateOf<String?>(null) }
    var showRoutingPresets by remember { mutableStateOf(false) }
    var diagnosticSnapshot by remember { mutableStateOf<DiagnosticSnapshot?>(null) }
    var diagnosticProfile by remember { mutableStateOf<ImportedProfile?>(null) }
    var pendingDiagnosticExport by remember { mutableStateOf<String?>(null) }
    fun writeDiagnosticExport(uri: android.net.Uri?) {
        val content = pendingDiagnosticExport
        pendingDiagnosticExport = null
        if (uri == null || content == null) return
        scope.launch {
            runCatching { withContext(Dispatchers.IO) {
                val output = context.contentResolver.openOutputStream(uri) ?: error("No output stream")
                output.bufferedWriter(Charsets.UTF_8).use { it.write(content) }
            } }.onSuccess { Toast.makeText(context, "Отчёт сохранён", Toast.LENGTH_SHORT).show() }
                .onFailure { Toast.makeText(context, "Не удалось сохранить отчёт", Toast.LENGTH_LONG).show() }
        }
    }
    val diagnosticTextSaver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain"), ::writeDiagnosticExport)
    val diagnosticJsonSaver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json"), ::writeDiagnosticExport)
    var routingPreparing by remember { mutableStateOf(false) }
    var routingFailure by remember { mutableStateOf<String?>(null) }
    var routingRequest by remember { mutableStateOf<String?>(null) }
    val routingRevision by routingStore.changes.collectAsStateWithLifecycle()
    val applyResults by VpnApplyRequests.tracker.results.collectAsStateWithLifecycle()
    LaunchedEffect(routingRevision, editingRoutingId) {
        try {
            val it = withContext(Dispatchers.IO) { routingStore.loadPresets() }
            routingDocument = it
            val editing = it.presets.firstOrNull { preset -> preset.id == editingRoutingId }
            if (editingRoutingId != null && editing == null) editingRoutingId = null
            val target = editing ?: it.active
            routing = it.pending?.takeIf { change -> change.presetId == target.id }?.settings ?: target.settings
            if(it.pending==null)selectedProfileId=withContext(Dispatchers.IO){selectedProfileStore.resolveId(profiles)}.orEmpty()
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            routingFailure = "Не удалось прочитать профили маршрутизации."
        }
    }
    LaunchedEffect(applyResults, routingRequest) {
        val result = applyResults[routingRequest] ?: return@LaunchedEffect
        when (result.status) {
            ApplyStatus.APPLIED -> routingFailure = null
            ApplyStatus.ROLLED_BACK -> routingFailure = "Правила не применились. Восстановлен прежний профиль маршрутизации."
            ApplyStatus.FAILED -> routingFailure = "Не удалось применить правила. Сохранён прежний профиль."
            else -> Unit
        }
        if (result.status != ApplyStatus.PENDING) routingRequest = null
    }
    var autoConnect by remember { mutableStateOf(preferencesStore.autoConnectEnabled()) }
    var autoConnectAttempted by remember { mutableStateOf(false) }
    var settingsError by remember { mutableStateOf<String?>(null) }
    val systemDark = isSystemInDarkTheme()
    var appearance by remember { mutableStateOf(preferencesStore.appearance(systemDark)) }
    val designPreset = appearance.style
    val appearanceSaveMutex = remember { Mutex() }
    var updateChecksEnabled by remember { mutableStateOf(preferencesStore.updateChecksEnabled()) }
    var checkingUpdates by remember { mutableStateOf(false) }
    var updatePrompt by remember { mutableStateOf<AndroidRelease?>(null) }
    var updateStatus by remember { mutableStateOf<String?>(null) }
    var installedApps by remember { mutableStateOf(emptyList<AppListEntry>()) }
    var appsLoading by remember { mutableStateOf(true) }
    var appsError by remember { mutableStateOf(false) }
    var appsLoaded by remember { mutableStateOf(false) }
    var pendingVpnConfiguration by remember { mutableStateOf<PreparedVpnConfiguration?>(null) }
    var pendingVpnRequest by remember { mutableStateOf<String?>(null) }
    var connectError by remember { mutableStateOf<String?>(null) }
    val vpnState by VpnRuntime.state.collectAsStateWithLifecycle()
    val serverChecks = remember { ServerChecks(context.applicationContext, scope) }
    val serverCheckState by serverChecks.state.collectAsStateWithLifecycle()
    val diagnosticChecks = remember { ServerChecks(context.applicationContext, scope) }
    val diagnosticCheckState by diagnosticChecks.state.collectAsStateWithLifecycle()
    val pendingAutomaticApplies by AutomaticProbePause.pending.collectAsStateWithLifecycle()
    LaunchedEffect(diagnosticCheckState.results) {
        diagnosticProfile?.id?.let { id -> diagnosticCheckState.results[id]?.let { result ->
            diagnosticSnapshot = diagnosticSnapshot?.withProbe(result)
        } }
    }
    val automaticServerState by AutoServerRuntime.state.collectAsStateWithLifecycle()
    LaunchedEffect(automaticServerState.appliedRequest) {
        val id = automaticServerState.profileId
        if (id != null && profiles.any { it.id == id }) selectedProfileId = id
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, serverChecks) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) { serverChecks.cancel(); diagnosticChecks.cancel() }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer); serverChecks.cancel(); diagnosticChecks.cancel() }
    }
    LaunchedEffect(page, vpnState.connecting) {
        if (page != Page.Servers || vpnState.connecting) serverChecks.cancel()
    }
    LaunchedEffect(profiles) { serverChecks.reset() }
    var reconnectJob by remember { mutableStateOf<Job?>(null) }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            context.sendBroadcast(Intent(NovaVpnService.ACTION_REFRESH_NOTIFICATION).setPackage(context.packageName))
        } else {
            Toast.makeText(context, "Уведомления выключены. Их можно включить в настройках NOVA; VPN продолжает работать.", Toast.LENGTH_LONG).show()
        }
    }
    LaunchedEffect(tutorialStep == null) {
        if (tutorialStep == null && Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            !preferencesStore.notificationPermissionRequested()) {
            preferencesStore.markNotificationPermissionRequested()
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    val importFileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) {
            showImport = true
        } else {
            importing = true
            scope.launch {
                val fileContents = runCatching {
                    withContext(Dispatchers.IO) { ProfileImportFileReader.read(context.contentResolver, uri) }
                }
                importing = false
                fileContents.onSuccess { contents ->
                    sendSubscriptionDeviceId = false
                    importText = contents
                    importError = null
                    showImport = true
                }.onFailure { error ->
                    importError = "Не удалось прочитать файл конфигурации. Используйте текстовый JSON, TXT или VPN-файл до 4 МБ."
                    showImport = true
                }
            }
        }
    }
    fun launchQrScanner() {
        // Reserve the editor until the scanner returns.
        val scannerOptions = com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions.Builder()
            .setBarcodeFormats(com.google.mlkit.vision.barcode.common.Barcode.FORMAT_QR_CODE)
            .enableAutoZoom()
            .build()
        runCatching {
            com.google.mlkit.vision.codescanner.GmsBarcodeScanning.getClient(context, scannerOptions)
                .startScan()
                .addOnSuccessListener { barcode ->
                    val payload = barcode.rawValue
                    if (payload.isNullOrBlank()) {
                        importError = "В QR-коде не найден текст конфигурации."
                    } else {
                        sendSubscriptionDeviceId = false
                        importText = payload
                        importError = null
                    }
                    showImport = true
                }
                .addOnCanceledListener { showImport = true }
                .addOnFailureListener {
                    importError = "Не удалось запустить сканер QR. Проверьте Google Play services или выберите файл/вставьте ссылку."
                    showImport = true
                }
        }.onFailure {
            importError = "Не удалось запустить сканер QR. Проверьте Google Play services или выберите файл/вставьте ссылку."
            showImport = true
        }
    }
    val vpnConsentLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val prepared = pendingVpnConfiguration
        val request = pendingVpnRequest
        pendingVpnConfiguration = null
        pendingVpnRequest = null
        if (request == null || !VpnUserRequests.gate.isCurrent(request)) return@rememberLauncherForActivityResult
        if (result.resultCode == Activity.RESULT_OK && prepared != null) {
            VpnUserRequests.start(context, prepared, request)
            connectError = null
        } else if (result.resultCode != Activity.RESULT_OK) {
            connectError = "Для VPN нужно разрешение Android."
        }
    }

    fun requestVpnStart(prepared: PreparedVpnConfiguration, request: String) {
        if (!VpnUserRequests.gate.isCurrent(request)) return
        runCatching {
            connectError = null
            val consent = VpnService.prepare(context)
            if (consent != null) {
                pendingVpnConfiguration = prepared
                pendingVpnRequest = request
                vpnConsentLauncher.launch(consent)
            } else VpnUserRequests.start(context, prepared, request)
        }.onFailure { error ->
            connectError = "Не удалось запустить VPN."
        }
    }

    fun applyLiveConfiguration(profileId: String) {
        if (!vpnState.connected && !vpnState.connecting) { VpnUserRequests.gate.begin(); return }
        val profile = profiles.firstOrNull { it.id == profileId } ?: return
        val request = VpnUserRequests.gate.begin()
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            delay(300)
            runCatching {
                withContext(Dispatchers.Default) {
                    PreparedVpnConfiguration.prepare(context, profile)
                }
            }.onSuccess { prepared ->
                runCatching { VpnUserRequests.start(context, prepared, request) }
                    .onSuccess { connectError = null }
                    .onFailure { error ->
                        connectError = "Не удалось применить параметры к VPN."
                    }
            }.onFailure { error ->
                connectError = "Не удалось подготовить параметры VPN."
            }
        }
    }

    var pendingReconnect by remember { mutableStateOf<((Boolean) -> Unit)?>(null) }
    fun applyRoutingPreset(presetId: String, settings: AppRoutingSettings? = null,
        selectionChange: RoutingSelectionChange? = null, expected: AppRoutingSettings? = null,
        onComplete: ((String?) -> Unit)? = null, confirmed: Boolean = false, pinSelection: Boolean = false
    ) {
        if (routingPreparing || routingDocument.pending != null || pendingReconnect != null) {
            onComplete?.invoke("Дождитесь применения текущих маршрутов.")
            return
        }
        val before = VpnRuntime.state.value
        if (!confirmed && (before.connected || before.connecting) &&
            (designPreset == DesignStyle.WINDOWS_11 || designPreset == DesignStyle.MATERIAL_YOU)) {
            val original = routingDocument
            val revision = ProfileVault.changes.value
            pendingReconnect = { accept ->
                pendingReconnect = null
                val current = VpnRuntime.state.value
                if (!accept) {
                    onComplete?.invoke("Изменение отменено.")
                } else if (current.sessionRevision != before.sessionRevision || current.appliedConfiguration != before.appliedConfiguration ||
                    original != routingDocument || revision != ProfileVault.changes.value) {
                    routingFailure = "Подключение или правила изменились. Проверьте выбор заново."
                    onComplete?.invoke(routingFailure)
                } else {
                    applyRoutingPreset(presetId, settings, selectionChange, expected, onComplete, true, pinSelection)
                }
            }
            return
        }
        if (pinSelection && runCatching { AutoServerSettingsStore.pin(context) }.isFailure) {
            profileError = "Не удалось закрепить ручной выбор сервера."
            return
        }
        val request = VpnUserRequests.gate.begin()
        routingPreparing = true; routingFailure = null; routingRequest = request
        scope.launch {
            try {
                val current = withContext(Dispatchers.IO) { routingStore.loadPresets() }
                val previous=current.presets.single {it.id==presetId}.settings
                check(expected==null||previous==expected) {"Маршруты изменились. Откройте редактор заново."}
                val candidate = settings ?: previous
                val selection=selectionChange?:com.nova.vpn.android.data.RoutingModeTransitions.selectionFor(candidate)
                val selectedTarget=if(selection!=null)selection.profileId else selectedProfileId
                val multiPrepared = candidate.multiServer?.let { assignments ->
                    withContext(Dispatchers.Default) {
                        synchronized(ProfileVault.lock) {
                            val catalog = ProfileVault(context).load()
                            val primary = PreparedVpnConfiguration.primaryForRoutingEdit(catalog, previous, assignments.defaultProfileId)
                                ?: error("Основной сервер недоступен.")
                            PreparedVpnConfiguration.prepare(context, primary, candidate, presetId)
                        }
                    }
                }
                if (!vpnState.connected && !vpnState.connecting) {
                    val saved = withContext(Dispatchers.IO) { VpnUserRequests.gate.accept(request) { routingStore.updatePresets(selection) { document ->
                        check(document.pending==null&&document.presets.single {it.id==presetId}.settings==previous)
                        document.copy(activeId = presetId, pending = null, presets = document.presets.map {
                            if (it.id == presetId) it.copy(settings = candidate) else it
                        })
                    } } }
                    check(saved) { "Настройки изменились. Повторите сохранение." }
                    onComplete?.invoke(null)
                } else {
                    // Runtime preparation ignores missing packages without deleting their saved assignments.
                    val prepared = multiPrepared ?: withContext(Dispatchers.Default) {
                        val profile = PreparedVpnConfiguration.selectedPrimary(profiles, candidate, selectedTarget)
                            ?: error("Прежний сервер недоступен. Отключите VPN и восстановите правила, затем выберите сервер вручную.")
                        PreparedVpnConfiguration.prepare(context, profile, candidate, presetId)
                    }
                    check(VpnUserRequests.gate.isCurrent(request)) { "Настройки изменились. Повторите сохранение." }
                    withContext(Dispatchers.IO) { routingStore.stage(presetId, request, candidate,selection,previous) }
                    check(VpnUserRequests.start(context, prepared, request)) { "Настройки изменились. Повторите сохранение." }
                    if (onComplete != null) {
                        val status = withTimeoutOrNull(30_000) {
                            VpnApplyRequests.tracker.results.first {
                                it[request]?.status?.let { status -> status != ApplyStatus.PENDING } == true
                            }.getValue(request).status
                        }
                        onComplete(when (status) {
                            ApplyStatus.APPLIED -> null
                            ApplyStatus.ROLLED_BACK, ApplyStatus.FAILED -> "VPN не применил новый маршрут. Прежние правила сохранены."
                            null -> "VPN ещё не подтвердил применение. Проверьте маршрут перед повторной попыткой."
                            else -> "Изменение маршрута отменено."
                        })
                    }
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { routingStore.cancelPending(request) }
                throw cancelled
            } catch (error: Exception) {
                withContext(Dispatchers.IO) { routingStore.cancelPending(request) }
                val message = if (error is SharedUidRoutingException) error.message else null
                routingFailure = message ?: "Не удалось применить профиль. Прежние правила сохранены."
                onComplete?.invoke(routingFailure)
            } finally { routingPreparing = false }
        }
    }

    fun saveRoutingRules(settings: AppRoutingSettings, selection: RoutingSelectionChange? = null,
        expected: AppRoutingSettings? = null, onComplete: ((String?) -> Unit)? = null
    ) {
        val target = editingRoutingId ?: routingDocument.activeId
        if (target == routingDocument.activeId) {
            applyRoutingPreset(target, settings, selection, expected, onComplete)
            return
        }
        if (routingPreparing || routingDocument.pending != null) {
            onComplete?.invoke("Дождитесь применения текущих маршрутов.")
            return
        }
        routingPreparing = true; routingFailure = null
        scope.launch {
            try {
                withContext(Dispatchers.IO) { routingStore.updatePresets { document ->
                    check(document.pending == null && document.activeId != target && document.presets.any { it.id == target })
                    check(expected==null||document.presets.single {it.id==target}.settings==expected)
                    document.copy(presets = document.presets.map { if (it.id == target) it.copy(settings = settings) else it })
                } }
                onComplete?.invoke(null)
            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (_: Exception) {
                routingFailure = "Не удалось сохранить правила. Повторите изменение."
                onComplete?.invoke(routingFailure)
            }
            finally { routingPreparing = false }
        }
    }

    fun checkForUpdates(showCurrentVersion: Boolean) {
        if (BuildConfig.REALITY_PREVIEW) {
            if (showCurrentVersion) updateStatus = "Экспериментальная сборка обновляется вручную из prerelease на GitHub. Автообновление обычной NOVA не изменено."
            return
        }
        if (checkingUpdates) return
        if (!showCurrentVersion && !preferencesStore.automaticUpdateCheckDue(System.currentTimeMillis(), BuildConfig.VERSION_NAME)) return
        scope.launch {
            checkingUpdates = true
            preferencesStore.markUpdateCheck(System.currentTimeMillis(), BuildConfig.VERSION_NAME)
            updateStatus = "Проверка наличия обновлений…"
            val latest = withContext(Dispatchers.IO) { runCatching { AndroidReleaseChecker.fetchLatest() }.getOrNull() }
            checkingUpdates = false
            when {
                latest == null -> updateStatus = if (showCurrentVersion) "Не удалось связаться с GitHub. Попробуйте позже." else null
                AndroidReleaseChecker.isNewerVersion(latest.version, BuildConfig.VERSION_NAME) -> {
                    updateStatus = null
                    updatePrompt = latest
                }
                showCurrentVersion -> updateStatus = "Установлена последняя версия NOVA VPN для Android."
                else -> updateStatus = null
            }
        }
    }

    fun openUpdate(release: AndroidRelease) {
        val target = release.downloadUrl ?: release.pageUrl
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(target))) }
            .onFailure { updateStatus = "Не удалось открыть загрузку. Откройте страницу релизов GitHub вручную." }
        updatePrompt = null
    }

    LaunchedEffect(inbox.waiting.size, showImport, importing) {
        if (inbox.presentIfIdle(importing)) {
            sendSubscriptionDeviceId = false
            importError = null
        }
    }

    fun toggleDualMode(enabled: Boolean) {
        val baseline = routingDocument.active.settings
        if (routingPreparing || routingDocument.pending != null) return
        runCatching {
            val current = baseline.multiServer
            if (current != null) {
                val next = updateDualSettings(baseline, current.copy(secondaryPaused = !enabled))
                applyRoutingPreset(routingDocument.activeId, next, expected = baseline)
            } else if (enabled) {
                require(Build.VERSION.SDK_INT >= 29) {
                    "Для нескольких VPN нужен Android 10 или новее."
                }
                val primary = selectedProfileId.takeIf { id -> profiles.any { it.id == id } }
                    ?: error("Сначала выберите основной конфиг в «Серверах»")
                val saved = baseline.history?.savedAssignments
                val rules = saved?.rules ?: (
                    (if (baseline.mode == AppRoutingMode.EXCLUDE_SELECTED) baseline.packages
                        else installedApps.map { it.packageName }.toSet() - baseline.packages)
                        .map { MultiServerRule(packageName = it, target = ServerRouteTarget(ServerRouteKind.DIRECT)) } +
                    baseline.sites.map { MultiServerRule(domain = it.domain, target = ServerRouteTarget(
                        if (it.target == SiteRoutingTarget.DIRECT) ServerRouteKind.DIRECT else ServerRouteKind.DEFAULT)) })
                val next = RoutingModeTransitions.enable(baseline, selectedProfileId,
                    saved?.defaultProfileId ?: primary, rules, baseline.ipv6Enabled)
                val multi = requireNotNull(next.multiServer).copy(secondaryProfileId = saved?.secondaryProfileId, additionalSlots = saved?.additionalSlots.orEmpty())
                applyRoutingPreset(routingDocument.activeId, next.copy(multiServer = multi,
                    history = MultiServerRoutingHistory(next.history?.single, multi)), expected = baseline)
            }
        }.onFailure { connectError = "Не удалось переключить режим" }
    }

    var roleSelectionId by remember { mutableStateOf<String?>(null) }
    var roleSelectionError by remember { mutableStateOf<String?>(null) }

    var preparingConnection by remember { mutableStateOf(false) }
    fun connectSelectedServer() {
        if (preparingConnection || pendingVpnRequest != null || VpnRuntime.state.value.connecting) return
        serverChecks.cancel()
        val selected = PreparedVpnConfiguration.selectedPrimary(profiles, routingDocument.active.settings, selectedProfileId)
        if (selected != null) {
            val request = VpnUserRequests.gate.begin()
            preparingConnection = true
            scope.launch {
                try {
                    val prepared = withContext(Dispatchers.Default) { PreparedVpnConfiguration.prepareSelected(context) }
                    requestVpnStart(prepared, request)
                    // Keep the initiating tap locked until the asynchronous service dispatch settles.
                    kotlinx.coroutines.delay(500)
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    connectError = "Не удалось подготовить подключение."
                } finally {
                    preparingConnection = false
                }
            }
        }
    }

    fun selectManualProfile(id: String) {
        if (routingDocument.active.settings.multiServer != null) {
            roleSelectionError = null
            roleSelectionId = id
            return
        }
        if(routingPreparing||routingDocument.pending!=null){profileError="Дождитесь применения маршрутов.";return}
        val baseline=routingDocument.active.settings
        val candidate=baseline.copy(history=baseline.history?.withProfile(id))
        applyRoutingPreset(routingDocument.activeId,candidate,com.nova.vpn.android.data.RoutingSelectionChange(id),baseline, pinSelection = true)
    }

    var catalogSnapshot by remember { mutableStateOf<com.nova.vpn.android.data.ProfileSnapshot?>(null) }
    val vaultRevision by ProfileVault.changes.collectAsStateWithLifecycle()
    LaunchedEffect(vault, vaultRevision) {
        runCatching { withContext(Dispatchers.IO) { vault.loadSnapshot() } }
            .onSuccess { snapshot ->
                catalogSnapshot = snapshot
                SubscriptionScheduling.request(context, snapshot.subscriptions)
                val stored = snapshot.profiles
                profiles = stored
                if (!profilesLoaded || stored.none { it.id == selectedProfileId }) {
                    selectedProfileId = runCatching {selectedProfileStore.resolveId(stored)}.getOrNull().orEmpty()
                }
            }
            .onFailure { importError = "Не удалось открыть защищённое хранилище профилей." }
        profilesLoaded = true
    }
    LaunchedEffect(tileConnectRequested, tileRequestToken, profilesLoaded, profiles, selectedProfileId) {
        if (!tileConnectRequested || !profilesLoaded) return@LaunchedEffect
        tileConnectFlow = true
        onTileConnectHandled()
        val request = tileRequestToken ?: return@LaunchedEffect
        if (!VpnUserRequests.gate.isCurrent(request)) return@LaunchedEffect
        val selected = PreparedVpnConfiguration.selectedPrimary(profiles, routingDocument.active.settings, selectedProfileId)
        if (selected == null) {
            connectError = "Сначала добавьте VPN-конфигурацию в NOVA VPN."
            return@LaunchedEffect
        }
        runCatching {
            withContext(Dispatchers.Default) { PreparedVpnConfiguration.prepareSelected(context) }
        }.onSuccess { config -> requestVpnStart(config, request) }
            .onFailure { error -> connectError = "Не удалось подготовить конфигурацию VPN." }
    }
    LaunchedEffect(profiles, selectedProfileId, routingDocument.active.settings.multiServer?.defaultProfileId, autoConnect, inbox.received) {
        if (tileConnectFlow || autoConnectAttempted || !autoConnect || inbox.received) return@LaunchedEffect
        if (PreparedVpnConfiguration.selectedPrimary(profiles, routingDocument.active.settings, selectedProfileId) == null) return@LaunchedEffect
        autoConnectAttempted = true
        if (vpnState.connected || vpnState.connecting) return@LaunchedEffect
        val request = VpnUserRequests.gate.begin()
        runCatching {
            withContext(Dispatchers.Default) {
                PreparedVpnConfiguration.prepareSelected(context)
            }
        }.onSuccess { config -> requestVpnStart(config, request) }
            .onFailure { error -> connectError = "Не удалось подготовить автоподключение." }
    }
    LaunchedEffect(page, routingStore) {
        if (page != Page.Routing || appsLoaded) return@LaunchedEffect
        appsLoading = true
        try {
            installedApps = withContext(Dispatchers.IO) { loadInstalledApps(context.packageManager, context.packageName) }
            appsError = false
            appsLoaded = true
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            appsError = true
        } finally {
            appsLoading = false
        }
    }

    LaunchedEffect(tutorialStep == null, updateChecksEnabled) {
        if (tutorialStep == null && updateChecksEnabled) checkForUpdates(showCurrentVersion = false)
    }

    val syncState = when {
        vpnState.connected -> "connected"
        vpnState.connecting -> "connecting"
        vpnState.error != null -> "error"
        else -> "disconnected"
    }
    LaunchedEffect(syncState) {
        WearStatusSync.publish(context, syncState)
    }

    val configuration = LocalConfiguration.current
    val colors = remember(appearance, configuration) { designColorScheme(designPreset, context, appearance.isDark, appearance.materialHue) }
    NovaTheme(appearance = appearance, colorScheme = colors) {
        roleSelectionId?.let { id ->
            val profile = profiles.firstOrNull { it.id == id }
            val busy = routingPreparing || routingDocument.pending != null
            fun assignRole(slot: Int) {
                val baseline = routingDocument.active.settings
                runCatching {
                    requireNotNull(profile) { "Конфиг больше недоступен" }
                    require(MultiServerProfileAdapter.problem(profile) == null) { "Этот конфиг не поддерживает режим нескольких VPN" }
                    val next = selectVpnSlot(baseline, id, slot)
                    applyRoutingPreset(routingDocument.activeId, next, expected = baseline)
                    roleSelectionId = null
                }.onFailure { roleSelectionError = "Не удалось выбрать конфиг" }
            }
            AlertDialog(
                onDismissRequest = { roleSelectionId = null },
                title = { Text("Использовать конфиг") },
                text = {
                    Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(profile?.displayName ?: "Конфиг недоступен")
                        if (vpnState.connected && (designPreset == DesignStyle.MATERIAL_YOU || designPreset == DesignStyle.WINDOWS_11))
                            Text("Смена сервера может переподключить VPN и ненадолго прервать связь.")
                        roleSelectionError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                        Button(onClick = { assignRole(1) }, enabled = !busy && profile != null,
                            modifier = Modifier.fillMaxWidth()) { Text("Основной VPN") }
                        val multi = routingDocument.active.settings.multiServer
                        val available = multi?.slots.orEmpty()
                        val free = (2..10).firstOrNull { it !in available }
                        (available.keys + listOfNotNull(free)).forEach { slot ->
                            Button(onClick = { assignRole(slot) }, enabled = !busy && profile != null,
                                modifier = Modifier.fillMaxWidth()) { Text(if (slot == free) "Добавить VPN-$slot" else "VPN-$slot") }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { roleSelectionId = null }) { Text("Отмена") } }
            )
        }

        NovaRootScaffold(Page.entries.size, colors.background, tab = { index ->
            val item = Page.entries[index]
            NovaNavigationItem(
                enabled = tutorialStep == null, selected = page == item,
                onClick = { if (tutorialStep == null) page = item },
                icon = item.icon, label = item.title
            )
        }) { insets ->
          if (showCustomDns) CustomDnsDialog(routingDocument.active.settings.customDns,
              onDismiss = { showCustomDns = false }, onSave = { dns, complete ->
                  val active = routingDocument.active
                  applyRoutingPreset(active.id, active.settings.copy(customDns = dns), expected = active.settings, onComplete = complete)
              })
          CompositionLocalProvider(LocalDesignPreset provides designPreset, LocalTutorialStep provides tutorialStep,
              LocalHomeExits provides {
                          DualModeControl(routingDocument.active.settings,
                              routingPreparing || routingDocument.pending != null, ::toggleDualMode,
                              { page = Page.Servers }, profiles, vpnState) { next ->
                                  applyRoutingPreset(routingDocument.activeId, next, expected = routingDocument.active.settings)
                              }
              },
              LocalHomeMap provides {
                  if (profiles.isNotEmpty()) {
                      HomeServerMap {
                          ServerMapPanel(
                              profiles, routingDocument.active.settings.multiServer?.defaultProfileId ?: selectedProfileId,
                              serverCheckState, vpnState,
                              { serverChecks.start(profiles, quick = true) }, { serverChecks.cancel() },
                              ::selectManualProfile, ::connectSelectedServer
                          )
                      }
                  }
              },
              LocalDnsControl provides DnsControlState(routingDocument.active.settings.customDns.selected?.name ?: "По правилам маршрутизации",
                  !routingPreparing && routingDocument.pending == null && !vpnState.connecting) { showCustomDns = true }) {
            if (showSubscriptions) SubscriptionDialog(onDismiss = { showSubscriptions = false }, onChanged = { profiles = it })
            diagnosticSnapshot?.let { snapshot ->
              DisposableEffect(Unit) {
                  val pause = AutomaticProbePause.acquire()
                  onDispose { diagnosticChecks.cancel(); pause.close() }
              }
              DiagnosticsDialog(snapshot, onDismiss = { diagnosticSnapshot = null },
                checking = diagnosticCheckState.running,
                checkAvailable = diagnosticProfile != null && pendingAutomaticApplies.isEmpty(),
                checkMessage = if (pendingAutomaticApplies.isNotEmpty())
                    "Завершается автоматическое переключение. Дождитесь результата или отключите VPN."
                    else diagnosticCheckState.message,
                checkStage = diagnosticCheckState.progressEvents.lastOrNull()?.stage,
                onCheck = { if (AutomaticProbePause.pending.value.isEmpty()) {
                    diagnosticProfile?.let { diagnosticChecks.start(listOf(it), diagnostic = true) }
                } },
                onCancelCheck = { diagnosticChecks.cancel() },
                onAction = { action ->
                    diagnosticSnapshot = null
                    when (action) {
                        DiagnosticAction.CHECK_SERVERS -> page = Page.Servers
                        DiagnosticAction.SUBSCRIPTIONS -> showSubscriptions = true
                        DiagnosticAction.SETTINGS -> page = Page.Settings
                        DiagnosticAction.VPN_PERMISSION -> page = Page.Home
                        DiagnosticAction.ROUTING -> page = Page.Routing
                        DiagnosticAction.NETWORK_SETTINGS -> runCatching { context.startActivity(Intent(android.provider.Settings.ACTION_WIRELESS_SETTINGS)) }
                    }
                }, onCopy = { content ->
                    val copied = runCatching {
                        val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("NOVA VPN diagnostics", content))
                    }.isSuccess
                    Toast.makeText(context, if (copied) "Отчёт скопирован" else "Буфер обмена недоступен. Сохраните отчёт в файл.",
                        Toast.LENGTH_SHORT).show()
                }, onSave = { content, json ->
                    pendingDiagnosticExport = content
                    if (json) diagnosticJsonSaver.launch("nova-diagnostics.json") else diagnosticTextSaver.launch("nova-diagnostics.txt")
                }) }
            if (showRoutingPresets) RoutingPresetDialog(routingDocument, routingPreparing,
                onActivate = { applyRoutingPreset(it) }, onEdit = {
                    editingRoutingId = it; showRoutingPresets = false; page = Page.Routing; routingFailure = null
                }, onDismiss = { showRoutingPresets = false })
            BoxWithConstraints(
                Modifier
                    .fillMaxSize()
                    .novaBackdropSource()
                    .padding(PaddingValues(
                        start = insets.calculateLeftPadding(LocalLayoutDirection.current),
                        end = insets.calculateRightPadding(LocalLayoutDirection.current),
                        top = insets.calculateTopPadding(),
                        // Scaffold measures the complete dock, including scaled labels and system insets.
                        bottom = insets.calculateBottomPadding()
                    ))
            ) {
              val tutorialAvailableHeight = maxHeight
              Column(Modifier.fillMaxSize()) {
                tutorialStep?.let { step ->
                    TutorialPanel(step, closing = tutorialClosing,
                        onBack = { if (tutorialIndex > 0) tutorialIndex-- },
                        onNext = { if (step == TutorialStep.Connect) finishTutorial() else tutorialIndex++ },
                        onSkip = ::finishTutorial, availableHeight = tutorialAvailableHeight)
                }
                AnimatedContent(
                    modifier = Modifier.weight(1f),
                    targetState = page,
                    transitionSpec = { fadeIn(tween(if (designPreset == DesignStyle.WINDOWS_11) 120 else 220)) togetherWith fadeOut(tween(120)) },
                    label = "page"
                ) { selected ->
                    when (selected) {
                        Page.Home -> Column {
                          Box(Modifier.weight(1f)) { HomePage(
                            profiles = profiles,
                            selectedProfileId = routingDocument.active.settings.multiServer?.defaultProfileId ?: selectedProfileId,
                            profile = profiles.firstOrNull { it.id == ConnectionProfileSelection.id(vpnState, selectedProfileId,
                                routingDocument.active.settings.multiServer?.defaultProfileId) },
                            vpnState = vpnState,
                            error = connectError ?: vpnState.error,
                            onCopyDiagnostics = {
                                val profileId = ConnectionProfileSelection.id(vpnState, selectedProfileId,
                                    routingDocument.active.settings.multiServer?.defaultProfileId)
                                diagnosticChecks.reset()
                                diagnosticProfile = profiles.firstOrNull { it.id == profileId }
                                diagnosticSnapshot = VpnDiagnostics.snapshot(diagnosticProfile, routingDocument.active.settings,
                                    Build.VERSION.SDK_INT, vpnState)
                            },
                            onSelectProfile = {selectManualProfile(it)},
                            onManageProfiles = { page = Page.Servers },
                            onToggle = {
                                if (vpnState.connected || vpnState.connecting) {
                                    reconnectJob?.cancel()
                                    serverChecks.cancel()
                                    runCatching {
                                        VpnUserRequests.stop(context)
                                    }.onFailure { connectError = "Не удалось отключить VPN" }
                                } else {
                                    val selected = PreparedVpnConfiguration.selectedPrimary(profiles, routingDocument.active.settings, selectedProfileId)
                                    if (selected == null) {
                                        connectError = "Сначала импортируйте VPN-конфигурацию."
                                    } else {
                                        connectSelectedServer()
                                    }
                                }
                            }
                        )
                          }
                          if (designPreset != DesignStyle.MATERIAL_YOU && designPreset != DesignStyle.WINDOWS_11)
                              LocalHomeExits.current.invoke()
                        }
                        Page.Servers -> ServersPage(
                            snapshot = catalogSnapshot,
                            profiles = profiles,
                            selectedId = routingDocument.active.settings.multiServer?.defaultProfileId?:selectedProfileId,
                            vpnState = vpnState,
                            checks = serverCheckState,
                            onCheck = { serverChecks.start(profiles, quick = true) },
                            onChooseBest = { candidates ->
                              if(routingDocument.active.settings.multiServer!=null)page=Page.Routing
                              else {
                                val request = VpnUserRequests.gate.begin()
                                serverChecks.start(candidates) { best ->
                                    val current = profiles.firstOrNull { it.id == best.id && it.configurationKey() == best.configurationKey() }
                                    current != null && VpnUserRequests.gate.accept(request) {
                                            selectManualProfile(current.id)
                                    }
                                }
                              }
                            },
                            onCancelCheck = { serverChecks.cancel() },
                            onConnect = ::connectSelectedServer,
                            error = profileError,
                            shareStatus = profileShareStatus,
                            shareProfileId = profileShareId,
                            transferBusy = profileTransferBusy,
                            onAdd = { sendSubscriptionDeviceId = false; importError = null; importText = ""; showImport = true },
                            onOpenSubscriptions = { showSubscriptions = true },
                            dualActions = routingDocument.active.settings.multiServer?.let { multi ->
                                DualServerActions(multi.defaultProfileId, multi.secondaryProfileId,
                                    routingPreparing || routingDocument.pending != null, multi.slots) { id, slot ->
                                    val baseline = routingDocument.active.settings
                                    runCatching {
                                        val profile = profiles.single { it.id == id }
                                        require(MultiServerProfileAdapter.problem(profile) == null) { "Этот конфиг не поддерживает режим нескольких VPN" }
                                        val next = selectVpnSlot(baseline, id, slot)
                                        applyRoutingPreset(routingDocument.activeId, next, expected = baseline)
                                    }.onFailure { profileError = "Не удалось выбрать конфиг" }
                                }
                            },
                            onSelect = {selectManualProfile(it)},
                            onSendToWatch = { profile ->
                                profileShareId = profile.id
                                profileTransferBusy = true
                                profileShareStatus = "Передача профиля «${profile.name}»… Ожидаем подтверждение часов."
                                runCatching { SingBoxConfigFactory.build(profile, ownPackage = context.packageName) }
                                    .onSuccess { config ->
                                        com.nova.vpn.android.wear.WearProfileTransfer.send(context, config) { message ->
                                            profileTransferBusy = false
                                            profileShareStatus = message ?: "Профиль сохранён на часах. Можно подключить VPN часов независимо от телефона."
                                        }
                                    }
                                    .onFailure { profileTransferBusy = false; profileShareStatus = "Не удалось подготовить профиль для часов." }
                            },
                            onDelete = { profileToDelete = it; profileError = null },
                            onDeleteAll = { showDeleteAll = true; profileError = null },
                            onToggleFavorite = { id ->
                                scope.launch {
                                    runCatching { withContext(Dispatchers.IO) {
                                        vault.update { current -> current.map { profile ->
                                            if (profile.id == id) profile.copy(userSettings = profile.userSettings.copy(
                                                favorite = !profile.userSettings.favorite)) else profile
                                        } }
                                    } }.onSuccess { profiles = it }.onFailure { profileError = "Не удалось сохранить избранное." }
                                }
                            }
                        )
                        Page.Routing -> RoutingPage(
                            apps = installedApps + if (appsLoaded) routing.packages.filter { name -> installedApps.none { it.packageName == name } }
                                .map { AppListEntry(it, "Недоступно в списке: $it") } else emptyList(),
                            loading = appsLoading,
                            failed = appsError,
                            settings = routing,
                            onSettingsChanged = { next ->
                                saveRoutingRules(next)
                            },
                            profiles = profiles, selectedProfileId = selectedProfileId,
                            onModeChanged = { change, complete -> saveRoutingRules(change.settings, change.selection, change.baseline, complete) },
                            previousProfileId=if((editingRoutingId?:routingDocument.activeId)==routingDocument.activeId&&(vpnState.connected||vpnState.connecting))
                                vpnState.appliedConfiguration?.profileId?:selectedProfileId else selectedProfileId,
                            assignmentBusy = routingPreparing || routingDocument.pending != null,
                            exitChecks = vpnState.exitChecks,
                            activeRoutePreview = vpnState.activeRoutePreview,
                            presetsContent = { RoutingPresetPicker(routingDocument, routingPreparing, routingFailure,
                                editingId = editingRoutingId, onEndEdit = { editingRoutingId = null }, onManage = { showRoutingPresets = true }) }
                        )
                        Page.Settings -> Column {
                            OutlinedButton(onClick = { showIdentities = true }, modifier = Modifier.fillMaxWidth()) { Text("Идентификация подписок") }
                            Box(Modifier.weight(1f)) { SettingsPage(
                            onStartTutorial = { tutorialIndex = 0 },
                            onNotificationSettings = {
                                    VpnNotifications.prepare(context)
                                    runCatching { context.startActivity(VpnNotifications.settingsIntent(context)) }
                                        .onFailure { settingsError = "Не удалось открыть настройки уведомлений Android." }
                            },
                            autoConnect = autoConnect,
                            appearance = appearance,
                            updateChecksEnabled = updateChecksEnabled,
                            checkingUpdates = checkingUpdates,
                            updateStatus = updateStatus,
                            error = settingsError,
                            onOpenProduct = { url ->
                                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                                    .onFailure { Toast.makeText(context, "Не удалось открыть GitHub. Установите браузер или приложение GitHub.", Toast.LENGTH_LONG).show() }
                            },
                            onAddQuickSettingsTile = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    context.getSystemService(StatusBarManager::class.java).requestAddTileService(
                                        ComponentName(context, NovaVpnTileService::class.java),
                                        "NOVA VPN",
                                        Icon.createWithResource(context, R.drawable.ic_qs_vpn),
                                        context.mainExecutor
                                    ) { result ->
                                        val message = when (result) {
                                            StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> "Плитка NOVA VPN добавлена."
                                            StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> "Плитка NOVA VPN уже добавлена."
                                            else -> "Добавление не выполнено. Добавьте NOVA VPN вручную через редактирование быстрых настроек."
                                        }
                                        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                                    }
                                } else {
                                    Toast.makeText(context, "Откройте редактирование быстрых настроек и добавьте NOVA VPN.", Toast.LENGTH_LONG).show()
                                }
                            },
                            onAppearanceChanged = { next ->
                                val previous = appearance
                                appearance = next
                                scope.launch {
                                    runCatching { appearanceSaveMutex.withLock {
                                        withContext(Dispatchers.IO) { preferencesStore.setAppearance(next) }
                                    } }
                                        .onSuccess { settingsError = null }
                                        .onFailure {
                                            if (appearance == next) appearance = previous
                                            settingsError = "Не удалось сохранить оформление."
                                        }
                                }
                            },
                            onUpdateChecksChanged = { enabled ->
                                scope.launch {
                                    runCatching { withContext(Dispatchers.IO) { preferencesStore.setUpdateChecksEnabled(enabled) } }
                                        .onSuccess { updateChecksEnabled = enabled; updateStatus = null }
                                        .onFailure { settingsError = "Не удалось сохранить настройку обновлений." }
                                }
                            },
                            onCheckUpdates = { checkForUpdates(showCurrentVersion = true) },
                            onAutoConnectChanged = { enabled ->
                                scope.launch {
                                    runCatching {
                                        withContext(Dispatchers.IO) { preferencesStore.setAutoConnectEnabled(enabled) }
                                    }.onSuccess {
                                        autoConnect = enabled
                                        settingsError = null
                                    }.onFailure {
                                        settingsError = "Не удалось сохранить настройку."
                                    }
                                }
                            }
                        ) }
                        }
                    }
                }
              }
            }
          }
        }

        pendingReconnect?.let { decide ->
            AlertDialog(onDismissRequest = { decide(false) },
                title = { Text("Переподключить VPN?") },
                text = { Text("Новые правила или сервер применятся после переподключения. Связь может ненадолго прерваться.") },
                confirmButton = { TextButton(onClick = { decide(true) }) { Text("Применить") } },
                dismissButton = { TextButton(onClick = { decide(false) }) { Text("Отмена") } })
        }
        val pendingReview = review
        if (pendingReview != null) {
            AlertDialog(onDismissRequest = { pendingReview.second.complete(false) },
                title = { Text("Проверка импорта") },
                text = { Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(pendingReview.first.describe())
                    if (importRecipient(importText) != null)
                        Text("Совпадающие записи подписки обновятся. При полном ответе отсутствующие серверы могут быть исключены из подписки.")
                    Text("Действующее подключение не переключится.")
                } },
                confirmButton = { TextButton(onClick = { pendingReview.second.complete(true) }) { Text("Сохранить") } },
                dismissButton = { TextButton(onClick = { pendingReview.second.complete(false) }) { Text("Назад") } })
        } else if (showImport) {
            AlertDialog(
                onDismissRequest = { cancelImport() },
                title = { Text(if (inbox.waiting.isEmpty()) "Добавить конфигурацию" else "Добавить конфигурацию · в очереди ${inbox.waiting.size}") },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(if (LocalDesignPreset.current == DesignStyle.IOS_LIQUID_GLASS || LocalDesignPreset.current == DesignStyle.MATERIAL_YOU || LocalDesignPreset.current == DesignStyle.ONE_UI || LocalDesignPreset.current == DesignStyle.WINDOWS_11) "Вставьте ссылку или JSON-конфигурацию от вашего провайдера. Профиль хранится зашифрованно на устройстве." else "Добавьте VPN-ссылку, HTTPS-подписку, список ссылок, sing-box или Xray JSON. Можно отсканировать QR-код, выбрать файл или вставить текст. Данные сохраняются зашифрованно на устройстве.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedButton(
                                enabled = !importing,
                                onClick = { launchQrScanner() },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Сканировать QR") }
                            OutlinedButton(
                                enabled = !importing,
                                onClick = {
                                    importFileLauncher.launch(arrayOf("*/*"))
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Выбрать файл") }
                        }
                        OutlinedTextField(
                            shape = novaFieldShape(),
                            value = importText,
                            enabled = !importing,
                            isError = importError != null,
                            onValueChange = { sendSubscriptionDeviceId = false; importText = it; importError = null },
                            modifier = Modifier.fillMaxWidth(),
                            minLines = 4,
                            maxLines = 8,
                            placeholder = { Text("vless://…, QR-ссылка, sing-box или Xray JSON") }
                        )
                        importError?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
                        if (importText.trim().startsWith("https://", ignoreCase = true)) {
                            val recipient = remember(importText) { importRecipient(importText) }
                            Text(if (recipient == null) "Проверьте адрес подписки" else
                                "Получатель запроса и привязанного ID, если настроен — $recipient", fontSize = 12.sp)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                androidx.compose.material3.Checkbox(
                                    checked = sendSubscriptionDeviceId,
                                    enabled = !importing,
                                    onCheckedChange = { sendSubscriptionDeviceId = it }
                                )
                                Text("Передавать провайдеру ID устройства (HWID)", fontSize = 12.sp)
                            }
                            Text("Для подписок с привязкой устройства. Случайный ID, без IMEI. Может занять слот у провайдера. После переустановки ID изменится.", fontSize = 12.sp)
                        }
                    }
                },
                confirmButton = {
                    TextButton(enabled = !importing && importText.isNotBlank(), onClick = {
                        importing = true
                        val rawImport = importText
                        val importGeneration = ProfileVault.replacementGeneration
                        val sendId = sendSubscriptionDeviceId
                        readingImport = scope.launch {
                          try {
                            runCatching {
                                if (rawImport.trim().startsWith("https://",true)) require(importRecipient(rawImport) != null)
                                val source = withContext(Dispatchers.IO) {
                                    val deviceId = if (sendId && rawImport.trim().startsWith("https://", true))
                                        com.nova.vpn.android.data.SubscriptionDeviceIdentity(context).forUrl(rawImport) else null
                                    if (rawImport.trim().startsWith("https://", true)) {
                                        val identity = com.nova.vpn.android.data.IdentityVault(context).load().forUrl(rawImport.trim())
                                        SubscriptionFetcher.fetchSubscription(rawImport.trim(), if (identity == null) deviceId else null, null, null, identity).body
                                    } else SubscriptionFetcher.fetchIfUrl(rawImport, deviceId)
                                }
                                withContext(Dispatchers.Default) { ProfileLinkParser.parseReport(source) }
                            }.onSuccess { report ->
                                val incoming = report.profiles.map { profile ->
                                    if (rawImport.trim().startsWith("https://", true)) profile.copy(subscriptionUrl = rawImport.trim()) else profile
                                }
                                val revision = ProfileVault.changes.value
                                val summary = try {
                                    withContext(Dispatchers.IO) { ImportSummary.from(vault.loadSnapshot().profiles, report) }
                                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                    throw cancelled
                                } catch (_: Exception) {
                                    importError = "Не удалось сверить серверы с каталогом. Ничего не сохранено."
                                    return@launch
                                }
                                val answer = kotlinx.coroutines.CompletableDeferred<Boolean>()
                                review = summary to answer
                                val accepted = answer.await()
                                review = null
                                if (!accepted) return@launch
                                savingImport = true
                                var merged = profiles
                                runCatching {
                                    withContext(Dispatchers.IO) {
                                      synchronized(ProfileVault.lock) {
                                        if (revision != ProfileVault.changes.value) throw ProfileVault.ReplacementSupersededException()
                                        if (rawImport.trim().startsWith("https://", true)) {
                                            com.nova.vpn.android.data.SubscriptionRepository(context)
                                                .importReport(rawImport.trim(), sendId, report, importGeneration)
                                        } else vault.updateSnapshot(importGeneration) { current -> current.importManual(incoming) }
                                      }.also { saved ->
                                          merged = saved.profiles
                                          if (importRecipient(rawImport) != null)
                                              runCatching { SubscriptionScheduling.request(context, saved.subscriptions) }
                                      }
                                    }
                                }.onSuccess saved@{
                                    if (ProfileVault.replacementGeneration != importGeneration) {
                                        importError = "Импорт отменён: каталог конфигов был заменён. Повторите импорт."
                                        return@saved
                                    }
                                    profiles = merged
                                    if (selectedProfileId.isBlank()) {
                                        selectedProfileId = merged.firstOrNull { it.configurationKey() == incoming.firstOrNull()?.configurationKey() }?.id.orEmpty()
                                        if (selectedProfileId.isNotBlank()) {
                                            withContext(Dispatchers.IO) {
                                                synchronized(ProfileVault.lock) {
                                                    if (ProfileVault.replacementGeneration == importGeneration)
                                                        runCatching { selectedProfileStore.save(selectedProfileId) }
                                                }
                                            }
                                        }
                                    }
                                    showImport = false
                                    importText = ""
                                    profileError = if (report.warnings.isEmpty()) null else summary.describe()
                                    Toast.makeText(context, "Сохранено · в каталоге ${merged.count { !it.retiredFromSubscription }} · повторов в источнике ${summary.received - summary.distinct}", Toast.LENGTH_LONG).show()
                                }.onFailure {
                                    importError = if (it is ProfileVault.ReplacementSupersededException)
                                        "Импорт отменён: каталог конфигов был заменён. Повторите импорт."
                                    else "Не удалось безопасно сохранить профили. Проверьте свободное место и блокировку экрана устройства."
                                }
                            }.onFailure { error ->
                                if (error is kotlinx.coroutines.CancellationException) throw error
                                importError = if (error is java.net.SocketTimeoutException) "Сервер подписки не ответил вовремя. Повторите позже."
                                    else "Не удалось прочитать конфигурацию. Проверьте адрес, формат и доступность источника."
                            }
                          } finally {
                            review = null
                            savingImport = false
                            importing = false
                          }
                        }
                    }) { Text(if (savingImport) "Сохранение…" else if (importing) "Проверка…" else "Проверить") }
                },
                dismissButton = { TextButton(enabled = !savingImport, onClick = { cancelImport() }) { Text("Отмена") } }
            )
        }

        if (checkingUpdates) {
            AlertDialog(
                onDismissRequest = { },
                title = { Text("Проверка наличия обновлений") },
                text = { Text("Сверяю версию приложения с последним релизом на GitHub.", color = MaterialTheme.colorScheme.onSurfaceVariant) },
                confirmButton = { }
            )
        }

        updatePrompt?.let { release ->
            AlertDialog(
                onDismissRequest = { updatePrompt = null },
                title = { Text("Доступно обновление NOVA VPN") },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("На GitHub доступна версия ${release.version}.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (release.notes.isNotBlank()) {
                            Text(release.notes, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                        } else {
                            Text("Сводка изменений будет опубликована вместе с APK.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                        }
                        Text("Скачать APK для Android?", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                confirmButton = { TextButton(onClick = { openUpdate(release) }) { Text("Скачать") } },
                dismissButton = {
                    Row {
                        TextButton(onClick = { updatePrompt = null }) { Text("Позже") }
                        TextButton(onClick = {
                            updatePrompt = null
                            updateChecksEnabled = false
                            scope.launch(Dispatchers.IO) { runCatching { preferencesStore.setUpdateChecksEnabled(false) } }
                        }) { Text("Больше не показывать") }
                    }
                }
            )
        }

        if (showDeleteAll) {
            AlertDialog(
                onDismissRequest = { if (!deletingAll) showDeleteAll = false },
                title = { Text("Удалить все конфиги VPN?") },
                text = { Text(if (deletingAll) "Удаляем конфиги…" else
                    "Все серверы и источники подписок будут удалены с этого устройства. VPN отключится. " +
                    "Чтобы вернуть серверы, потребуется импортировать их заново. Настройки приложения и маршрутизации сохранятся.") },
                confirmButton = {
                    TextButton(enabled = !deletingAll, onClick = {
                        if (!deletingAll) {
                            deletingAll = true
                            reconnectJob?.cancel()
                            serverChecks.reset()
                            diagnosticChecks.reset()
                            pendingVpnConfiguration = null
                            pendingVpnRequest = null
                            scope.launch(kotlinx.coroutines.NonCancellable) {
                                val pause = AutomaticProbePause.acquire()
                                try {
                                    runCatching {
                                        withContext(Dispatchers.IO) {
                                            AutoServerSettingsStore(context).use { it.save(false, emptySet()) }
                                        }
                                        // Invalidate prepared/consent requests even if the tunnel is already idle.
                                        VpnUserRequests.stop(context)
                                        withContext(Dispatchers.IO) { vault.deleteAllConfigurations() }
                                    }.onSuccess {
                                        profiles = emptyList()
                                        selectedProfileId = ""
                                        profileShareStatus = null
                                        profileShareId = null
                                        connectError = null
                                        val selectionCleared = withContext(Dispatchers.IO) {
                                            runCatching { selectedProfileStore.clear() }.isSuccess
                                        }
                                        profileError = if (selectionCleared) null else
                                            "Конфиги удалены, но не удалось сбросить сохранённый выбор сервера."
                                        runCatching { SubscriptionScheduling.request(context, emptyList(), force = true) }
                                        Toast.makeText(context, "Все конфиги VPN удалены", Toast.LENGTH_SHORT).show()
                                    }.onFailure {
                                        profileError = "Не удалось удалить конфиги. Проверьте хранилище и повторите попытку."
                                    }
                                } finally {
                                    pause.close()
                                    deletingAll = false
                                    showDeleteAll = false
                                }
                            }
                        }
                    }) { Text("Удалить всё", color = MaterialTheme.colorScheme.error) }
                },
                dismissButton = { TextButton(enabled = !deletingAll, onClick = { showDeleteAll = false }) { Text("Отмена") } }
            )
        }

        profileToDelete?.let { deleting ->
            AlertDialog(
                onDismissRequest = { profileToDelete = null },
                title = { Text("Удалить профиль?") },
                text = { Text("«${deleting.name}» будет удалён из этого устройства.") },
                confirmButton = {
                    TextButton(onClick = {
                        profileToDelete = null
                        var remaining = profiles.filterNot { it.id == deleting.id }
                        val deletingSelected = selectedProfileId == deleting.id
                        var nextSelected = if (deletingSelected) remaining.firstOrNull()?.id.orEmpty() else selectedProfileId
                        scope.launch {
                            runCatching {
                                withContext(Dispatchers.IO) {
                                    remaining = vault.deleteProfile(deleting.id)
                                    nextSelected = if (deletingSelected) remaining.firstOrNull()?.id.orEmpty() else selectedProfileId
                                    if (nextSelected.isBlank()) selectedProfileStore.clear()
                                    else if (deletingSelected) selectedProfileStore.save(nextSelected)
                                }
                            }.onSuccess {
                                profiles = remaining
                                profileError = null
                                if (deletingSelected) {
                                    selectedProfileId = nextSelected
                                    if (nextSelected.isBlank()) {
                                        runCatching {
                                            VpnUserRequests.stop(context)
                                        }.onFailure { connectError = "Не удалось отключить VPN." }
                                    } else {
                                        applyLiveConfiguration(nextSelected)
                                    }
                                }
                            }.onFailure {
                                profileError = if(it is com.nova.vpn.android.data.ProfileDeletionGuard.InUse)it.message else "Не удалось удалить профиль из защищённого хранилища."
                            }
                        }
                    }) { Text("Удалить") }
                },
                dismissButton = { TextButton(onClick = { profileToDelete = null }) { Text("Отмена") } }
            )
        }
    }
}

@Composable
internal fun PageFrame(title: String, subtitle: String, tutorialTargetIndex: Int = 1, content: LazyListScope.() -> Unit) {
    if (LocalDesignPreset.current == DesignStyle.MATERIAL_YOU) {
        MaterialFrame(title, subtitle, tutorialTargetIndex, content)
        return
    }
    if (LocalDesignPreset.current == DesignStyle.WINDOWS_11) {
        WindowsFrame(title, subtitle, tutorialTargetIndex, content = content)
        return
    }
    if (LocalDesignPreset.current == DesignStyle.ONE_UI) {
        OneUIFrame(title, subtitle, tutorialTargetIndex, content = content)
        return
    }
    val ios = LocalDesignPreset.current == DesignStyle.IOS_LIQUID_GLASS
    val listState = rememberLazyListState()
    val step = LocalTutorialStep.current
    LaunchedEffect(step, tutorialTargetIndex) {
        if (step != null) listState.scrollToItem(tutorialTargetIndex)
    }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 22.dp,
            bottom = 22.dp),
        verticalArrangement = Arrangement.spacedBy(if (ios) 20.dp else 16.dp)
    ) {
        item(contentType = "page-header") {
            Column(Modifier.padding(top = if (LocalDesignPreset.current == DesignStyle.ONE_UI && LocalConfiguration.current.screenHeightDp >= 700) 48.dp else 0.dp, bottom = 4.dp)) {
                Text(title, style = if (ios) MaterialTheme.typography.headlineLarge else if (LocalDesignPreset.current == DesignStyle.ONE_UI) MaterialTheme.typography.headlineLarge else MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onSurface)
                Spacer(Modifier.height(4.dp))
                Text(subtitle, fontSize = if (ios) 13.sp else 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        content()
    }
}

@Composable
internal fun SoftCard(onClick: (() -> Unit)? = null, tutorialTarget: TutorialStep? = null, content: @Composable () -> Unit) {
    val ios = LocalDesignPreset.current == DesignStyle.IOS_LIQUID_GLASS
    val highlighted = tutorialTarget != null && LocalTutorialStep.current == tutorialTarget
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (highlighted) Modifier.border(2.dp, MaterialTheme.colorScheme.primary,
                RoundedCornerShape(LocalDesignPreset.current.cardRadius.dp)) else Modifier)
            .then(onClick?.let { Modifier.clickable(role = Role.Button, onClick = it) } ?: Modifier),
        shape = RoundedCornerShape(LocalDesignPreset.current.cardRadius.dp),
        // Opaque flat cards avoid alpha blending and rounded shadow layers while scrolling.
        colors = CardDefaults.cardColors(containerColor = if (LocalDesignPreset.current == DesignStyle.MATERIAL_YOU) MaterialTheme.colorScheme.surfaceContainerLow else MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        border = if (ios || LocalDesignPreset.current == DesignStyle.MATERIAL_YOU || LocalDesignPreset.current == DesignStyle.ONE_UI) null else androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.18f))
    ) {
        Column(Modifier.padding(if (ios) 16.dp else 20.dp), verticalArrangement = Arrangement.spacedBy(if (ios) 10.dp else 14.dp)) { content() }
    }
}

@Composable
internal fun StandardHomePage(
    profiles: List<ImportedProfile>,
    selectedProfileId: String,
    profile: ImportedProfile?,
    vpnState: VpnUiState,
    error: String?,
    onCopyDiagnostics: () -> Unit,
    onSelectProfile: (String) -> Unit,
    onToggle: () -> Unit
) = PageFrame("Добрый день", "Ваше подключение под контролем") {
    item { SoftCard(tutorialTarget = TutorialStep.Connect) {
        Text("СТАТУС", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            when {
                vpnState.recoveryStatus != null -> vpnState.recoveryText().orEmpty()
                vpnState.trafficChecking -> "Туннель включён. Проверяем HTTPS…"
                vpnState.warning != null -> "Проверка соединения не прошла."
                vpnState.trafficVerified -> "HTTPS через VPN подтверждён."
                vpnState.connected -> "Туннель включён. Трафик не проверен."
                vpnState.connecting -> "Подключаемся…"
                else -> "Готово к подключению"
            },
            fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(ConnectionProfileSelection.name(vpnState, profile, "Выберите сервер для подключения"), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Surface(
            shape = RoundedCornerShape(50),
            color = when {
                vpnState.warning != null -> MaterialTheme.colorScheme.errorContainer
                vpnState.connected -> MaterialTheme.colorScheme.secondaryContainer
                else -> MaterialTheme.colorScheme.surfaceVariant
            }
        ) {
            Text(
                when {
                    vpnState.trafficChecking -> "●  Проверка трафика"
                    vpnState.warning != null -> "●  Ошибка соединения"
                    vpnState.trafficVerified -> "●  Трафик подтверждён"
                    vpnState.connected -> "●  Туннель включён"
                    vpnState.connecting -> "●  Подключение"
                    else -> "●  Не подключено"
                },
                modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                color = when {
                    vpnState.warning != null -> MaterialTheme.colorScheme.onErrorContainer
                    vpnState.connected -> MaterialTheme.colorScheme.onSecondaryContainer
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium
            )
        }
        vpnState.warning?.let { warning ->
            Text(warning, fontSize = 13.sp, color = MaterialTheme.colorScheme.error)
        }
        if (vpnState.trafficCheckFailed) {
            Text("Контрольный HTTPS-запрос не ответил. Это не означает, что VPN остановился: если сайты открываются, можно продолжать работу.",
                fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        vpnState.transportNotice?.let { notice ->
            Text(notice, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Box(Modifier.fillMaxWidth().padding(top = 2.dp), contentAlignment = Alignment.Center) {
            val controlShape = when (LocalDesignPreset.current) {
                DesignStyle.WINDOWS_11 -> RoundedCornerShape(8.dp)
                DesignStyle.MATERIAL_YOU -> RoundedCornerShape(topStart = 48.dp, topEnd = 24.dp, bottomEnd = 48.dp, bottomStart = 24.dp)
                DesignStyle.ONE_UI -> RoundedCornerShape(36.dp)
                else -> CircleShape
            }
            Box(
                modifier = Modifier
                    .size(148.dp)
                    .shadow(10.dp, controlShape)
                    .clip(controlShape)
                    .background(Brush.radialGradient(
                        listOf(MaterialTheme.colorScheme.surface, MaterialTheme.colorScheme.surfaceVariant)
                    ))
                    .then(if (LocalDesignPreset.current == DesignStyle.IOS_LIQUID_GLASS) Modifier.novaGlass() else Modifier)
                    .border(2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.56f), controlShape)
                    .clickable(
                        enabled = true,
                        role = Role.Button,
                        onClickLabel = if (vpnState.connected) "Отключить VPN" else "Подключить VPN",
                        onClick = onToggle
                    ),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Icon(Icons.Rounded.PowerSettingsNew, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(36.dp))
                    Spacer(Modifier.height(5.dp))
                    Text(
                        when {
                            vpnState.connecting -> "Отменить"
                            vpnState.connected -> "Отключить"
                            else -> "Подключить"
                        },
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
        LocalHomeMap.current.invoke()
        HomeDnsControl()
        Text("NOVA VPN ${BuildConfig.VERSION_NAME}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedButton(onClick = onCopyDiagnostics, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text("Открыть диагностику")
        }
        Text("Последние события подключения без ключей, адресов сервера и посещённых сайтов.",
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    } }
    item { ClaudeWorkCard() }
    if (!error.isNullOrBlank()) item { SoftCard { Text(error, color = MaterialTheme.colorScheme.error, fontSize = 13.sp) } }
    item { SoftCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("БЫСТРЫЕ СЕРВЕРЫ", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Выберите профиль", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            }
            Icon(Icons.Rounded.Shield, null, tint = MaterialTheme.colorScheme.secondary)
        }
        if (profiles.isEmpty()) {
            Text("Добавьте VPN-конфигурацию во вкладке «Серверы», и она появится здесь.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            val quickProfiles = remember(profiles, selectedProfileId) {
                val selected = profiles.firstOrNull {it.id==selectedProfileId}
                buildList {
                    if (selected != null) add(selected)
                    for (profile in profiles) {
                        if (size == 3) break
                        if (profile.id != selectedProfileId) add(profile)
                    }
                }
            }
            quickProfiles.forEach { item ->
                val selected = item.id == selectedProfileId
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(role = Role.Button, onClick = { onSelectProfile(item.id) }),
                    shape = RoundedCornerShape(18.dp),
                    color = if (selected) MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.72f) else MaterialTheme.colorScheme.surface.copy(alpha = 0.68f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            modifier = Modifier.size(38.dp),
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(item.protocol.take(2).uppercase(), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(item.name, fontWeight = FontWeight.SemiBold, maxLines = 1)
                            Text(
                                item.server.takeIf { it.isNotBlank() } ?: item.protocol.uppercase(),
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                        }
                        if (selected) Text("Активен", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.secondary)
                    }
                }
            }
            if (profiles.size > 3) Text("Ещё ${profiles.size - 3} — во вкладке «Серверы»", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    } }
    item { SoftCard {
        Text("РЕЖИМ", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("VPN", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        Text("Android-клиент работает отдельно от версии для Windows.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    } }
}

@Composable
internal fun StandardServersPage(
    profiles: List<ImportedProfile>,
    selectedId: String,
    vpnState: VpnUiState,
    checks: ServerCheckState,
    onCheck: () -> Unit,
    onCancelCheck: () -> Unit,
    onConnect: () -> Unit,
    error: String?,
    shareStatus: String?,
    shareProfileId: String?,
    transferBusy: Boolean,
    onAdd: () -> Unit,
    onSelect: (String) -> Unit,
    onSendToWatch: (ImportedProfile) -> Unit,
    onDelete: (ImportedProfile) -> Unit
) = PageFrame("Серверы", "Профили хранятся зашифрованно на устройстве",
    tutorialTargetIndex = if (LocalTutorialStep.current == TutorialStep.Servers) 3 + (if (error != null) 1 else 0) else 2) {
    item(contentType = "server-map") {
        ServerMapPanel(profiles, selectedId, checks, vpnState, onCheck, onCancelCheck, onSelect, onConnect)
    }
    item { SoftCard(tutorialTarget = TutorialStep.Import) {
        Text("Вставьте VPN-ссылку, HTTPS-подписку, список ссылок, sing-box или Xray JSON. Поддерживаются VLESS, VMess, Trojan, Shadowsocks, Hysteria2 и TUIC.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Button(onClick = onAdd, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
            Icon(Icons.Rounded.Add, null)
            Spacer(Modifier.width(8.dp))
            Text("Добавить конфигурацию")
        }
    } }

    error?.let { message -> item { SoftCard { Text(message, color = MaterialTheme.colorScheme.error, fontSize = 13.sp) } } }

    if (profiles.isEmpty()) {
        item { SoftCard(tutorialTarget = TutorialStep.Servers) {
            Text("Пока нет профилей", fontWeight = FontWeight.SemiBold)
            Text("Добавьте ссылку или JSON-конфигурацию, чтобы подготовить подключение.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } }
    } else items(profiles, key = { it.id }, contentType = { "server" }) { profile ->
        SoftCard(onClick = if (profile.id == selectedId) null else ({ onSelect(profile.id) }), tutorialTarget = TutorialStep.Servers) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(flaggedServerName(profile), fontWeight = FontWeight.SemiBold)
                    FavoriteServerButton(profile)
                    Text("${profile.protocol.uppercase()}${if (profile.server.isNotBlank()) " · ${profile.server}:${profile.port}" else ""}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    ServerCheckBadge(checks.results[profile.id], checks.currentId == profile.id)
                }
                if (profile.id == selectedId) {
                    Text("Выбран", color = MaterialTheme.colorScheme.primary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                } else TextButton(
                    modifier = Modifier.heightIn(min = 48.dp),
                    onClick = { onSelect(profile.id) }
                ) { Text("Выбрать") }
                IconButton(onClick = { onDelete(profile) }) {
                    Icon(Icons.Rounded.DeleteOutline, contentDescription = "Удалить ${profile.name}", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            OutlinedButton(onClick = { onSendToWatch(profile) }, enabled = !transferBusy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Icon(Icons.Rounded.Send, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(if (transferBusy && shareProfileId == profile.id) "Передача…" else "Передать на часы")
            }
            if (shareProfileId == profile.id) shareStatus?.let { message ->
                Text(message, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
            }
        }
    }
}

@Composable
internal fun RoutingPage(
    apps: List<AppListEntry>,
    loading: Boolean,
    failed: Boolean,
    settings: AppRoutingSettings,
    onSettingsChanged: (AppRoutingSettings) -> Unit,
    profiles: List<ImportedProfile> = emptyList(),
    selectedProfileId: String? = null,
    assignmentBusy: Boolean = false,
    exitChecks: Map<String,ExitCheckState> = emptyMap(),
    activeRoutePreview: ActiveRoutePreview? = null,
    onModeChanged: ((RoutingModeChange, ((String?) -> Unit)?) -> Unit)? = null,
    previousProfileId: String?=selectedProfileId,
    presetsContent: (@Composable () -> Unit)? = null
) {
    fun publishSettings(next: AppRoutingSettings, complete: ((String?) -> Unit)? = null) {
        if (onModeChanged != null) onModeChanged(RoutingModeChange(settings, next), complete)
        else { onSettingsChanged(next); complete?.invoke(null) }
    }
    val materialRouting = LocalDesignPreset.current == DesignStyle.MATERIAL_YOU
    val iosRouting = LocalDesignPreset.current == DesignStyle.IOS_LIQUID_GLASS
    val oneUIRouting = LocalDesignPreset.current == DesignStyle.ONE_UI
    val windowsRouting = LocalDesignPreset.current == DesignStyle.WINDOWS_11
    val tabbedRouting = iosRouting || materialRouting || oneUIRouting || windowsRouting
    var iosRoutingTab by rememberSaveable { mutableStateOf(0) }
    val routingTutorial = LocalTutorialStep.current
    LaunchedEffect(routingTutorial) {
        if (routingTutorial == TutorialStep.Apps) iosRoutingTab = 1
        if (routingTutorial == TutorialStep.Sites) iosRoutingTab = 0
    }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var siteInput by rememberSaveable { mutableStateOf("") }
    var siteError by remember { mutableStateOf<String?>(null) }
    var editingDomain by rememberSaveable { mutableStateOf<String?>(null) }
    var editedDomain by rememberSaveable { mutableStateOf("") }
    var editError by rememberSaveable { mutableStateOf<String?>(null) }
    val visibleApps by produceState(apps, apps, searchQuery) {
        // Cancel superseded searches and keep package scans off the UI thread.
        if (searchQuery.isNotBlank()) delay(120)
        value = withContext(Dispatchers.Default) { filterAppList(apps, searchQuery) }
    }

    editingDomain?.let { original ->
        AlertDialog(
            onDismissRequest = { editingDomain = null; editError = null },
            title = { Text("Редактировать домен") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                            shape = novaFieldShape(),
                        value = editedDomain,
                        onValueChange = { editedDomain = it; editError = null },
                        label = { Text("Домен") },
                        singleLine = true,
                        isError = editError != null,
                        modifier = Modifier.fillMaxWidth()
                    )
                    editError?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
                    Text("Маршрут «Через VPN» или «Напрямую» сохранится. При включённом VPN новые параметры применяются автоматически с переподключением.", fontSize = 12.sp)
                }
            },
            confirmButton = {
                TextButton(enabled = editedDomain.isNotBlank(), onClick = {
                    val next = try { SiteRuleEditor.rename(settings, original, editedDomain) }
                    catch (error: IllegalArgumentException) { editError = "Проверьте параметры профиля."; return@TextButton }
                    publishSettings(next)
                    editingDomain = null
                    editError = null
                }) { Text("Сохранить") }
            },
            dismissButton = { TextButton(onClick = { editingDomain = null; editError = null }) { Text("Отмена") } }
        )
    }

    fun changeMode(change: RoutingModeChange) {
        onModeChanged?.invoke(change, null) ?: publishSettings(change.settings)
    }
    if (settings.multiServer != null) {
        val modern = materialRouting || windowsRouting
        var checkingRoute by remember(activeRoutePreview) { mutableStateOf(false) }
        if (modern && checkingRoute && activeRoutePreview != null) {
            ActiveRoutePreviewDialog(activeRoutePreview, profiles, apps) { checkingRoute = false }
        }
        val routeTools: @Composable () -> Unit = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                presetsContent?.invoke()
                if (activeRoutePreview != null) {
                    OutlinedButton(onClick = { checkingRoute = true }, modifier = Modifier.fillMaxWidth()) {
                        Text("Проверить маршрут · активный VPN")
                    }
                } else {
                    Text("Расчёт маршрута доступен при подключении с поддержкой проверки правил.",
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        DualRoutingPage(settings, profiles, apps, assignmentBusy, if (modern) routeTools else presetsContent,
            onDnsChange = ::publishSettings, onChange = { publishSettings(it) })
        return
    }
    PageFrame(if (tabbedRouting) "Маршруты" else "Маршрутизация", "Исключённые приложения используют обычную сеть Android",
        tutorialTargetIndex = if (tabbedRouting) 2 else if (LocalTutorialStep.current == TutorialStep.Apps) 2 + settings.sites.size else 1) {
    presetsContent?.let { panel -> item { panel() } }
    if(exitChecks.isNotEmpty())item { ExitHealthCard(exitChecks,profiles) }
    item { SoftCard {
        Text("Два VPN-конфига", fontWeight = FontWeight.SemiBold)
        Text("Включите режим на главном экране и добавьте до 10 VPN. Для каждого дополнительного конфига здесь появятся маршруты сайтов и приложений.")
    } }
    if (iosRouting) item { IOSRoutingTabs(iosRoutingTab) { iosRoutingTab = it } }
    if (materialRouting) item { MaterialRouteTabs(iosRoutingTab) { iosRoutingTab = it } }
    if (windowsRouting) item { WindowsRouteTabs(iosRoutingTab) { iosRoutingTab = it } }
    if (oneUIRouting) item { OneUIRouteTabs(iosRoutingTab) { iosRoutingTab = it } }
    if (!tabbedRouting || iosRoutingTab == 0) {
    item {
        SoftCard(tutorialTarget = TutorialStep.Sites) {
            Text("Маршрутизация по сайтам", fontWeight = FontWeight.SemiBold)
            Text("Сайты .ru идут напрямую. Чтобы использовать VPN, добавьте правило для сайта.",
                style = MaterialTheme.typography.bodySmall)
            Text(if (tabbedRouting) "Правило применяется к домену и поддоменам внутри VPN." else "Введите домен без https://. Правило охватывает домен и его поддомены в приложениях, использующих VPN. Исключённые приложения используют обычную сеть Android.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                            shape = novaFieldShape(),
                    value = siteInput,
                    isError = siteError != null,
                    onValueChange = { siteInput = it; siteError = null },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("Домен") },
                    placeholder = { Text("youtube.com") }
                )
                Button(
                    onClick = {
                        val domain = SiteDomain.normalize(siteInput)
                        when {
                            domain == null -> siteError = "Введите домен, например youtube.com, без адреса страницы."
                            settings.sites.any { it.domain == domain } -> siteError = "Это правило уже добавлено."
                            else -> {
                                publishSettings(settings.copy(sites = settings.sites + SiteRoutingRule(domain)))
                                siteInput = ""
                                siteError = null
                            }
                        }
                    },
                    enabled = siteInput.isNotBlank(),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
                ) { Text("Добавить") }
            }
            siteError?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
            if (settings.sites.isEmpty()) {
                Text("Нет правил сайтов. Добавьте домен, чтобы закрепить для него VPN или прямой маршрут.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    items(settings.sites, key = { "site:${it.domain}" }, contentType = { "site-rule" }) { rule ->
        SoftCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(rule.domain, fontWeight = FontWeight.SemiBold)
                    Text("Домен и поддомены", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = { editingDomain = rule.domain; editedDomain = rule.domain; editError = null }) {
                    Icon(Icons.Rounded.Edit, contentDescription = "Редактировать домен ${rule.domain}", tint = MaterialTheme.colorScheme.primary)
                }
                IconButton(onClick = {
                    publishSettings(settings.copy(sites = settings.sites.filterNot { it.domain == rule.domain }))
                }) {
                    Icon(Icons.Rounded.DeleteOutline, contentDescription = "Удалить правило ${rule.domain}", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = rule.target == SiteRoutingTarget.VPN,
                    onClick = { publishSettings(settings.copy(sites = settings.sites.map { if (it.domain == rule.domain) it.copy(target = SiteRoutingTarget.VPN) else it })) },
                    label = { Text("Через VPN") }
                )
                FilterChip(
                    selected = rule.target == SiteRoutingTarget.DIRECT,
                    onClick = { publishSettings(settings.copy(sites = settings.sites.map { if (it.domain == rule.domain) it.copy(target = SiteRoutingTarget.DIRECT) else it })) },
                    label = { Text("Напрямую") }
                )
            }
        }
    }
    }
    if (!tabbedRouting || iosRoutingTab == 1) {
    item {
        SoftCard(tutorialTarget = TutorialStep.Apps) {
            Text(if (tabbedRouting) "Выбранные приложения" else "Режим списка", fontWeight = FontWeight.SemiBold)
            if (windowsRouting) WindowsRouteMode(if (settings.mode == AppRoutingMode.INCLUDE_SELECTED) 0 else 1) {
                publishSettings(settings.copy(mode = if (it == 0) AppRoutingMode.INCLUDE_SELECTED else AppRoutingMode.EXCLUDE_SELECTED))
            } else if (oneUIRouting) OneUIRouteMode(if (settings.mode == AppRoutingMode.INCLUDE_SELECTED) 0 else 1) {
                publishSettings(settings.copy(mode = if (it == 0) AppRoutingMode.INCLUDE_SELECTED else AppRoutingMode.EXCLUDE_SELECTED))
            } else if (materialRouting) MaterialRouteMode(if (settings.mode == AppRoutingMode.INCLUDE_SELECTED) 0 else 1) {
                publishSettings(settings.copy(mode = if (it == 0) AppRoutingMode.INCLUDE_SELECTED else AppRoutingMode.EXCLUDE_SELECTED))
            } else if (iosRouting) IOSRoutingTabs(if (settings.mode == AppRoutingMode.INCLUDE_SELECTED) 0 else 1, labels = listOf("Через VPN", "Напрямую")) {
                publishSettings(settings.copy(mode = if (it == 0) AppRoutingMode.INCLUDE_SELECTED else AppRoutingMode.EXCLUDE_SELECTED))
            } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { publishSettings(settings.copy(mode = AppRoutingMode.INCLUDE_SELECTED)) },
                    colors = ButtonDefaults.buttonColors(containerColor = if (settings.mode == AppRoutingMode.INCLUDE_SELECTED) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant),
                    modifier = Modifier.weight(1f).heightIn(min = 52.dp)
                ) { Text("Выбранные через VPN", color = if (settings.mode == AppRoutingMode.INCLUDE_SELECTED) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface, fontSize = 12.sp) }
                Button(
                    onClick = { publishSettings(settings.copy(mode = AppRoutingMode.EXCLUDE_SELECTED)) },
                    colors = ButtonDefaults.buttonColors(containerColor = if (settings.mode == AppRoutingMode.EXCLUDE_SELECTED) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant),
                    modifier = Modifier.weight(1f).heightIn(min = 52.dp)
                ) { Text("Выбранные напрямую", color = if (settings.mode == AppRoutingMode.EXCLUDE_SELECTED) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface, fontSize = 12.sp) }
            }
            }
            Text(
                if (settings.mode == AppRoutingMode.INCLUDE_SELECTED)
                    if (tabbedRouting) "Через VPN — только отмеченные приложения." else "Отмеченные приложения идут через VPN, остальные — через обычную сеть Android. Правила сайтов действуют только внутри VPN."
                else if (tabbedRouting) "Через VPN — все приложения, кроме отмеченных." else "Отмеченные приложения исключены из VPN и используют обычную сеть Android, включая DNS. Правила сайтов на них не действуют.",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text("Отмечено: ${settings.packages.size}", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("IPv6 через VPN", fontWeight = FontWeight.Medium)
                    Text(if (tabbedRouting) "Если сервер поддерживает IPv6." else "Включайте, если сервер поддерживает IPv6. По умолчанию обычные профили используют IPv4 для совместимости; DNS из полного JSON сохраняется.",
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = settings.ipv6Enabled,
                    onCheckedChange = { publishSettings(settings.copy(ipv6Enabled = it)) })
            }
        }
    }
    if (loading) item { SoftCard { Text("Загружаю список приложений…", color = MaterialTheme.colorScheme.onSurfaceVariant) } }
    else if (failed) item { SoftCard { Text("Android не предоставил список приложений. Проверьте настройки доступа.", color = MaterialTheme.colorScheme.error) } }
    else if (apps.isEmpty()) item { SoftCard { Text("Не найдено приложений с ярлыком запуска.", color = MaterialTheme.colorScheme.onSurfaceVariant) } }
    else {
        item {
            SoftCard {
                OutlinedTextField(
                            shape = novaFieldShape(),
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("Поиск приложения") },
                    placeholder = { Text("Название или package.name") },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            TextButton(onClick = { searchQuery = "" }) { Text("Очистить") }
                        }
                    }
                )
                Text("Найдено: ${visibleApps.size} из ${apps.size}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (visibleApps.isEmpty()) item {
            SoftCard { Text("Ничего не найдено. Проверьте запрос или очистите поиск.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        } else items(visibleApps, key = { it.packageName }, contentType = { "application" }) { app ->
        val checked = app.packageName in settings.packages && app.packageName !in settings.customDns.appServers
        val iconContext = LocalContext.current.applicationContext
        val appIcon by produceState(AppIconCache.peek(app.packageName), app.packageName) {
            value = AppIconCache.load(iconContext.packageManager, app.packageName)
        }
        fun setAppRoute(enabled: Boolean) {
            runCatching {
                val group = if (settings.customDns.appServers.isEmpty()) setOf(app.packageName) else com.nova.vpn.android.data.SharedUidRouting.groupFor(app.packageName,
                    { name -> runCatching { iconContext.packageManager.getApplicationInfo(name, 0).uid }.getOrNull() },
                    { uid -> iconContext.packageManager.getPackagesForUid(uid)?.toSet().orEmpty() })
                require(iconContext.packageName !in group) { "Группа содержит NOVA VPN" }
                val cleared = com.nova.vpn.android.data.clearDnsApps(settings, group)
                publishSettings(cleared.copy(packages = if (enabled) cleared.packages + group else cleared.packages - group))
            }.onFailure { android.widget.Toast.makeText(iconContext, "Не удалось изменить маршрут", android.widget.Toast.LENGTH_LONG).show() }
        }
        var opened by remember(app.packageName){ mutableStateOf(false) }
        val direct = checked == (settings.mode == AppRoutingMode.EXCLUDE_SELECTED)
        SoftCard(onClick={opened=true}){
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                appIcon?.let { Image(bitmap=it,contentDescription=null,modifier=Modifier.size(36.dp)) }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)){
                    Text(app.label,maxLines=2,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    Text(app.packageName,fontSize=11.sp,maxLines=1,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                }
                Text(if(app.packageName in settings.customDns.appServers)"DNS" else if(direct)"Напрямую" else "VPN-1",fontSize=13.sp)
            }
        }
        if(opened) RouteSheet(app.label,{opened=false}){
            TextButton(enabled=!assignmentBusy,onClick={setAppRoute(settings.mode==AppRoutingMode.EXCLUDE_SELECTED);opened=false}){Text("Напрямую")}
            TextButton(enabled=!assignmentBusy,onClick={setAppRoute(settings.mode==AppRoutingMode.INCLUDE_SELECTED);opened=false}){Text("Через VPN")}
            AppDnsRouteChip(settings, setOf(app.packageName), assignmentBusy, ::publishSettings)
        }
    }
    }
}
}
}

@Composable
internal fun StandardSettingsPage(
    onStartTutorial: () -> Unit,
    onNotificationSettings: () -> Unit,
    autoConnect: Boolean,
    appearance: Appearance,
    updateChecksEnabled: Boolean,
    checkingUpdates: Boolean,
    updateStatus: String?,
    error: String?,
    onAddQuickSettingsTile: () -> Unit,
    onOpenProduct: (String) -> Unit,
    onAppearanceChanged: (Appearance) -> Unit,
    onUpdateChecksChanged: (Boolean) -> Unit,
    onCheckUpdates: () -> Unit,
    onAutoConnectChanged: (Boolean) -> Unit
) = PageFrame("Настройки", "Конфиденциальность и поведение NOVA", tutorialTargetIndex = 7) {
    item { SoftCard {
        Text("Обучение", fontWeight = FontWeight.SemiBold)
        Text("Шесть шагов: ключи, приложения, сайты, серверы, обновления и подключение.", fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Button(onClick = onStartTutorial, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text("Начать обучение")
        }
    } }
    item { SoftCard {
        Text("Уведомления о VPN", fontWeight = FontWeight.SemiBold)
        Text("Отключите канал «Состояние NOVA VPN», чтобы убрать карточку подключения. VPN продолжит работать. Системный значок VPN и список активных приложений контролирует Android.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedButton(onClick = onNotificationSettings, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text("Скрыть / показать уведомление")
        }
    } }
    item { SoftCard {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 64.dp)
                .clickable(role = Role.Button) { onAutoConnectChanged(!autoConnect) },
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text("Автоподключение", fontWeight = FontWeight.Medium)
                Text("Один раз подключить выбранный профиль при открытии приложения.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked = autoConnect, onCheckedChange = onAutoConnectChanged)
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
    } }
    item { SoftCard {
        Text("Плитка быстрых настроек", fontWeight = FontWeight.SemiBold)
        Text("Подключайте или отключайте VPN из шторки Android. Плитка показывает состояние и выбранный сервер.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Button(onClick = onAddQuickSettingsTile, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text("Добавить плитку NOVA VPN")
        }
    } }
    item { SoftCard {
        AppearancePicker(appearance = appearance, onChange = onAppearanceChanged)
    } }
    item { SoftCard {
        SettingRow(Icons.Rounded.MoreHoriz, "Уведомление VPN", "Показывает статус и кнопку отключения во время работы туннеля.")
        SettingRow(Icons.Rounded.Lock, "Хранилище профилей", "Профили шифруются AES-GCM ключом Android Keystore.")
    } }
    item { SoftCard(tutorialTarget = TutorialStep.Updates) {
        Text("Установленная версия: ${BuildConfig.VERSION_NAME}", fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(
            modifier = Modifier.fillMaxWidth().clickable(role = Role.Button) { onUpdateChecksChanged(!updateChecksEnabled) },
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text("Проверять обновления", fontWeight = FontWeight.Medium)
                Text("Проверка при запуске по публичным релизам NOVA для Android.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked = updateChecksEnabled, onCheckedChange = onUpdateChecksChanged)
        }
        Button(onClick = onCheckUpdates, enabled = !checkingUpdates, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(if (checkingUpdates) "Проверка…" else "Проверить обновления")
        }
        updateStatus?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp) }
    } }
    item { SoftCard {
        Text("Другие продукты", fontWeight = FontWeight.SemiBold)
        Text("Клиенты NOVA для компьютера и часов. Ссылки открывают их отдельные репозитории GitHub.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedButton(onClick = { onOpenProduct("https://github.com/leoraijin/NOVA-VPN") }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text("NOVA VPN для Windows · GitHub")
        }
        OutlinedButton(onClick = { onOpenProduct("https://github.com/leoraijin/NOVA-VPN-WearOS") }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text("NOVA VPN для часов · GitHub")
        }
    } }
    item { SoftCard {
        Text("Отдельный мобильный проект", fontWeight = FontWeight.SemiBold)
        Text("Android-клиент отделён от Windows-версии. VPN телефона и часов работают независимо. Профиль с ключами передаётся на часы только вручную: Серверы → Передать на часы.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    } }
    item { SettingsTransferCard() }
}

@Composable
private fun SettingRow(icon: ImageVector, title: String, detail: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(12.dp))
        Column {
            Text(title, fontWeight = FontWeight.Medium)
            Text(detail, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}


