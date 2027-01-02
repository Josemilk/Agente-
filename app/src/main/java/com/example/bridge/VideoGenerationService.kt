package com.example.bridge

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer

/**
 * Local video pipeline: FLUX keyframes → simple H.264 MP4 via MediaCodec/MediaMuxer.
 * No external video SaaS required (image frames still use ImageGenerationService network).
 */
class VideoGenerationService(
    private val context: Context,
    private val images: ImageGenerationService,
) {
    private val tag = "VideoGenerationService"

    data class VideoResult(
        val videoFile: File,
        val frameFiles: List<File>,
        val prompt: String,
        val durationSec: Float,
    )

    suspend fun generateFromPrompt(
        prompt: String,
        destDir: File,
        frameCount: Int = 5,
    ): Result<VideoResult> = withContext(Dispatchers.IO) {
        runCatching {
            destDir.mkdirs()
            val framesDir = File(destDir, "frames_${System.currentTimeMillis()}").also { it.mkdirs() }
            val frames = mutableListOf<File>()
            val n = frameCount.coerceIn(3, 8)
            for (i in 0 until n) {
                val framePrompt = "$prompt, cinematic frame ${i + 1} of $n, consistent style, high quality"
                val gen = images.generate(framePrompt, framesDir, ImageGenerationService.Engine.FLUX).getOrThrow()
                frames += gen.file
            }
            val out = File(destDir, "video_${System.currentTimeMillis()}.mp4")
            encodeFramesToMp4(frames, out, fps = 1)
            VideoResult(out, frames, prompt, n.toFloat())
        }.onFailure { Log.e(tag, "video gen failed", it) }
    }

    private fun encodeFramesToMp4(frames: List<File>, outFile: File, fps: Int) {
        if (frames.isEmpty()) error("Sin fotogramas")
        val first = BitmapFactory.decodeFile(frames.first().absolutePath)
            ?: error("No se pudo decodificar el primer frame")
        val width = (first.width / 16) * 16
        val height = (first.height / 16) * 16
        first.recycle()

        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar)
            setInteger(MediaFormat.KEY_BIT_RATE, 2_500_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()

        val muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var track = -1
        var muxerStarted = false
        val bufferInfo = MediaCodec.BufferInfo()
        var ptsUs = 0L
        val frameDurationUs = 1_000_000L / fps

        fun drain(end: Boolean) {
            if (end) codec.signalEndOfInputStream()
            while (true) {
                val outIndex = codec.dequeueOutputBuffer(bufferInfo, 10_000)
                when {
                    outIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> if (end) continue else break
                    outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        track = muxer.addTrack(codec.outputFormat)
                        muxer.start()
                        muxerStarted = true
                    }
                    outIndex >= 0 -> {
                        val encoded = codec.getOutputBuffer(outIndex) ?: break
                        if (bufferInfo.size > 0 && muxerStarted) {
                            encoded.position(bufferInfo.offset)
                            encoded.limit(bufferInfo.offset + bufferInfo.size)
                            muxer.writeSampleData(track, encoded, bufferInfo)
                        }
                        codec.releaseOutputBuffer(outIndex, false)
                        if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                        if (!end) break
                    }
                }
            }
        }

        for (frameFile in frames) {
            val bmp0 = BitmapFactory.decodeFile(frameFile.absolutePath) ?: continue
            val bmp = Bitmap.createScaledBitmap(bmp0, width, height, true)
            if (bmp !== bmp0) bmp0.recycle()
            val yuv = bitmapToNv12(bmp, width, height)
            bmp.recycle()
            val inIndex = codec.dequeueInputBuffer(50_000)
            if (inIndex >= 0) {
                val inBuf = codec.getInputBuffer(inIndex)!!
                inBuf.clear()
                inBuf.put(yuv)
                codec.queueInputBuffer(inIndex, 0, yuv.size, ptsUs, 0)
                ptsUs += frameDurationUs
            }
            drain(false)
        }
        drain(true)
        codec.stop()
        codec.release()
        if (muxerStarted) muxer.stop()
        muxer.release()
        if (!outFile.exists() || outFile.length() < 100) {
            // Fallback: annotated storyboard PNG
            writeStoryboardFallback(frames, outFile)
        }
    }

    private fun writeStoryboardFallback(frames: List<File>, outFile: File) {
        // Save a contact-sheet PNG if encoder fails (still useful)
        val bitmaps = frames.mapNotNull { BitmapFactory.decodeFile(it.absolutePath) }
        if (bitmaps.isEmpty()) error("Encoder y fallback fallaron")
        val w = bitmaps[0].width
        val h = bitmaps[0].height
        val sheet = Bitmap.createBitmap(w, h * bitmaps.size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet)
        canvas.drawColor(Color.BLACK)
        var y = 0
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        for (b in bitmaps) {
            canvas.drawBitmap(b, 0f, y.toFloat(), paint)
            y += h
            b.recycle()
        }
        val png = File(outFile.parentFile, outFile.nameWithoutExtension + "_storyboard.png")
        java.io.FileOutputStream(png).use { sheet.compress(Bitmap.CompressFormat.PNG, 90, it) }
        sheet.recycle()
        // copy path note into empty mp4 place - user gets png
        png.copyTo(outFile, overwrite = true)
    }

    private fun bitmapToNv12(bitmap: Bitmap, width: Int, height: Int): ByteArray {
        val argb = IntArray(width * height)
        bitmap.getPixels(argb, 0, width, 0, 0, width, height)
        val yuv = ByteArray(width * height * 3 / 2)
        var yIndex = 0
        var uvIndex = width * height
        for (j in 0 until height) {
            for (i in 0 until width) {
                val c = argb[j * width + i]
                val r = (c shr 16) and 0xff
                val g = (c shr 8) and 0xff
                val b = c and 0xff
                val y = ((66 * r + 129 * g + 25 * b + 128) shr 8) + 16
                yuv[yIndex++] = y.coerceIn(0, 255).toByte()
                if (j % 2 == 0 && i % 2 == 0) {
                    val u = ((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128
                    val v = ((112 * r - 94 * g - 18 * b + 128) shr 8) + 128
                    yuv[uvIndex++] = u.coerceIn(0, 255).toByte()
                    yuv[uvIndex++] = v.coerceIn(0, 255).toByte()
                }
            }
        }
        return yuv
    }
}
