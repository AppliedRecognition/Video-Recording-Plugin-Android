package com.appliedrec.videorecordingplugin

import android.graphics.PointF
import android.graphics.RectF
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VideoRecordingResultSerializationInstrumentedTest {

    private val json = Json {
        prettyPrint = false
        encodeDefaults = true
    }

    @Test
    fun videoRecordingResult_roundTripsWithNestedMetadata() {
        val expected = VideoRecordingResult(
            filePath = "/tmp/recording.mp4",
            containerMimeType = "video/mp4",
            videoCodec = "video/avc",
            width = 1920,
            height = 1080,
            startedAtMs = 1000L,
            endedAtMs = 2500L,
            durationMs = 1500L,
            inputFrameCount = 50,
            encodedFrameCount = 48,
            droppedFrameCount = 2,
            frameMetadata = listOf(
                VideoFrameMetadata(
                    serialNumber = 1234uL,
                    timeMs = 1100L,
                    faceTrackingState = "FaceAligned",
                    faceBounds = RectF(10f, 20f, 210f, 220f),
                    smoothedFaceBounds = RectF(12f, 22f, 208f, 218f),
                    facialLandmarks = listOf(
                        PointF(15f, 25f),
                        PointF(35f, 45f),
                        PointF(55f, 65f)
                    )
                )
            ),
            isPartial = true,
            finalizationNote = "Dropped frames detected"
        )

        val encoded = json.encodeToString(VideoRecordingResult.serializer(), expected)
        val decoded = json.decodeFromString(VideoRecordingResult.serializer(), encoded)

        assertEquals(expected, decoded)
        assertTrue(encoded.contains("\"frameMetadata\""))
        assertTrue(encoded.contains("\"faceBounds\""))
        assertTrue(encoded.contains("\"facialLandmarks\""))
    }

    @Test
    fun videoFrameMetadata_roundTripsWithNullOptionalFields() {
        val expected = VideoFrameMetadata(
            serialNumber = 0uL,
            timeMs = 0L,
            faceTrackingState = "Waiting",
            faceBounds = null,
            smoothedFaceBounds = null,
            facialLandmarks = null
        )

        val encoded = json.encodeToString(VideoFrameMetadata.serializer(), expected)
        val decoded = json.decodeFromString(VideoFrameMetadata.serializer(), encoded)

        assertEquals(expected, decoded)
        assertTrue(encoded.contains("\"faceBounds\":null"))
        assertTrue(encoded.contains("\"smoothedFaceBounds\":null"))
        assertTrue(encoded.contains("\"facialLandmarks\":null"))
    }
}
