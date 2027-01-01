package com.nova.vpn.android

import android.annotation.TargetApi
import android.content.Context
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.LinkProperties
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.system.OsConstants
import android.util.Log
import io.nekohasekai.libbox.BridgeOptions
import io.nekohasekai.libbox.BridgeSession
import io.nekohasekai.libbox.CommandServer
import io.nekohasekai.libbox.CommandServerHandler
import io.nekohasekai.libbox.CommandClient
import io.nekohasekai.libbox.CommandClientHandler
import io.nekohasekai.libbox.CommandClientOptions
import io.nekohasekai.libbox.ConnectionOwner
import io.nekohasekai.libbox.InterfaceUpdateListener
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.libbox.LogIterator
import io.nekohasekai.libbox.NeighborUpdateListener
import io.nekohasekai.libbox.NetworkInterface as BoxNetworkInterface
import io.nekohasekai.libbox.NetworkInterfaceIterator
import io.nekohasekai.libbox.Notification as BoxNotification
import io.nekohasekai.libbox.OverrideOptions
import io.nekohasekai.libbox.PlatformInterface
import io.nekohasekai.libbox.PlatformUser
import io.nekohasekai.libbox.RoutePrefixIterator
import io.nekohasekai.libbox.ShellSession
import io.nekohasekai.libbox.StringIterator
import io.nekohasekai.libbox.SystemProxyStatus
import io.nekohasekai.libbox.StatusMessage
import io.nekohasekai.libbox.TunOptions
import io.nekohasekai.libbox.WIFIState
import com.nova.vpn.android.wear.WearStatusSync
import com.nova.vpn.android.data.AppPreferencesStore
import com.nova.vpn.android.data.AppRoutingStore
import com.nova.vpn.android.data.VpnEngine
import com.nova.vpn.android.data.RealityConfigFactory
import com.nova.vpn.android.data.SharedUidExitGuard
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface as JNetworkInterface
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/** Android VpnService host for the sing-box libbox engine. */
class NovaVpnService : VpnService(), PlatformInterface, CommandServerHandler {
    private val connectivity by lazy { getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager }
    private val interfacePublications = ConcurrentHashMap<InterfaceUpdateListener, InterfacePublicationGate>()
    // A previous service's native close must complete before a recreated service starts.
    private val serviceQueue = NATIVE_QUEUE
    private val serviceIdentity = SERVICE_SEQUENCE.incrementAndGet()
    private val commands = ConnectionCoordinator()
    private var claudeWorkSession: ClaudeWorkSession? = null
    @Volatile private var sharedUidGuards = emptyList<com.nova.vpn.android.data.SharedUidExitGuard>()
    private data class Configuration(val config: String, val name: String, val engine: VpnEngine, val startId: Int,
                                     val identity: AppliedConfiguration, val rollbackFor: String? = null, val exits: RouteExitBindings? = null,val commitBinding: RouteCommitBinding?=null,val automatic:Boolean=false,val catalogRetries:Int=0,
                                     val claude: ClaudeWorkRequest? = null)
    @Volatile private var desiredConfiguration: Configuration? = null
    @Volatile private var appliedConfiguration: Configuration? = null
    private var catalogRefresh:ActiveCatalogRefresh?=null
    private val recoveryQueue = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "nova-vpn-recovery").apply { isDaemon = true } }
    private val recoveryLock = Any()
    private var recoveryTask: java.util.concurrent.ScheduledFuture<*>? = null
    private var physicalMonitor: PhysicalNetworkMonitor? = null
    private var automaticServers: AutomaticServerController? = null
    @Volatile private var foregroundStarted = false
    @Volatile private var physicalNetwork: PhysicalNetworkSnapshot? = null
    @Volatile private var tunPolicyKey: String? = null
    @Volatile private var latestStartId = 0
    @Volatile private var activeProfileName = "Выбранная конфигурация"
    private var commandServer: CommandServer? = null
    private var debugLogClient: CommandClient? = null
    @Volatile private var tunDescriptor: ParcelFileDescriptor? = null
    @Volatile private var realityHandle = 0L
    @Volatile private var activeEngine: VpnEngine? = null
    private val realityHealthQueue = java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "nova-reality-health").apply { isDaemon = true }
    }
    private var realityHealthTask: java.util.concurrent.ScheduledFuture<*>? = null
    private val probeQueue = Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "nova-vpn-check").apply { isDaemon = true } }
    @Volatile private var trafficProbe: AndroidTrafficProbe? = null
    @Volatile private var exitHealthPlan: MultiExitHealthPlan? = null
    private val exitProbeQueue = java.util.concurrent.ScheduledThreadPoolExecutor(2) { work ->
        Thread(work, "nova-exit-check").apply { isDaemon = true }
    }.apply { removeOnCancelPolicy = true }
    private val probeLock = Any()
    private var scheduledProbes: List<ScheduledExitProbe> = emptyList()
    private var probeForeground = false
    private val probeNotifications = android.os.Handler(android.os.Looper.getMainLooper())
    private val publishProbeNotification = Runnable {
        val state = VpnRuntime.state.value
        if (exitHealthPlan != null && state.connected && state.recoveryStatus == null) {
            updateNotification(state.exitCheckSummary())
        }
    }

    private val probeVisibilityReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) = updateProbeVisibility()
    }
    private val notificationRefreshReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == ACTION_REFRESH_NOTIFICATION && VpnRuntime.state.value.connected) {
                updateNotification(VpnRuntime.state.value.recoveryText() ?: VpnRuntime.state.value.exitCheckSummary())
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        if (com.nova.vpn.android.data.RestoreRecoveryState.problem.value != null) return
        VpnUserRequests.gate.retainService(serviceIdentity)
        synchronized(RUNTIME_OWNER_LOCK) { RUNTIME_OWNER.set(serviceIdentity) }
        VpnRuntime.attach(applicationContext)
        VpnDiagnostics.attachAndroidClock()
        VpnNotifications.prepare(this)
        val monitor = PhysicalNetworkMonitor(connectivity, ::onPhysicalNetwork)
        physicalMonitor = monitor
        runCatching { monitor.start() }.onFailure {
            monitor.close(); physicalMonitor = null
            VpnDiagnostics.record("network_monitor_failed")
        }
        val visibilityFilter = IntentFilter(ACTION_PROBE_VISIBILITY).apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        androidx.core.content.ContextCompat.registerReceiver(this, probeVisibilityReceiver, visibilityFilter,
            androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
        updateProbeVisibility()
        val filter = IntentFilter(ACTION_REFRESH_NOTIFICATION)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(notificationRefreshReceiver, filter, RECEIVER_NOT_EXPORTED)
        else {
            @Suppress("DEPRECATION")
            registerReceiver(notificationRefreshReceiver, filter)
        }
        catalogRefresh=ActiveCatalogRefresh(this,serviceIdentity) {
            val active=appliedConfiguration
            val state=VpnRuntime.state.value
            if(active==null || desiredConfiguration!==active || !state.connected || state.appliedConfiguration!=active.identity ||
                active.identity.policy==null || active.exits==null || active.commitBinding==null || commands.view().phase!=ConnectionCoordinator.Phase.ACTIVE) null
            else ActiveCatalogSession(active.identity,active.exits,active.commitBinding)
        }.also {it.start()}
        automaticServers = AutomaticServerController(this, serviceIdentity) {
            val view = commands.view()
            val desired = desiredConfiguration
            val profileId = desired?.identity?.profileId
            val network = physicalNetwork?.signature
            if (!view.wanted || !view.ready || view.phase == ConnectionCoordinator.Phase.CONNECTING ||
                desired == null || desired.identity.policy != null || desired.claude != null || profileId == null || network == null) null
            else AutoServerSession(desired.identity.requestId, profileId, network)
        }.also { it.start() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (com.nova.vpn.android.data.RestoreRecoveryState.problem.value != null) {
            intent?.getStringExtra(VpnUserRequests.EXTRA_REQUEST)?.let(VpnUserRequests::discardStart)
            if (intent?.action == ACTION_STOP && commands.view().wanted) stopTunnel(startId)
            else finishRejectedStart(startId)
            return START_NOT_STICKY
        }
        val token = intent?.getStringExtra(VpnUserRequests.EXTRA_REQUEST)
        if (token != null) {
            var result = START_NOT_STICKY
            val accepted = VpnUserRequests.gate.accept(token) {
                val local=if(intent.action==ACTION_START)VpnUserRequests.consumeStart(intent) else intent
                if (local?.getBooleanExtra(VpnUserRequests.EXTRA_AUTOMATIC, false) == true &&
                    !AutomaticProbePause.belongsTo(token, serviceIdentity)) {
                    VpnUserRequests.discardStart(token)
                    serviceQueue.execute { AutomaticProbePause.settled(token) }
                    if (!commands.view().wanted) finishRejectedStart(startId)
                } else {
                    // A duplicate command must not fail/cancel the original in-flight request.
                    if(local!=null)result=handleStartCommand(local,startId)
                    else if(!commands.view().wanted)finishRejectedStart(startId)
                }
            }
            if (!accepted) {
                // A superseded intent may arrive while an older native start is
                // still unwinding. Retire its ownership only behind that work.
                serviceQueue.execute { AutomaticProbePause.settled(token) }
                if (!commands.view().wanted) finishRejectedStart(startId)
            }
            return result
        }
        // A confirmation applies only to the current session and must not supersede a START.
        if (intent?.action != ClaudeWorkCommands.CONFIRM) VpnUserRequests.gate.begin()
        return handleStartCommand(intent, startId)
    }

    private fun handleStartCommand(intent: Intent?, startId: Int): Int {
        latestStartId = startId
        if (intent?.action == ACTION_STOP) {
            runCatching { AppRoutingStore(this).cancelPendingExcept(null) }
            if (!commands.view().wanted && !foregroundStarted) finishRejectedStart(startId) else stopTunnel(startId)
            return START_NOT_STICKY
        }
        if (intent?.action == ClaudeWorkCommands.CONFIRM) {
            val evidence = intent.getStringExtra(ClaudeWorkCommands.EVIDENCE)
            if (evidence != null && evidence.length == 36) serviceQueue.execute { claudeWorkSession?.confirm(evidence) }
            if (!commands.view().wanted) finishRejectedStart(startId)
            return START_NOT_STICKY
        }
        if (ClaudeWorkStore(this).selected() != null) return startClaudeWork(startId)
        fun identifier(key: String) = intent?.getStringExtra(key)?.takeIf { it.length in 1..128 }
        val policy = runCatching { RoutePolicyIdentity.decode(intent?.getStringExtra(VpnUserRequests.EXTRA_POLICY)) }
        val exits = runCatching {
            RouteExitBindings.decode(intent?.getStringExtra(VpnUserRequests.EXTRA_EXITS)).also {
                require((it!=null)==(policy.getOrNull()!=null))
            }
        }
        val binding=runCatching {RouteCommitBinding.decode(intent?.getStringExtra(VpnUserRequests.EXTRA_COMMIT_BINDING))}
        val identity = AppliedConfiguration(identifier(VpnUserRequests.EXTRA_REQUEST) ?: java.util.UUID.randomUUID().toString(),
            identifier(EXTRA_PROFILE_ID), identifier(EXTRA_ROUTING_PRESET_ID), policy.getOrNull())
        VpnApplyRequests.tracker.accepted(identity)
        // The previous START may have been superseded before delivery, so there
        // need not be a desiredConfiguration corresponding to its staged rules.
        AppRoutingStore(this).cancelPendingExcept(identity.requestId)
        val config = intent?.getStringExtra(EXTRA_CONFIG)?.takeIf { candidate ->
            policy.isSuccess && exits.isSuccess && binding.isSuccess && runCatching {
                exits.getOrNull()?.let { captured ->
                    val referenced = requireNotNull(policy.getOrNull()).profileIds
                    captured.validate(candidate, referenced)
                    captured.validateCatalog(com.nova.vpn.android.data.ProfileVault(this).load(), referenced)
                }
                binding.getOrNull()?.let {it.validateConfig(candidate);require(it.profileId==identity.profileId)}
            }.isSuccess
        }
        if (config.isNullOrBlank()) {
            VpnApplyRequests.tracker.failed(identity.requestId)
            serviceQueue.execute { AutomaticProbePause.settled(identity.requestId) }
            AppRoutingStore(this).cancelPending(identity.requestId)
            if (!commands.view().wanted) {
                VpnRuntime.setFailure("Не передана конфигурация VPN")
                WearStatusSync.publish(this, "error")
                finishRejectedStart(startId)
            }
            return START_NOT_STICKY
        }

        val requestedProfileName = intent?.getStringExtra(EXTRA_PROFILE_NAME)
            ?.trim()?.replace(Regex("\\s+"), " ")?.take(48)?.takeIf(String::isNotBlank)
            ?: "Выбранная конфигурация"

        try {
            startForegroundCompat()
        } catch (error: Throwable) {
            commands.stop()
            VpnApplyRequests.tracker.failed(identity.requestId)
            serviceQueue.execute { AutomaticProbePause.settled(identity.requestId) }
            AppRoutingStore(this).cancelPending(identity.requestId)
            Log.e(TAG, "Unable to enter foreground: ${error.javaClass.simpleName}")
            VpnRuntime.setFailure("Не удалось запустить VPN-службу Android")
            WearStatusSync.publish(this, "error")
            finishRejectedStart(startId)
            return START_NOT_STICKY
        }
        if (physicalMonitor == null) {
            commands.stop()
            VpnApplyRequests.tracker.failed(identity.requestId)
            serviceQueue.execute { AutomaticProbePause.settled(identity.requestId) }
            AppRoutingStore(this).cancelPending(identity.requestId)
            VpnRuntime.setFailure("Не удалось отслеживать физическую сеть. Повторите подключение.")
            finishRejectedStart(startId)
            return START_NOT_STICKY
        }
        val request = Configuration(config, requestedProfileName, AppPreferencesStore(this).vpnEngine(), startId, identity, exits=exits.getOrNull(),commitBinding=binding.getOrNull(),automatic=intent?.getBooleanExtra(VpnUserRequests.EXTRA_AUTOMATIC,false)==true)
        // Publish the new request and cancel old work before the network monitor
        // can claim a newer epoch and schedule its recovery.
        val ticket = commands.connect {
            desiredConfiguration = request
            cancelRecovery()
            cancelTrafficChecks()
        }
        val supersededAutomatic = AutomaticProbePause.requestsFor(serviceIdentity) - identity.requestId
        serviceQueue.execute { supersededAutomatic.forEach(AutomaticProbePause::settled) }
        if (commands.current(ticket)) enqueueConfiguration(request, ticket, recovery = false)
        else publishRecovery(ticket, waiting = true)
        return START_NOT_STICKY
    }

    private fun claudeLockdown(): Boolean = ClaudeWorkStore.isAvailable(this) && isAlwaysOn && isLockdownEnabled

    private fun startClaudeWork(startId: Int): Int {
        val store = ClaudeWorkStore(this)
        fun reject(message: String): Int {
            if (commands.view().wanted) stopTunnel(startId) else finishRejectedStart(startId)
            ClaudeWorkRuntime.publish(ClaudeWorkStatus(ClaudeWorkPhase.UNAVAILABLE, message = message))
            return START_NOT_STICKY
        }
        if (!ClaudeWorkStore.isAvailable(this)) return reject("Откройте NOVA в рабочем профиле Android.")
        if (physicalMonitor == null || runCatching { startForegroundCompat() }.isFailure)
            return reject("Не удалось запустить защищённый VPN.")
        val selected = store.selected() ?: return reject("Выбранный сервер Claude недоступен.")
        val start = commands.connect {
            desiredConfiguration = null
            cancelRecovery()
            cancelTrafficChecks()
        }
        serviceQueue.execute {
            fun matchesStart() = commands.view().let { it.wanted && it.ticket.intent == start.intent } && store.selected() == selected
            if (!matchesStart()) return@execute
            // Stop the previous exit before reading the vault or configuring the next one.
            runCatching { closeClaudeWork() }.onFailure { closeEngine() }
            if (activeEngine != null && appliedConfiguration?.claude == null) closeEngine()
            val profile = runCatching { store.resolve() }.getOrNull()
            val config = profile?.let { runCatching { ClaudeWorkConfig.build(it, packageName) }.getOrNull() }
            if (!matchesStart()) return@execute
            if (profile == null || config == null) {
                reject("Выбранный сервер Claude недоступен или несовместим.")
                return@execute
            }
            val identity = AppliedConfiguration(java.util.UUID.randomUUID().toString(), profile.id, null, null)
            val guard = ClaudeWorkRequest(profile.id, RouteExitBindings.profileHash(profile), profile.displayName)
            val request = Configuration(config, profile.displayName, VpnEngine.SING_BOX, startId, identity, claude = guard)
            val ticket = commands.acceptIntent(start.intent) {
                desiredConfiguration = request
                ClaudeWorkRuntime.publish(ClaudeWorkStatus(ClaudeWorkPhase.WAITING, guard.name, store.history().firstOrNull()))
            } ?: return@execute
            if (commands.current(ticket)) enqueueConfiguration(request, ticket, recovery = false)
            else publishRecovery(ticket, waiting = true)
        }
        return START_NOT_STICKY
    }

    private fun closeClaudeWork() {
        val current = claudeWorkSession ?: return
        claudeWorkSession = null
        current.close()
    }

    private fun attachClaudeWork(request: ClaudeWorkRequest, ticket: ConnectionCoordinator.Ticket) {
        val store = ClaudeWorkStore(this)
        val session = ClaudeWorkSession(request, store, serviceQueue, exitProbeQueue,
            allowed = { commands.current(ticket) && claudeLockdown() && store.selected() == request.profileId },
            onState = { state ->
                if (commands.current(ticket)) {
                    ClaudeWorkRuntime.publish(state)
                    if (state.phase == ClaudeWorkPhase.OPEN) VpnRuntime.setTrafficResult(true)
                    else VpnRuntime.setTrafficChecking()
                    updateNotification(if (state.phase == ClaudeWorkPhase.OPEN) "Claude · защищённое соединение"
                        else "Claude · трафик заблокирован")
                }
            },
            onNativeFailure = { failed ->
                if (claudeWorkSession === failed && commands.current(ticket)) {
                    closeEngine()
                    if (claudeLockdown() && store.selected() == request.profileId) retryAfterFailure(ticket)
                    else stopTunnel(latestStartId)
                }
            })
        claudeWorkSession = session
        session.start()
    }

    private fun enqueueConfiguration(original: Configuration, ticket: ConnectionCoordinator.Ticket, recovery: Boolean) {
        serviceQueue.execute {
            if (!commands.current(ticket)) return@execute
            var request = original
            var config = request.config
            val startId = request.startId
            val previous = appliedConfiguration
            val previousUi = VpnRuntime.state.value
            // Publish startup only after the serial queue accepted this request.
            // A second START may arrive before native start returns its handle;
            // rejecting that queued request must not erase the live tunnel state.
            if (!commands.accept(ticket) {
                if (!recovery) VpnDiagnostics.reset()
                if(request.catalogRetries>0)VpnDiagnostics.record("catalog_refresh_reprepared")
                VpnDiagnostics.setTransportFromConfig(config)
                VpnDiagnostics.setEngine(request.engine == VpnEngine.REALITY_CORE)
                activeProfileName = request.name
                if (recovery) publishRecovery(ticket, waiting = false) else VpnRuntime.setConnecting()
                WearStatusSync.publish(this, "connecting")
            }) return@execute
            var stage = "vpn-permission"
            var nativeReloaded = false
            var nativeMutationStarted = false
            try {
                Log.i(TAG, "VPN engine startup stage=$stage")
                if (VpnService.prepare(this) != null) {
                    VpnDiagnostics.record("vpn_permission_required")
                    error("Не выдано разрешение Android на VPN")
                }
                VpnDiagnostics.record("vpn_permission_granted")
                // Revoke the old selector even if the candidate config fails native validation.
                closeClaudeWork()
                if (request.claude != null && previous?.claude == null && activeEngine != null) closeEngine(keepTun = true)
                val engine = request.engine
                VpnDiagnostics.setEngine(engine == VpnEngine.REALITY_CORE)
                check(activeEngine == null || activeEngine == engine) { "Перед сменой ядра отключите VPN." }
                // Preparation may predate system consent or a network handover.
                if(request.identity.policy!=null) {
                    stage="config-validation"
                    validateCatalog(request)
                    FakeIpNetworkPreflight.validate(config,FakeIpNetworkPreflight.capture(this))
                }
                if (engine == VpnEngine.REALITY_CORE) {
                    stage = "reality-start"
                    startReality(request, ticket) { nativeMutationStarted = true }
                    return@execute
                }
                activeEngine = VpnEngine.SING_BOX
                VpnDiagnostics.record("engine_sing_box")
                stage = "libbox-setup"
                VpnDiagnostics.record("engine_setup")
                Log.i(TAG, "VPN engine startup stage=$stage")
                ensureLibboxSetup()
                stage = "config-validation"
                VpnDiagnostics.record("config_validation")
                Log.i(TAG, "VPN engine startup stage=$stage")
                cancelTrafficChecks()
                var healthPlan = request.identity.policy?.let { MultiExitHealthPlan.prepare(config, requireNotNull(request.exits), it) }
                val probe = if (healthPlan == null && request.claude == null)
                    runCatching { AndroidTrafficProbe.prepare(config) }.getOrNull() else null
                var runtimeConfig = healthPlan?.config ?: probe?.config ?: config
                try {
                    Libbox.checkConfig(runtimeConfig)
                } catch (failure: Exception) {
                    val isolated = isolateRejectedExits(request, ticket) ?: throw failure
                    val rebuiltHealth = MultiExitHealthPlan.prepare(isolated.config, requireNotNull(isolated.exits),
                        requireNotNull(isolated.identity.policy))
                    Libbox.checkConfig(rebuiltHealth.config)
                    var accepted = false
                    if (!commands.accept(ticket) {
                        if (desiredConfiguration === request) {
                            desiredConfiguration = isolated
                            accepted = true
                        }
                    } || !accepted) return@execute
                    request = isolated
                    config = isolated.config
                    healthPlan = rebuiltHealth
                    runtimeConfig = rebuiltHealth.config
                }
                val multi = healthPlan
                trafficProbe = probe;exitHealthPlan=multi
                val uidGuard = if (request.identity.policy != null || com.nova.vpn.android.data.SharedUidExitGuard.hasManagedRules(config))
                    com.nova.vpn.android.data.SharedUidExitGuard.capture(config) else null
                val androidDirect = if (request.identity.policy != null) managedAndroidDirect(uidGuard) else emptySet()
                if (androidDirect.isNotEmpty()) {
                    val runtime = JSONObject(runtimeConfig)
                    val exclusions = runtime.getJSONArray("inbounds").getJSONObject(0).getJSONArray("exclude_package")
                    androidDirect.forEach { exclusions.put(it) }
                    runtimeConfig = runtime.toString()
                }
                if (!commands.current(ticket)) return@execute
                stage = "command-server-create"
                Log.i(TAG, "VPN engine startup stage=$stage")
                val server = commandServer ?: CommandServer(this, this).also { created ->
                    stage = "command-server-start"
                    Log.i(TAG, "VPN engine startup stage=$stage")
                    created.start()
                    commandServer = created
                }
                // Reuse libbox's reload path for profile/routing changes. It replaces
                // the running config without deliberately closing the VPN service first.
                stage = "tunnel-start-or-reload"
                Log.i(TAG, "VPN engine startup stage=$stage")
                validateCatalog(request)
                validateRoutingSnapshot(request)
                if (!commands.current(ticket)) return@execute
                // The old and new native configurations can both ask for an owner during reload.
                val nextUidGuards = listOfNotNull(uidGuard)
                sharedUidGuards = sharedUidGuards + nextUidGuards
                nativeMutationStarted = true
                server.startOrReloadService(runtimeConfig, OverrideOptions())
                nativeReloaded = true
                // Android exposes lockdown state to the active VPN owner only after TUN establish.
                // The Claude selector starts on BLOCK, so this check cannot open traffic early.
                if (request.claude != null) {
                    stage = "claude-lockdown"
                    check(claudeLockdown()) { "Системная блокировка рабочего профиля отключена." }
                }
                VpnDiagnostics.record("engine_started")
                startDebugLogStream()
                if (!commands.accept(ticket) {
                    val preview = commitRouting(request, androidDirect)
                    sharedUidGuards = nextUidGuards
                    commands.succeeded(ticket)
                    appliedConfiguration = request
                    VpnApplyRequests.tracker.applied(request.identity, request.rollbackFor)
                    VpnRuntime.setConnected(request.identity, preview)
                    VpnDiagnostics.record("tunnel_active")
                    WearStatusSync.publish(this, "connected")
                    updateNotification("VPN подключён")
                }) { closeEngine(keepTun = commands.view().wanted); return@execute }
                AutomaticProbePause.settled(request.rollbackFor ?: request.identity.requestId)
                if (multi != null && commands.current(ticket)) checkManagedExits(multi, runtimeConfig, request, ticket)
                if (probe != null && commands.current(ticket)) checkSingleExit(probe, runtimeConfig, ticket)
                if (commands.current(ticket)) request.claude?.let { attachClaudeWork(it, ticket) }
            } catch (error: Throwable) {
                if (!commands.current(ticket)) {
                    if (nativeMutationStarted) closeEngine(keepTun = commands.view().wanted)
                    return@execute
                }
                if (recovery && error is FakeIpNetworkPreflight.SnapshotUnavailable) {
                    // LinkProperties can disappear between listing and inspecting a network.
                    // Retry preflight with the same configuration and retained Android TUN.
                    val retry = commands.failed(ticket) ?: return@execute
                    VpnDiagnostics.record("recovery_network_snapshot_pending")
                    publishRecovery(retry.ticket, waiting = false)
                    scheduleRecovery(retry.ticket, retry.delayMillis)
                    return@execute
                }
                // Keep the owned automatic request and rebuild its exact assignments even
                // if the catalog changed during native reload, before durable commit.
                if (error is CatalogChanged && previous != null &&
                    reprepareCatalogRequest(request, ticket, recovery, nativeReloaded)) return@execute
                VpnDiagnostics.record("startup_failed")
                cancelTrafficChecks(); trafficProbe = null
                Log.e(TAG, "VPN start failed at stage=$stage", error)
                // A failed durable write may already have a recoverable pre-image,
                // or may have failed before preparing one. Use the normal checked
                // recovery before deciding whether the old native config can resume.
                if(com.nova.vpn.android.data.RestoreRecoveryState.problem.value!=null) {
                    runCatching { com.nova.vpn.android.data.FullTransfer.recoverPending(this) }
                }
                if(com.nova.vpn.android.data.RestoreRecoveryState.problem.value!=null) {
                    val failed=commands.terminal(ticket)?:return@execute;closeEngine()
                    commands.acceptTerminal(failed) {
                        VpnApplyRequests.tracker.failed(request.rollbackFor?:request.identity.requestId)
                        AutomaticProbePause.settled(request.rollbackFor?:request.identity.requestId)
                        desiredConfiguration=null;VpnRuntime.setFailure("Не удалось подтвердить сохранение маршрутов. Сначала завершите восстановление настроек.")
                        WearStatusSync.publish(this,"error");removeForeground();stopSelfResult(startId)
                    }
                } else if (request.claude == null && !recovery && !nativeMutationStarted && stage == "config-validation" &&
                    previous != null && retainUntouchedConfiguration(previous, previousUi, request, ticket)) {
                    return@execute
                } else if (request.claude == null && previous != null && previous.claude == null &&
                    previous.config != request.config && previous.engine == request.engine) {
                    closeEngine(keepTun = true)
                    var rollback: ConnectionCoordinator.Ticket? = null
                    commands.accept(ticket) {
                        desiredConfiguration = previous.copy(startId = startId, rollbackFor = request.rollbackFor ?: request.identity.requestId)
                        rollback = commands.connect()
                        VpnDiagnostics.record("configuration_rollback")
                    }
                    rollback?.let { scheduleRecovery(it, 0) }
                } else if (error is InvalidConfiguration || error is StaleRoutingSnapshot || stage in setOf("vpn-permission", "config-validation", "claude-lockdown")) {
                    val failedTicket = commands.terminal(ticket) ?: return@execute
                    closeEngine()
                    commands.acceptTerminal(failedTicket) {
                        AppRoutingStore(this).cancelPending(request.rollbackFor ?: request.identity.requestId)
                        VpnApplyRequests.tracker.failed(request.rollbackFor ?: request.identity.requestId)
                        AutomaticProbePause.settled(request.rollbackFor ?: request.identity.requestId)
                        desiredConfiguration = null
                        VpnRuntime.setFailure("Конфигурация или разрешение VPN не прошли проверку. Откройте диагностику.")
                        if (request.claude != null) ClaudeWorkRuntime.publish(ClaudeWorkStatus(ClaudeWorkPhase.UNAVAILABLE,
                            request.name, message = if (stage == "claude-lockdown")
                                "Включите постоянный VPN NOVA и блокировку без VPN в рабочем профиле."
                            else "Не удалось создать защищённый туннель. Проверьте конфигурацию."))
                        WearStatusSync.publish(this, "error")
                        removeForeground()
                        stopSelfResult(startId)
                    }
                } else {
                    closeEngine(keepTun = true)
                    retryAfterFailure(ticket)
                }
            }
        }
    }

    override fun onRevoke() {
        VpnUserRequests.gate.begin()
        stopTunnel(latestStartId)
        super.onRevoke()
    }

    override fun onDestroy() {
        catalogRefresh?.close();catalogRefresh=null
        automaticServers?.close(); automaticServers = null
        commands.stop()
        val interrupted = desiredConfiguration
        desiredConfiguration = null
        ownedRuntime {
            runCatching { interrupted?.let { AppRoutingStore(this).cancelPending(it.rollbackFor ?: it.identity.requestId) } }
            VpnApplyRequests.tracker.stopped()
        }
        cancelRecovery()
        physicalMonitor?.close(); physicalMonitor = null
        recoveryQueue.shutdownNow()
        runCatching { unregisterReceiver(notificationRefreshReceiver) }
        runCatching { unregisterReceiver(probeVisibilityReceiver) }
        cancelTrafficChecks(); trafficProbe = null
        probeQueue.shutdownNow()
        exitProbeQueue.shutdownNow()
        realityHealthQueue.shutdownNow()
        interfacePublications.clear()
        fun finishDestroy() {
            try {
                closeEngine()
                AutomaticProbePause.serviceClosed(serviceIdentity)
                ownedRuntime {
                    publishClaudeWorkStopped()
                    if (VpnRuntime.state.value.error == null) {
                        VpnRuntime.setDisconnected()
                        WearStatusSync.publish(this, "disconnected")
                    }
                }
            } finally {
                VpnUserRequests.gate.releaseService(serviceIdentity)
            }
        }
        runCatching { serviceQueue.execute(::finishDestroy) }.onFailure { finishDestroy() }
        super.onDestroy()
    }

    private fun stopTunnel(stopAfterStartId: Int = latestStartId) {
        val stopped = commands.stop()
        VpnApplyRequests.tracker.stopped()
        runCatching { desiredConfiguration?.let { AppRoutingStore(this).cancelPending(it.rollbackFor ?: it.identity.requestId) } }
        desiredConfiguration = null
        cancelRecovery()
        cancelTrafficChecks(); trafficProbe = null
        serviceQueue.execute {
            closeEngine()
            AutomaticProbePause.serviceClosed(serviceIdentity)
            appliedConfiguration = null
            val published = commands.acceptStopped(stopped) {
                ownedRuntime {
                    VpnRuntime.setDisconnected()
                    publishClaudeWorkStopped()
                    WearStatusSync.publish(this, "disconnected")
                    removeForeground()
                }
            }
            if (!published && RUNTIME_OWNER.get() == serviceIdentity) {
                val view = commands.view()
                publishRecovery(view.ticket, waiting = !view.ready)
            }
            // A later startService() increments startId. Do not let this stale stop
            // request tear down a tunnel started after the stop was queued.
            if (stopAfterStartId > 0) stopSelfResult(stopAfterStartId)
            else stopSelf()
        }
    }

    private fun publishClaudeWorkStopped() {
        val current = ClaudeWorkRuntime.state.value
        if (current.phase == ClaudeWorkPhase.OFF) return
        if (ClaudeWorkStore(this).selected() == null) ClaudeWorkRuntime.publish(ClaudeWorkStatus())
        else if (current.phase != ClaudeWorkPhase.UNAVAILABLE)
            ClaudeWorkRuntime.publish(current.copy(phase = ClaudeWorkPhase.WAITING, observed = null, confirmation = null))
    }

    private fun cancelTrafficChecks() {
        probeNotifications.removeCallbacks(publishProbeNotification)
        synchronized(probeLock) {
            scheduledProbes.forEach { it.pending?.cancel(false) }
            scheduledProbes = emptyList()
        }
        trafficProbe?.cancel()
        exitHealthPlan?.cancel();exitHealthPlan=null
    }

    private fun closeEngine(keepTun: Boolean = false) {
        runCatching { closeClaudeWork() }
        cancelTrafficChecks()
        trafficProbe = null
        realityHealthTask?.cancel(false)
        realityHealthTask = null
        if (realityHandle != 0L) {
            val handle = realityHandle
            realityHandle = 0L
            runCatching { RealityCoreBridge.stop(handle) }
        }
        activeEngine = null
        runCatching { debugLogClient?.disconnect() }
        debugLogClient = null
        runCatching { commandServer?.closeService() }
        runCatching { commandServer?.close() }
        commandServer = null
        sharedUidGuards = emptyList()
        if (!keepTun) {
            runCatching { tunDescriptor?.close() }
            tunDescriptor = null
            tunPolicyKey = null
        }
    }

    private fun ownedRuntime(action: () -> Unit) = synchronized(RUNTIME_OWNER_LOCK) {
        if (RUNTIME_OWNER.get() == serviceIdentity) action()
    }

    private class InvalidConfiguration : IllegalArgumentException("Неподдерживаемая конфигурация VPN")

    private class ScheduledExitProbe(val primary: Boolean, val check: (ExitProbeHistory) -> Boolean?) {
        val history = ExitProbeHistory()
        var pending: java.util.concurrent.ScheduledFuture<*>? = null
        var generation = 0L
        var running = false
        var completedAt = 0L
    }

    private fun updateProbeVisibility() {
        val interactive = getSystemService(android.os.PowerManager::class.java)?.isInteractive == true
        val foreground = interactive && VpnRuntime.clientVisible
        synchronized(probeLock) {
            if (probeForeground == foreground) return
            probeForeground = foreground
            val now = android.os.SystemClock.elapsedRealtime()
            scheduledProbes.forEachIndexed { index, job ->
                if (job.running || job.history.failures != 0 || job.completedAt == 0L) return@forEachIndexed
                val due = if (foreground) job.completedAt + 5_000 else job.completedAt + probeInterval(job)
                queueExitProbe(job, (due - now).coerceAtLeast(0) + index * 2_000L)
            }
        }
    }

    private fun probeInterval(job: ScheduledExitProbe): Long = exitProbeIntervalMillis(probeForeground, job.primary)

    // Call with probeLock held. Network I/O and command ownership checks run outside it.
    private fun queueExitProbe(job: ScheduledExitProbe, delayMillis: Long) {
        if (exitProbeQueue.isShutdown) return
        job.pending?.cancel(false)
        val generation = ++job.generation
        job.pending = exitProbeQueue.schedule(task@ {
            synchronized(probeLock) {
                if (job !in scheduledProbes || job.generation != generation) return@task
                job.pending = null
                job.running = true
            }
            var outcome: Boolean? = null
            try {
                outcome = job.check(job.history)
            } finally {
                synchronized(probeLock) {
                    job.running = false
                    if (outcome != null && job in scheduledProbes) {
                        job.completedAt = android.os.SystemClock.elapsedRealtime()
                        job.history.complete(outcome)
                        queueExitProbe(job, job.history.nextDelay(probeInterval(job)))
                    }
                }
            }
        }, delayMillis, java.util.concurrent.TimeUnit.MILLISECONDS)
    }

    private fun startProbeBatch(ticket: ConnectionCoordinator.Ticket, jobs: List<ScheduledExitProbe>) {
        commands.accept(ticket) {
            synchronized(probeLock) {
                scheduledProbes.forEach { it.pending?.cancel(false) }
                scheduledProbes = jobs
                jobs.forEachIndexed { index, job -> queueExitProbe(job, index * 2_000L) }
            }
        }
    }

    private fun checkLiveExit(probe: AndroidTrafficProbe, history: ExitProbeHistory,
                              ticket: ConnectionCoordinator.Ticket, primary: Boolean,
                              confirmationConfig: () -> ServerCheckConfig.RecoveryCheck?): Boolean? {
        val online = probe.checkAvailable()
        if (!commands.current(ticket)) return null
        if (primary) checkCoreListener(probe, ticket)
        if (online || primary && probe.listenerRefused ||
            !history.shouldConfirmFailure(android.os.SystemClock.elapsedRealtime())) return online
        val network = selectUnderlay() ?: return false
        val engine = activeEngine ?: return false
        val fresh = runCatching(confirmationConfig).getOrNull() ?: return false
        val target = runBlocking { ServerChecks.confirmActiveExit(applicationContext, fresh, engine, network) }
            ?: return false
        if (!commands.current(ticket)) return null
        // Verify the same destination again, in case the live connection recovered during the isolated check.
        if (probe.check(5_000, target)) return true
        if (!commands.current(ticket)) return null
        serviceQueue.execute {
            val request = appliedConfiguration ?: return@execute
            if (request !== desiredConfiguration) return@execute
            val recovery = commands.recoverStalledExit(ticket, android.os.SystemClock.elapsedRealtime()) ?: return@execute
            cancelTrafficChecks()
            VpnDiagnostics.record("recovery_live_exit_confirmed")
            publishRecovery(recovery, waiting = false)
            enqueueConfiguration(request, recovery, recovery = true)
        }
        return false
    }

    private fun checkSingleExit(probe: AndroidTrafficProbe, runtimeConfig: String, ticket: ConnectionCoordinator.Ticket) {
        // Reality may change the final route to direct for other apps. The probe still uses the selected server.
        val tag = JSONObject(probe.config).getJSONObject("route").getString("final")
        val job = ScheduledExitProbe(primary = true) { history ->
            if (!commands.current(ticket) || trafficProbe !== probe) return@ScheduledExitProbe null
            val success = checkLiveExit(probe, history, ticket, primary = true) {
                ServerCheckConfig.forRecovery(runtimeConfig, tag)
            } ?: return@ScheduledExitProbe null
            commands.accept(ticket) {
                if (trafficProbe === probe && VpnRuntime.state.value.trafficVerified != success) {
                    VpnRuntime.setTrafficResult(success)
                    updateNotification(if (success) "Работает · HTTPS подтверждён" else "Нет ответа на HTTPS-проверку")
                } else if (trafficProbe === probe && !success && !VpnRuntime.state.value.trafficCheckFailed) {
                    VpnRuntime.setTrafficResult(false)
                    updateNotification("Нет ответа на HTTPS-проверку")
                }
            }
            success
        }
        startProbeBatch(ticket, listOf(job))
    }

    private fun checkManagedExits(multi: MultiExitHealthPlan, runtimeConfig: String, request: Configuration,
                                  ticket: ConnectionCoordinator.Ticket) {
        val policy = requireNotNull(request.identity.policy)
        val revision = VpnRuntime.state.value.sessionRevision
        commands.accept(ticket) { VpnRuntime.beginExitChecks(multi.bindings, policy, multi.unsupported) }
        val names = runCatching { com.nova.vpn.android.data.ProfileVault(this).load()
            .filter { it.id in policy.profileIds }.associate { it.id to it.displayName } }.getOrDefault(emptyMap())
        commands.accept(ticket) { VpnRuntime.setExitNames(names); updateNotification(VpnRuntime.state.value.exitCheckSummary()) }
        val primaryId = request.identity.profileId
        val jobs = multi.probes.entries.sortedBy { it.key != primaryId }.map { (id, channel) ->
            ScheduledExitProbe(primary = id == primaryId) { history ->
                if (!commands.current(ticket) || exitHealthPlan !== multi) return@ScheduledExitProbe null
                val entry = multi.bindings.entries.getValue(id)
                val fingerprint = entry.profileSha256
                var checking = false
                var previous: ExitCheckStatus? = null
                commands.accept(ticket) {
                    if (exitHealthPlan === multi) {
                        previous = VpnRuntime.state.value.exitChecks[id]?.status
                        checking = VpnRuntime.setExitChecking(revision, id, fingerprint)
                    }
                }
                if (!checking) return@ScheduledExitProbe null
                val success = checkLiveExit(channel, history, ticket, primary = id == primaryId) {
                    ServerCheckConfig.forRecovery(runtimeConfig, entry.tag, "dns-${entry.tag}".takeUnless { id == primaryId })
                } ?: return@ScheduledExitProbe null
                commands.accept(ticket) {
                    if (exitHealthPlan === multi) {
                        VpnRuntime.setExitResult(revision, id, fingerprint, success, channel.responseMillis)
                        val state = VpnRuntime.state.value
                        if (!success && previous != ExitCheckStatus.FAILED) {
                            probeNotifications.removeCallbacks(publishProbeNotification)
                            updateNotification(state.exitCheckSummary())
                        } else {
                            probeNotifications.removeCallbacks(publishProbeNotification)
                            probeNotifications.postDelayed(publishProbeNotification, 350)
                        }
                    }
                }
                success
            }
        }
        startProbeBatch(ticket, jobs)
    }

    @Suppress("DEPRECATION")
    private fun managedAndroidDirect(guard: SharedUidExitGuard?): Set<String> {
        val candidates = guard?.androidDirectCandidates.orEmpty()
        if (candidates.isEmpty() || Build.VERSION.SDK_INT < 29 || isLockdownEnabled) return emptySet()
        return candidates.filterTo(sortedSetOf()) { name ->
            try {
                // Android excludes UIDs. A shared UID must stay subject to the
                // core's live group validation, even if it has only one member now.
                val info = packageManager.getPackageInfo(name, 0)
                val uid = info.applicationInfo?.uid
                info.sharedUserId == null && uid != null &&
                    packageManager.getPackagesForUid(uid)?.singleOrNull() == name
            } catch (_: PackageManager.NameNotFoundException) {
                false
            }
        }
    }

    private fun startReality(
        request: Configuration,
        ticket: ConnectionCoordinator.Ticket,
        onNativeMutation: () -> Unit
    ) {
        val config = request.config
        runCatching { RealityCoreBridge.requireAvailable() }.getOrElse { throw InvalidConfiguration() }
        // Conversion and native validation happen BEFORE closing an existing tunnel.
        val multi = request.identity.policy?.let { policy ->
            runCatching { MultiExitHealthPlan.prepare(config, requireNotNull(request.exits), policy, separateListeners = true) }
                .getOrElse { throw InvalidConfiguration() }
        }
        val probe = if (multi == null) {
            runCatching { AndroidTrafficProbe.prepare(config) }.getOrElse { throw InvalidConfiguration() }
        } else null
        val managedDual = request.identity.policy != null
        val dualUidGuard = if (com.nova.vpn.android.data.SharedUidExitGuard.hasManagedRules(config)) runCatching {
            com.nova.vpn.android.data.SharedUidExitGuard.capture(config)
        }.getOrElse { throw InvalidConfiguration() } else null
        val packageUid: ((String) -> Int)? = if (Build.VERSION.SDK_INT >= 29) { name ->
            val uid = runCatching { packageManager.getApplicationInfo(name, 0).uid }.getOrNull()
            require(uid != null && uid >= 0) { "Приложение недоступно. Обновите список приложений маршрутизации." }
            val packages = packageManager.getPackagesForUid(uid).orEmpty().toList()
            require(name in packages && (if (dualUidGuard == null) {
                packageManager.getPackageInfo(name, 0).sharedUserId == null && packages == listOf(name)
            } else !dualUidGuard.conflicts(packages))) {
                "Приложения с общим UID должны использовать одинаковый маршрут."
            }
            uid
        } else null
        val prepared = runCatching {
            RealityConfigFactory.prepare(multi?.config ?: probe?.config ?: config, packageName, packageUid, managedDual,
                sharedUidGuard = dualUidGuard != null)
        }
            .getOrElse { throw InvalidConfiguration() }
        val runtimeConfig = prepared.config
        if (!runCatching { RealityCoreBridge.validate(runtimeConfig, filesDir.absolutePath) }.getOrDefault(false)) throw InvalidConfiguration()
        if (!commands.current(ticket)) return
        val androidDirect = if (managedDual) managedAndroidDirect(dualUidGuard) else emptySet()
        val exclusions = prepared.excludedPackages + androidDirect
        val policyKey = TunReusePolicy.reality(prepared.includedPackages, exclusions) { name ->
            runCatching { packageManager.getApplicationInfo(name, 0).uid }.getOrElse { throw InvalidConfiguration() }
        }
        validateRoutingSnapshot(request)
        if (!commands.current(ticket)) return
        val retainedTun = tunDescriptor.takeIf { tunPolicyKey == policyKey }
        onNativeMutation()
        closeEngine(keepTun = true)
        if (!commands.current(ticket)) return
        activeEngine = VpnEngine.REALITY_CORE
        VpnDiagnostics.record("engine_reality_core")
        VpnDiagnostics.record("reality_revision_5feb936_nova_recovery1")
        registerRealityNetworkMonitor()
        val builder = Builder().setSession("NOVA VPN · Reality Core").setMtu(1500)
            .addAddress("172.19.0.1", 30).addRoute("0.0.0.0", 0).addDnsServer("172.19.0.2")
        // Capture IPv6 even when AAAA is disabled: it must not bypass the VPN.
        builder.addAddress("fdfe:dcba:9876::1", 126).addRoute("::", 0)
        if (Build.VERSION.SDK_INT >= 29) builder.setMetered(false)
        prepared.includedPackages.forEach { builder.addAllowedApplication(it) }
        exclusions.forEach { builder.addDisallowedApplication(it) }
        val descriptor = retainedTun ?: (builder.establish() ?: error("Android не создал TUN-интерфейс")).also {
            val previous = tunDescriptor
            tunDescriptor = it
            tunPolicyKey = policyKey
            previous?.close()
        }
        // Native consumes a duplicate. The service retains the Android TUN during recovery.
        val fd = ParcelFileDescriptor.dup(descriptor.fileDescriptor).use { it.detachFd() }
        realityHandle = RealityCoreBridge.start(runtimeConfig, filesDir.absolutePath, fd,
            object : RealityCoreBridge.Callbacks {
                override fun protectSocket(fd: Int): Boolean = runCatching {
                    autoDetectInterfaceControl(fd)
                    true
                }.onFailure { VpnDiagnostics.record("reality_protect_failed") }.getOrDefault(false)
                override fun coreWarning(message: String) { VpnDiagnostics.coreMessage(message) }
                override fun connectionOwner(protocol: Int, source: String, destination: String): Long {
                    if (Build.VERSION.SDK_INT < 29) return -1L
                    val uid = ConnectionOwnerLookup.resolve(protocol, source, destination) { type, local, remote ->
                        connectivity.getConnectionOwnerUid(type, local, remote)
                    }
                    if (dualUidGuard == null || uid < 0) return uid
                    val packages = packageManager.getPackagesForUid(uid.toInt()).orEmpty().toList()
                    if (packages.isEmpty()) return -1L
                    return if (dualUidGuard.conflicts(packages)) RealityConfigFactory.CONFLICT_UID else uid
                }
            })
        check(realityHandle != 0L) { "Не удалось запустить Reality Core. Выберите sing-box или отправьте диагностический отчёт." }
        trafficProbe = probe
        exitHealthPlan = multi
        VpnDiagnostics.record("engine_started")
        if (!commands.accept(ticket) {
            val preview = commitRouting(request, androidDirect)
            commands.succeeded(ticket)
            appliedConfiguration = request
            VpnApplyRequests.tracker.applied(request.identity, request.rollbackFor)
            VpnRuntime.setConnected(request.identity, preview)
            VpnDiagnostics.record("tunnel_active")
            WearStatusSync.publish(this, "connected")
            updateNotification("VPN подключён · Reality Core")
        }) { closeEngine(keepTun = commands.view().wanted); return }
        AutomaticProbePause.settled(request.rollbackFor ?: request.identity.requestId)
        if (multi != null && commands.current(ticket)) checkManagedExits(multi, runtimeConfig, request, ticket)
        if (probe != null && commands.current(ticket)) checkSingleExit(probe, runtimeConfig, ticket)
        // Only reads the native terminal-error channel; no periodic network probes.
        realityHealthTask = realityHealthQueue.scheduleWithFixedDelay({
            runCatching { serviceQueue.execute {
                if (commands.current(ticket) && realityHandle != 0L && !RealityCoreBridge.isAlive(realityHandle)) {
                    cancelTrafficChecks(); trafficProbe = null
                    closeEngine(keepTun = true)
                    VpnDiagnostics.record("reality_terminal_failure")
                    retryAfterFailure(ticket)
                }
            } }
        }, 5, 5, java.util.concurrent.TimeUnit.SECONDS)
    }

    private fun onPhysicalNetwork(snapshot: PhysicalNetworkSnapshot) {
        physicalNetwork = snapshot
        val ticket = commands.networkChanged(snapshot.signature, snapshot.network != null) ?: return
        VpnDiagnostics.networkChanged()
        commands.accept(ticket, requireNetwork = false) {
            VpnRuntime.invalidateNetwork()
            cancelRecovery()
        }
        // Invalidate immediately; no native calls or synchronous Binder work on CM's callback.
        runCatching { serviceQueue.execute {
            if (physicalNetwork?.signature == snapshot.signature) {
                if (claudeWorkSession != null) {
                    runCatching { closeClaudeWork() }.onFailure { closeEngine(keepTun = true) }
                    ClaudeWorkRuntime.publish(ClaudeWorkRuntime.state.value.copy(
                        phase = ClaudeWorkPhase.WAITING, observed = null, confirmation = null))
                }
                runCatching { setUnderlyingNetworks(snapshot.network?.let { arrayOf(it) }) }
                interfacePublications.keys.forEach { publishDefaultInterface(it, snapshot.network) }
            }
        } }
        if (commands.view().wanted) runCatching { recoveryQueue.execute {
            commands.accept(ticket, requireNetwork = false) {
                cancelTrafficChecks()
                VpnDiagnostics.record(if (snapshot.network == null) "recovery_wait_network" else "recovery_network_changed")
                publishRecovery(ticket, waiting = snapshot.network == null)
                if (snapshot.network != null) scheduleRecovery(ticket, 350)
            }
        } }
    }

    private fun cancelRecovery() = synchronized(recoveryLock) {
        recoveryTask?.cancel(false)
        recoveryTask = null
    }

    private fun scheduleRecovery(ticket: ConnectionCoordinator.Ticket, delayMillis: Long) = commands.accept(ticket) {
        // Validate before touching the current timer. Always take the coordinator
        // before recoveryLock, including calls from accepted network callbacks.
        synchronized(recoveryLock) {
            if (desiredConfiguration == null || recoveryQueue.isShutdown) return@synchronized
            recoveryTask?.cancel(false)
            recoveryTask = recoveryQueue.schedule({
                val request = desiredConfiguration
                if (request != null && commands.current(ticket)) enqueueConfiguration(request, ticket, recovery = true)
            }, delayMillis, java.util.concurrent.TimeUnit.MILLISECONDS)
        }
    }

    private fun publishRecovery(ticket: ConnectionCoordinator.Ticket, waiting: Boolean) {
        commands.accept(ticket, requireNetwork = false) {
            VpnRuntime.setRecovery(waiting, commands.view().failures, tunDescriptor != null)
            updateNotification(VpnRuntime.state.value.recoveryText() ?: "Восстановление соединения")
        }
    }

    private fun checkCoreListener(probe: AndroidTrafficProbe, ticket: ConnectionCoordinator.Ticket) {
        if (!commands.recoverMissingListener(ticket, probe.listenerRefused, android.os.SystemClock.elapsedRealtime())) return
        serviceQueue.execute {
            if (commands.current(ticket)) {
                closeEngine(keepTun = true)
                VpnDiagnostics.record("recovery_listener_unavailable")
                retryAfterFailure(ticket)
            }
        }
    }

    private fun retryAfterFailure(ticket: ConnectionCoordinator.Ticket) {
        // Keep traffic contained until establish() replaces the descriptor.
        // A failed core or TUN must not reuse the same descriptor on its retry.
        tunPolicyKey = null
        val retry = commands.failed(ticket) ?: return
        VpnDiagnostics.record("recovery_retry_${retry.number}")
        publishRecovery(retry.ticket, waiting = false)
        scheduleRecovery(retry.ticket, retry.delayMillis)
    }

    private fun registerRealityNetworkMonitor() {
        val network = selectUnderlay()
        runCatching { setUnderlyingNetworks(network?.let { arrayOf(it) }) }
    }
    /** Read core warnings for safe UI notices; detailed logs/connection events are debug-only. */
    private fun startDebugLogStream() {
        if (BuildConfig.SKIP_CORE_LOG_STREAM_FOR_USB_TEST) return
        if (debugLogClient != null) return
        val options = CommandClientOptions().apply {
            addCommand(Libbox.CommandLog)
            if (BuildConfig.DEBUG) addCommand(Libbox.CommandConnections)
        }
        val client = CommandClient(object : CommandClientHandler {
            override fun clearLogs() = Unit
            override fun connected() {
                Log.d(TAG, "sing-box log stream connected")
            }
            override fun disconnected(message: String?) {
                Log.d(TAG, "sing-box log stream disconnected: ${message.orEmpty()}")
            }
            override fun setDefaultLogLevel(level: Int) {
                Log.d(TAG, "sing-box log level=$level")
            }
            override fun initializeClashMode(modeList: StringIterator?, currentMode: String?) = Unit
            override fun updateClashMode(newMode: String?) = Unit
            override fun writeConnectionEvents(events: io.nekohasekai.libbox.ConnectionEvents?) {
                if (events == null) return
                val iterator = events.iterator()
                while (iterator.hasNext()) {
                    val connection = iterator.next().connection ?: continue
                    Log.d(TAG, "sing-box flow protocol=${connection.protocol}, " +
                        "network=${connection.network}, destination=${connection.displayDestination()}, " +
                        "outbound=${connection.outboundType}[${connection.outbound}]")
                }
            }
            override fun writeGroups(groups: io.nekohasekai.libbox.OutboundGroupIterator?) = Unit
            override fun writeDNSQuery(query: io.nekohasekai.libbox.DnsQuery?) = Unit
            override fun writeOutbounds(outbounds: io.nekohasekai.libbox.OutboundGroupItemIterator?) = Unit
            override fun writeLogs(messageList: LogIterator?) {
                if (messageList == null) return
                while (messageList.hasNext()) {
                    val entry = messageList.next()
                    val rawMessage = entry.message.orEmpty()
                    if (entry.level <= 3) VpnDiagnostics.coreMessage(rawMessage)
                    VpnTransportHealth.warningFor(rawMessage)?.let { warning ->
                        VpnRuntime.setTransportWarning(warning)
                        // Keep the per-request diagnostic; do not mark the whole VPN or watch as failed.
                    }
                    if (!BuildConfig.DEBUG) continue
                    val message = redactDiagnosticSecrets(rawMessage)
                    when (entry.level) {
                        1, 2 -> Log.e(TAG, "sing-box: $message")
                        3 -> Log.w(TAG, "sing-box: $message")
                        else -> Log.d(TAG, "sing-box: $message")
                    }
                }
            }
            override fun writeStatus(message: StatusMessage?) = Unit
        }, options)
        debugLogClient = client
        runCatching { client.connect() }
            .onFailure { Log.w(TAG, "Unable to attach sing-box log stream", it) }
    }

    private fun redactDiagnosticSecrets(message: String): String = message
        .replace(Regex("(?i)[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"), "[redacted]")
        .replace(Regex("(?i)vless://\\S+"), "vless://[redacted]")

    private fun ensureLibboxSetup() {
        synchronized(LIBBOX_LOCK) {
            if (libboxReady) return
            val working = getExternalFilesDir(null) ?: filesDir
            val options = io.nekohasekai.libbox.SetupOptions().apply {
                basePath = filesDir.absolutePath
                workingPath = working.absolutePath
                tempPath = cacheDir.absolutePath
                fixAndroidStack = true
                appVersion = BuildConfig.VERSION_CODE.toString()
                appMarketingVersion = BuildConfig.VERSION_NAME
                logMaxLines = 1500
            }
            Libbox.setup(options)
            libboxReady = true
        }
    }

    private class CatalogChanged(cause:IllegalArgumentException):IllegalArgumentException("Каталог серверов изменился",cause)
    private fun validateCatalog(request: Configuration) {
        if(request.exits==null)return
        val profiles=com.nova.vpn.android.data.ProfileVault(this).load()
        try {request.exits?.validateCatalog(profiles,requireNotNull(request.identity.policy).profileIds)}
        catch(error:IllegalArgumentException) {throw CatalogChanged(error)}
    }

    private fun reprepareCatalogRequest(request: Configuration, ticket: ConnectionCoordinator.Ticket,
        recovery: Boolean, nativeReloaded: Boolean): Boolean {
        if(!request.automatic || request.rollbackFor!=null || request.catalogRetries>=3 || !commands.current(ticket))return false
        var next:Configuration?=null
        try {
            VpnUserRequests.gate.accept(request.identity.requestId) {
                if(!commands.current(ticket) || !AutomaticProbePause.belongsTo(request.identity.requestId,serviceIdentity))return@accept
                synchronized(com.nova.vpn.android.data.ProfileVault.lock) {
                    val pending=AppRoutingStore(this).loadPresets().pending?:return@synchronized
                    if(pending.requestId!=request.identity.requestId || pending.presetId!=request.identity.routingPresetId ||
                        request.commitBinding?.matches(pending.settings,request.identity.profileId)!=true ||
                        RoutePolicyIdentity.capture(pending.settings)!=request.identity.policy ||
                        AppPreferencesStore(this).vpnEngine()!=request.engine)return@synchronized
                    val profiles=com.nova.vpn.android.data.ProfileVault(this).load()
                    val anchor=PreparedVpnConfiguration.selectedPrimary(profiles,pending.settings,request.identity.profileId)?:return@synchronized
                    val fresh=PreparedVpnConfiguration.prepare(this,anchor,pending.settings,pending.presetId,quarantineUnsupported=true)
                    check(fresh.profileId==request.identity.profileId && fresh.policy==request.identity.policy)
                    next=request.copy(config=fresh.config,name=fresh.name,exits=fresh.exits,commitBinding=fresh.commitBinding,catalogRetries=request.catalogRetries+1)
                    desiredConfiguration=next
                }
            }
        } catch(_:Exception) {return false}
        val refreshed=next?:return false
        // A candidate rejected at commit may already be routing traffic. Close it
        // before the next queued attempt, keeping the TUN to contain traffic.
        if (nativeReloaded) closeEngine(keepTun = true)
        VpnDiagnostics.record("catalog_refresh_reprepared")
        enqueueConfiguration(refreshed,ticket,recovery)
        return true
    }

    private fun retainUntouchedConfiguration(previous: Configuration, previousUi: VpnUiState,
        rejected: Configuration, ticket: ConnectionCoordinator.Ticket): Boolean {
        if (previous.identity.policy == null || previous.exits == null || previous.commitBinding == null ||
            previous.engine != VpnEngine.SING_BOX || rejected.engine != previous.engine || rejected.rollbackFor != null ||
            !previousUi.connected || previousUi.appliedConfiguration != previous.identity ||
            previousUi.recoveryStatus != null || previousUi.trafficChecking) return false
        var retained = false
        commands.accept(ticket) {
            if (desiredConfiguration !== rejected || appliedConfiguration !== previous || activeEngine != previous.engine ||
                commandServer == null || tunDescriptor == null || RUNTIME_OWNER.get() != serviceIdentity) return@accept
            synchronized(com.nova.vpn.android.data.ProfileVault.lock) {
                try {
                    validateCatalog(previous)
                    val store = AppRoutingStore(this)
                    RouteCommitBinding.requireCurrent(store.loadPresets(), previous.identity, previous.commitBinding, allowStaged = false)
                    store.cancelPending(rejected.identity.requestId)
                } catch (_: Exception) {
                    return@synchronized
                }
                if (!VpnApplyRequests.tracker.applied(previous.identity, rollbackFor = rejected.identity.requestId)) return@synchronized
                val active = previous.copy(startId = rejected.startId, rollbackFor = null)
                desiredConfiguration = active
                appliedConfiguration = active
                activeProfileName = active.name
                commands.succeeded(ticket)
                VpnRuntime.restoreUntouchedConnection(previousUi)
                VpnDiagnostics.record("configuration_rollback")
                AutomaticProbePause.settled(rejected.identity.requestId)
                WearStatusSync.publish(this, "connected")
                updateNotification(previousUi.exitCheckSummary())
                retained = true
            }
        }
        return retained
    }

    private fun isolateRejectedExits(request: Configuration, ticket: ConnectionCoordinator.Ticket): Configuration? {
        val bindings = request.exits ?: return null
        if (request.rollbackFor != null || request.commitBinding == null) return null
        val document = AppRoutingStore(this).loadPresets()
        val pending = document.pending
        // Saved settings and automatic catalog updates can degrade per exit.
        // Explicit editor changes still need the complete candidate to pass.
        if (pending != null && (!request.automatic || pending.requestId != request.identity.requestId)) return null
        RouteCommitBinding.requireCurrent(document, request.identity, request.commitBinding, allowStaged = request.automatic)
        val settings = pending?.settings ?: document.active.settings
        val isolated = NativeExitIsolation.rebuild(request.config, bindings, settings, packageName,
            current = { commands.current(ticket) && desiredConfiguration === request },
            accepts = { candidate ->
                try {
                    Libbox.checkConfig(candidate)
                    true
                } catch (_: Exception) {
                    false
                }
            }) ?: return null
        return request.copy(config = isolated.config, exits = isolated.bindings,
            commitBinding = request.commitBinding.copy(configSha256 = RouteExitBindings.hash(isolated.config)))
    }

    private fun validateRoutingSnapshot(request: Configuration) {
        if (request.identity.policy == null && request.commitBinding == null) return
        RouteCommitBinding.requireCurrent(AppRoutingStore(this).loadPresets(), request.identity,
            request.commitBinding, allowStaged = request.rollbackFor == null)
    }

    // The writer uses this same lock: a provider update cannot land between the
    // final catalog check and the durable routing/selection transaction.
    private fun commitRouting(request: Configuration, androidDirect: Set<String>) = synchronized(com.nova.vpn.android.data.ProfileVault.lock) {
        validateCatalog(request)
        val store = AppRoutingStore(this)
        if (request.rollbackFor != null) {
            validateRoutingSnapshot(request)
            store.cancelPending(request.rollbackFor)
        } else request.identity.routingPresetId?.let { presetId ->
            val committed=store.commitPending(request.identity.requestId,presetId,request.identity.policy,request.identity.profileId,request.commitBinding)
            if (!committed) RouteCommitBinding.requireCurrent(store.loadPresets(), request.identity, request.commitBinding, allowStaged = false)
        }
        val policy = request.identity.policy
        val exits = request.exits
        if (policy == null || exits == null) null else runCatching {
            val active = store.loadPresets().active
            if (active.id != request.identity.routingPresetId) null
            else ActiveRoutePreview.capture(active.settings, policy, exits, request.config, androidDirect)
        }.getOrNull()
    }

    private fun startForegroundCompat() {
        val notification = VpnNotifications.build(this, activeProfileName, "Подключение…")
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(VpnNotifications.ID, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED)
        } else {
            startForeground(VpnNotifications.ID, notification)
        }
        foregroundStarted = true
    }

    /** An ignored foreground START still owes Android its foreground acknowledgement. */
    private fun finishRejectedStart(startId: Int) {
        if (commands.view().wanted) return
        if (!foregroundStarted) {
            VpnNotifications.prepare(this)
            val notification = VpnNotifications.build(this, "NOVA VPN", "Запрос подключения завершён")
            if (Build.VERSION.SDK_INT >= 34) startForeground(VpnNotifications.ID, notification,
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE)
            else startForeground(VpnNotifications.ID, notification)
            foregroundStarted = true
        }
        removeForeground()
        stopSelfResult(startId)
    }

    private fun removeForeground() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        foregroundStarted = false
    }

    private fun updateNotification(status: String) {
        runCatching { VpnNotifications.update(this, activeProfileName, status) }
            .onFailure { Log.w(TAG, "Unable to update VPN notification", it) }
    }

    // libbox PlatformInterface
    override fun localDNSTransport(): io.nekohasekai.libbox.LocalDNSTransport = AndroidLocalDnsTransport { selectUnderlay() }
    override fun usePlatformAutoDetectInterfaceControl() = true
    override fun autoDetectInterfaceControl(fd: Int) {
        check(protect(fd)) { "Не удалось исключить сокет ядра из VPN-туннеля" }
        selectUnderlay()?.let { network ->
            ParcelFileDescriptor.fromFd(fd).use { network.bindSocket(it.fileDescriptor) }
        }
    }
    override fun useProcFS() = Build.VERSION.SDK_INT < 29

    override fun openTun(options: TunOptions): Int {
        check(VpnService.prepare(this) == null) { "Android VPN permission is missing" }
        val mtu = normalizeAndroidTunMtu(options.mtu)
        val policy = mutableListOf("mtu:$mtu")
        val builder = Builder().setSession("NOVA VPN").setMtu(mtu)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) builder.setMetered(false)

        val has4Address = addAddresses(builder, options.inet4Address, policy)
        val has6Address = addAddresses(builder, options.inet6Address, policy)

        if (options.autoRoute) {
            val dns = options.dnsServerAddress
            if (options.dnsMode.value != Libbox.DNSModeDisabled) {
                while (dns.hasNext()) {
                    val address = dns.next()
                    builder.addDnsServer(address)
                    policy += "dns:${policy.count { it.startsWith("dns:") }}:$address"
                }
            }
            val has4: Boolean
            val has6: Boolean
            if (Build.VERSION.SDK_INT >= 33) {
                has4 = addRoutes(builder, options.inet4RouteAddress, policy)
                has6 = addRoutes(builder, options.inet6RouteAddress, policy)
                addExcludedRoutes(builder, options.inet4RouteExcludeAddress, policy)
                addExcludedRoutes(builder, options.inet6RouteExcludeAddress, policy)
            } else {
                has4 = addRoutes(builder, options.inet4RouteRange, policy)
                has6 = addRoutes(builder, options.inet6RouteRange, policy)
            }
            if (!has4 && has4Address) { builder.addRoute("0.0.0.0", 0); policy += "route:0.0.0.0/0" }
            if (!has6 && has6Address) { builder.addRoute("::", 0); policy += "route:::/0" }
        }

        addApplications(builder, options.includePackage, allow = true, policy = policy)
        addApplications(builder, options.excludePackage, allow = false, policy = policy)

        val key = TunReusePolicy.singBox(policy)
        if (tunDescriptor != null && key == tunPolicyKey) return tunDescriptor!!.fd
        val previous = tunDescriptor
        tunDescriptor = builder.establish() ?: error("Android не создал TUN-интерфейс")
        tunPolicyKey = key
        previous?.close()
        return tunDescriptor!!.fd
    }

    private fun addAddresses(builder: Builder, iterator: RoutePrefixIterator, policy: MutableList<String>): Boolean {
        var added = false
        while (iterator.hasNext()) {
            val prefix = iterator.next()
            builder.addAddress(prefix.address(), prefix.prefix())
            policy += "address:${policy.count { it.startsWith("address:") }}:${prefix.address()}/${prefix.prefix()}"
            added = true
        }
        return added
    }

    private fun addRoutes(builder: Builder, iterator: RoutePrefixIterator, policy: MutableList<String>): Boolean {
        var added = false
        while (iterator.hasNext()) {
            val prefix = iterator.next()
            builder.addRoute(prefix.address(), prefix.prefix())
            policy += "route:${prefix.address()}/${prefix.prefix()}"
            added = true
        }
        return added
    }

    @TargetApi(Build.VERSION_CODES.TIRAMISU)
    private fun addExcludedRoutes(builder: Builder, iterator: RoutePrefixIterator, policy: MutableList<String>) {
        while (iterator.hasNext()) {
            val prefix = iterator.next()
            builder.excludeRoute(android.net.IpPrefix(InetAddress.getByName(prefix.address()), prefix.prefix()))
            policy += "exclude_route:${prefix.address()}/${prefix.prefix()}"
        }
    }

    private fun addApplications(builder: Builder, iterator: StringIterator, allow: Boolean, policy: MutableList<String>) {
        var requested = false
        var added = false
        while (iterator.hasNext()) {
            requested = true
            val packageName = iterator.next()
            try {
                if (allow) builder.addAllowedApplication(packageName) else builder.addDisallowedApplication(packageName)
                policy += "${if (allow) "include" else "exclude"}:$packageName:${packageManager.getApplicationInfo(packageName, 0).uid}"
                added = true
            } catch (error: PackageManager.NameNotFoundException) {
                Log.w(TAG, "Ignoring unavailable routed package: $packageName", error)
            }
        }
        // An empty Builder allow-list means ALL apps. If the selected apps were
        // uninstalled, refuse to capture every other application instead.
        check(!allow || !requested || added) {
            "Выбранные для VPN приложения недоступны. Обновите список приложений."
        }
    }

    override fun findConnectionOwner(
        ipProtocol: Int, sourceAddress: String?, sourcePort: Int,
        destinationAddress: String?, destinationPort: Int
    ): ConnectionOwner = ConnectionOwner().apply {
        // libbox's platform wrapper assumes a non-null owner; returning null can
        // panic in its packet-routing goroutine when Android cannot resolve a UID.
        userId = -1
        userName = ""
        processPath = ""
        setAndroidPackageNames(StringArrayIterator(emptyList()))
        if (Build.VERSION.SDK_INT >= 29 && sourceAddress != null && destinationAddress != null
            && (ipProtocol == OsConstants.IPPROTO_TCP || ipProtocol == OsConstants.IPPROTO_UDP)) {
            // Failure remains a non-null unknown owner; successful lookups enable app rules.
            runCatching {
                val uid = connectivity.getConnectionOwnerUid(ipProtocol,
                    InetSocketAddress(sourceAddress, sourcePort),
                    InetSocketAddress(destinationAddress, destinationPort))
                if (uid >= 0) {
                    val packages = packageManager.getPackagesForUid(uid).orEmpty().toList()
                    val routedPackages = if (sharedUidGuards.any { it.conflicts(packages) })
                        listOf(com.nova.vpn.android.data.SharedUidExitGuard.CONFLICT_PACKAGE) else packages
                    userId = uid
                    userName = routedPackages.firstOrNull().orEmpty()
                    setAndroidPackageNames(StringArrayIterator(routedPackages))
                }
            }
        }
        if((userId<0 || userName.isBlank()) && sourceAddress!=null && destinationAddress!=null)runCatching {
            UnknownOwnerObservations.audit.record(serviceIdentity,ipProtocol,sourceAddress,sourcePort,destinationAddress,destinationPort,
                if(userId<0)UnknownOwnerAudit.Reason.UID_UNAVAILABLE else UnknownOwnerAudit.Reason.PACKAGES_UNAVAILABLE)
        }
    }

    override fun startDefaultInterfaceMonitor(listener: InterfaceUpdateListener) {
        interfacePublications[listener] = InterfacePublicationGate()
        publishDefaultInterface(listener, selectUnderlay())
    }

    private fun selectUnderlay(): Network? = physicalNetwork?.network
    private fun publishDefaultInterface(listener: InterfaceUpdateListener, network: Network?) {
        val name = network?.let { connectivity.getLinkProperties(it)?.interfaceName }.orEmpty()
        val index = runCatching { JNetworkInterface.getByName(name)?.index ?: 0 }.getOrDefault(0)
        interfacePublications[listener]?.publish(network?.networkHandle, name, index) {
            val caps = network?.let { connectivity.getNetworkCapabilities(it) }
            VpnDiagnostics.record(when {
                network == null -> "underlay_none"
                caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true -> "underlay_wifi"
                caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true -> "underlay_cellular"
                else -> "underlay_other"
            })
            if (name.isBlank() || index <= 0) VpnDiagnostics.record("underlay_interface_not_ready")
            runCatching { setUnderlyingNetworks(network?.let { arrayOf(it) }) }
            if (name.isNotBlank() && index > 0) listener.updateDefaultInterface(name, index, false, false)
            else listener.updateDefaultInterface("", 0, false, false)
        }
    }

    override fun closeDefaultInterfaceMonitor(listener: InterfaceUpdateListener) {
        interfacePublications.remove(listener)
    }
    override fun getInterfaces(): NetworkInterfaceIterator {
        val physical = connectivity.allNetworks.mapNotNull { network ->
            val capabilities = connectivity.getNetworkCapabilities(network) ?: return@mapNotNull null
            if (!capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) return@mapNotNull null
            val links = connectivity.getLinkProperties(network) ?: return@mapNotNull null
            links.interfaceName?.let { it to (links to capabilities) }
        }.toMap()
        val interfaces = runCatching {
            Collections.list(JNetworkInterface.getNetworkInterfaces())
                .filter { it.isUp && !it.isLoopback && physical.containsKey(it.name) }
                .mapNotNull { networkInterface ->
                    val (links, capabilities) = physical.getValue(networkInterface.name)
                    // libbox parses these as netip.Prefix values. Android's hostAddress
                    // omits the prefix and may append an IPv6 scope (e.g. %wlan0),
                    // which makes libbox panic while starting its interface monitor.
                    val addresses = networkInterface.interfaceAddresses.mapNotNull { interfaceAddress ->
                        val address = interfaceAddress.address.hostAddress?.substringBefore('%')
                            ?: return@mapNotNull null
                        val prefixLength = interfaceAddress.networkPrefixLength.toInt()
                        val maxPrefixLength = if (interfaceAddress.address.address.size == 4) 32 else 128
                        if (prefixLength !in 0..maxPrefixLength) null else "$address/$prefixLength"
                    }
                    BoxNetworkInterface().apply {
                        index = networkInterface.index
                        mtu = 1500
                        name = networkInterface.name
                        this.addresses = StringArrayIterator(addresses)
                        flags = OsConstants.IFF_UP or OsConstants.IFF_RUNNING
                        type = when {
                            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> Libbox.InterfaceTypeWIFI
                            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> Libbox.InterfaceTypeCellular
                            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> Libbox.InterfaceTypeEthernet
                            else -> Libbox.InterfaceTypeOther
                        }
                        dnsServer = StringArrayIterator(links.dnsServers.mapNotNull { it.hostAddress })
                        gateway = StringArrayIterator(links.routes.filter { it.isDefaultRoute }.mapNotNull { it.gateway?.hostAddress })
                        metered = !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
                    }
                }
        }.getOrDefault(emptyList())
        return BoxNetworkInterfaceIterator(interfaces)
    }

    override fun underNetworkExtension() = false
    override fun includeAllNetworks() = false
    override fun readWIFIState(): WIFIState? = null
    override fun clearDNSCache() = Unit
    override fun sendNotification(notification: BoxNotification) = Unit
    override fun cancelNotification(identifier: String, typeID: Int) = Unit
    override fun startNeighborMonitor(listener: NeighborUpdateListener) =
        throw UnsupportedOperationException("Android neighbor monitor is not enabled")
    override fun closeNeighborMonitor(listener: NeighborUpdateListener) = Unit
    override fun registerMyInterface(name: String) = Unit
    override fun usePlatformShell() = false
    override fun checkPlatformShell() = Unit
    override fun openShellSession(
        user: PlatformUser, command: String, environ: StringIterator, term: String, rows: Int, cols: Int
    ): ShellSession = throw UnsupportedOperationException("Android shell callbacks are not supported")
    override fun lookupUser(username: String): PlatformUser =
        throw UnsupportedOperationException("Android user lookup is not supported")
    override fun lookupSFTPServer(): String = ""
    override fun readSystemSSHHostKey(): String = ""
    override fun tailscaleHostname(): String = ""
    override fun usePlatformBridge() = false
    override fun createBridge(options: BridgeOptions): BridgeSession =
        throw UnsupportedOperationException("Android bridge callbacks are not supported")

    // libbox CommandServerHandler
    override fun serviceStop() = stopTunnel(latestStartId)
    override fun serviceReload() = Unit
    override fun getSystemProxyStatus() = SystemProxyStatus().apply { available = false; enabled = false }
    override fun setSystemProxyEnabled(enabled: Boolean) = Unit
    override fun triggerNativeCrash() = throw UnsupportedOperationException("Native crash trigger is disabled")
    override fun writeDebugMessage(message: String?) {
        Log.d(TAG, message.orEmpty())
    }
    override fun connectSSHAgent() = -1

    private class StringArrayIterator(private val values: List<String>) : StringIterator {
        private var index = 0
        override fun len() = values.size
        override fun hasNext() = index < values.size
        override fun next() = values[index++]
    }

    private class BoxNetworkInterfaceIterator(private val values: List<BoxNetworkInterface>) : NetworkInterfaceIterator {
        private var index = 0
        override fun hasNext() = index < values.size
        override fun next() = values[index++]
    }

    companion object {
        private val SERVICE_SEQUENCE = java.util.concurrent.atomic.AtomicLong()
        private val RUNTIME_OWNER = java.util.concurrent.atomic.AtomicLong()
        private val RUNTIME_OWNER_LOCK = Any()
        private val NATIVE_QUEUE = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "nova-vpn-service").apply { isDaemon = true }
        }
        const val ACTION_START = "com.nova.vpn.android.START"
        const val ACTION_STOP = "com.nova.vpn.android.STOP"
        const val EXTRA_CONFIG = "config"
        const val EXTRA_PROFILE_NAME = "profile_name"
        const val EXTRA_PROFILE_ID = "profile_id"
        const val EXTRA_ROUTING_PRESET_ID = "routing_preset_id"
        internal const val ACTION_PROBE_VISIBILITY = "com.nova.vpn.android.PROBE_VISIBILITY"
        const val ACTION_REFRESH_NOTIFICATION = "com.nova.vpn.android.REFRESH_NOTIFICATION"
        private const val TAG = "NovaVpnService"
        private val LIBBOX_LOCK = Any()
        @Volatile private var libboxReady = false
    }
}



