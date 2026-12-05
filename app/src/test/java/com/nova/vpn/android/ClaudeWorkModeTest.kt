package com.nova.vpn.android

import com.nova.vpn.android.data.ImportedProfile
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ClaudeWorkModeTest {
    private val fingerprint = "c".repeat(64)
    private fun pin(ip: String, id: String = "fixture", hash: String = fingerprint) =
        ClaudePin(id, hash, ip, "US")

    @Test fun startupRequiresASecondMatchingObservationBeforeOpening() {
        var time = 0L
        val gate = ClaudeWorkPinPolicy(null) { time }
        val chosen = pin("8.8.8.8")
        val saved = mutableListOf<ClaudePin>()

        assertEquals(ClaudeWorkPhase.WAITING, gate.record(null, saved::add))
        assertEquals(ClaudeWorkPhase.CONFIRMATION, gate.record(chosen, saved::add))
        val evidence = requireNotNull(gate.challenge)
        time += 12_000
        assertEquals(ClaudeWorkPhase.CONFIRMATION, gate.record(chosen, saved::add))
        assertEquals(evidence, gate.challenge)
        assertTrue(gate.confirm(evidence))
        assertEquals(ClaudeWorkPhase.OPEN, gate.record(chosen, saved::add))
        assertEquals(listOf(chosen), saved)
        assertEquals(time + 20_000, gate.verifiedUntil)
    }

    @Test fun failureOrChangedExitCannotBorrowApprovalOrAStaleDialog() {
        var time = 0L
        val approved = pin("8.8.8.8")
        val other = pin("8.8.4.4")
        val gate = ClaudeWorkPinPolicy(approved) { time }
        val saved = mutableListOf<ClaudePin>()

        assertEquals(ClaudeWorkPhase.OPEN, gate.record(approved, saved::add))
        assertEquals(ClaudeWorkPhase.WAITING, gate.record(null, saved::add))
        assertEquals(0L, gate.verifiedUntil)
        assertEquals(ClaudeWorkPhase.CONFIRMATION, gate.record(other, saved::add))
        val stale = requireNotNull(gate.challenge)
        time += 20_000
        assertFalse(gate.confirm(stale))
        assertEquals(ClaudeWorkPhase.CONFIRMATION, gate.record(other, saved::add))
        assertTrue(gate.confirm(requireNotNull(gate.challenge)))
        assertEquals(ClaudeWorkPhase.CONFIRMATION, gate.record(pin("1.1.1.1"), saved::add))
        assertTrue(saved.isEmpty())
        assertEquals(approved, gate.approved)
        assertEquals(ClaudeWorkPhase.OPEN, gate.record(approved, saved::add))
    }

    @Test fun sameIpDoesNotAuthorizeDifferentServerOrCredentials() {
        val approved = pin("8.8.8.8")
        val gate = ClaudeWorkPinPolicy(approved) { 0 }
        assertEquals(ClaudeWorkPhase.CONFIRMATION, gate.record(pin("8.8.8.8", id = "other")) { fail() })
        assertEquals(ClaudeWorkPhase.CONFIRMATION, gate.record(pin("8.8.8.8", hash = "d".repeat(64))) { fail() })
        assertEquals(0L, gate.verifiedUntil)
    }

    @Test fun traceRequiresUnambiguousPublicIpv4AndDefinedCountry() {
        fun parse(trace: String) = ClaudeWorkConfig.pin("fixture", fingerprint, trace)
        assertEquals(pin("8.8.8.8"), parse("ip=8.8.8.8\nloc=US\n"))
        listOf("127.0.0.1", "192.168.3.8", "198.18.11.10", "008.8.8.8", "2001:4860:4860::8888").forEach {
            assertNull(parse("ip=$it\nloc=US\n"))
        }
        assertNull(parse("ip=8.8.8.8\nip=1.1.1.1\nloc=US\n"))
        assertNull(parse("ip=8.8.8.8\nloc=XX\n"))
    }

    @Test fun networkChangeDuringPreparationPreservesOnlyTheCurrentStart() {
        val commands = ConnectionCoordinator()
        val preparation = commands.connect()
        val newNetwork = requireNotNull(commands.networkChanged("wifi", true))
        var prepared = 0
        assertEquals(newNetwork, commands.acceptIntent(preparation.intent) { prepared++ })
        assertEquals(1, prepared)
        commands.connect()
        assertNull(commands.acceptIntent(preparation.intent) { prepared++ })
        assertEquals(1, prepared)
    }

    @Test fun tunnelStartsClosedAndHasNoDirectFallbackOrCachedSelection() {
        val profile = ImportedProfile(name = "Fixture", protocol = "socks", server = "vpn.example", port = 1080,
            outboundJson = """{"type":"socks","server":"vpn.example","server_port":1080}""")
        val root = JSONObject(ClaudeWorkConfig.build(profile, "com.nova.vpn.android"))
        assertFalse(root.has("experimental"))
        val tun = root.getJSONArray("inbounds").getJSONObject(0)
        assertFalse(tun.has("include_package"))
        assertFalse(tun.has("exclude_package"))
        assertEquals(2, tun.getJSONArray("address").length())
        val outs = root.getJSONArray("outbounds")
        val gate = outs.getJSONObject(0)
        assertEquals(ClaudeWorkConfig.BLOCK, gate.getString("default"))
        assertTrue(gate.getBoolean("interrupt_exist_connections"))
        assertEquals("block", outs.getJSONObject(1).getString("type"))
        assertEquals(3, outs.length())
        assertEquals("nova-bootstrap-dns", outs.getJSONObject(2).getJSONObject("domain_resolver").getString("server"))
        val route = root.getJSONObject("route")
        assertEquals(ClaudeWorkConfig.GATE, route.getString("final"))
        assertEquals(6, route.getJSONArray("rules").getJSONObject(0).getInt("ip_version"))
        val dns = root.getJSONObject("dns")
        assertEquals(dns.getString("final"), route.getString("default_domain_resolver"))
        assertEquals(ClaudeWorkConfig.GATE, dns.getJSONArray("servers").getJSONObject(0).getString("detour"))
    }
}
