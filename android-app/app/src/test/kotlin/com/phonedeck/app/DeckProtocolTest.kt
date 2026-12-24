package com.phonedeck.app

import com.phonedeck.app.data.protocol.ActionInvokePayload
import com.phonedeck.app.data.protocol.BrowserTabItem
import com.phonedeck.app.data.protocol.IncomingMessage
import com.phonedeck.app.data.protocol.ProtocolCodec
import com.phonedeck.app.data.protocol.TelemetryPayload
import com.phonedeck.app.data.transport.DeckTransportManager
import com.phonedeck.app.data.transport.PairingUriParser
import com.phonedeck.app.data.transport.ScreenFrameDecoder
import com.phonedeck.app.data.transport.TelemetryFrame
import com.phonedeck.app.ui.components.ScreenViewportMath
import java.io.File
import okio.ByteString.Companion.of
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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

        val browserTabs = ProtocolCodec.decode(readFixture("browser_tabs.json")) as? IncomingMessage.BrowserTabs
        assertNotNull(browserTabs)
        assertEquals("Brave Browser", browserTabs!!.payload.browser)
        assertEquals(2, browserTabs.payload.tabs.size)

        val screenStatus = ProtocolCodec.decode(readFixture("screen_stream_status.json")) as? IncomingMessage.ScreenStreamStatus
        assertNotNull(screenStatus)
        assertTrue(screenStatus!!.payload.streaming)
        assertEquals(1280, screenStatus.payload.width)
        assertEquals(2, screenStatus.payload.displayCount)

        val appList = ProtocolCodec.decode(readFixture("app_list.json")) as? IncomingMessage.AppList
        assertNotNull(appList)
        assertEquals(2, appList!!.payload.apps.size)
        assertEquals("com.brave.Browser", appList.payload.apps[0].bundleId)

        val textFocus = ProtocolCodec.decode(readFixture("text_input_focus.json")) as? IncomingMessage.TextInputFocus
        assertNotNull(textFocus)
        assertTrue(textFocus!!.payload.isTextInput)
        assertEquals("AXTextField", textFocus.payload.role)
        assertEquals("Search or type URL", textFocus.payload.hint)

        val windowList = ProtocolCodec.decode(readFixture("window_list.json")) as? IncomingMessage.WindowList
        assertNotNull(windowList)
        assertEquals(2, windowList!!.payload.windows.size)
        assertEquals(102L, windowList.payload.windows[0].windowId)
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
    fun parsesPairingDeepLinkUris() {
        val valid = PairingUriParser.parse("phonedeck://192.168.1.42:7742?pin=482910")
        assertNotNull(valid)
        assertEquals("192.168.1.42", valid!!.host)
        assertEquals(7742, valid.port)
        assertEquals("482910", valid.pin)

        val usbNoPin = PairingUriParser.parse("phonedeck://127.0.0.1")
        assertNotNull(usbNoPin)
        assertEquals("127.0.0.1", usbNoPin!!.host)
        assertEquals(7742, usbNoPin.port)
        assertNull(usbNoPin.pin)

        assertNull(PairingUriParser.parse("https://example.com"))
        assertNull(PairingUriParser.parse("not a uri"))
    }

    @Test
    fun parsesBinaryScreenFrameHeader() {
        val validJpeg = of(
            0x50, 0x44, 0x01, 0x01,
            0x05, 0x00, // 1280
            0x03, 0x40, // 832
            0xFF.toByte(), 0xD8.toByte()
        )
        val jpegHeader = ScreenFrameDecoder.parseHeader(validJpeg)
        assertNotNull(jpegHeader)
        assertEquals(ScreenFrameDecoder.FRAME_TYPE_JPEG, jpegHeader!!.frameType)
        assertEquals(1280, jpegHeader.width)
        assertEquals(832, jpegHeader.height)

        val validH264Key = of(
            0x50, 0x44, 0x02, 0x01,
            0x06, 0x40, // 1600
            0x04, 0x10, // 1040
            0x00, 0x00, 0x00, 0x01, 0x65
        )
        val h264Header = ScreenFrameDecoder.parseHeader(validH264Key)
        assertNotNull(h264Header)
        assertEquals(ScreenFrameDecoder.FRAME_TYPE_H264, h264Header!!.frameType)
        assertTrue(h264Header.isKeyframe)
        assertEquals(1600, h264Header.width)
        assertEquals(1040, h264Header.height)

        val badMagic = of(0x00, 0x44, 0x01, 0x00, 0x05, 0x00, 0x03, 0x40, 0x01)
        assertNull(ScreenFrameDecoder.parseHeader(badMagic))
    }

    @Test
    fun centersAnyTappedTextboxAboveKeyboardAndInvertsTouchAccurately() {
        val cw = 2340f
        val ch = 1080f
        val coveredBottom = 760f // Samsung IME + floating bar
        val expectedVisibleCenterY = (ch - coveredBottom) / 2f // 160px

        for (ny in listOf(0.06, 0.50, 0.92)) {
            val tf = ScreenViewportMath.computeKeyboardFocusTransform(
                targetNormX = 0.5,
                targetNormY = ny,
                containerWidth = cw,
                containerHeight = ch,
                videoWidth = 1600,
                videoHeight = 1040,
                keyboardCoveredBottomPx = coveredBottom,
                currentZoom = 1.25f
            )
            val (renderedX, renderedY) = ScreenViewportMath.normalizedToScreen(
                nx = 0.5,
                ny = ny,
                containerWidth = cw,
                containerHeight = ch,
                videoWidth = 1600,
                videoHeight = 1040,
                zoom = tf.zoom,
                panX = tf.panX,
                panY = tf.panY
            )
            assertEquals("Textbox at ny=$ny must center above keyboard", expectedVisibleCenterY, renderedY, 1.5f)

            val (roundTripX, roundTripY) = ScreenViewportMath.screenToNormalized(
                screenX = renderedX,
                screenY = renderedY,
                containerWidth = cw,
                containerHeight = ch,
                videoWidth = 1600,
                videoHeight = 1040,
                zoom = tf.zoom,
                panX = tf.panX,
                panY = tf.panY
            )
            assertEquals(0.5, roundTripX, 0.01)
            assertEquals(ny, roundTripY, 0.01)
        }
    }

    @Test
    fun appliesOptimisticBrowserTabOpsImmediately() {
        val initial = listOf(
            BrowserTabItem(1, 1, "Tab 1", "https://one.com", isActive = true),
            BrowserTabItem(1, 2, "Tab 2", "https://two.com", isActive = false),
            BrowserTabItem(1, 3, "Tab 3", "https://three.com", isActive = false)
        )

        val focused = DeckTransportManager.applyOptimisticTabOp(initial, "focus", 1, 2, null)
        assertEquals(false, focused[0].isActive)
        assertEquals(true, focused[1].isActive)

        val closed = DeckTransportManager.applyOptimisticTabOp(initial, "close", 1, 2, null)
        assertEquals(2, closed.size)
        assertEquals(2, closed[1].tabIndex)
        assertEquals("Tab 3", closed[1].title)

        val updated = DeckTransportManager.applyOptimisticTabOp(initial, "update_url", 1, 3, "https://new.dev")
        assertEquals("https://new.dev", updated[2].url)
        assertEquals(true, updated[2].isActive)
    }
}
