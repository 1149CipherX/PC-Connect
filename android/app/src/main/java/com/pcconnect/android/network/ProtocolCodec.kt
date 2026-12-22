package com.pcconnect.android.network

import org.json.JSONObject
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

object ProtocolCodec {
    const val MAX_CONTROL_BYTES = 256 * 1024
    const val MAX_MEDIA_BYTES = 8 * 1024 * 1024
    const val FRAME_SCREEN_JPEG: Byte = 0x01
    const val FRAME_AUDIO_PCM16: Byte = 0x02
    const val FRAME_FILE_CHUNK: Byte = 0x03
    const val FRAME_FILE_COMPLETE: Byte = 0x04
    const val FRAME_CONTROL_JSON: Byte = 0x10

    sealed interface MediaPacket {
        data class ControlJson(val json: JSONObject) : MediaPacket
        data class ScreenFrame(val width: Int, val height: Int, val jpegBytes: ByteArray) : MediaPacket
        data class AudioChunk(
            val sampleRate: Int,
            val channels: Int,
            val bitsPerSample: Int,
            val pcmBytes: ByteArray,
        ) : MediaPacket

        data class FileChunk(val fileId: String, val offset: Long, val data: ByteArray) : MediaPacket
        data class FileComplete(val fileId: String, val sha256Hex: String) : MediaPacket
    }

    @Synchronized
    fun writeJsonFrame(out: OutputStream, json: JSONObject) {
        val bytes = json.toString().toByteArray(Charsets.UTF_8)
        if (bytes.size > MAX_CONTROL_BYTES) {
            throw IOException("Control packet exceeds maximum allowed size.")
        }
        val packet = ByteBuffer.allocate(4 + bytes.size).order(ByteOrder.BIG_ENDIAN)
        packet.putInt(bytes.size)
        packet.put(bytes)
        out.write(packet.array())
        out.flush()
    }

    @Synchronized
    fun writeTaggedControlFrame(out: OutputStream, json: JSONObject) {
        val bytes = json.toString().toByteArray(Charsets.UTF_8)
        if (bytes.size > MAX_CONTROL_BYTES) {
            throw IOException("Control packet exceeds maximum allowed size.")
        }
        val packet = ByteBuffer.allocate(5 + bytes.size).order(ByteOrder.BIG_ENDIAN)
        packet.put(FRAME_CONTROL_JSON)
        packet.putInt(bytes.size)
        packet.put(bytes)
        out.write(packet.array())
        out.flush()
    }

    @Synchronized
    fun writeTaggedBinaryFrame(out: OutputStream, frameType: Byte, payload: ByteArray) {
        if (payload.size > MAX_MEDIA_BYTES) {
            throw IOException("Media packet exceeds maximum allowed size.")
        }
        val packet = ByteBuffer.allocate(5 + payload.size).order(ByteOrder.BIG_ENDIAN)
        packet.put(frameType)
        packet.putInt(payload.size)
        packet.put(payload)
        out.write(packet.array())
        out.flush()
    }

    fun buildFileChunkPayload(fileId: String, offset: Long, data: ByteArray, length: Int = data.size): ByteArray {
        val idBytes = fileId.toByteArray(Charsets.UTF_8)
        val safeLen = length.coerceIn(0, data.size)
        val buf = ByteBuffer.allocate(4 + idBytes.size + 8 + safeLen).order(ByteOrder.BIG_ENDIAN)
        buf.putInt(idBytes.size)
        buf.put(idBytes)
        buf.putLong(offset)
        buf.put(data, 0, safeLen)
        return buf.array()
    }

    fun buildFileCompletePayload(fileId: String, sha256Hex: String): ByteArray {
        val idBytes = fileId.toByteArray(Charsets.UTF_8)
        val shaBytes = sha256Hex.toByteArray(Charsets.US_ASCII)
        val buf = ByteBuffer.allocate(4 + idBytes.size + shaBytes.size).order(ByteOrder.BIG_ENDIAN)
        buf.putInt(idBytes.size)
        buf.put(idBytes)
        buf.put(shaBytes)
        return buf.array()
    }

    fun readJsonFrame(input: InputStream): JSONObject? {
        val dis = DataInputStream(input)
        val length = try {
            dis.readInt()
        } catch (_: EOFException) {
            return null
        }
        if (length <= 0 || length > MAX_CONTROL_BYTES) {
            throw IOException("Invalid control packet length: $length")
        }
        val payload = ByteArray(length)
        dis.readFully(payload)
        return JSONObject(String(payload, Charsets.UTF_8))
    }

    fun readMediaFrame(input: InputStream): MediaPacket? {
        val dis = DataInputStream(input)
        val type = try {
            dis.readByte()
        } catch (_: EOFException) {
            return null
        }
        val length = dis.readInt()
        if (length <= 0 || length > MAX_MEDIA_BYTES) {
            throw IOException("Invalid media frame length: $length")
        }
        val payload = ByteArray(length)
        dis.readFully(payload)
        val buf = ByteBuffer.wrap(payload).order(ByteOrder.BIG_ENDIAN)

        return when (type) {
            FRAME_CONTROL_JSON -> {
                if (payload.size > MAX_CONTROL_BYTES) {
                    throw IOException("Invalid control frame size: ${payload.size}")
                }
                MediaPacket.ControlJson(JSONObject(String(payload, Charsets.UTF_8)))
            }
            FRAME_SCREEN_JPEG -> {
                if (payload.size < 8) throw IOException("Truncated screen frame.")
                val width = buf.int
                val height = buf.int
                val jpeg = ByteArray(payload.size - 8)
                buf.get(jpeg)
                MediaPacket.ScreenFrame(width, height, jpeg)
            }
            FRAME_AUDIO_PCM16 -> {
                if (payload.size < 8) throw IOException("Truncated audio chunk.")
                val sampleRate = buf.int
                val channels = buf.short.toInt()
                val bits = buf.short.toInt()
                val pcm = ByteArray(payload.size - 8)
                buf.get(pcm)
                MediaPacket.AudioChunk(sampleRate, channels, bits, pcm)
            }
            FRAME_FILE_CHUNK -> {
                if (payload.size < 12) throw IOException("Truncated file chunk.")
                val idLen = buf.int
                if (idLen <= 0 || idLen > 128 || payload.size < 4 + idLen + 8) {
                    throw IOException("Invalid file chunk id.")
                }
                val idBytes = ByteArray(idLen)
                buf.get(idBytes)
                val offset = buf.long
                val data = ByteArray(payload.size - 4 - idLen - 8)
                buf.get(data)
                MediaPacket.FileChunk(String(idBytes, Charsets.UTF_8), offset, data)
            }
            FRAME_FILE_COMPLETE -> {
                if (payload.size < 68) throw IOException("Truncated file completion packet.")
                val idLen = buf.int
                if (idLen <= 0 || idLen > 128 || payload.size < 4 + idLen + 64) {
                    throw IOException("Invalid file completion packet.")
                }
                val idBytes = ByteArray(idLen)
                buf.get(idBytes)
                val shaBytes = ByteArray(payload.size - 4 - idLen)
                buf.get(shaBytes)
                MediaPacket.FileComplete(
                    String(idBytes, Charsets.UTF_8),
                    String(shaBytes, Charsets.US_ASCII).uppercase(),
                )
            }
            else -> null
        }
    }

    fun sha256Hex(cert: X509Certificate): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(cert.encoded)
        return digest.joinToString("") { "%02X".format(it) }
    }

    fun createPinnedSocketFactory(
        expectedSha256: String?,
        observedSha256: AtomicReference<String?>? = null,
    ): SSLSocketFactory {
        val normalizedExpected = expectedSha256?.trim()?.uppercase()
        val trustManager = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit

            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                val leaf = chain?.firstOrNull()
                    ?: throw CertificateException("Server presented no certificate.")
                val actual = sha256Hex(leaf)
                observedSha256?.set(actual)
                if (normalizedExpected != null && actual != normalizedExpected) {
                    throw CertificateException("Host certificate fingerprint mismatch.")
                }
            }

            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }

        val context = SSLContext.getInstance("TLS")
        context.init(null, arrayOf<TrustManager>(trustManager), SecureRandom())
        return context.socketFactory
    }
}
