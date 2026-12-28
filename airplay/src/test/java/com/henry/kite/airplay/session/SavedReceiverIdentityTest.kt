package com.henry.kite.airplay.session

import com.henry.kite.airplay.pairing.PairingCredentials
import com.henry.kite.airplay.pairing.PairingException
import com.henry.kite.airplay.pairing.PairingProtocol
import com.henry.kite.airplay.pairing.requireStoredRawIdentity
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class SavedReceiverIdentityTest {
    @Test
    fun `saved raw identity remains authoritative across reconnects`() {
        val stored = PairingCredentials("", ByteArray(32), ByteArray(32) { 1 }, "", PairingProtocol.RAW)
        assertArrayEquals(stored.receiverPublicKey, requireStoredRawIdentity(stored, null))
        assertArrayEquals(stored.receiverPublicKey, requireStoredRawIdentity(stored, ByteArray(32) { 1 }))
        assertThrows(PairingException::class.java) { requireStoredRawIdentity(stored, ByteArray(32) { 2 }) }
        assertThrows(
            PairingException::class.java,
        ) { requireStoredRawIdentity(stored.copy(receiverPublicKey = ByteArray(0)), null) }
    }

    @Test
    fun `reported device ID must match the discovery selection`() {
        requireMatchingReceiverId("00:11:22:33:44:ab", "0011223344AB")
        assertThrows(PairingException::class.java) { requireMatchingReceiverId("0011223344ab", "0011223344ac") }
    }
}
