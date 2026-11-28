package com.yooseelite.app

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin

class YooseeIntercomClient {
    companion object {
        private const val SAMPLE_RATE = 8000
        private const val CHUNK_SIZE = 320 // 20ms of 16-bit mono @ 8kHz
        private const val FRAME_LEN = 332  // 12 padding + 320 PCM
    }

    @Volatile
    private var running = false
    private var workerThread: Thread? = null

    fun isActive(): Boolean = running

    @SuppressLint("MissingPermission")
    fun startMicTalk(ip: String, port: Int, onStatus: (String) -> Unit) {
        stop()
        running = true
        workerThread = Thread {
            var socket: Socket? = null
            var record: AudioRecord? = null
            try {
                socket = openAudioChannel(ip, port)
                val out = socket.getOutputStream()
                val minBuf = AudioRecord.getMinBufferSize(
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(CHUNK_SIZE * 4)

                record = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf
                )
                record.startRecording()
                onStatus("Đang nói qua camera...")

                val buf = ByteArray(CHUNK_SIZE)
                while (running) {
                    val read = record.read(buf, 0, CHUNK_SIZE)
                    if (read == CHUNK_SIZE) {
                        sendAudioFrame(out, buf)
                    }
                }
            } catch (e: Exception) {
                onStatus("Lỗi đàm thoại: ${e.message}")
            } finally {
                try { record?.stop(); record?.release() } catch (_: Exception) {}
                closeAudioChannel(socket, ip)
                running = false
            }
        }.apply { start() }
    }

    fun startSiren(ip: String, port: Int, onStatus: (String) -> Unit) {
        stop()
        running = true
        workerThread = Thread {
            var socket: Socket? = null
            try {
                socket = openAudioChannel(ip, port)
                val out = socket.getOutputStream()
                onStatus("Đang phát còi cảnh báo!")

                val buf = ByteArray(CHUNK_SIZE)
                var phase = 0.0
                var tick = 0
                while (running) {
                    // Dual-tone siren: alternates between 950Hz and 1500Hz
                    val freq = if ((tick / 15) % 2 == 0) 950.0 else 1500.0
                    val step = 2.0 * PI * freq / SAMPLE_RATE
                    for (i in 0 until CHUNK_SIZE / 2) {
                        val sample = (sin(phase) * 26000.0).toInt().toShort()
                        buf[i * 2] = (sample.toInt() and 0xFF).toByte()
                        buf[i * 2 + 1] = ((sample.toInt() shr 8) and 0xFF).toByte()
                        phase += step
                    }
                    sendAudioFrame(out, buf)
                    tick++
                    Thread.sleep(20)
                }
            } catch (e: Exception) {
                onStatus("Lỗi phát còi: ${e.message}")
            } finally {
                closeAudioChannel(socket, ip)
                running = false
            }
        }.apply { start() }
    }

    fun stop() {
        running = false
        workerThread?.interrupt()
        workerThread = null
    }

    private fun openAudioChannel(ip: String, port: Int): Socket {
        val sock = Socket()
        sock.connect(InetSocketAddress(ip, port), 3000)
        sock.soTimeout = 3000
        val cmd = "USER_CMD_SET rtsp://$ip/onvif0 RTSP/1.0\r\n" +
            "CSeq: 8\r\n" +
            "Content-length: strlen(Content-type)\r\n" +
            "Content-type: AudioCtlCmd:OPEN\r\n\r\n"
        sock.getOutputStream().write(cmd.toByteArray())
        sock.getOutputStream().flush()
        val respBuf = ByteArray(1024)
        val n = sock.getInputStream().read(respBuf)
        val resp = if (n > 0) String(respBuf, 0, n) else ""
        if (!resp.contains("200 OK")) {
            throw RuntimeException("Camera từ chối kênh loa: ${resp.lines().firstOrNull()}")
        }
        return sock
    }

    private fun sendAudioFrame(out: OutputStream, pcmChunk: ByteArray) {
        val packet = ByteBuffer.allocate(4 + 12 + CHUNK_SIZE).order(ByteOrder.LITTLE_ENDIAN)
        packet.put(0x24.toByte())
        packet.put(0x02.toByte())
        packet.putShort(FRAME_LEN.toShort())
        packet.put(ByteArray(12)) // 12 zero-byte padding
        packet.put(pcmChunk)
        out.write(packet.array())
        out.flush()
    }

    private fun closeAudioChannel(socket: Socket?, ip: String) {
        try {
            socket?.let {
                val closeCmd = "USER_CMD_SET rtsp://$ip/onvif1 RTSP/1.0\r\n" +
                    "CSeq: 10\r\n" +
                    "Content-length: strlen(Content-type)\r\n" +
                    "Content-type: AudioCtlCmd:CLOSE\r\n\r\n"
                it.getOutputStream().write(closeCmd.toByteArray())
                it.getOutputStream().flush()
                it.close()
            }
        } catch (_: Exception) {}
    }
}
