package com.nova.vpn.android

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.UserManager
import com.nova.vpn.android.data.AppRoutingSettings
import com.nova.vpn.android.data.ImportedProfile
import com.nova.vpn.android.data.MultiServerProfileAdapter
import com.nova.vpn.android.data.ProfileVault
import com.nova.vpn.android.data.SingBoxConfigFactory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

internal data class ClaudePin(val profileId: String, val fingerprint: String, val ip: String, val country: String) {
    fun json() = JSONObject().put("profile", profileId).put("fingerprint", fingerprint)
        .put("ip", ip).put("country", country)
}

internal enum class ClaudeWorkPhase { OFF, WAITING, CONFIRMATION, OPEN, UNAVAILABLE }

internal data class ClaudeWorkStatus(
    val phase: ClaudeWorkPhase = ClaudeWorkPhase.OFF,
    val profile: String? = null,
    val approved: ClaudePin? = null,
    val observed: ClaudePin? = null,
    val confirmation: String? = null,
    val message: String? = null
)

internal object ClaudeWorkRuntime {
    private val current = MutableStateFlow(ClaudeWorkStatus())
    val state = current.asStateFlow()
    fun publish(value: ClaudeWorkStatus) { current.value = value }
}

internal class ClaudeWorkStore(private val context: Context) {
    private val preferences = context.getSharedPreferences("claude-work-mode", Context.MODE_PRIVATE)

    fun selected(): String? = preferences.getString("profile", null)?.takeIf { it.length in 1..128 }

    fun select(profile: ImportedProfile) {
        check(isAvailable(context)) { "Откройте NOVA в рабочем профиле Android." }
        MultiServerProfileAdapter.prepare(profile)
        check(preferences.edit().putString("profile", profile.id).commit()) { "Не удалось сохранить сервер Claude." }
    }

    fun disable() {
        check(preferences.edit().remove("profile").commit()) { "Не удалось выключить режим Claude." }
    }

    fun history(): List<ClaudePin> = runCatching {
        val array = JSONArray(preferences.getString("exit_history", "[]"))
        (0 until minOf(array.length(), MAX_HISTORY)).map { i ->
            val item = array.getJSONObject(i)
            val id = item.getString("profile")
            val fingerprint = item.getString("fingerprint")
            require(id.length in 1..128 && fingerprint.matches(Regex("[a-f0-9]{64}")))
            requireNotNull(ClaudeWorkConfig.pin(id, fingerprint, "ip=" + item.getString("ip") + "\nloc=" + item.getString("country")))
        }
    }.getOrDefault(emptyList())

    fun approve(pin: ClaudePin) {
        check(selected() == pin.profileId) { "Выбранный сервер изменился." }
        val ordered = listOf(pin) + history().filter { it != pin }
        check(preferences.edit().putString("exit_history", JSONArray(ordered.take(MAX_HISTORY).map(ClaudePin::json)).toString()).commit()) {
            "Не удалось сохранить подтверждённый IP."
        }
    }

    fun resolve(): ImportedProfile? = synchronized(ProfileVault.lock) {
        val selected = selected() ?: return@synchronized null
        ProfileVault(context).load().singleOrNull { it.id == selected && !it.retiredFromSubscription }
    }

    companion object {
        private const val MAX_HISTORY = 24
        fun isAvailable(context: Context): Boolean = Build.VERSION.SDK_INT >= 29 &&
            context.getSystemService(UserManager::class.java)?.isManagedProfile == true
    }
}

internal object ClaudeWorkCommands {
    const val CONFIRM = "com.nova.vpn.android.CLAUDE_CONFIRM_EXIT"
    const val EVIDENCE = "claude_exit_evidence"
    fun start(context: Context) {
        VpnUserRequests.gate.begin()
        androidx.core.content.ContextCompat.startForegroundService(context, Intent(context, NovaVpnService::class.java))
    }
    fun confirm(context: Context, evidence: String) {
        context.startService(Intent(context, NovaVpnService::class.java).setAction(CONFIRM).putExtra(EVIDENCE, evidence))
    }
}

internal object ClaudeWorkConfig {
    const val GATE = "nova-claude-gate"
    const val BLOCK = "nova-claude-block"
    const val EXIT = "nova-claude-exit"
    private const val DNS = "nova-claude-dns"

    fun build(profile: ImportedProfile, ownPackage: String): String {
        val typed = MultiServerProfileAdapter.prepare(profile)
        val base = JSONObject(SingBoxConfigFactory.build(typed, AppRoutingSettings(), ownPackage))
        val tun = base.getJSONArray("inbounds").getJSONObject(0)
        // The entire work profile uses one guarded route, including both IP families.
        // Our protected upstream sockets are bound to the physical network by VpnService.
        tun.remove("include_package")
        tun.remove("exclude_package")
        val proxy = base.getJSONArray("outbounds").getJSONObject(0).put("tag", EXIT)
        val gate = JSONObject().put("type", "selector").put("tag", GATE).put("default", BLOCK)
            .put("outbounds", JSONArray().put(BLOCK).put(EXIT)).put("interrupt_exist_connections", true)
        val rejected = JSONObject().put("type", "block").put("tag", BLOCK)
        val info = JSONObject().put("type", "https").put("tag", DNS).put("server", "1.1.1.1")
            .put("path", "/dns-query").put("detour", GATE)
            .put("tls", JSONObject().put("enabled", true).put("server_name", "cloudflare-dns.com"))
        val bootstrap = JSONObject().put("type", "local").put("tag", "nova-bootstrap-dns")
        val dns = JSONObject().put("servers", JSONArray().put(info).put(bootstrap)).put("final", DNS)
            .put("strategy", "ipv4_only").put("disable_cache", true)
        val route = JSONObject().put("final", GATE).put("auto_detect_interface", true)
            .put("default_domain_resolver", DNS)
            .put("rules", JSONArray()
                .put(JSONObject().put("ip_version", 6).put("action", "reject"))
                .put(JSONObject().put("action", "sniff"))
                .put(JSONObject().put("protocol", "dns").put("action", "hijack-dns")))
        // Build a fresh document. Cache-file selector persistence could reopen the gate on boot.
        return JSONObject().put("inbounds", JSONArray().put(tun)).put("outbounds", JSONArray().put(gate).put(rejected).put(proxy))
            .put("dns", dns).put("route", route).toString()
    }

    fun pin(profileId: String, fingerprint: String, trace: String): ClaudePin? {
        if (trace.length > 8192) return null
        val lines = trace.lineSequence().toList()
        val ip = lines.singleOrNull { it.startsWith("ip=") }?.substring(3) ?: return null
        val country = lines.singleOrNull { it.startsWith("loc=") }?.substring(4) ?: return null
        val octets = ip.split('.').map { token ->
            val number = token.toIntOrNull() ?: return null
            if (number !in 0..255 || number.toString() != token) return null
            number
        }
        if (octets.size != 4) return null
        val (a, b, c) = octets
        if (a !in 1..223 || a in listOf(10, 127) || a == 100 && b in 64..127 ||
            a == 169 && b == 254 || a == 172 && b in 16..31 || a == 192 && b == 168 ||
            a == 192 && b == 0 && c in listOf(0, 2) || a == 198 && (b in 18..19 || b == 51 && c == 100) ||
            a == 203 && b == 0 && c == 113 || !country.matches(Regex("[A-Z]{2}")) ||
            country in listOf("XX", "ZZ")) return null
        return ClaudePin(profileId, fingerprint, ip, country)
    }
}
