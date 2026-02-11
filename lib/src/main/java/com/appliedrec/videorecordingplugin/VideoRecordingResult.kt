package com.appliedrec.videorecordingplugin

import android.graphics.PointF
import android.graphics.RectF

data class VideoFrameMetadata(
    val serialNumber: ULong,
    val timeMs: Long,
    val faceTrackingState: String,
    val faceBounds: RectF?,
    val smoothedFaceBounds: RectF?,
    val facialLandmarks: List<PointF>?
)

data class VideoRecordingResult(
    val filePath: String,
    val containerMimeType: String,
    val videoCodec: String,
    val width: Int,
    val height: Int,
    val startedAtMs: Long,
    val endedAtMs: Long,
    val durationMs: Long,
    val inputFrameCount: Int,
    val encodedFrameCount: Int,
    val droppedFrameCount: Int,
    val frameMetadata: List<VideoFrameMetadata>?,
    val isPartial: Boolean,
    val finalizationNote: String?
)
