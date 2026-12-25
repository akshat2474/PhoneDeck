package com.phonedeck.app.data.transport

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import com.phonedeck.app.data.protocol.FileCancelPayload
import com.phonedeck.app.data.protocol.FileChunkAckPayload
import com.phonedeck.app.data.protocol.FileCompletePayload
import com.phonedeck.app.data.protocol.FileOfferPayload
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okio.ByteString
import okio.ByteString.Companion.toByteString

enum class FileTransferStatus {
    ACTIVE,
    COMPLETED,
    FAILED,
    CANCELLED
}

data class FileTransferRecord(
    val transferId: String,
    val fileName: String,
    val mimeType: String,
    val direction: String, // "phone_to_mac" | "mac_to_phone"
    val totalBytes: Long,
    val transferredBytes: Long = 0L,
    val speedBytesPerSec: Long = 0L,
    val status: FileTransferStatus = FileTransferStatus.ACTIVE,
    val sha256Verified: Boolean = false,
    val savedUri: String? = null,
    val savedPathLabel: String? = null,
    val error: String? = null
)

data class DecodedFileChunk(
    val transferId: UUID,
    val seq: Long,
    val isFinal: Boolean,
    val payload: ByteArray
)

/**
 * 24-byte big-endian binary framing for raw WebSocket file chunks (frame type 0x03),
 * matching Swift BinaryFileChunkCodec byte-for-byte.
 */
object FileTransferCodec {
    const val FRAME_TYPE_FILE_CHUNK: Byte = 0x03
    const val FLAG_FINAL: Byte = 0x01
    const val HEADER_SIZE = 24
    const val CHUNK_SIZE = 128 * 1024 // 128 KB

    fun isFileChunkPacket(bytes: ByteString): Boolean {
        return bytes.size >= HEADER_SIZE && bytes[0] == FRAME_TYPE_FILE_CHUNK
    }

    fun encode(transferId: UUID, seq: Long, isFinal: Boolean, payload: ByteArray, length: Int = payload.size): ByteString {
        val out = ByteArray(HEADER_SIZE + length)
        val header = ByteBuffer.wrap(out, 0, HEADER_SIZE)
        header.put(FRAME_TYPE_FILE_CHUNK)
        header.put(if (isFinal) FLAG_FINAL else 0x00)
        header.putShort(0)
        header.putLong(transferId.mostSignificantBits)
        header.putLong(transferId.leastSignificantBits)
        header.putInt(seq.toInt())
        System.arraycopy(payload, 0, out, HEADER_SIZE, length)
        return out.toByteString(0, out.size)
    }

    fun decode(bytes: ByteString): DecodedFileChunk? {
        if (!isFileChunkPacket(bytes)) return null
        val header = ByteArray(HEADER_SIZE)
        bytes.copyInto(offset = 0, target = header, targetOffset = 0, byteCount = HEADER_SIZE)
        val buf = ByteBuffer.wrap(header)
        val frameType = buf.get()
        if (frameType != FRAME_TYPE_FILE_CHUNK) return null
        val flags = buf.get()
        val isFinal = (flags.toInt() and FLAG_FINAL.toInt()) != 0
        buf.short // reserved
        val msb = buf.long
        val lsb = buf.long
        val seq = buf.int.toLong() and 0xFFFF_FFFFL
        val payloadLen = bytes.size - HEADER_SIZE
        val payload = ByteArray(payloadLen)
        if (payloadLen > 0) {
            bytes.copyInto(offset = HEADER_SIZE, target = payload, targetOffset = 0, byteCount = payloadLen)
        }
        return DecodedFileChunk(
            transferId = UUID(msb, lsb),
            seq = seq,
            isFinal = isFinal,
            payload = payload
        )
    }
}

/**
 * Streaming Mac <-> Android file transfer engine with SHA-256 verification,
 * MediaStore.Downloads/PhoneDeck scoped storage writes, and flow-controlled binary chunks.
 */
class FileTransferEngine(
    private val context: Context,
    private val scope: CoroutineScope,
    private val sendJson: (type: String, payload: Any) -> Boolean,
    private val sendBinary: (ByteString) -> Boolean,
    private val socketQueueSize: () -> Long,
    private val onRecordsChanged: (List<FileTransferRecord>) -> Unit,
    private val onToast: (String) -> Unit
) {
    private data class IncomingSession(
        val offer: FileOfferPayload,
        val tempFile: File,
        val output: FileOutputStream,
        val digest: MessageDigest,
        val startedMs: Long,
        var receivedBytes: Long = 0L,
        var nextExpectedSeq: Long = 0L,
        var chunksSinceAck: Int = 0
    )

    private val prefs = context.getSharedPreferences("phonedeck_files", Context.MODE_PRIVATE)
    private val lock = Any()
    private val incoming = ConcurrentHashMap<UUID, IncomingSession>()
    private val cancelledIds = ConcurrentHashMap.newKeySet<String>()
    private val records = mutableListOf<FileTransferRecord>()

    fun phoneDestinationLabel(): String {
        return prefs.getString(KEY_PHONE_DEST_LABEL, DEFAULT_PHONE_DEST_LABEL)
            ?.takeIf { it.isNotBlank() }
            ?: DEFAULT_PHONE_DEST_LABEL
    }

    fun hasCustomPhoneDestination(): Boolean {
        return !prefs.getString(KEY_PHONE_DEST_TREE_URI, null).isNullOrBlank()
    }

    fun setPhoneDestinationTree(treeUri: Uri?): String {
        if (treeUri == null) {
            prefs.edit()
                .remove(KEY_PHONE_DEST_TREE_URI)
                .remove(KEY_PHONE_DEST_LABEL)
                .apply()
            return DEFAULT_PHONE_DEST_LABEL
        }
        runCatching {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            context.contentResolver.takePersistableUriPermission(treeUri, flags)
        }
        val label = formatTreeUriLabel(treeUri)
        prefs.edit()
            .putString(KEY_PHONE_DEST_TREE_URI, treeUri.toString())
            .putString(KEY_PHONE_DEST_LABEL, label)
            .apply()
        return label
    }

    fun sendFileUri(uri: Uri, destinationDir: String? = null) {
        scope.launch(Dispatchers.IO) {
            runCatching { streamUriToMac(uri, destinationDir) }.onFailure { err ->
                onToast("Send failed: ${err.message ?: "I/O error"}")
            }
        }
    }

    fun handleIncomingOffer(offer: FileOfferPayload) {
        scope.launch(Dispatchers.IO) {
            val uuid = runCatching { UUID.fromString(offer.transferId) }.getOrNull() ?: return@launch
            val cacheDir = File(context.cacheDir, "phonedeck_transfers").apply { mkdirs() }
            val tempFile = File(cacheDir, "${uuid}.part")
            val output = runCatching { FileOutputStream(tempFile) }.getOrNull()
            if (output == null) {
                sendJson("file_complete", FileCompletePayload(offer.transferId, ok = false, error = "Cache write error"))
                return@launch
            }
            val session = IncomingSession(
                offer = offer,
                tempFile = tempFile,
                output = output,
                digest = MessageDigest.getInstance("SHA-256"),
                startedMs = System.currentTimeMillis()
            )
            incoming[uuid] = session
            upsertRecord(
                FileTransferRecord(
                    transferId = offer.transferId,
                    fileName = offer.fileName,
                    mimeType = offer.mimeType,
                    direction = "mac_to_phone",
                    totalBytes = offer.sizeBytes,
                    transferredBytes = 0L,
                    status = FileTransferStatus.ACTIVE
                )
            )
            onToast("Receiving ${offer.fileName}…")
        }
    }

    fun handleIncomingBinaryChunk(bytes: ByteString) {
        val chunk = FileTransferCodec.decode(bytes) ?: return
        scope.launch(Dispatchers.IO) {
            processIncomingChunk(chunk)
        }
    }

    fun handleIncomingAck(ack: FileChunkAckPayload) {
        updateRecord(ack.transferId) { rec ->
            if (rec.status == FileTransferStatus.ACTIVE && ack.receivedBytes > rec.transferredBytes) {
                rec.copy(transferredBytes = ack.receivedBytes)
            } else {
                rec
            }
        }
    }

    fun handleIncomingComplete(done: FileCompletePayload) {
        updateRecord(done.transferId) { rec ->
            if (done.ok) {
                rec.copy(
                    transferredBytes = rec.totalBytes,
                    status = FileTransferStatus.COMPLETED,
                    sha256Verified = done.sha256Verified,
                    savedPathLabel = done.savedPath ?: "~/Downloads/PhoneDeck/${rec.fileName}",
                    error = null
                )
            } else {
                rec.copy(
                    status = FileTransferStatus.FAILED,
                    error = done.error ?: "Transfer failed"
                )
            }
        }
        val rec = snapshotRecords().firstOrNull { it.transferId == done.transferId }
        if (rec != null) {
            onToast(if (done.ok) "Sent ${rec.fileName} to Mac" else "Transfer failed: ${done.error ?: rec.fileName}")
        }
    }

    fun handleIncomingCancel(cancel: FileCancelPayload) {
        cancelledIds.add(cancel.transferId)
        val uuid = runCatching { UUID.fromString(cancel.transferId) }.getOrNull()
        if (uuid != null) {
            cleanupIncoming(uuid)
        }
        updateRecord(cancel.transferId) {
            it.copy(status = FileTransferStatus.CANCELLED, error = cancel.reason)
        }
    }

    fun cancelTransfer(transferId: String) {
        cancelledIds.add(transferId)
        sendJson("file_cancel", FileCancelPayload(transferId = transferId, reason = "Cancelled by user"))
        val uuid = runCatching { UUID.fromString(transferId) }.getOrNull()
        if (uuid != null) cleanupIncoming(uuid)
        updateRecord(transferId) {
            it.copy(status = FileTransferStatus.CANCELLED, error = "Cancelled")
        }
    }

    private fun processIncomingChunk(chunk: DecodedFileChunk) {
        val session = incoming[chunk.transferId] ?: return
        synchronized(session) {
            if (chunk.seq != session.nextExpectedSeq) {
                cleanupIncoming(chunk.transferId)
                sendJson(
                    "file_complete",
                    FileCompletePayload(chunk.transferId.toString(), ok = false, error = "Chunk sequence mismatch")
                )
                updateRecord(session.offer.transferId) {
                    it.copy(status = FileTransferStatus.FAILED, error = "Out-of-order chunk")
                }
                return
            }

            try {
                if (chunk.payload.isNotEmpty()) {
                    session.output.write(chunk.payload)
                    session.digest.update(chunk.payload)
                    session.receivedBytes += chunk.payload.size
                }
                session.nextExpectedSeq += 1
                session.chunksSinceAck += 1

                val elapsedSec = ((System.currentTimeMillis() - session.startedMs).coerceAtLeast(100L)) / 1000.0
                val speed = (session.receivedBytes / elapsedSec).toLong()
                val done = chunk.isFinal || (session.offer.sizeBytes > 0 && session.receivedBytes >= session.offer.sizeBytes)

                if (done) {
                    session.output.flush()
                    session.output.close()
                    incoming.remove(chunk.transferId)

                    val actualSha = session.digest.digest().joinToString("") { "%02x".format(it) }
                    val expectedSha = session.offer.sha256.trim().lowercase()
                    val shaOk = expectedSha.isEmpty() || actualSha == expectedSha
                    if (!shaOk) {
                        session.tempFile.delete()
                        sendJson(
                            "file_complete",
                            FileCompletePayload(session.offer.transferId, ok = false, sha256Verified = false, error = "SHA-256 mismatch")
                        )
                        updateRecord(session.offer.transferId) {
                            it.copy(status = FileTransferStatus.FAILED, error = "SHA-256 mismatch")
                        }
                        onToast("Integrity check failed for ${session.offer.fileName}")
                        return
                    }

                    val (savedUri, displayLabel) = persistToDestination(
                        tempFile = session.tempFile,
                        fileName = sanitizeName(session.offer.fileName),
                        mimeType = session.offer.mimeType
                    )
                    session.tempFile.delete()

                    sendJson(
                        "file_complete",
                        FileCompletePayload(
                            transferId = session.offer.transferId,
                            ok = true,
                            savedPath = displayLabel,
                            sha256Verified = true
                        )
                    )
                    updateRecord(session.offer.transferId) {
                        it.copy(
                            transferredBytes = session.receivedBytes,
                            speedBytesPerSec = speed,
                            status = FileTransferStatus.COMPLETED,
                            sha256Verified = true,
                            savedUri = savedUri?.toString(),
                            savedPathLabel = displayLabel
                        )
                    }
                    onToast("Saved ${session.offer.fileName} to ${phoneDestinationLabel()}")
                } else if (session.chunksSinceAck >= 4) {
                    session.chunksSinceAck = 0
                    sendJson(
                        "file_chunk_ack",
                        FileChunkAckPayload(
                            transferId = session.offer.transferId,
                            receivedBytes = session.receivedBytes,
                            nextSeq = session.nextExpectedSeq
                        )
                    )
                    updateRecord(session.offer.transferId) {
                        it.copy(transferredBytes = session.receivedBytes, speedBytesPerSec = speed)
                    }
                }
            } catch (e: Exception) {
                cleanupIncoming(chunk.transferId)
                sendJson(
                    "file_complete",
                    FileCompletePayload(session.offer.transferId, ok = false, error = e.message ?: "Write error")
                )
                updateRecord(session.offer.transferId) {
                    it.copy(status = FileTransferStatus.FAILED, error = e.message ?: "Write error")
                }
            }
        }
    }

    private suspend fun streamUriToMac(uri: Uri, destinationDir: String? = null) {
        val meta = resolveUriMetadata(uri)
        val transferUuid = UUID.randomUUID()
        val transferId = transferUuid.toString()

        upsertRecord(
            FileTransferRecord(
                transferId = transferId,
                fileName = meta.name,
                mimeType = meta.mimeType,
                direction = "phone_to_mac",
                totalBytes = meta.sizeBytes,
                transferredBytes = 0L,
                status = FileTransferStatus.ACTIVE
            )
        )

        val sha256 = computeUriSha256(uri)
        val offer = FileOfferPayload(
            transferId = transferId,
            fileName = meta.name,
            sizeBytes = meta.sizeBytes,
            mimeType = meta.mimeType,
            sha256 = sha256,
            direction = "phone_to_mac",
            destinationDir = destinationDir?.takeIf { it.isNotBlank() }
        )
        if (!sendJson("file_offer", offer)) {
            updateRecord(transferId) { it.copy(status = FileTransferStatus.FAILED, error = "Not connected to Mac") }
            onToast("Connect to Mac first to send files")
            return
        }

        val startedMs = System.currentTimeMillis()
        val buffer = ByteArray(FileTransferCodec.CHUNK_SIZE)
        var seq = 0L
        var sentBytes = 0L

        context.contentResolver.openInputStream(uri)?.use { input ->
            if (meta.sizeBytes == 0L) {
                val packet = FileTransferCodec.encode(transferUuid, 0L, isFinal = true, payload = ByteArray(0), length = 0)
                sendBinary(packet)
                return
            }

            while (true) {
                if (cancelledIds.remove(transferId)) return
                val read = input.read(buffer)
                if (read <= 0) break

                sentBytes += read
                val isFinal = sentBytes >= meta.sizeBytes
                val packet = FileTransferCodec.encode(transferUuid, seq, isFinal = isFinal, payload = buffer, length = read)

                // Backpressure: keep OkHttp write queue bounded below 1.5 MB
                var waitGuard = 0
                while (socketQueueSize() > 1_500_000L && waitGuard < 200) {
                    delay(15)
                    waitGuard++
                }
                if (!sendBinary(packet)) {
                    updateRecord(transferId) { it.copy(status = FileTransferStatus.FAILED, error = "Connection dropped") }
                    return
                }
                seq++

                if (seq % 4L == 0L || isFinal) {
                    val elapsedSec = ((System.currentTimeMillis() - startedMs).coerceAtLeast(100L)) / 1000.0
                    val speed = (sentBytes / elapsedSec).toLong()
                    updateRecord(transferId) {
                        it.copy(transferredBytes = sentBytes, speedBytesPerSec = speed)
                    }
                }
                if (isFinal) break
            }
        } ?: run {
            updateRecord(transferId) { it.copy(status = FileTransferStatus.FAILED, error = "Could not open file") }
        }
    }

    private data class UriMeta(val name: String, val sizeBytes: Long, val mimeType: String)

    private fun resolveUriMetadata(uri: Uri): UriMeta {
        var name = "file"
        var size = -1L
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
                if (nameIdx >= 0 && !c.isNull(nameIdx)) name = c.getString(nameIdx)
                if (sizeIdx >= 0 && !c.isNull(sizeIdx)) size = c.getLong(sizeIdx)
            }
        }
        if (size < 0L) {
            size = context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: 0L
        }
        val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
        return UriMeta(sanitizeName(name), size.coerceAtLeast(0L), mime)
    }

    private fun computeUriSha256(uri: Uri): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(128 * 1024)
        context.contentResolver.openInputStream(uri)?.use { input ->
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun persistToDestination(tempFile: File, fileName: String, mimeType: String): Pair<Uri?, String> {
        val customUriStr = prefs.getString(KEY_PHONE_DEST_TREE_URI, null)
        if (!customUriStr.isNullOrBlank()) {
            val saved = runCatching {
                val treeUri = Uri.parse(customUriStr)
                val treeDocId = DocumentsContract.getTreeDocumentId(treeUri)
                val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocId)
                val createdUri = DocumentsContract.createDocument(
                    context.contentResolver,
                    parentDocUri,
                    mimeType.ifBlank { "application/octet-stream" },
                    fileName
                ) ?: return@runCatching null
                context.contentResolver.openOutputStream(createdUri, "w")?.use { out ->
                    FileInputStream(tempFile).use { input -> input.copyTo(out, 128 * 1024) }
                }
                createdUri to "${phoneDestinationLabel()}/$fileName"
            }.getOrNull()
            if (saved != null) return saved
        }
        return persistToDownloads(tempFile, fileName, mimeType)
    }

    private fun formatTreeUriLabel(treeUri: Uri): String {
        val docId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull().orEmpty()
        if (docId.isBlank()) return "Custom folder"
        val afterColon = docId.substringAfter(':', docId).trim('/')
        if (afterColon.isEmpty()) return "Internal storage"
        return when {
            afterColon.equals("Download", ignoreCase = true) -> "Downloads"
            afterColon.startsWith("Download/", ignoreCase = true) ->
                "Downloads/" + afterColon.substringAfter('/')
            else -> afterColon
        }
    }

    private fun persistToDownloads(tempFile: File, fileName: String, mimeType: String): Pair<Uri?, String> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/PhoneDeck")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val inserted = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            if (inserted != null) {
                resolver.openOutputStream(inserted)?.use { out ->
                    FileInputStream(tempFile).use { input -> input.copyTo(out, 128 * 1024) }
                }
                val doneValues = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                resolver.update(inserted, doneValues, null, null)
                return inserted to "Downloads/PhoneDeck/$fileName"
            }
        }
        val fallbackDir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "PhoneDeck").apply { mkdirs() }
        val target = File(fallbackDir, fileName)
        tempFile.copyTo(target, overwrite = true)
        return Uri.fromFile(target) to "Downloads/PhoneDeck/$fileName"
    }

    private fun cleanupIncoming(uuid: UUID) {
        val session = incoming.remove(uuid) ?: return
        runCatching { session.output.close() }
        runCatching { session.tempFile.delete() }
    }

    private fun sanitizeName(raw: String): String {
        val base = raw.substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("[\\\\/:*?\"<>|\\x00\\n\\r]"), "_")
            .trim('.', ' ')
        return base.ifEmpty { "PhoneDeck-File" }.take(180)
    }

    private fun upsertRecord(record: FileTransferRecord) {
        val snapshot = synchronized(lock) {
            records.removeAll { it.transferId == record.transferId }
            records.add(0, record)
            if (records.size > 20) {
                records.subList(20, records.size).clear()
            }
            records.toList()
        }
        onRecordsChanged(snapshot)
    }

    private fun updateRecord(transferId: String, transform: (FileTransferRecord) -> FileTransferRecord) {
        val snapshot = synchronized(lock) {
            val idx = records.indexOfFirst { it.transferId == transferId }
            if (idx >= 0) {
                records[idx] = transform(records[idx])
            }
            records.toList()
        }
        onRecordsChanged(snapshot)
    }

    private fun snapshotRecords(): List<FileTransferRecord> = synchronized(lock) { records.toList() }

    companion object {
        private const val KEY_PHONE_DEST_TREE_URI = "phone_dest_tree_uri"
        private const val KEY_PHONE_DEST_LABEL = "phone_dest_label"
        private const val DEFAULT_PHONE_DEST_LABEL = "Downloads/PhoneDeck"
    }
}
