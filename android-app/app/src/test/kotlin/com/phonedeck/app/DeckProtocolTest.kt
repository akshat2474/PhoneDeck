package com.phonedeck.app

import com.phonedeck.app.data.protocol.ActionInvokePayload
import com.phonedeck.app.data.protocol.IncomingMessage
import com.phonedeck.app.data.protocol.ProtocolCodec
import com.phonedeck.app.data.protocol.TelemetryPayload
import com.phonedeck.app.data.transport.TelemetryFrame
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeckProtocolTest {
    private fun readFixture(name: String): String {
        val candidates = listOf(
            File("../protocol/fixtures/$name"),
            File("../../protocol/fixtures/$name")
        )
        val file = candidates.firstOrNull { it.exists() }
            ?: error("Could not locate shared fixture $name from ${File(".").absolutePath}")
        return file.readText()
    }

    @Test
    fun decodesAllSharedProtocolFixtures() {
        val authOk = ProtocolCodec.decode(readFixture("auth_ok.json")) as? IncomingMessage.AuthOk
        assertNotNull(authOk)
        assertEquals("Apple M3 Pro", authOk!!.payload.chipName)
        assertEquals(5, authOk.payload.pCoreCount)
        assertEquals(6, authOk.payload.eCoreCount)

        val focus = ProtocolCodec.decode(readFixture("focus_changed.json")) as? IncomingMessage.FocusChanged
        assertNotNull(focus)
        assertEquals("com.google.antigravity", focus!!.payload.bundleId)
        assertEquals(5, focus.payload.profile.actions.size)

        val telemetry = ProtocolCodec.decode(readFixture("telemetry.json")) as? IncomingMessage.Telemetry
        assertNotNull(telemetry)
        assertEquals(86, telemetry!!.payload.batteryPct)
        assertEquals("normal", telemetry.payload.ramPressure)

        val actionResult = ProtocolCodec.decode(readFixture("action_result.json")) as? IncomingMessage.ActionResult
        assertNotNull(actionResult)
        assertTrue(actionResult!!.payload.ok)

        val portList = ProtocolCodec.decode(readFixture("port_list.json")) as? IncomingMessage.PortList
        assertNotNull(portList)
        assertEquals(2, portList!!.payload.ports.size)
        assertEquals(3000, portList.payload.ports[0].port)
    }

    @Test
    fun encodesActionInvokeEnvelope() {
        val encoded = ProtocolCodec.encode(
            "action_invoke",
            ActionInvokePayload(requestId = "r1", actionId = "ide.run", profileId = "ide_code")
        )
        assertTrue(encoded.contains("\"v\":1"))
        assertTrue(encoded.contains("\"type\":\"action_invoke\""))
        assertTrue(encoded.contains("\"actionId\":\"ide.run\""))
    }

    @Test
    fun telemetryRingBufferWrapsCleanly() {
        var frame = TelemetryFrame()
        repeat(75) { i ->
            frame = frame.append(TelemetryPayload(cpuTotalPct = (i % 100).toDouble(), gpuUtilPct = 40.0))
        }
        assertEquals(75L, frame.sampleCount)
        assertEquals(15, frame.writeIndex)
        assertEquals(TelemetryFrame.HISTORY_CAPACITY, frame.cpuHistory.size)
    }

    @Test
    fun decodesTabsAppsAndScreenStatus() {
        val tabsJson = """{"v":1,"type":"browser_tabs","payload":{"requestId":"t1","browser":"Brave Browser","tabs":[{"windowIndex":1,"tabIndex":1,"title":"YouTube","url":"https://youtube.com","isActive":true}]}}"""
        val tabs = ProtocolCodec.decode(tabsJson) as? IncomingMessage.BrowserTabs
        assertNotNull(tabs)
        assertEquals("Brave Browser", tabs!!.payload.browser)
        assertEquals(1, tabs.payload.tabs.size)

        val appsJson = """{"v":1,"type":"app_list","payload":{"requestId":"a1","apps":[{"name":"Brave Browser","bundleId":"com.brave.Browser","isRunning":true,"isFrontmost":false}]}}"""
        val apps = ProtocolCodec.decode(appsJson) as? IncomingMessage.AppList
        assertNotNull(apps)
        assertEquals("com.brave.Browser", apps!!.payload.apps[0].bundleId)

        val screenJson = """{"v":1,"type":"screen_stream_status","payload":{"streaming":true,"width":1280,"height":832,"fps":18}}"""
        val status = ProtocolCodec.decode(screenJson) as? IncomingMessage.ScreenStreamStatus
        assertNotNull(status)
        assertTrue(status!!.payload.streaming)
        assertEquals(1280, status.payload.width)
    }
}
