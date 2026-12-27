package com.henry.kite.airplay.session

import com.henry.kite.airplay.plist.PlistValue
import com.henry.kite.airplay.plist.plistDict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AudioLatencyFeedbackTest {
    @Test
    fun `one clean minute lowers lead and receiver glitches restore it`() {
        val controller = MirrorAudioLatency()
        val clean = AudioPerformanceReport(30, 12, 0.0)
        assertNull(controller.apply(clean))
        assertEquals(3_572, controller.apply(clean))
        assertEquals(3_748, controller.apply(AudioPerformanceReport(5, 0, 2.0)))
    }

    @Test
    fun `normal reports are ignored and adaptive histogram buckets are weighted`() {
        val histogram = plistDict {
            "BucketCount" to 3
            "MinValue" to 0
            "MaxValue" to 50
            "RealMinValue" to -1
            "RealMaxValue" to 70
            "BucketWidth" to 10
            "BucketRanges" to numbers(0, 10, 25)
            "Samples" to numbers(2, 3, 4)
        }
        val report = plistDict {
            "ProtocolVersion" to 1
            "SessionDurationSec" to 10
            "RenderDeadlineMinMs" to 15
            "LiveAdaptiveGlitchHistogram" to histogram
        }
        assertEquals(4.7, checkNotNull(parseAudioPerformanceReport(report)).weightedGlitches, 0.0001)
        assertNull(
            parseAudioPerformanceReport(
                plistDict {
                    "ProtocolVersion" to 1
                    "SessionDurationSec" to 10
                    "NonStartupGlitchHistogram" to histogram
                },
            ),
        )
    }

    private fun numbers(vararg values: Long) = PlistValue.Array(values.map { PlistValue.Integer(it) })
}
