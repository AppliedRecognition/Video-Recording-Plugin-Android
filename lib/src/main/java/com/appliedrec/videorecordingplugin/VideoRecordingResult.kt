package com.appliedrec.videorecordingplugin

import android.graphics.PointF
import android.graphics.RectF
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.descriptors.element
import kotlinx.serialization.encoding.CompositeDecoder
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.encoding.decodeStructure
import kotlinx.serialization.encoding.encodeStructure

@Serializable
data class VideoFrameMetadata(
    val serialNumber: ULong,
    val timeMs: Long,
    val faceTrackingState: String,
    @Serializable(with = RectFSerializer::class)
    val faceBounds: RectF?,
    @Serializable(with = RectFSerializer::class)
    val smoothedFaceBounds: RectF?,
    @Serializable(with = PointFListSerializer::class)
    val facialLandmarks: List<PointF>?
)

@Serializable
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

private object PointFSerializer : KSerializer<PointF> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("PointF") {
        element<Float>("x")
        element<Float>("y")
    }

    override fun serialize(encoder: Encoder, value: PointF) {
        encoder.encodeStructure(descriptor) {
            encodeFloatElement(descriptor, 0, value.x)
            encodeFloatElement(descriptor, 1, value.y)
        }
    }

    override fun deserialize(decoder: Decoder): PointF {
        var x = 0f
        var y = 0f
        var hasX = false
        var hasY = false
        decoder.decodeStructure(descriptor) {
            while (true) {
                when (val index = decodeElementIndex(descriptor)) {
                    CompositeDecoder.DECODE_DONE -> break
                    0 -> {
                        x = decodeFloatElement(descriptor, 0)
                        hasX = true
                    }
                    1 -> {
                        y = decodeFloatElement(descriptor, 1)
                        hasY = true
                    }
                    else -> throw SerializationException("Unexpected index $index for PointF")
                }
            }
        }
        if (!hasX || !hasY) {
            throw SerializationException("PointF requires x and y")
        }
        return PointF(x, y)
    }
}

private object RectFSerializer : KSerializer<RectF> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("RectF") {
        element<Float>("left")
        element<Float>("top")
        element<Float>("right")
        element<Float>("bottom")
    }

    override fun serialize(encoder: Encoder, value: RectF) {
        encoder.encodeStructure(descriptor) {
            encodeFloatElement(descriptor, 0, value.left)
            encodeFloatElement(descriptor, 1, value.top)
            encodeFloatElement(descriptor, 2, value.right)
            encodeFloatElement(descriptor, 3, value.bottom)
        }
    }

    override fun deserialize(decoder: Decoder): RectF {
        var left = 0f
        var top = 0f
        var right = 0f
        var bottom = 0f
        var hasLeft = false
        var hasTop = false
        var hasRight = false
        var hasBottom = false
        decoder.decodeStructure(descriptor) {
            while (true) {
                when (val index = decodeElementIndex(descriptor)) {
                    CompositeDecoder.DECODE_DONE -> break
                    0 -> {
                        left = decodeFloatElement(descriptor, 0)
                        hasLeft = true
                    }
                    1 -> {
                        top = decodeFloatElement(descriptor, 1)
                        hasTop = true
                    }
                    2 -> {
                        right = decodeFloatElement(descriptor, 2)
                        hasRight = true
                    }
                    3 -> {
                        bottom = decodeFloatElement(descriptor, 3)
                        hasBottom = true
                    }
                    else -> throw SerializationException("Unexpected index $index for RectF")
                }
            }
        }
        if (!hasLeft || !hasTop || !hasRight || !hasBottom) {
            throw SerializationException("RectF requires left, top, right, bottom")
        }
        return RectF(left, top, right, bottom)
    }
}

private object PointFListSerializer : KSerializer<List<PointF>> {
    private val delegate = ListSerializer(PointFSerializer)
    override val descriptor: SerialDescriptor = delegate.descriptor

    override fun serialize(encoder: Encoder, value: List<PointF>) {
        delegate.serialize(encoder, value)
    }

    override fun deserialize(decoder: Decoder): List<PointF> {
        return delegate.deserialize(decoder)
    }
}
