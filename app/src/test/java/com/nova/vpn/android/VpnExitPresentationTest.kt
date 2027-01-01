package com.nova.vpn.android
import org.junit.Assert.*
import org.junit.Test
class VpnExitPresentationTest {
    @Test fun incomingSharesWaitForReviewAndCancelInOrder() {
        val inbox = ImportInbox()
        inbox.visible.value = true
        inbox.draft.value = "current"
        assertTrue(inbox.offer("second"))
        assertTrue(inbox.offer("third"))
        assertFalse(inbox.presentIfIdle(false))
        assertEquals("current", inbox.draft.value)
        inbox.visible.value = false
        assertFalse(inbox.presentIfIdle(true))
        assertTrue(inbox.presentIfIdle(false))
        assertFalse(inbox.presentIfIdle(false))
        assertEquals("second", inbox.draft.value)
        inbox.visible.value = false
        assertTrue(inbox.presentIfIdle(false))
        assertEquals("third", inbox.draft.value)
        assertTrue(inbox.waiting.isEmpty())
    }
    @Test fun boundedQueueRejectsOverflowWithoutEvictingDraft() {
        val inbox = ImportInbox()
        repeat(8) { assertTrue(inbox.offer("item-$it")) }
        assertFalse(inbox.offer("overflow"))
        assertEquals("item-0", inbox.waiting.first())
    }
    private fun state() = VpnUiState(connected=true, sessionRevision=3,
        appliedConfiguration=AppliedConfiguration("request", "fr"),
        exitNames=mapOf("fr" to "France", "us" to "USA"),
        exitChecks=linkedMapOf("us" to ExitCheckState(ExitCheckStatus.FAILED, "hash"),
            "fr" to ExitCheckState(ExitCheckStatus.VERIFIED, "hash", 42, 1000L)))
    @Test fun rolesUseActivePrimaryNotMapOrder() {
        val lines=state().exitLines("other", 1001L)
        assertEquals("Основной VPN · France", lines[0].title)
        assertTrue(lines[0].status.startsWith("Работает"))
        assertEquals("VPN-2 · USA", lines[1].title)
        assertTrue(lines[1].failed)
    }
    @Test fun networkChangeDiscardsLatencyAndLateResult() {
        val checking = ExitHealthReducer.checking(state(),3,"fr","hash")
        assertNull(checking.exitChecks.getValue("fr").responseMillis)
        val changed = ExitHealthReducer.invalidateNetwork(checking)
        assertFalse(changed.trafficVerified)
        assertEquals(changed, ExitHealthReducer.result(changed,3,"fr","hash",true,42,1100L))
        assertTrue(changed.exitLines("x",1100L).none { it.status.contains("мс") })
    }
    @Test fun staleChecksAgreeAcrossHomeAndNotification() {
        val current=state()
        for (now in listOf(999L,151001L)) {
            val label=exitSummary(current,current.exitChecks["fr"],now)
            assertEquals("Нет свежих данных",label)
            assertTrue(current.exitLines("x",now).first().status.startsWith(label))
        }
    }
    @Test fun pendingChoiceDoesNotBorrowTheActiveExitStatus() {
        val policy = RoutePolicyIdentity(4, setOf("fr","us"), slots=mapOf(2 to "us"))
        val live = state().copy(appliedConfiguration=AppliedConfiguration("r","fr",policy=policy))
        assertEquals("42 мс",live.slotSummary(1,"fr","hash",1001L))
        assertEquals("Нет ответа",live.slotSummary(2,"us","hash",1001L))
        assertEquals("Не применён",live.slotSummary(2,"fr","hash",1001L))
        assertEquals("Изменён",live.slotSummary(1,"fr","new",1001L))
    }
    @Test fun importPreviewNeverIncludesPayloadOrWarningText() {
        val existing = com.nova.vpn.android.data.ImportedProfile(id="a", name="private-name", protocol="vless",
            server="private.invalid", port=443, outboundJson="""{"server":"one.invalid"}""")
        val incoming = existing.copy(id="b", outboundJson="""{"server":"two.invalid"}""")
        val report = com.nova.vpn.android.data.ProfileLinkParser.ImportResult(listOf(existing,incoming,incoming),listOf("private-warning"))
        val summary = ImportSummary.from(listOf(existing),report)
        assertEquals(2, summary.distinct)
        assertEquals(1, summary.existing)
        assertEquals(1, summary.received - summary.distinct)
        assertFalse(summary.describe().contains("private"))
        assertFalse(summary.describe().contains("invalid"))
        assertEquals("provider.invalid",importRecipient("https://provider.invalid/private?secret=hidden"))
        assertNull(importRecipient("https://user:password@provider.invalid/"))
        assertNull(importRecipient("http://provider.invalid/"))
    }
    @Test fun summaryRequiresCurrentEvidence() {
        assertEquals("Частичный сбой · подтверждено 1 из 2", state().exitOverview(1001L))
        assertEquals("Сбой · недоступно 1 из 2", state().exitOverview(151001L))
        assertEquals("", state().copy(connected = false).exitOverview(1001L))
        assertEquals("", state().copy(recoveryStatus = "waiting_network").exitOverview(1001L))
    }
    @Test fun recoveryNeverShowsOldSuccess() {
        assertTrue(state().copy(recoveryStatus="waiting_network").exitLines("x").all { it.status=="Ожидаем сеть" })
    }
    @Test fun independentPeriodicCheckCanRecover() {
        val state=state()
        val checking=ExitHealthReducer.checking(state,3,"us","hash")
        assertEquals(ExitCheckStatus.CHECKING,checking.exitChecks["us"]?.status)
        assertEquals(ExitCheckStatus.VERIFIED,checking.exitChecks["fr"]?.status)
        val recovered=ExitHealthReducer.result(checking,3,"us","hash",true,5)
        assertTrue(recovered.trafficVerified)
        assertEquals(checking,ExitHealthReducer.result(checking,2,"us","hash",true,5))
    }
    @Test fun untestedTunnelIsNotReportedWorking() {
        assertEquals("Трафик ещё не проверен",VpnUiState(connected=true).exitLines("test").single().status)
    }
}
