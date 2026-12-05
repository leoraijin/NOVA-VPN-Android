package com.nova.vpn.android

import java.util.UUID

/** An observation can open a route only after it matches the durable approval. */
internal class ClaudeWorkPinPolicy(initial: ClaudePin?, private val now: () -> Long) {
    var approved = initial
        private set
    var observed: ClaudePin? = null
        private set
    var challenge: String? = null
        private set
    var verifiedUntil = 0L
        private set
    private var observedAt = 0L
    private var pending: ClaudePin? = null

    fun confirm(value: String): Boolean {
        val pin = observed ?: return false
        if (value != challenge || now() - observedAt >= LEASE_MILLIS) return false
        pending = pin
        challenge = null
        return true
    }

    fun record(pin: ClaudePin?, persist: (ClaudePin) -> Unit): ClaudeWorkPhase {
        val before = observed
        observed = pin
        observedAt = now()
        verifiedUntil = 0L
        val accepted = pending
        pending = null
        if (pin != null && pin == accepted) {
            persist(pin)
            approved = pin
        }
        if (pin == null) {
            challenge = null
            return ClaudeWorkPhase.WAITING
        }
        if (pin != approved) {
            if (pin != before || challenge == null) challenge = UUID.randomUUID().toString()
            return ClaudeWorkPhase.CONFIRMATION
        }
        challenge = null
        verifiedUntil = observedAt + LEASE_MILLIS
        return ClaudeWorkPhase.OPEN
    }

    companion object {
        const val LEASE_MILLIS = 20_000L
    }
}
