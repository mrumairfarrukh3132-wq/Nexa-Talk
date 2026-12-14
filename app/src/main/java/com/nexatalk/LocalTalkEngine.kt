package com.nexatalk

import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.net.wifi.WifiManager
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

data class TalkPeer(val id: String, val name: String, val lastSeen: Long)

class LocalTalkEngine(
    context: Context,
    private val onMessage: (String, String, String, Boolean) -> Unit,
    private val onPeers: (List<TalkPeer>) -> Unit,
    private val onStatus: (String) -> Unit
) {
    companion object {
        private const val CHAT_PORT = 47821
        private const val AUDIO_PORT = 47822
        private const val SAMPLE_RATE = 16000
        private const val HEARTBEAT_MS = 3000L
        private const val PEER_TIMEOUT_MS = 12000L
    }

    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val running = AtomicBoolean(false)
    private val transmitting = AtomicBoolean(false)
    private val peers = ConcurrentHashMap<String, TalkPeer>()
    private val nickname = "NX-" + java.util.UUID.randomUUID().toString().take(8)
    private val deviceName = Build.MODEL?.take(32) ?: "Android phone"
    private val audioManager = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val wifi = app.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private var wifiLock: WifiManager.WifiLock? = null
    @Volatile private var chatSocket: DatagramSocket? = null
    @Volatile private var audioSocket: DatagramSocket? = null
    @Volatile private var audioTxSocket: DatagramSocket? = null
    @Volatile private var recorder: AudioRecord? = null
    @Volatile private var player: AudioTrack? = null
    @Volatile private var speakerEnabled = true
    @Volatile private var selectedVolume = 0.8f

    private fun ui(block: () -> Unit) = main.post(block)

    fun start() {
        if (!running.compareAndSet(false, true)) return
        setSpeaker(true)
        try {
            wifiLock = wifi.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "NexaTalkWifi").apply { setReferenceCounted(false); acquire() }
        } catch (_: Exception) {}
        Thread({ receiveChat() }, "Nexa-chat-rx").start()
        Thread({ receiveAudio() }, "Nexa-audio-rx").start()
        Thread({ heartbeatLoop() }, "Nexa-discovery").start()
        ui { onStatus("Searching for devices on this Wi-Fi / hotspot") }
    }

    fun sendText(text: String, target: String = "*") {
        if (!running.get() || text.isBlank()) return
        val clean = text.trim().take(1500)
        Thread({
            try {
                val bytes = "T|$nickname|$target|$clean".toByteArray(Charsets.UTF_8)
                val socket = DatagramSocket()
                socket.broadcast = true
                socket.send(DatagramPacket(bytes, bytes.size, InetAddress.getByName("255.255.255.255"), CHAT_PORT))
                socket.close()
                ui { onMessage("You", target, clean, false) }
            } catch (e: Exception) {
                ui { onStatus("Message failed: ${e.localizedMessage ?: "network error"}") }
            }
        }, "Nexa-chat-tx").start()
    }

    fun startTalking(target: String = "*") {
        if (!running.get() || !transmitting.compareAndSet(false, true)) return
        Thread({
            val min = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            if (min <= 0) {
                transmitting.set(false)
                ui { onStatus("Microphone unavailable") }
                return@Thread
            }
            val audio = try {
                AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 4096))
            } catch (e: Exception) {
                transmitting.set(false)
                ui { onStatus("Microphone error: ${e.localizedMessage}") }
                return@Thread
            }
            recorder = audio
            try {
                val tx = DatagramSocket().apply { broadcast = true }
                audioTxSocket = tx
                audio.startRecording()
                val raw = ByteArray(640)
                ui { onStatus("LIVE — speaking to ${if (target == "*") "all devices" else "selected device"}") }
                while (running.get() && transmitting.get()) {
                    val count = audio.read(raw, 0, raw.size)
                    if (count > 0) {
                        val header = "V|$nickname|$target\n".toByteArray(Charsets.UTF_8)
                        val packet = ByteArray(header.size + count)
                        System.arraycopy(header, 0, packet, 0, header.size)
                        System.arraycopy(raw, 0, packet, header.size, count)
                        tx.send(DatagramPacket(packet, packet.size, InetAddress.getByName("255.255.255.255"), AUDIO_PORT))
                    }
                }
            } catch (e: Exception) {
                if (running.get()) ui { onStatus("Voice send error: ${e.localizedMessage}") }
            } finally {
                try { audio.stop() } catch (_: Exception) {}
                audio.release()
                recorder = null
                try { audioTxSocket?.close() } catch (_: Exception) {}
                audioTxSocket = null
                transmitting.set(false)
                if (running.get()) ui { onStatus("Connected — hold TALK to speak") }
            }
        }, "Nexa-audio-tx").start()
    }

    fun stopTalking() { transmitting.set(false) }

    fun setSpeaker(enabled: Boolean) {
        speakerEnabled = enabled
        try {
            @Suppress("DEPRECATION")
            audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
            audioManager.isSpeakerphoneOn = enabled
        } catch (_: Exception) {}
    }

    fun setVolume(value: Float) {
        selectedVolume = value.coerceIn(0f, 1f)
        try {
            val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL)
            audioManager.setStreamVolume(AudioManager.STREAM_VOICE_CALL, (max * selectedVolume).toInt(), 0)
        } catch (_: Exception) {}
    }

    private fun heartbeatLoop() {
        while (running.get()) {
            try {
                val payload = "P|$nickname|$deviceName".toByteArray(Charsets.UTF_8)
                val socket = DatagramSocket()
                socket.broadcast = true
                socket.send(DatagramPacket(payload, payload.size, InetAddress.getByName("255.255.255.255"), CHAT_PORT))
                socket.close()
                val now = System.currentTimeMillis()
                peers.entries.removeIf { now - it.value.lastSeen > PEER_TIMEOUT_MS }
                val snapshot = peers.values.sortedBy { it.name.lowercase() }
                ui { onPeers(snapshot) }
                if (snapshot.isNotEmpty()) ui { onStatus("${snapshot.size} device(s) connected on local network") }
            } catch (e: Exception) {
                ui { onStatus("Discovery issue: ${e.localizedMessage ?: "network unavailable"}") }
            }
            try { Thread.sleep(HEARTBEAT_MS) } catch (_: InterruptedException) { return }
        }
    }

    private fun receiveChat() {
        try {
            val socket = DatagramSocket(null).apply {
                reuseAddress = true
                broadcast = true
                bind(InetSocketAddress(CHAT_PORT))
            }
            chatSocket = socket
            val buffer = ByteArray(4096)
            while (running.get()) {
                val packet = DatagramPacket(buffer, buffer.size)
                socket.receive(packet)
                val raw = String(packet.data, packet.offset, packet.length, Charsets.UTF_8)
                val parts = raw.split("|", limit = 4)
                when {
                    parts.size >= 3 && parts[0] == "P" && parts[1] != nickname -> {
                        peers[parts[1]] = TalkPeer(parts[1], parts[2], System.currentTimeMillis())
                        ui { onPeers(peers.values.sortedBy { it.name.lowercase() }) }
                    }
                    parts.size == 4 && parts[0] == "T" && parts[1] != nickname -> {
                        val target = parts[2]
                        if (target == "*" || target == nickname) ui { onMessage(parts[1], parts[1], parts[3], target == nickname) }
                    }
                }
            }
        } catch (e: Exception) {
            if (running.get()) ui { onStatus("Chat receiver error: ${e.localizedMessage}") }
        }
    }

    private fun receiveAudio() {
        try {
            val socket = DatagramSocket(null).apply {
                reuseAddress = true
                broadcast = true
                bind(InetSocketAddress(AUDIO_PORT))
            }
            audioSocket = socket
            val min = AudioTrack.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
            @Suppress("DEPRECATION")
            audioManager.isSpeakerphoneOn = true
            val track = AudioTrack(AudioManager.STREAM_VOICE_CALL, SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 8192), AudioTrack.MODE_STREAM)
            player = track
            track.play()
            val buffer = ByteArray(1500)
            while (running.get()) {
                val packet = DatagramPacket(buffer, buffer.size)
                socket.receive(packet)
                val end = (packet.offset until packet.offset + packet.length).firstOrNull { packet.data[it] == 10.toByte() } ?: continue
                val header = String(packet.data, packet.offset, end - packet.offset, Charsets.UTF_8)
                val parts = header.split("|", limit = 3)
                if (parts.size != 3 || parts[0] != "V" || parts[1] == nickname) continue
                if (parts[2] != "*" && parts[2] != nickname) continue
                val start = end + 1
                val length = packet.offset + packet.length - start
                if (length > 0) {
                    track.setVolume(selectedVolume)
                    track.write(packet.data, start, length)
                }
            }
        } catch (e: Exception) {
            if (running.get()) ui { onStatus("Audio receiver error: ${e.localizedMessage}") }
        }
    }

    fun stop() {
        running.set(false)
        transmitting.set(false)
        try { chatSocket?.close() } catch (_: Exception) {}
        try { audioSocket?.close() } catch (_: Exception) {}
        try { audioTxSocket?.close() } catch (_: Exception) {}
        chatSocket = null
        audioSocket = null
        audioTxSocket = null
        try { recorder?.stop() } catch (_: Exception) {}
        try { recorder?.release() } catch (_: Exception) {}
        recorder = null
        try { player?.stop() } catch (_: Exception) {}
        try { player?.release() } catch (_: Exception) {}
        player = null
        peers.clear()
        ui { onPeers(emptyList()); onStatus("Disconnected") }
        try { wifiLock?.release() } catch (_: Exception) {}
        wifiLock = null
    }
}
