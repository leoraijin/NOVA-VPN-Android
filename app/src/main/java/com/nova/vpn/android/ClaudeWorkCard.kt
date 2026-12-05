package com.nova.vpn.android

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.net.VpnService
import android.os.Process
import android.os.UserHandle
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.nova.vpn.android.data.ImportedProfile
import com.nova.vpn.android.data.MultiServerProfileAdapter
import com.nova.vpn.android.data.ProfileVault
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun ClaudeWorkCard() {
    val context = LocalContext.current
    val store = remember(context) { ClaudeWorkStore(context) }
    val managed = remember(context) { ClaudeWorkStore.isAvailable(context) }
    val status by ClaudeWorkRuntime.state.collectAsState()
    val scope = rememberCoroutineScope()
    var selected by remember(store) { mutableStateOf(store.selected()) }
    var choose by remember { mutableStateOf<List<ImportedProfile>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    var confirmation by remember { mutableStateOf<ClaudeWorkStatus?>(null) }

    fun perform(action: suspend () -> Unit) {
        busy = true
        failure = null
        scope.launch {
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { failure = "Не удалось выполнить действие. Проверьте рабочий профиль и настройки VPN." }
            finally { busy = false }
        }
    }

    suspend fun apply(profile: ImportedProfile) {
        withContext(Dispatchers.IO) { store.select(profile) }
        selected = profile.id
        ClaudeWorkCommands.start(context)
    }

    val allowVpn = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK)
            perform { context.startActivity(Intent(Settings.ACTION_VPN_SETTINGS)) }
        else failure = "Подтвердите разрешение на VPN в рабочем профиле."
    }

    fun chooseServer() = perform {
        choose = withContext(Dispatchers.IO) {
            ProfileVault(context).load().filter { !it.retiredFromSubscription && MultiServerProfileAdapter.problem(it) == null }
        }
    }

    val enabled = selected != null
    SoftCard {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Режим Claude", style = MaterialTheme.typography.titleMedium)
                Text(when {
                    !managed -> "Доступен в рабочем профиле Android"
                    !enabled -> "Выключен"
                    status.phase == ClaudeWorkPhase.OPEN -> "Защищённое соединение"
                    status.phase == ClaudeWorkPhase.CONFIRMATION -> "Подтвердите выходной IP · трафик заблокирован"
                    status.phase == ClaudeWorkPhase.UNAVAILABLE -> status.message ?: "Защита недоступна"
                    else -> "Ожидаем защищённый VPN · трафик заблокирован при включённой системной блокировке"
                }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            NovaSwitch(
                checked = enabled,
                enabled = managed && !busy,
                modifier = Modifier.semantics { contentDescription = "Режим Claude" },
                onCheckedChange = { activate ->
                    if (activate) chooseServer()
                    else perform {
                        withContext(Dispatchers.IO) { store.disable() }
                        selected = null
                        VpnUserRequests.stop(context)
                    }
                }
            )
        }
        if (managed) {
            if (enabled) {
                status.profile?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                status.approved?.let { Text("Закреплённый IP · ${it.ip} · ${it.country}") }
                if (status.observed != null && status.observed != status.approved)
                    status.observed?.let { Text("Проверенный IP · ${it.ip} · ${it.country}") }
            }
            NovaTextButton(onClick = {
                perform {
                    val consent = VpnService.prepare(context)
                    if (consent == null) context.startActivity(Intent(Settings.ACTION_VPN_SETTINGS))
                    else allowVpn.launch(consent)
                }
            }, enabled = !busy) { Text("Постоянный VPN и блокировка") }
            if (enabled) {
                NovaTextButton(onClick = ::chooseServer, enabled = !busy) { Text("Сменить сервер") }
                if (status.phase != ClaudeWorkPhase.OPEN && status.confirmation == null)
                    NovaTextButton(onClick = { perform { ClaudeWorkCommands.start(context) } }, enabled = !busy) {
                        Text("Подключить режим")
                    }
                if (status.confirmation != null) {
                    NovaButton(onClick = { confirmation = status }, enabled = !busy) { Text("Подтвердить IP") }
                }
                if (status.phase == ClaudeWorkPhase.OPEN) {
                    NovaTextButton(onClick = { perform { openWorkClaude(context, false) } }, enabled = !busy) { Text("Открыть Claude") }
                    NovaTextButton(onClick = { perform { openWorkClaude(context, true) } }, enabled = !busy) { Text("Открыть claude.ai") }
                }
            }
        }
        failure?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }

    choose?.let { profiles ->
        AlertDialog(onDismissRequest = { choose = null }, title = { Text("Сервер для Claude") },
            text = {
                if (profiles.isEmpty()) Text("Добавьте совместимый VPN-конфиг в рабочей копии NOVA.")
                else LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(profiles, key = { it.id }) { profile ->
                        TextButton(onClick = { choose = null; perform { apply(profile) } }, Modifier.fillMaxWidth()) {
                            Text(profile.displayName)
                        }
                    }
                }
            }, confirmButton = { TextButton(onClick = { choose = null }) { Text("Закрыть") } })
    }

    confirmation?.let { state ->
        val old = state.approved
        val candidate = state.observed
        val evidence = state.confirmation
        if (candidate != null && evidence != null) {
            AlertDialog(onDismissRequest = { confirmation = null },
                title = { Text(if (old == null) "Закрепить выходной IP?" else "Подтвердить изменение IP?") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        old?.let { Text("Предыдущий · ${it.ip} · ${it.country}") }
                        Text("Проверенный · ${candidate.ip} · ${candidate.country}")
                        if (old != null) {
                            val familiar = remember(old) { store.history().filter { it.country == old.country }.distinctBy { it.profileId } }
                            familiar.take(4).forEach { pin ->
                                TextButton(onClick = {
                                    confirmation = null
                                    perform {
                                        val profile = withContext(Dispatchers.IO) {
                                            ProfileVault(context).load().singleOrNull { it.id == pin.profileId && !it.retiredFromSubscription }
                                        } ?: error("Сервер удалён.")
                                        apply(profile)
                                    }
                                }) { Text("Проверить знакомый IP ${pin.ip}") }
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        confirmation = null
                        perform { ClaudeWorkCommands.confirm(context, evidence) }
                    }) { Text(if (old == null) "Закрепить" else "Я знаю, что делаю") }
                },
                dismissButton = { TextButton(onClick = { confirmation = null }) { Text("Отмена") } })
        }
    }
}

private fun openWorkClaude(context: Context, website: Boolean) {
    check(ClaudeWorkRuntime.state.value.phase == ClaudeWorkPhase.OPEN)
    val pm = context.packageManager
    fun present(id: String) = runCatching {
        UserHandle.getUserHandleForUid(pm.getApplicationInfo(id, 0).uid) == Process.myUserHandle()
    }.getOrDefault(false)
    val intent = if (website) {
        val link = Intent(Intent.ACTION_VIEW, Uri.parse("https://claude.ai")).addCategory(Intent.CATEGORY_BROWSABLE)
        val browsers = listOf("com.android.chrome", "com.sec.android.app.sbrowser", "org.mozilla.firefox",
            "com.microsoft.emmx", "com.brave.browser", "org.chromium.chrome")
        browsers.asSequence().filter(::present).map { Intent(link).setPackage(it) }
            .firstOrNull { it.resolveActivity(pm) != null }
    } else {
        val id = "com.anthropic.claude"
        if (present(id)) pm.getLaunchIntentForPackage(id) else null
    }
    context.startActivity(requireNotNull(intent) { "Установите приложение в рабочем профиле." })
}
