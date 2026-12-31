package com.henry.kite.service

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Log
import com.henry.kite.airplay.session.AirPlayMediaCommand
import com.henry.kite.airplay.session.DacpIdentity
import com.henry.kite.airplay.session.MediaAction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.Closeable
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest

/** Legacy playback commands from the selected receiver, following XiangTou's DacpControlServer. */
internal class DacpRemote(
    context: Context,
    local: InetAddress,
    private val peer: InetAddress,
    private val identity: DacpIdentity,
    scope: CoroutineScope,
    private val onMedia: (AirPlayMediaCommand) -> Unit,
    private val onVolume: (Float, Boolean) -> Unit,
) : Closeable {
    private val nsd = checkNotNull(context.getSystemService(NsdManager::class.java))
    private val server = ServerSocket().apply { bind(InetSocketAddress(local, 0)) }
    private val registration = object : NsdManager.RegistrationListener {
        override fun onServiceRegistered(info: NsdServiceInfo) = Unit
        override fun onServiceUnregistered(info: NsdServiceInfo) = Unit
        override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) {
            Log.d(TAG, "DACP registration failed: $errorCode")
        }
        override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) = Unit
    }
    private val job = scope.launch(Dispatchers.IO) {
        while (!server.isClosed) {
            val connection = runCatching { server.accept() }.getOrNull() ?: break
            connection.use { if (it.inetAddress == peer) runCatching { receive(it) } }
        }
    }

    init {
        val info = NsdServiceInfo().apply {
            serviceName = "iTunes_Ctrl_${identity.id}"
            serviceType = "_dacp._tcp."
            port = server.localPort
        }
        runCatching { nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, registration) }
            .onFailure { Log.d(TAG, "Could not advertise DACP", it) }
    }

    private fun receive(socket: Socket) {
        socket.soTimeout = 1_500
        val input = socket.getInputStream().buffered()
        val request = input.boundedLine().split(' ', limit = 3)
        require(request.size == 3 && request[0] == "GET")
        val headers = readHeaders(input)
        val token = requireNotNull(headers["active-remote"])
        require(MessageDigest.isEqual(token.encodeToByteArray(), identity.token.encodeToByteArray()))
        val path = request[1].substringBefore('?')
        if (!path.startsWith(PREFIX)) return
        val accepted = dispatch(path.removePrefix(PREFIX), request[1].substringAfter('?', ""))
        val response = if (accepted) "204 No Content" else "404 Not Found"
        socket.getOutputStream().write(
            "HTTP/1.1 $response\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".encodeToByteArray(),
        )
    }

    private fun dispatch(command: String, query: String): Boolean {
        val action = TRANSPORT_ACTIONS[command]
        if (action != null) {
            onMedia(AirPlayMediaCommand(action))
            return true
        }
        return when (command) {
            "volumeup" -> sendVolume(2f, false)
            "volumedown" -> sendVolume(-2f, false)
            "setproperty" -> setProperty(query)
            else -> false
        }
    }

    private fun setProperty(query: String): Boolean {
        val values = query.split('&', limit = 8).associate { it.substringBefore('=') to it.substringAfter('=', "") }
        val volume = values["dmcp.device-volume"]?.toFloatOrNull()?.takeIf { it in -30f..0f }
            ?: values["dmcp.volume"]?.toFloatOrNull()?.takeIf { it in 0f..100f }?.let { -30f + it * 0.3f }
        return if (volume == null) applyPlaybackProperty(values) else sendVolume(volume, true)
    }

    private fun applyPlaybackProperty(values: Map<String, String>): Boolean {
        val time = values["dacp.playingtime"]?.toLongOrNull()?.takeIf { it in 0L..10_000_000_000L }
        val command = when {
            time != null -> AirPlayMediaCommand(MediaAction.SEEK, time)
            values["dmcp.playstatus"] in listOf("1", "playing") -> AirPlayMediaCommand(MediaAction.PLAY)
            values["dmcp.playstatus"] in listOf("2", "paused") -> AirPlayMediaCommand(MediaAction.PAUSE)
            else -> return false
        }
        onMedia(command)
        return true
    }

    private fun sendVolume(level: Float, absolute: Boolean): Boolean {
        onVolume(level, absolute)
        return true
    }

    override fun close() {
        runCatching { nsd.unregisterService(registration) }
        server.close()
        job.cancel()
    }

    private companion object {
        const val TAG = "DacpRemote"
        const val PREFIX = "/ctrl-int/1/"
        val TRANSPORT_ACTIONS = mapOf(
            "play" to MediaAction.PLAY,
            "pause" to MediaAction.PAUSE,
            "playpause" to MediaAction.TOGGLE,
            "stop" to MediaAction.STOP,
            "nextitem" to MediaAction.NEXT,
            "previtem" to MediaAction.PREVIOUS,
        )
    }
}

private fun readHeaders(input: InputStream): Map<String, String> = buildMap {
    repeat(24) {
        val line = input.boundedLine()
        if (line.isEmpty()) return@buildMap
        put(line.substringBefore(':').lowercase(), line.substringAfter(':', "").trim())
    }
    error("Too many DACP headers")
}

private fun InputStream.boundedLine(): String = buildString {
    repeat(1_024) {
        val value = read()
        if (value == 10 || value < 0) return@buildString
        if (value != 13) append(value.toChar())
    }
    error("Oversized DACP request")
}
