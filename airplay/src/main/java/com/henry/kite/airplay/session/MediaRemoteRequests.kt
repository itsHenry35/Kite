package com.henry.kite.airplay.session

import com.henry.kite.airplay.plist.BinaryPlistWriter
import com.henry.kite.airplay.plist.PlistValue
import com.henry.kite.airplay.plist.plistDict
import com.henry.kite.airplay.rtsp.RtspRequest
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream

/** MediaRemote command envelopes and DMAP tags, following XiangTou's MediaRemote and DmapTag. */
internal object MediaRemoteRequests {
    fun client(): RtspRequest = command(
        "updateMRNowPlayingClient",
        plistDict {
            "mrNowPlayingClient" to proto {
                number(1, 1)
                text(2, "com.henry.kite")
                text(7, "Kite")
            }
        },
    )

    fun device(uid: String): RtspRequest {
        val info = proto {
            text(1, uid)
            text(2, "Kite")
            text(3, "Android")
            text(5, "com.henry.kite")
            number(7, 1)
            number(8, 139)
            number(10, 1)
            text(12, "com.henry.kite")
            text(19, uid)
            text(41, uid)
        }
        val message = proto {
            number(1, 15)
            bytes(20, info)
            text(85, uid)
        }
        return request(
            plistDict {
                dict("params") {
                    "data" to proto {
                        varint(message.size.toLong())
                        write(message)
                    }
                }
            },
        )
    }

    fun info(state: AirPlayNowPlaying?, replace: Boolean, artwork: Boolean): RtspRequest = command(
        "updateMRNowPlayingInfo",
        plistDict {
            "type" to "npi-text"
            "mergePolicy" to if (replace) "replace" else "merge"
            dict("params") {
                val track = state?.track
                if (replace && track != null) {
                    "kMRMediaRemoteNowPlayingInfoTitle" to track.title
                    "kMRMediaRemoteNowPlayingInfoArtist" to track.artist
                    "kMRMediaRemoteNowPlayingInfoAlbum" to track.album
                    "kMRMediaRemoteNowPlayingInfoUniqueIdentifier" to (track.title to track.artist).hashCode().toLong()
                    "kMRMediaRemoteNowPlayingInfoMediaType" to "MRMediaRemoteMediaTypeMusic"
                    track.artwork?.takeIf { artwork }?.let {
                        "kMRMediaRemoteNowPlayingInfoArtworkIdentifier" to it.contentHashCode().toUInt().toString(16)
                        "kMRMediaRemoteNowPlayingInfoArtworkMIMEType" to "image/jpeg"
                        "kMRMediaRemoteNowPlayingInfoArtworkData" to it
                    }
                }
                if (state != null) {
                    "kMRMediaRemoteNowPlayingInfoElapsedTime" to state.positionMs / 1_000.0
                    "kMRMediaRemoteNowPlayingInfoDuration" to state.durationMs / 1_000.0
                    "kMRMediaRemoteNowPlayingInfoPlaybackRate" to state.playbackRate
                    "kMRMediaRemoteNowPlayingInfoDefaultPlaybackRate" to 1.0
                    "kMRMediaRemoteNowPlayingInfoTimestamp" to PlistValue.Date(
                        System.currentTimeMillis() / 1_000.0 - APPLE_EPOCH_SECONDS,
                    )
                }
            }
        },
    )

    fun supported(actions: Set<MediaAction>): RtspRequest = command(
        "updateMRSupportedCommands",
        plistDict {
            "mrSupportedCommandsFromSender" to PlistValue.Array(
                actions.map { action ->
                    PlistValue.Data(
                        BinaryPlistWriter.write(
                            plistDict {
                                "kCommandInfoCommandKey" to action.commandId
                                "kCommandInfoEnabledKey" to true
                                if (action == MediaAction.SEEK) {
                                    dict("kCommandInfoOptionsKey") {
                                        "kMRMediaRemoteCommandInfoCanBeControlledByScrubbingKey" to true
                                    }
                                }
                            },
                        ),
                    )
                },
            )
        },
    )

    fun state(rate: Double?): RtspRequest = command(
        "updateMRPlaybackState",
        plistDict {
            "mrPlaybackState" to when {
                rate == null -> 0
                rate != 0.0 -> 1
                else -> 2
            }
        },
    )

    fun dmap(state: AirPlayNowPlaying?): ByteArray = ByteArrayOutputStream().also { output ->
        DataOutputStream(output).tag(
            "mlit",
            ByteArrayOutputStream().also { fields ->
                DataOutputStream(fields).apply {
                    tag("minm", state?.track?.title.orEmpty().encodeToByteArray())
                    tag("asar", state?.track?.artist.orEmpty().encodeToByteArray())
                    tag("asal", state?.track?.album.orEmpty().encodeToByteArray())
                    state?.let {
                        tag("astm", intBytes(it.durationMs))
                        tag("cant", intBytes(it.positionMs))
                    }
                }
            }.toByteArray(),
        )
    }.toByteArray()

    private fun DataOutputStream.tag(tag: String, data: ByteArray) {
        writeBytes(tag)
        writeInt(data.size)
        write(data)
    }

    private fun intBytes(value: Long) = ByteArrayOutputStream().also {
        DataOutputStream(it).writeInt(value.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt())
    }.toByteArray()

    private fun command(type: String, params: PlistValue.Dict) = request(
        plistDict {
            "type" to type
            "params" to params
        },
    )

    private fun request(body: PlistValue.Dict) = RtspRequest(
        "POST",
        "/command",
        headers = mapOf("Content-Type" to "application/x-apple-binary-plist"),
        body = BinaryPlistWriter.write(body),
    )

    private fun proto(block: Proto.() -> Unit) = Proto().apply(block).toByteArray()

    private class Proto : ByteArrayOutputStream() {
        fun number(field: Int, value: Long) {
            varint(field.toLong() shl 3)
            varint(value)
        }

        fun text(field: Int, value: String) = bytes(field, value.encodeToByteArray())

        fun bytes(field: Int, value: ByteArray) {
            varint((field.toLong() shl 3) or 2)
            varint(value.size.toLong())
            write(value)
        }

        fun varint(value: Long) {
            var rest = value
            while (rest >= 0x80) {
                write((rest.toInt() and 0x7F) or 0x80)
                rest = rest ushr 7
            }
            write(rest.toInt())
        }
    }

    private const val APPLE_EPOCH_SECONDS = 978_307_200.0
}
