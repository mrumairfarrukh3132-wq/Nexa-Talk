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

data class TalkPeer(val id: String, val name: String, val lastSeen: Long, val address: String)

class LocalTalkEngine(
    context: Context,
    private val onMessage: (String, String, String, Boolean) -> Unit,
    private val onPeers: (List<TalkPeer>) -> Unit,
    private val onStatus: (String) -> Unit,
    private val onImage: (String, String, java.io.File) -> Unit
) {
    companion object {
        private const val CHAT_PORT = 47821
        private const val AUDIO_PORT = 47822
        private const val IMAGE_PORT = 47823
        private const val MAX_IMAGE_BYTES = 8L * 1024L * 1024L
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
        Thread({ receiveImages() }, "Nexa-image-rx").start()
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


    fun sendImage(file: java.io.File, target: String = "*") {
        if (!running.get() || !file.exists() || file.length() < 1 || file.length() > MAX_IMAGE_BYTES) {
            ui { onStatus("Image must be under 8 MB and connection must be active") }
            return
        }
        val recipients = if (target == "*") peers.values.toList() else peers.values.filter { it.id == target }
        if (recipients.isEmpty()) {
            ui { onStatus("No recipient found on this network") }
            return
        }
        Thread({
            var sent = 0
            recipients.forEach { peer ->
                try {
                    java.net.Socket().use { socket ->
                        socket.connect(InetSocketAddress(peer.address, IMAGE_PORT), 5000)
                        socket.soTimeout = 15000
                        val out = java.io.DataOutputStream(socket.getOutputStream())
                        out.writeUTF(nickname)
                        out.writeUTF(target)
                        out.writeUTF("photo.jpg")
                        out.writeLong(file.length())
                        file.inputStream().use { input -> input.copyTo(out) }
                        out.flush()
                        sent++
                    }
                } catch (_: Exception) {}
            }
            ui {
                if (sent > 0) {
                    onImage("You", target, file)
                    onStatus("Photo sent to $sent device(s)")
                } else onStatus("Photo could not be sent. Check same Wi-Fi/hotspot.")
            }
        }, "Nexa-image-tx").start()
    }

    private fun receiveImages() {
        try {
            java.net.ServerSocket(IMAGE_PORT).use { server ->
                while (running.get()) {
                    val socket = try { server.accept() } catch (_: Exception) { if (!running.get()) break else continue }
                    Thread({
                        socket.use { client ->
                            try {
                                client.soTimeout = 15000
                                val input = java.io.DataInputStream(client.getInputStream())
                                val sender = input.readUTF()
                                val target = input.readUTF()
                                input.readUTF()
                                val size = input.readLong()
                                if ((target == "*" || target == nickname) && size > 0 && size <= MAX_IMAGE_BYTES) {
                                    val dir = java.io.File(app.filesDir, "received_images").apply { mkdirs() }
                                    val imageFile = java.io.File(dir, "photo_" + System.currentTimeMillis() + "_" + sender.take(8) + ".jpg")
                                    imageFile.outputStream().use { output ->
                                        val buffer = ByteArray(8192)
                                        var remaining = size
                                        while (remaining > 0) {
                                            val count = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                                            if (count < 0) throw java.io.EOFException("Incomplete image")
                                            output.write(buffer, 0, count)
                                            remaining -= count
                                        }
                                    }
                                    ui { onImage(sender, target, imageFile) }
                                }
                            } catch (_: Exception) {}
                        }
                    }, "Nexa-image-client").start()
                }
            }
        } catch (e: Exception) {
            if (running.get()) ui { onStatus("Photo receiver error: " + (e.localizedMessage ?: "network error")) }
        }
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
                AudioRecord(MediaRecorder.AudioSource.MIC, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min * 2, 8192))
            } catch (e: Exception) {
                transmitting.set(false)
                ui { onStatus("Microphone error: ${e.localizedMessage}") }
                return@Thread
            }
            recorder = audio
            try {
                if (audio.state != AudioRecord.STATE_INITIALIZED) throw IllegalStateException("Microphone recorder did not initialize")
                val recipients = if (target == "*") peers.values.toList() else peers.values.filter { it.id == target }
                if (recipients.isEmpty()) throw IllegalStateException("No connected recipient found")
                val tx = DatagramSocket()
                audioTxSocket = tx
                audio.startRecording()
                if (audio.recordingState != AudioRecord.RECORDSTATE_RECORDING) throw IllegalStateException("Microphone did not start recording")
                val raw = ByteArray(640)
                ui { onStatus("LIVE — microphone active, sending voice") }
                while (running.get() && transmitting.get()) {
                    val count = audio.read(raw, 0, raw.size, AudioRecord.READ_BLOCKING)
                    if (count > 0) {
                        val header = "V|$nickname|$target\n".toByteArray(Charsets.UTF_8)
                        val packet = ByteArray(header.size + count)
                        System.arraycopy(header, 0, packet, 0, header.size)
                        System.arraycopy(raw, 0, packet, header.size, count)
                        recipients.forEach { peer ->
                            tx.send(DatagramPacket(packet, packet.size, InetAddress.getByName(peer.address), AUDIO_PORT))
                        }
                    } else if (count < 0) {
                        throw IllegalStateException("Microphone read failed (code $count)")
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
                        peers[parts[1]] = TalkPeer(parts[1], parts[2], System.currentTimeMillis(), packet.address.hostAddress ?: "")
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
            val track = AudioTrack(AudioManager.STREAM_MUSIC, SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min * 2, 16384), AudioTrack.MODE_STREAM)
            if (track.state != AudioTrack.STATE_INITIALIZED) {
                track.release()
                throw IllegalStateException("Speaker audio player could not initialize")
            }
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
                    val written = track.write(packet.data, start, length, AudioTrack.WRITE_BLOCKING)
                    if (written < 0) throw IllegalStateException("Speaker playback failed (code $written)")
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
