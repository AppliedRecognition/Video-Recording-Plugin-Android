package com.appliedrec.videorecordingplugin

import org.junit.Assert.assertEquals
import org.junit.Test

class VideoRecordingPluginTimingTest {

    @Test
    fun inferStartedAtMs_subtractsFrameTimeFromNow() {
        val nowMs = 1_000_000L
        val frameTimeMs = 250L

        val startedAtMs = inferStartedAtMs(nowMs, frameTimeMs)
        val endedAtMs = startedAtMs + frameTimeMs

        assertEquals(nowMs - frameTimeMs, startedAtMs)
        assertEquals(nowMs, endedAtMs)
    }
}
