package com.henry.kite.capture

import org.junit.Assert.assertEquals
import org.junit.Test

class VideoFrameQueueTest {
    @Test
    fun `a dropped frame holds dependent frames until a keyframe`() {
        val frames = mutableListOf<EncodedFrame>()
        var full = false
        var requests = 0
        val queue = VideoFrameQueue(
            enqueue = { !full && frames.add(it) },
            requestKeyFrame = { requests++ },
        )
        val first = frame(key = true)
        val recovery = frame(key = true)
        queue.submit(first)
        full = true
        queue.submit(frame())
        full = false
        queue.submit(frame())
        queue.submit(recovery)
        assertEquals(listOf(first, recovery), frames)
        assertEquals(1, requests)
    }

    @Test
    fun `pending codec config precedes the next keyframe after overflow`() {
        val frames = mutableListOf<EncodedFrame>()
        var full = true
        val queue = VideoFrameQueue({ !full && frames.add(it) }, {})
        val config = frame(config = true)
        val key = frame(key = true)
        queue.submit(config)
        full = false
        queue.submit(frame())
        queue.submit(key)
        assertEquals(listOf(config, key), frames)
    }

    private fun frame(key: Boolean = false, config: Boolean = false) = EncodedFrame(ByteArray(0), 0L, key, config)
}
