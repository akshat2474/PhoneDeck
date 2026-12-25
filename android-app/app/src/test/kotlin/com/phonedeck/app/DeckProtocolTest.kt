package com.phonedeck.app

import com.phonedeck.app.data.protocol.ActionInvokePayload
import com.phonedeck.app.data.protocol.BrowserTabItem
import com.phonedeck.app.data.protocol.IncomingMessage
import com.phonedeck.app.data.protocol.ProtocolCodec
import com.phonedeck.app.data.protocol.TelemetryPayload
import com.phonedeck.app.data.transport.DeckTransportManager
import com.phonedeck.app.data.transport.DiscoveredMac
import com.phonedeck.app.data.transport.FileTransferCodec
import com.phonedeck.app.data.transport.PairingUriParser
import com.phonedeck.app.data.transport.SavedDeviceRegistry
import com.phonedeck.app.data.transport.SavedMacDevice
import com.phonedeck.app.data.transport.ScreenFrameDecoder
import com.phonedeck.app.data.transport.TelemetryFrame
import com.phonedeck.app.ui.components.ScreenViewportMath
import java.io.File
import java.nio.ByteBuffer
import okio.Buffer
import okio.ByteString
import okio.ByteString.Companion.of
import okio.ByteString.Companion.toByteString
import org.junit.Assert.assertArrayEquals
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
    fun copiesH264PayloadWithoutSubstringAndKeepsPacketBytes() {
        val payload = ByteArray(9000) { (it * 13).toByte() }
        val packetBytes = ByteArray(8 + payload.size)
        packetBytes[0] = 0x50
        packetBytes[1] = 0x44
        packetBytes[2] = 0x02
        packetBytes[3] = 0x01
        packetBytes[4] = 0x06
        packetBytes[5] = 0x40
        packetBytes[6] = 0x04
        packetBytes[7] = 0x10
        System.arraycopy(payload, 0, packetBytes, 8, payload.size)

        val contiguous = packetBytes.toByteString()
        val segmented = segmentedCopy(packetBytes)
        val expected = contiguous.substring(ScreenFrameDecoder.HEADER_SIZE).toByteArray()

        assertArrayEquals(expected, copyPayload(contiguous, ScreenFrameDecoder.HEADER_SIZE))
        assertArrayEquals(expected, copyPayload(segmented, ScreenFrameDecoder.HEADER_SIZE))

        val heapDest = ByteBuffer.allocate(payload.size)
        copyPayloadToBuffer(contiguous, ScreenFrameDecoder.HEADER_SIZE, heapDest)
        assertArrayEquals(expected, heapDest.array())

        val directDest = ByteBuffer.allocateDirect(payload.size)
        copyPayloadToBuffer(segmented, ScreenFrameDecoder.HEADER_SIZE, directDest)
        val directOut = ByteArray(payload.size)
        directDest.flip()
        directDest.get(directOut)
        assertArrayEquals(expected, directOut)

        val unit = com.phonedeck.app.data.transport.H264AccessUnit(
            width = 1600,
            height = 1040,
            isKeyframe = true,
            packet = segmented
        )
        assertEquals(payload.size, unit.payloadSize)
        assertTrue(unit.packet === segmented)
    }

    private fun copyPayload(packet: ByteString, offset: Int): ByteArray {
        val length = packet.size - offset
        val out = ByteArray(length)
        if (length > 0) {
            packet.copyInto(offset, out, 0, length)
        }
        return out
    }

    private fun copyPayloadToBuffer(packet: ByteString, offset: Int, dest: ByteBuffer) {
        val length = packet.size - offset
        dest.clear()
        if (dest.hasArray() && !dest.isReadOnly) {
            packet.copyInto(offset, dest.array(), dest.arrayOffset() + dest.position(), length)
            dest.position(dest.position() + length)
            return
        }
        if (packet.javaClass == ByteString::class.java) {
            val view = packet.asByteBuffer()
            view.position(offset)
            view.limit(offset + length)
            dest.put(view)
            return
        }
        val scratch = ByteArray(length)
        packet.copyInto(offset, scratch, 0, length)
        dest.put(scratch, 0, length)
    }

    private fun segmentedCopy(bytes: ByteArray): ByteString {
        val buffer = Buffer()
        var offset = 0
        while (offset < bytes.size) {
            val count = minOf(4096, bytes.size - offset)
            buffer.write(bytes, offset, count)
            offset += count
        }
        return buffer.snapshot()
    }

    @Test
    fun centersAnyTappedTextboxAboveKeyboardAndInvertsTouchAccurately() {
        val cw = 2340f
        val ch = 1080f
        val topBarPx = 126f
        val coveredBottom = 760f
        val expectedVisibleCenterY = (topBarPx + (ch - coveredBottom)) / 2f

        for (ny in listOf(0.06, 0.50, 0.92)) {
            val tf = ScreenViewportMath.computeKeyboardFocusTransform(
                targetNormY = ny,
                containerWidth = cw,
                containerHeight = ch,
                videoWidth = 1600,
                videoHeight = 1040,
                topBarPx = topBarPx,
                keyboardCoveredBottomPx = coveredBottom
            )
            assertEquals(1.0f, tf.zoom, 0.001f)
            val (renderedX, renderedY) = ScreenViewportMath.normalizedToScreen(
                nx = 0.5,
                ny = ny,
                containerWidth = cw,
                containerHeight = ch,
                videoWidth = 1600,
                videoHeight = 1040,
                panY = tf.panY
            )
            assertEquals("Textbox at ny=$ny must center between top bar and keyboard", expectedVisibleCenterY, renderedY, 1.5f)

            val (roundTripX, roundTripY) = ScreenViewportMath.screenToNormalized(
                screenX = renderedX,
                screenY = renderedY,
                containerWidth = cw,
                containerHeight = ch,
                videoWidth = 1600,
                videoHeight = 1040,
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

    @Test
    fun deduplicatesSavedMacsAndResolvesUsbToLanFallback() {
        val legacy = SavedMacDevice(
            id = SavedDeviceRegistry.LEGACY_MIGRATED_ID,
            hostName = "Paired Mac",
            lanHost = null,
            port = 7742,
            lastConnectedAtMs = 100L,
            encryptedToken = "enc-old"
        )
        val macAFirst = SavedMacDevice(
            id = SavedDeviceRegistry.normalizeId("Akshat's MacBook Pro", "192.168.1.12"),
            hostName = "Akshat's MacBook Pro",
            chipName = "Apple M3 Pro",
            lanHost = "192.168.1.12",
            port = 7742,
            lastTransport = "USB",
            lastConnectedAtMs = 200L,
            encryptedToken = "enc-a1"
        )
        val afterFirst = SavedDeviceRegistry.upsert(listOf(legacy), macAFirst)
        assertEquals(1, afterFirst.size)
        assertEquals("Akshat's MacBook Pro", afterFirst[0].hostName)
        assertEquals("192.168.1.12", afterFirst[0].lanHost)

        // Add a second distinct Mac, then reconnect to Mac A over USB (with lanHost=null) — must deduplicate,
        // preserve Mac A's known lanHost, and bubble Mac A back to the top by recency.
        val macB = SavedMacDevice(
            id = SavedDeviceRegistry.normalizeId("Studio Mac Mini", "192.168.1.44"),
            hostName = "Studio Mac Mini",
            chipName = "Apple M4",
            lanHost = "192.168.1.44",
            port = 7742,
            lastTransport = "LAN",
            lastConnectedAtMs = 300L,
            encryptedToken = "enc-b1"
        )
        val twoMacs = SavedDeviceRegistry.upsert(afterFirst, macB)
        assertEquals(2, twoMacs.size)
        assertEquals("Studio Mac Mini", twoMacs[0].hostName)

        val macAReconnectUsb = macAFirst.copy(lanHost = null, lastConnectedAtMs = 400L, encryptedToken = "enc-a2")
        val updated = SavedDeviceRegistry.upsert(twoMacs, macAReconnectUsb)
        assertEquals(2, updated.size)
        assertEquals("Akshat's MacBook Pro", updated[0].hostName)
        assertEquals("192.168.1.12", updated[0].lanHost)
        assertEquals("enc-a2", updated[0].encryptedToken)

        // Live Bonjour/NSD IP must override stale saved DHCP IP for LAN fallback.
        val discovered = listOf(
            DiscoveredMac(name = "Akshat's MacBook Pro", host = "192.168.1.99", port = 7742),
            DiscoveredMac(name = "Work MacBook Air", host = "192.168.1.77", port = 7742)
        )
        val lanCandidate = SavedDeviceRegistry.resolveLanCandidate(updated[0], discovered)
        assertNotNull(lanCandidate)
        assertEquals("192.168.1.99", lanCandidate!!.host)
        assertTrue(lanCandidate.fromBonjour)

        // Saved LAN fallback still works when Bonjour hasn't resolved yet.
        val fallbackNoNsd = SavedDeviceRegistry.resolveLanCandidate(updated[1], emptyList())
        assertNotNull(fallbackNoNsd)
        assertEquals("192.168.1.44", fallbackNoNsd!!.host)
        assertEquals(false, fallbackNoNsd.fromBonjour)

        // Loopback must never be treated as a LAN fallback candidate.
        assertNull(SavedDeviceRegistry.sanitizeLanHost("127.0.0.1"))
        assertNull(SavedDeviceRegistry.sanitizeLanHost("localhost"))

        // Nearby unsaved list excludes already-saved Macs.
        val unsaved = SavedDeviceRegistry.nearbyUnsaved(updated, discovered)
        assertEquals(1, unsaved.size)
        assertEquals("Work MacBook Air", unsaved[0].name)
    }

    @Test
    fun decodesAuthOkWithOptionalLanHost() {
        val raw = """{"v":1,"type":"auth_ok","payload":{"token":"tok","hostName":"MacBook Pro","chipName":"Apple M3 Pro","pCoreCount":5,"eCoreCount":6,"totalRamBytes":19327352832,"lanHost":"192.168.1.25"}}"""
        val decoded = ProtocolCodec.decode(raw) as? IncomingMessage.AuthOk
        assertNotNull(decoded)
        assertEquals("192.168.1.25", decoded!!.payload.lanHost)
    }

    @Test
    fun encodesAndDecodesBinaryFileChunkHeaderAndFileMessages() {
        val tid = java.util.UUID.fromString("12345678-9abc-def0-1234-56789abcdef0")
        val payload = ByteArray(256) { (it * 7).toByte() }
        val encoded = FileTransferCodec.encode(tid, seq = 42L, isFinal = true, payload = payload)
        assertTrue(FileTransferCodec.isFileChunkPacket(encoded))
        assertEquals(FileTransferCodec.HEADER_SIZE + payload.size, encoded.size)

        val decoded = FileTransferCodec.decode(encoded)
        assertNotNull(decoded)
        assertEquals(tid, decoded!!.transferId)
        assertEquals(42L, decoded.seq)
        assertTrue(decoded.isFinal)
        assertTrue(payload.contentEquals(decoded.payload))

        val segmented = segmentedCopy(encoded.toByteArray())
        val decodedSegmented = FileTransferCodec.decode(segmented)
        assertNotNull(decodedSegmented)
        assertEquals(tid, decodedSegmented!!.transferId)
        assertEquals(42L, decodedSegmented.seq)
        assertTrue(decodedSegmented.isFinal)
        assertTrue(payload.contentEquals(decodedSegmented.payload))

        val unsignedSeq = 0xFFFF_FFFFL
        val unsignedPacket = FileTransferCodec.encode(tid, seq = unsignedSeq, isFinal = false, payload = payload)
        val unsignedDecoded = FileTransferCodec.decode(unsignedPacket)
        assertNotNull(unsignedDecoded)
        assertEquals(unsignedSeq, unsignedDecoded!!.seq)
        assertEquals(false, unsignedDecoded.isFinal)

        val emptyFinal = FileTransferCodec.encode(tid, seq = 7L, isFinal = true, payload = ByteArray(0), length = 0)
        val emptyDecoded = FileTransferCodec.decode(emptyFinal)
        assertNotNull(emptyDecoded)
        assertEquals(7L, emptyDecoded!!.seq)
        assertTrue(emptyDecoded.isFinal)
        assertEquals(0, emptyDecoded.payload.size)
        assertEquals(FileTransferCodec.HEADER_SIZE, emptyFinal.size)

        val offerRaw = """{"v":1,"type":"file_offer","payload":{"transferId":"$tid","fileName":"report.pdf","sizeBytes":1048576,"mimeType":"application/pdf","sha256":"abc123","direction":"mac_to_phone"}}"""
        val offerMsg = ProtocolCodec.decode(offerRaw) as? IncomingMessage.FileOffer
        assertNotNull(offerMsg)
        assertEquals("report.pdf", offerMsg!!.payload.fileName)
        assertEquals(1048576L, offerMsg.payload.sizeBytes)
    }
}
