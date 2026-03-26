package com.appliedrec.videorecordingplugin

import android.content.Context
import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.RectF
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMuxer
import android.view.Surface
import com.appliedrec.verid3.common.serialization.toBitmap
import com.appliedrec.verid3.facecapture.FaceTrackingPlugin
import com.appliedrec.verid3.facecapture.FaceTrackingPluginResult
import com.appliedrec.verid3.facecapture.FaceTrackingResult
import java.io.File
import kotlin.math.max

internal fun inferStartedAtMs(nowMs: Long, frameTimeMs: Long): Long = nowMs - frameTimeMs

class VideoRecordingPlugin(
    context: Context,
    private val outputFile: File,
    private val settings: VideoRecordingSettings = VideoRecordingSettings()
) : FaceTrackingPlugin<VideoRecordingResult>() {

    companion object {
        init {
            System.loadLibrary("FacialLandmarkDetection")
        }
    }

    override val name: String = "Video recording"

    private var inputFrameCount: Int = 0
    private var encodedFrameCount: Int = 0
    private var droppedFrameCount: Int = 0
    private var width: Int = 0
    private var height: Int = 0
    private var startedAtMs: Long? = null
    private var endedAtMs: Long? = null
    private var lastSerialNumber: ULong? = null

    private var codec: MediaCodec? = null
    private var muxer: MediaMuxer? = null
    private var inputSurface: Surface? = null
    private var trackIndex: Int = -1
    private var muxerStarted: Boolean = false
    private var finalized: Boolean = false
    private var finalizationNote: String? = null
    private var sawEncodeFailure: Boolean = false
    private var reusableEncodeBitmap: Bitmap? = null
    private var reusableEncodeCanvas: Canvas? = null
    private var reusableDestinationRect: Rect? = null

    private val frameMetadata: MutableList<VideoFrameMetadata>? =
        if (settings.collectFrameMetadata) mutableListOf() else null

    private var nativeContext: Long? = null

    init {
        nativeContext = createNativeContext(context.assets)
    }

    fun detectFacialLandmarks(image: Bitmap, faceRoi: RectF): List<PointF>? {
        val context = nativeContext ?: return null
        return detectFacialLandmarks(context, image, faceRoi.left, faceRoi.top, faceRoi.width(), faceRoi.height())?.let { landmarks ->
            val landmarkPoints = mutableListOf<PointF>()
            for (i in 0 until landmarks.size step 2) {
                landmarkPoints.add(PointF(landmarks[i], landmarks[i + 1]))
            }
            landmarkPoints.toList()
        }
    }

    override suspend fun processFaceTrackingResult(faceTrackingResult: FaceTrackingResult): VideoRecordingResult? {
        val input = faceTrackingResult.input ?: return null
        val context = nativeContext ?: return null
        inputFrameCount += 1
        startedAtMs = startedAtMs ?: inferStartedAtMs(System.currentTimeMillis(), input.time)
        endedAtMs = startedAtMs!! + input.time

        lastSerialNumber?.let { previous ->
            val gap = input.serialNumber.toLong() - previous.toLong() - 1L
            if (gap > 0) {
                droppedFrameCount += gap.toInt()
            }
        }
        lastSerialNumber = input.serialNumber

        val bitmap = input.image.toBitmap()

        frameMetadata?.add(
            VideoFrameMetadata(
                serialNumber = input.serialNumber,
                timeMs = input.time,
                faceTrackingState = faceTrackingResult::class.java.simpleName,
                faceBounds = faceTrackingResult.face?.bounds?.let { RectF(it) },
                smoothedFaceBounds = faceTrackingResult.smoothedFace?.bounds?.let { RectF(it) },
                facialLandmarks = faceTrackingResult.face?.bounds?.let { bounds ->
                    detectFacialLandmarks(
                        context,
                        bitmap,
                        bounds.left,
                        bounds.top,
                        bounds.width(),
                        bounds.height()
                    )?.let { landmarks ->
                        val landmarkPoints = mutableListOf<PointF>()
                        for (i in 0 until landmarks.size step 2) {
                            landmarkPoints.add(PointF(landmarks[i], landmarks[i + 1]))
                        }
                        landmarkPoints
                    }
                }
            )
        )

        if (bitmap.width == 0 || bitmap.height == 0) {
            droppedFrameCount += 1
            return null
        }

        if (codec == null) {
            initializeEncoder(bitmap.width, bitmap.height)
        }

        val encodeBitmap = getBitmapForEncoding(bitmap)

        try {
            encodeFrame(encodeBitmap, input.time)
        } catch (e: Exception) {
            sawEncodeFailure = true
            throw e
        } finally {
            bitmap.recycle()
        }

        return null
    }

    override suspend fun createSummaryFromResults(results: List<FaceTrackingPluginResult<VideoRecordingResult>>): String {
        if (results.any { it.result.isFailure }) {
            return "Video recording failed"
        }
        val recordingResult = results.lastOrNull()?.result?.getOrNull()
        return if (recordingResult == null) {
            "No video recorded"
        } else {
            "Recorded ${recordingResult.encodedFrameCount} frame(s) to ${recordingResult.filePath}"
        }
    }

    override suspend fun createFinalResult(): VideoRecordingResult? {
        finalizeEncoder()

        val started = startedAtMs ?: System.currentTimeMillis()
        val ended = endedAtMs ?: started
        val duration = max(0L, ended - started)
        if (inputFrameCount == 0 && finalizationNote == null) {
            finalizationNote = "No frames were recorded"
        }

        return VideoRecordingResult(
            filePath = outputFile.absolutePath,
            containerMimeType = "video/mp4",
            videoCodec = "video/avc",
            width = width,
            height = height,
            startedAtMs = started,
            endedAtMs = ended,
            durationMs = duration,
            inputFrameCount = inputFrameCount,
            encodedFrameCount = encodedFrameCount,
            droppedFrameCount = droppedFrameCount,
            frameMetadata = frameMetadata?.toList(),
            isPartial = sawEncodeFailure || finalizationNote != null || droppedFrameCount > 0,
            finalizationNote = finalizationNote
        )
    }

    private fun initializeEncoder(frameWidth: Int, frameHeight: Int) {
        outputFile.parentFile?.mkdirs()
        if (outputFile.exists()) {
            outputFile.delete()
        }

        width = frameWidth - (frameWidth % 2)
        height = frameHeight - (frameHeight % 2)
        if (width <= 0 || height <= 0) {
            throw IllegalStateException("Invalid frame dimensions: ${frameWidth}x${frameHeight}")
        }
        reusableDestinationRect = Rect(0, 0, width, height)

        val codecName = MediaCodecListProvider.findAvcEncoderName()
            ?: throw IllegalStateException("No AVC encoder available")

        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, settings.bitRate)
            setInteger(MediaFormat.KEY_FRAME_RATE, settings.frameRate)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, settings.iFrameIntervalSeconds)
        }

        codec = MediaCodec.createByCodecName(codecName).apply {
            configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            inputSurface = createInputSurface()
            start()
        }
        muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    }

    private fun encodeFrame(bitmap: Bitmap, timeMs: Long) {
        val encoder = codec ?: return
        val surface = inputSurface
        if (surface == null) {
            droppedFrameCount += 1
            return
        }
        val canvas = try {
            surface.lockCanvas(null)
        } catch (_: Exception) {
            droppedFrameCount += 1
            return
        }
        try {
            canvas.drawBitmap(bitmap, null, reusableDestinationRect!!, null)
        } finally {
            surface.unlockCanvasAndPost(canvas)
        }

        drainEncoder(endOfStream = false)
    }

    private fun finalizeEncoder() {
        if (finalized) {
            return
        }
        finalized = true
        close()

        try {
            val encoder = codec
            if (encoder != null) {
                encoder.signalEndOfInputStream()
                drainEncoder(endOfStream = true)
            }
        } catch (e: Exception) {
            finalizationNote = e.message ?: "Failed to finalize video encoder"
            sawEncodeFailure = true
        } finally {
            try {
                codec?.stop()
            } catch (_: Exception) {
                // Ignore
            }
            try {
                codec?.release()
            } catch (_: Exception) {
                // Ignore
            }
            codec = null
            try {
                inputSurface?.release()
            } catch (_: Exception) {
                // Ignore
            }
            inputSurface = null
            releaseReusableEncodeBitmap()

            try {
                if (muxerStarted) {
                    muxer?.stop()
                }
            } catch (_: Exception) {
                // Ignore
            }
            try {
                muxer?.release()
            } catch (_: Exception) {
                // Ignore
            }
            muxer = null
            muxerStarted = false
            trackIndex = -1
        }
    }

    private fun getBitmapForEncoding(sourceBitmap: Bitmap): Bitmap {
        if (sourceBitmap.width == width && sourceBitmap.height == height) {
            return sourceBitmap
        }
        val reusableBitmap = ensureReusableEncodeBitmap()
        reusableEncodeCanvas!!.drawBitmap(
            sourceBitmap,
            null,
            reusableDestinationRect!!,
            null
        )
        return reusableBitmap
    }

    private fun ensureReusableEncodeBitmap(): Bitmap {
        reusableEncodeBitmap?.let {
            return it
        }
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        reusableEncodeBitmap = bitmap
        reusableEncodeCanvas = Canvas(bitmap)
        return bitmap
    }

    private fun releaseReusableEncodeBitmap() {
        reusableEncodeBitmap?.recycle()
        reusableEncodeBitmap = null
        reusableEncodeCanvas = null
        reusableDestinationRect = null
    }

    private fun drainEncoder(endOfStream: Boolean) {
        val encoder = codec ?: return
        val mediaMuxer = muxer ?: return
        val bufferInfo = MediaCodec.BufferInfo()
        var retries = 0

        while (true) {
            val outputBufferIndex = encoder.dequeueOutputBuffer(bufferInfo, 5_000)
            when {
                outputBufferIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (!endOfStream || retries++ > 10) {
                        return
                    }
                }
                outputBufferIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    if (muxerStarted) {
                        throw IllegalStateException("Output format changed twice")
                    }
                    trackIndex = mediaMuxer.addTrack(encoder.outputFormat)
                    mediaMuxer.start()
                    muxerStarted = true
                }
                outputBufferIndex >= 0 -> {
                    val outputBuffer = encoder.getOutputBuffer(outputBufferIndex)
                    if (outputBuffer != null && bufferInfo.size > 0) {
                        if (!muxerStarted) {
                            throw IllegalStateException("Muxer has not started")
                        }
                        outputBuffer.position(bufferInfo.offset)
                        outputBuffer.limit(bufferInfo.offset + bufferInfo.size)
                        mediaMuxer.writeSampleData(trackIndex, outputBuffer, bufferInfo)
                        encodedFrameCount += 1
                    }
                    encoder.releaseOutputBuffer(outputBufferIndex, false)

                    if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                        return
                    }
                }
            }
        }
    }

    private external fun createNativeContext(assetManager: AssetManager): Long

    private external fun destroyNativeContext(context: Long): Unit

    private external fun detectFacialLandmarks(context: Long, image: Bitmap, left: Float, top: Float, width: Float, height: Float): FloatArray?

    private fun close() {
        nativeContext?.let {
            destroyNativeContext(it)
            nativeContext = null
        }
    }
}

private object MediaCodecListProvider {
    fun findAvcEncoderName(): String? {
        val codecList = MediaCodecList(MediaCodecList.REGULAR_CODECS)
        return codecList.codecInfos.firstOrNull { codecInfo ->
            codecInfo.isEncoder && codecInfo.supportedTypes.any { it == MediaFormat.MIMETYPE_VIDEO_AVC }
        }?.name
    }
}
