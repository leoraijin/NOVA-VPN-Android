package com.nova.vpn.android

import android.os.SystemClock
import io.nekohasekai.libbox.Libbox
import java.util.concurrent.Executor
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** All control operations run on the native service queue. Probes never block that queue. */
internal class ClaudeWorkSession(
    private val request: ClaudeWorkRequest,
    private val store: ClaudeWorkStore,
    private val nativeQueue: Executor,
    private val workers: ScheduledThreadPoolExecutor,
    private val allowed: () -> Boolean,
    private val onState: (ClaudeWorkStatus) -> Unit,
    private val onNativeFailure: (ClaudeWorkSession) -> Unit
) {
    private var stopped = false
    private var revision = 0L
    private var opened = false
    private var timer: ScheduledFuture<*>? = null
    private var expires: ScheduledFuture<*>? = null
    private val pinPolicy = ClaudeWorkPinPolicy(store.history().firstOrNull(), SystemClock::elapsedRealtime)

    fun start() {
        select(ClaudeWorkConfig.BLOCK)
        publish(ClaudeWorkPhase.WAITING)
        schedule(0)
    }

    fun confirm(value: String) {
        if (stopped || !allowed() || !pinPolicy.confirm(value)) return
        publish(ClaudeWorkPhase.WAITING)
        schedule(0)
    }

    fun close() {
        if (stopped) return
        stopped = true
        timer?.cancel(false)
        expires?.cancel(false)
        if (opened) select(ClaudeWorkConfig.BLOCK)
        opened = false
    }

    private fun schedule(delay: Long) {
        timer?.cancel(false)
        val generation = ++revision
        timer = workers.schedule({
            val pin = runCatching { measure() }.getOrNull()
            nativeQueue.execute {
                if (!stopped && revision == generation) runCatching { update(pin) }.onFailure { onNativeFailure(this) }
            }
        }, delay, TimeUnit.MILLISECONDS)
    }

    private fun measure(): ClaudePin? {
        val result = Libbox.newStandaloneCommandClient().getURLViaOutbound(
            ClaudeWorkConfig.EXIT, "https://1.1.1.1/cdn-cgi/trace", PROBE_TIMEOUT, 8192, null)
        return if (result.status() == 200 && !result.truncated())
            ClaudeWorkConfig.pin(request.profileId, request.fingerprint, result.content()) else null
    }

    private fun update(pin: ClaudePin?) {
        if (!allowed()) {
            close()
            publish(ClaudeWorkPhase.UNAVAILABLE, "Рабочий VPN или системная блокировка отключены.")
            onNativeFailure(this)
            return
        }
        val phase = pinPolicy.record(pin, store::approve)
        expires?.cancel(false)
        if (phase != ClaudeWorkPhase.OPEN) {
            if (opened) select(ClaudeWorkConfig.BLOCK)
            opened = false
        } else {
            if (!opened) select(ClaudeWorkConfig.EXIT)
            opened = true
            val deadline = pinPolicy.verifiedUntil
            expires = workers.schedule({
                nativeQueue.execute {
                    if (!stopped && opened && pinPolicy.verifiedUntil == deadline) runCatching {
                        select(ClaudeWorkConfig.BLOCK)
                        opened = false
                        publish(ClaudeWorkPhase.WAITING)
                    }.onFailure { onNativeFailure(this) }
                }
            }, (deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0), TimeUnit.MILLISECONDS)
        }
        publish(phase)
        schedule(CHECK_INTERVAL)
    }

    private fun publish(phase: ClaudeWorkPhase, message: String? = null) =
        onState(ClaudeWorkStatus(phase, request.name, pinPolicy.approved, pinPolicy.observed, pinPolicy.challenge, message))

    private fun select(tag: String) {
        val client = Libbox.newStandaloneCommandClient()
        client.selectOutbound(ClaudeWorkConfig.GATE, tag)
        val groups = client.getGroups()
        while (groups.hasNext()) {
            val group = groups.next()
            if (group.tag == ClaudeWorkConfig.GATE) {
                check(group.selected == tag) { "Не подтверждено правило Claude." }
                return
            }
        }
        error("Нет защищённого выхода Claude.")
    }

    companion object {
        private const val PROBE_TIMEOUT = 5_000
        private const val CHECK_INTERVAL = 12_000L
    }
}

internal data class ClaudeWorkRequest(val profileId: String, val fingerprint: String, val name: String)
