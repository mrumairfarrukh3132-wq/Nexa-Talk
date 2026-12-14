package com.nexatalk

import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.AudioManager
import android.net.wifi.WifiManager
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.MulticastSocket
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Local-LAN voice and text transport. All peers must be on the same reachable Wi-Fi/hotspot LAN.
 * Audio uses multicast PCM; chat uses UDP broadcast. Routers may block multicast/broadcast.
 */
class LocalTalkEngine(
    context: Context,
    private val onMessage: (String, String) -> Unit,
    private val onStatus: (String) -> Unit
) {
    companion object {
        private const val CHAT_PORT = 47821
        private const val AUDIO_PORT = 47822
        private const val AUDIO_GROUP = "239.10.10.10"
        private const val SAMPLE_RATE = 16000
    }

    private val appContext = context.applicationContext
    private val running = AtomicBoolean(false)
    private val transmitting = AtomicBoolean(false)
    private val wifi = appContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private var multicastLock: WifiManager.MulticastLock? = null
    private var chatSocket: DatagramSocket? = null
    private var audioSocket: MulticastSocket? = null
    private var audioTxSocket: DatagramSocket? = null
    private var recorder: AudioRecord? = null
    private var player: AudioTrack? = null
    private val nickname = "Nexa-" + (System.currentTimeMillis() % 10000)

    fun start() {
        if (!running.compareAndSet(false, true)) return
        try {
            multicastLock = wifi.createMulticastLock("NexaTalkMulticast").apply { setReferenceCounted(false); acquire() }
            Thread({ receiveChat() }, "Nexa-chat-rx").start()
            Thread({ receiveAudio() }, "Nexa-audio-rx").start()
            sendChat("HELLO", "joined the local channel")
            onStatus("Listening on local network")
        } catch (e: Exception) {
            onStatus("Connection error: ${e.localizedMessage ?: "network unavailable"}")
            stop()
        }
    }

    fun sendText(text: String) {
        if (text.isBlank() || !running.get()) return
        sendChat("CHAT", text.trim())
    }

    fun startTalking() {
        if (!running.get() || !transmitting.compareAndSet(false, true)) return
        Thread({
            val min = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            if (min <= 0) {
                transmitting.set(false)
                onStatus("Microphone is unavailable on this device")
                return@Thread
            }
            val audio = try {
                AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 2048))
            } catch (e: Exception) {
                transmitting.set(false)
                onStatus("Microphone error: ${e.localizedMessage}")
                return@Thread
            }
            recorder = audio
            try {
                audioTxSocket = DatagramSocket()
                audio.startRecording()
                val group = InetAddress.getByName(AUDIO_GROUP)
                val packetData = ByteArray(640)
                onStatus("LIVE — transmitting to local channel")
                while (running.get() && transmitting.get()) {
                    val count = audio.read(packetData, 0, packetData.size)
                    if (count > 0) {
                        val packet = DatagramPacket(packetData, count, group, AUDIO_PORT)
                        audioTxSocket?.send(packet)
                    }
                }
            } catch (e: Exception) {
                if (running.get()) onStatus("Voice transmission stopped: ${e.localizedMessage}")
            } finally {
                try { audio.stop() } catch (_: Exception) {}
                audio.release()
                recorder = null
                try { audioTxSocket?.close() } catch (_: Exception) {}
                audioTxSocket = null
                transmitting.set(false)
                if (running.get()) onStatus("Connected — hold TALK to speak")
            }
        }, "Nexa-audio-tx").start()
    }

    fun stopTalking() {
        transmitting.set(false)
    }

    private fun receiveChat() {
        try {
            val socket = DatagramSocket(null).apply {
                reuseAddress = true
                bind(java.net.InetSocketAddress(CHAT_PORT))
                broadcast = true
            }
            chatSocket = socket
            val buffer = ByteArray(2048)
            while (running.get()) {
                val packet = DatagramPacket(buffer, buffer.size)
                socket.receive(packet)
                val raw = String(packet.data, packet.offset, packet.length, Charsets.UTF_8)
                val parts = raw.split("|", limit = 3)
                if (parts.size == 3 && parts[1] != nickname && parts[0] == "CHAT") {
                    onMessage(parts[1], parts[2])
                }
            }
        } catch (e: Exception) {
            if (running.get()) onStatus("Chat listener error: ${e.localizedMessage}")
        }
    }

    private fun receiveAudio() {
        try {
            val group = InetAddress.getByName(AUDIO_GROUP)
            val socket = MulticastSocket(null).apply {
                reuseAddress = true
                bind(java.net.InetSocketAddress(AUDIO_PORT))
                timeToLive = 1
                joinGroup(group)
            }
            audioSocket = socket
            val min = AudioTrack.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val track = AudioTrack(AudioManager.STREAM_VOICE_CALL, SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 4096), AudioTrack.MODE_STREAM)
            player = track
            track.play()
            val buffer = ByteArray(1200)
            while (running.get()) {
                val packet = DatagramPacket(buffer, buffer.size)
                socket.receive(packet)
                if (packet.address != null) track.write(packet.data, packet.offset, packet.length)
            }
        } catch (e: Exception) {
            if (running.get()) onStatus("Audio listener error: ${e.localizedMessage}")
        }
    }

    private fun sendChat(type: String, text: String) {
        Thread({
            try {
                val socket = DatagramSocket()
                socket.broadcast = true
                val bytes = "$type|$nickname|$text".toByteArray(Charsets.UTF_8)
                socket.send(DatagramPacket(bytes, bytes.size, InetAddress.getByName("255.255.255.255"), CHAT_PORT))
                socket.close()
                if (type == "CHAT") onMessage("You", text)
            } catch (e: Exception) {
                if (running.get()) onStatus("Message not sent: ${e.localizedMessage}")
            }
        }, "Nexa-chat-tx").start()
    }

    fun stop() {
        running.set(false)
        transmitting.set(false)
        try { chatSocket?.close() } catch (_: Exception) {}
        try { audioSocket?.leaveGroup(InetAddress.getByName(AUDIO_GROUP)) } catch (_: Exception) {}
        try { audioSocket?.close() } catch (_: Exception) {}
        audioSocket = null
        try { audioTxSocket?.close() } catch (_: Exception) {}
        audioTxSocket = null
        try { player?.stop() } catch (_: Exception) {}
        player?.release()
        player = null
        try { recorder?.stop() } catch (_: Exception) {}
        recorder?.release()
        recorder = null
        try { multicastLock?.release() } catch (_: Exception) {}
        multicastLock = null
        onStatus("Disconnected")
    }
}
