package com.appliedrec.videorecordingplugin

import android.graphics.BitmapFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.appliedrec.verid3.common.Image
import com.appliedrec.verid3.common.serialization.fromBitmap
import com.appliedrec.verid3.facedetection.retinaface.FaceDetectionRetinaFace
import kotlinx.coroutines.runBlocking
import org.junit.Assert
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class FacialLandmarkDetectionTest {

    @Test
    fun testDetectFacialLandmarks(): Unit = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().context
        val faceDetection = FaceDetectionRetinaFace.create(context)
        val (image, bitmap) = context.assets.open("face.jpg").use { inputStream ->
            val bitmap = BitmapFactory.decodeStream(inputStream)
            Image.fromBitmap(bitmap) to bitmap
        }
        val face = faceDetection.detectFacesInImage(image, 1).first()
        val plugin = VideoRecordingPlugin(context, File.createTempFile("test", "mp4"))
        val landmarks = plugin.detectFacialLandmarks(bitmap, face.bounds)
        Assert.assertNotNull(landmarks)
        Assert.assertEquals(98, landmarks!!.size)
    }
}
