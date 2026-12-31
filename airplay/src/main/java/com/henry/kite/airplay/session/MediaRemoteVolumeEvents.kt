package com.henry.kite.airplay.session

import com.henry.kite.airplay.plist.PlistValue
import com.henry.kite.airplay.plist.asData
import com.henry.kite.airplay.plist.asDict
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Optional binary volume notifications, using XiangTou's MrpVolume message identifiers. */
internal fun mediaRemoteVolume(plist: PlistValue.Dict): AirPlayMediaEvent.Volume? {
    val data = plist["params"].asDict()?.get("data").asData() ?: plist["data"].asData() ?: return null
    val level = volumeIn(ByteBuffer.wrap(data)) ?: runCatching {
        val bytes = ByteBuffer.wrap(data)
        val length = bytes.varint()
        if (length == bytes.remaining().toLong()) volumeIn(bytes.slice()) else null
    }.getOrNull() ?: return null
    return level.takeIf { it in 0f..1f }?.let { AirPlayMediaEvent.Volume(-30.0 + 30.0 * it) }
}

private fun volumeIn(bytes: ByteBuffer): Float? = runCatching {
    val envelope = when (bytes.duplicate().field(1)) {
        50L -> bytes.field(54)
        52L -> bytes.field(56)
        else -> null
    } as? ByteBuffer ?: return null
    (envelope.field(1) as? Int)?.let(Float::fromBits)
}.getOrNull()

private fun ByteBuffer.field(wanted: Int): Any? {
    order(ByteOrder.LITTLE_ENDIAN)
    while (hasRemaining()) {
        val tag = varint()
        val value = when ((tag and 7).toInt()) {
            0 -> varint()

            1 -> long

            2 -> {
                val length = varint()
                require(length in 0..remaining().toLong())
                slice().limit(length.toInt()).also { position(position() + length.toInt()) }
            }

            5 -> int

            else -> error("Unsupported MediaRemote field")
        }
        if (tag ushr 3 == wanted.toLong()) return value
    }
    return null
}

private fun ByteBuffer.varint(): Long {
    var result = 0L
    for (shift in 0..63 step 7) {
        val next = get().toInt() and 0xFF
        result = result or ((next and 0x7F).toLong() shl shift)
        if (next < 0x80) return result
    }
    error("Invalid MediaRemote varint")
}
