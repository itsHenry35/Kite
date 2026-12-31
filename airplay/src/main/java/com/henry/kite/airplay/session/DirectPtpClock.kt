package com.henry.kite.airplay.session

import android.util.Log
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import java.io.Closeable
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.UUID
import kotlin.concurrent.thread

/** One leased clock for direct audio receivers, following doubletake's sharedPTPClock. */
internal class DirectPtpClock private constructor(
    private val event: DatagramSocket,
    private val general: DatagramSocket,
) : Closeable {
    val clockId = SecureRandom().nextLong() or 1L
    val groupId = UUID.randomUUID().toString()
    private val baseMonoNanos = System.nanoTime()
    private val baseWallNanos = System.currentTimeMillis() * 1_000_000L
    private val networkLock = Any()
    private val peers = mutableMapOf<InetAddress, Exchange>()
    private var periodic: Thread? = null

    private fun nanosAt(monotonicNanos: Long): Long = baseWallNanos + monotonicNanos - baseMonoNanos

    private fun start() {
        thread(isDaemon = true, name = "kite-ptp-event") { receive(event) }
        thread(isDaemon = true, name = "kite-ptp-general") { receive(general) }
        periodic = thread(isDaemon = true, name = "kite-ptp-clock") { announceClock() }
    }

    private fun peerReady(peer: InetAddress): Boolean = synchronized(networkLock) {
        peers[peer]?.ready() == true
    }

    private fun announceClock() {
        var sequence = 0
        while (!event.isClosed) {
            try {
                synchronized(networkLock) {
                    peers.keys.forEach { peer ->
                        try {
                            sendAnnouncements(peer, sequence)
                        } catch (e: IOException) {
                            if (!event.isClosed) Log.w(TAG, "Could not send PTP clock messages to $peer", e)
                        }
                    }
                }
                sequence++
                Thread.sleep(125)
            } catch (_: InterruptedException) {
                return
            }
        }
    }

    private fun sendAnnouncements(peer: InetAddress, sequence: Int) {
        if (sequence % 8 == 0) {
            send(peer, general, GENERAL_PORT, PtpPackets.announce(clockId, sequence / 8))
            send(peer, general, GENERAL_PORT, PtpPackets.signaling(clockId, sequence / 8))
        }
        send(peer, event, EVENT_PORT, PtpPackets.sync(clockId, sequence))
        send(peer, general, GENERAL_PORT, PtpPackets.followUp(clockId, sequence, nanosAt(System.nanoTime())))
    }

    private fun receive(socket: DatagramSocket) {
        val buffer = ByteArray(512)
        while (!socket.isClosed) {
            try {
                val datagram = DatagramPacket(buffer, buffer.size)
                socket.receive(datagram)
                val receivedAt = nanosAt(System.nanoTime())
                val packet = PtpPackets.read(buffer, datagram.length)
                if (packet != null && packet.getLong(20) != clockId) {
                    synchronized(networkLock) {
                        val peer = datagram.address
                        peers[peer]?.let { exchange ->
                            try {
                                respond(peer, packet, receivedAt, exchange)
                            } catch (e: IOException) {
                                if (!socket.isClosed) Log.w(TAG, "PTP reply failed for $peer", e)
                            }
                        }
                    }
                }
            } catch (e: IOException) {
                if (!socket.isClosed) Log.w(TAG, "PTP receive failed", e)
                return
            }
        }
    }

    private fun respond(peer: InetAddress, packet: ByteBuffer, receivedAt: Long, exchange: Exchange) {
        if (packet.limit() < PtpPackets.HEADER_SIZE + 10) return
        when (packet[0].toInt() and 15) {
            PtpPackets.DELAY_REQUEST -> {
                send(
                    peer,
                    general,
                    GENERAL_PORT,
                    PtpPackets.timedResponse(packet, PtpPackets.DELAY_RESPONSE, clockId, receivedAt),
                )
                exchange.record()
            }

            PtpPackets.PEER_DELAY_REQUEST -> {
                send(
                    peer,
                    event,
                    EVENT_PORT,
                    PtpPackets.timedResponse(packet, PtpPackets.PEER_DELAY_RESPONSE, clockId, receivedAt),
                )
                val followUp = PtpPackets.timedResponse(
                    packet,
                    PtpPackets.PEER_DELAY_FOLLOW_UP,
                    clockId,
                    nanosAt(System.nanoTime()),
                )
                send(peer, general, GENERAL_PORT, followUp)
                exchange.record()
            }

            PtpPackets.SIGNALING ->
                PtpPackets.unicastGrant(packet, clockId)?.let { send(peer, general, GENERAL_PORT, it) }
        }
    }

    private class Exchange {
        var clients = 0
        private var first = 0L
        private var last = 0L
        private var count = 0

        fun record() {
            val now = System.nanoTime()
            if (count == 0 || now - last > EXCHANGE_GAP_NANOS) {
                first = now
                count = 0
            }
            last = now
            if (count < 3) count++
        }

        fun ready(): Boolean {
            val now = System.nanoTime()
            return count >= 3 && now - first >= 2_300_000_000L && now - last <= EXCHANGE_GAP_NANOS
        }
    }

    internal class Peer(private val clock: DirectPtpClock, private val address: InetAddress) : Closeable {
        private val released = java.util.concurrent.atomic.AtomicBoolean()
        val clockId: Long get() = clock.clockId
        val groupId: String get() = clock.groupId

        fun nanosAt(monotonicNanos: Long): Long = clock.nanosAt(monotonicNanos)

        suspend fun awaitPeer(): Boolean = withTimeoutOrNull(6_000L) {
            while (!clock.peerReady(address) && !released.get()) delay(25)
            !released.get()
        } ?: false

        override fun close() {
            if (released.compareAndSet(false, true)) release(clock, address)
        }
    }

    private fun send(peer: InetAddress, socket: DatagramSocket, port: Int, packet: ByteArray) =
        socket.send(DatagramPacket(packet, packet.size, peer, port))

    override fun close() {
        event.close()
        general.close()
        periodic?.interrupt()
    }

    companion object {
        private const val TAG = "DirectPtpClock"
        private const val EVENT_PORT = 319
        private const val GENERAL_PORT = 320
        private const val EXCHANGE_GAP_NANOS = 3_000_000_000L

        private val allocationLock = Any()
        private var shared: DirectPtpClock? = null

        fun acquire(peer: InetAddress): Peer = synchronized(allocationLock) {
            val clock = shared ?: bind().also { shared = it }
            synchronized(clock.networkLock) { clock.peers.getOrPut(peer, ::Exchange).clients++ }
            Peer(clock, peer)
        }

        private fun release(clock: DirectPtpClock, peer: InetAddress) = synchronized(allocationLock) {
            val empty = synchronized(clock.networkLock) {
                val exchange = checkNotNull(clock.peers[peer])
                exchange.clients--
                if (exchange.clients == 0) clock.peers.remove(peer)
                clock.peers.isEmpty()
            }
            if (empty) {
                shared = null
                clock.close()
            }
        }

        private fun bind(): DirectPtpClock {
            val event = DatagramSocket(EVENT_PORT)
            try {
                return DirectPtpClock(event, DatagramSocket(GENERAL_PORT)).also { it.start() }
            } catch (e: Exception) {
                event.close()
                throw e
            }
        }
    }
}
