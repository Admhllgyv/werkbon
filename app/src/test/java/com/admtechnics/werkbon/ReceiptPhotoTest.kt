package com.admtechnics.werkbon

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.ExifInterface
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import java.io.ByteArrayInputStream
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReceiptPhotoTest {
    @get:Rule val folder = TemporaryFolder()

    private fun writePhoto(file: File, width: Int, height: Int) {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.WHITE)
        file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 98, it)) }
        bitmap.recycle()
    }

    @Test fun tallReceiptKeepsFinePrintResolutionBeforeRecognition() {
        val photo = folder.newFile("long.jpg")
        writePhoto(photo, 2000, 6000)
        ReceiptPhoto.prepare(photo)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(photo.path, bounds)
        // The previous preparation reduced this source to 500 × 1500.
        assertEquals(1365, bounds.outWidth)
        assertEquals(4096, bounds.outHeight)
        assertEquals("image/jpeg", bounds.outMimeType)
    }

    @Test fun smallPhotographsAreNotEnlargedAndLargeDecodeIsBounded() {
        assertEquals(800 to 1200, ReceiptPhoto.outputSize(800, 1200))
        val sample = ReceiptPhoto.decodeSample(12000, 8000)
        assertTrue(sample > 1)
        val width = (12000L + sample - 1) / sample
        val height = (8000L + sample - 1) / sample
        assertTrue(width * height <= 12_000_000L)
        val result = ReceiptPhoto.outputSize(4000, 3000)
        assertTrue(result.first.toLong() * result.second <= 8_000_000L)
        assertTrue(maxOf(result.first, result.second) <= 4096)
    }

    @Test fun allExifOrientationsBecomeUprightWithoutMirroringMistakes() {
        val colors = listOf(Color.RED, Color.GREEN, Color.BLUE, Color.YELLOW)
        val expected = mapOf(
            1 to listOf(0, 1, 2, 3), 2 to listOf(1, 0, 3, 2),
            3 to listOf(3, 2, 1, 0), 4 to listOf(2, 3, 0, 1),
            5 to listOf(0, 2, 1, 3), 6 to listOf(2, 0, 3, 1),
            7 to listOf(3, 1, 2, 0), 8 to listOf(1, 3, 0, 2)
        )
        for ((orientation, corners) in expected) {
            val photo = folder.newFile("orientation-$orientation.jpg")
            val source = Bitmap.createBitmap(80, 40, Bitmap.Config.ARGB_8888)
            for (y in 0 until 40) for (x in 0 until 80) source.setPixel(x, y, colors[(if (y < 20) 0 else 2) + if (x < 40) 0 else 1])
            photo.outputStream().use { source.compress(Bitmap.CompressFormat.JPEG, 100, it) }
            source.recycle()
            ExifInterface(photo.path).apply {
                setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString())
                saveAttributes()
            }
            ReceiptPhoto.prepare(photo)
            val upright = requireNotNull(BitmapFactory.decodeFile(photo.path))
            assertEquals(if (orientation >= 5) 40 else 80, upright.width)
            assertEquals(if (orientation >= 5) 80 else 40, upright.height)
            val pixels = listOf(upright.getPixel(8, 8), upright.getPixel(upright.width - 9, 8),
                upright.getPixel(8, upright.height - 9), upright.getPixel(upright.width - 9, upright.height - 9))
            pixels.forEachIndexed { index, actual ->
                val color = colors[corners[index]]
                assertTrue("orientation $orientation, corner $index", abs(Color.red(color) - Color.red(actual)) < 40 &&
                    abs(Color.green(color) - Color.green(actual)) < 40 && abs(Color.blue(color) - Color.blue(actual)) < 40)
            }
            upright.recycle()
            val storedOrientation = ExifInterface(photo.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            assertTrue(storedOrientation == ExifInterface.ORIENTATION_NORMAL || storedOrientation == ExifInterface.ORIENTATION_UNDEFINED)
        }
    }

    @Test fun invalidInputIsRejectedWithoutReplacingTheOriginal() {
        val photo = folder.newFile("bad.jpg")
        val bytes = "not a photograph".toByteArray()
        photo.writeBytes(bytes)
        assertThrows(IllegalArgumentException::class.java) { ReceiptPhoto.prepare(photo) }
        assertArrayEquals(bytes, photo.readBytes())
    }

    @Test fun selectedFileCopyStopsAtTheReceiptSizeLimit() {
        val photo = folder.newFile("too-large.jpg")
        val source = ByteArrayInputStream(ByteArray((ReceiptPhoto.MAX_INPUT_BYTES + 1).toInt()))
        source.use { assertThrows(IllegalArgumentException::class.java) { ReceiptPhoto.copySource(it, photo) } }
        assertTrue(photo.length() <= ReceiptPhoto.MAX_INPUT_BYTES)
    }

    @Test fun resumedImportReusesCompletedPhotoAfterTemporarySourceDisappears() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val name = "r_${java.util.UUID.randomUUID()}.jpg"
        val pending = folder.newFile("pending.jpg")
        writePhoto(pending, 100, 160)
        ReceiptPhoto.store(context, name, pending, null)
        val saved = DataFiles.resolve(context, "receipts/$name")
        val preparedBytes = saved.readBytes()
        assertFalse(pending.exists())
        // A recreated effect may no longer have permission to the original picked URI.
        ReceiptPhoto.store(context, name, pending, Uri.parse("content://unavailable/original"))
        assertArrayEquals(preparedBytes, saved.readBytes())
        assertFalse(pending.exists())
    }
}
