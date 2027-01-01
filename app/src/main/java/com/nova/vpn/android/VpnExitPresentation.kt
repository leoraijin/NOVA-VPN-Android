package com.nova.vpn.android

internal data class VpnExitLine(val title: String, val status: String, val failed: Boolean = false, val profileId: String? = null)
private val exitCheckClock = java.time.format.DateTimeFormatter.ofPattern("HH:mm")
private fun ExitCheckState.isRecent(now: Long) =
    checkedAtMillis != null && checkedAtMillis > 0 && now - checkedAtMillis in 0L..150000L

internal fun VpnUiState.exitLines(primaryName: String, now: Long = System.currentTimeMillis()): List<VpnExitLine> {
    val primary = appliedConfiguration?.profileId
    val ids = (listOfNotNull(primary) + exitChecks.keys + exitNames.keys).distinct()
    fun status(check: ExitCheckState?): String = when {
        recoveryStatus != null -> recoveryText().orEmpty()
        connecting -> "Подключается"
        !connected -> "Отключён"
        check == null -> when {
            trafficChecking -> "Проверяется"
            trafficVerified -> "Работает · HTTPS подтверждён"
            trafficCheckFailed -> "Нет ответа на HTTPS-проверку"
            else -> "Трафик ещё не проверен"
        }
        check.status == ExitCheckStatus.VERIFIED && !check.isRecent(now) -> "Нет свежих данных"
        else -> when(check.status) {
            ExitCheckStatus.QUEUED -> "Ожидает проверки"
            ExitCheckStatus.CHECKING -> "Проверяется"
            ExitCheckStatus.VERIFIED -> "Работает · HTTPS подтверждён" + (check.responseMillis?.let { " · $it мс" } ?: "")
            ExitCheckStatus.FAILED -> "Нет ответа на HTTPS-проверку"
            ExitCheckStatus.UNAVAILABLE -> "Конфиг недоступен"
            ExitCheckStatus.INCOMPATIBLE -> "Конфиг несовместим"
            ExitCheckStatus.UNSUPPORTED -> "Проверка не поддерживается"
        }
    }
    if (ids.isEmpty()) return listOf(VpnExitLine("Основной VPN · $primaryName", status(null)))
    return ids.map { id ->
        val slot = appliedConfiguration?.policy?.vpnSlots?.entries?.firstOrNull { it.value == id }?.key
        val label = if(id == primary) "Основной VPN" else if(slot != null) "VPN-$slot" else if(ids.size == 2) "VPN-2" else "Дополнительный VPN"
        val name = exitNames[id] ?: if(id == primary) primaryName else "Сервер ${id.takeLast(6)}"
        val check = exitChecks[id]
        val checked = check?.checkedAtMillis?.takeIf { connected && recoveryStatus == null }?.let {
            val local = java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault())
            " · проверено в ${exitCheckClock.format(local)}"
        }.orEmpty()
        VpnExitLine("$label · $name", status(check) + checked, check?.status in setOf(ExitCheckStatus.FAILED, ExitCheckStatus.UNAVAILABLE, ExitCheckStatus.INCOMPATIBLE), id)
    }
}

internal fun VpnUiState.exitOverview(now: Long): String {
    val total = (exitChecks.keys + exitNames.keys + listOfNotNull(appliedConfiguration?.profileId)).size
    if (!connected || connecting || recoveryStatus != null || total == 0) return ""
    val verified = exitChecks.values.count { it.status == ExitCheckStatus.VERIFIED && it.isRecent(now) }
    val failed = exitChecks.values.count { it.status in setOf(ExitCheckStatus.FAILED, ExitCheckStatus.UNAVAILABLE, ExitCheckStatus.INCOMPATIBLE) }
    return when {
        failed > 0 && verified > 0 -> "Частичный сбой · подтверждено $verified из $total"
        failed > 0 -> "Сбой · недоступно $failed из $total"
        total > 2 -> "Проверено $verified из $total"
        else -> ""
    }
}

internal fun VpnUiState.slotSummary(slot: Int, selectedId: String?, fingerprint: String?, now: Long): String {
    val check = selectedId?.let(exitChecks::get)
    if (!connected || connecting || recoveryStatus != null) return exitSummary(this, check, now)
    val activeId = if (slot == 1) appliedConfiguration?.profileId else appliedConfiguration?.policy?.vpnSlots?.get(slot)
    if (activeId == null || activeId != selectedId) return "Не применён"
    if (fingerprint == null) return "Недоступен"
    if (check?.profileSha256 != null && check.profileSha256 != fingerprint) return "Изменён"
    return exitSummary(this, check, now)
}

internal fun exitSummary(state:VpnUiState,check:ExitCheckState?,now:Long):String = when {
    state.recoveryStatus!=null -> "Восстановление"
    state.connecting -> "Подключение"
    !state.connected -> "Отключён"
    check==null -> "Нет проверки"
    check.status==ExitCheckStatus.FAILED -> "Нет ответа"
    check.status==ExitCheckStatus.QUEUED || check.status==ExitCheckStatus.CHECKING -> "Проверка"
    check.status!=ExitCheckStatus.VERIFIED -> "Недоступен"
    !check.isRecent(now) -> "Нет свежих данных"
    else -> check.responseMillis?.let{"$it мс"} ?: "Работает"
}
