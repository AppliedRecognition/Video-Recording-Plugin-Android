package com.appliedrec.videorecordingplugin

data class VideoRecordingSettings(
    val frameRate: Int = 30,
    val bitRate: Int = 2_000_000,
    val iFrameIntervalSeconds: Int = 1,
    val collectFrameMetadata: Boolean = false
)
