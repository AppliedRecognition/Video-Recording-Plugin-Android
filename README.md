# Video Recording Plugin for Android

Record a video of a [face capture](https://github.com/AppliedRecognition/Face-Capture-Android) session.

## Installation

Add the following dependencies in your build file:

```kotlin
dependencies {
  implementation(platform("com.appliedrec:verid-bom:3002.0.0"))
  implementation("com.appliedrec:video-recording-plugin")
}
```

## Usage

```kotlin
suspend fun captureFaces(context: ComponentActivity): VideoRecordingResult? {
    val videoFile = File(context.filesDir, "session_video.mp4")
    val faceCaptureResult = FaceCapture.captureFaces(context) {
        createFaceDetection = { FaceDetectionRetinaFace.create(context) }
        createFaceTrackingPlugins = {
            listOf(
                VideoRecordingPlugin(
                    context,
                    videoFile,
                    VideoRecordingSettings(collectFrameMetadata = true)
                )
            )
        }
    }
    return faceCaptureResult.metadata.firstNotNullOfOrNull {
        it.value.results.firstOrNull()?.result?.getOrNull() as? VideoRecordingResult
    }
}
```
