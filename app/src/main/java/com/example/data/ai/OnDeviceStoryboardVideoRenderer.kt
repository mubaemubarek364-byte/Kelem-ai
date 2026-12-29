package com.example.data.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMuxer
import android.util.Log
import com.example.domain.CameraMotion
import com.example.domain.StudioVideoState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.URLEncoder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

private const val RENDER_TAG = "QelemStoryboardVideo"
private const val VIDEO_FPS = 24
private const val USER_AGENT = "QelemAI/1.0 (Android; Mobile)"

internal class OnDeviceStoryboardVideoRenderer(
    private val appContext: Context,
    private val httpClient: OkHttpClient
) {
    suspend fun renderMotionClip(
        basePrompt: String,
        scenePrompts: List<String>,
        aspectRatio: String,
        durationSeconds: Int,
        cameraMotion: CameraMotion,
        onProgress: suspend (String) -> Unit
    ): StudioVideoState = withContext(Dispatchers.IO) {
        val (width, height) = resolveDimensions(aspectRatio)
        val clampedDuration = durationSeconds.coerceIn(4, 10)
        val promptsToFetch = scenePrompts.take(if (clampedDuration >= 8) 3 else 2)
            .ifEmpty { listOf(basePrompt) }

        onProgress("3D AI የቪዲዮ ትዕይንቶችን በመሳል ላይ… Rendering ${promptsToFetch.size} AI scenes")

        val keyframes = mutableListOf<Bitmap>()
        try {
            val baseSeed = Random.nextInt(1000, 900_000)
            for ((index, scenePrompt) in promptsToFetch.withIndex()) {
                currentCoroutineContext().ensureActive()
                onProgress("ትዕይንት ${index + 1}/${promptsToFetch.size} በመፍጠር ላይ… Generating scene ${index + 1}")
                val bmp = fetchFluxKeyframe(
                    prompt = scenePrompt,
                    width = width,
                    height = height,
                    seed = baseSeed + index * 37
                ) ?: fetchFluxKeyframe(
                    prompt = scenePrompt,
                    width = width,
                    height = height,
                    seed = baseSeed + index * 97 + 13
                )
                if (bmp != null) {
                    keyframes.add(scaleCenterCrop(bmp, width, height))
                    if (bmp !== keyframes.last()) {
                        bmp.recycle()
                    }
                }
            }

            if (keyframes.isEmpty()) {
                return@withContext StudioVideoState.Error(
                    "የቪዲዮ ትዕይንቶችን ማምጣት አልተቻለም። እባክዎ ኢንተርኔትዎን አረጋግጠው እንደገና ይሞክሩ።"
                )
            }

            currentCoroutineContext().ensureActive()
            onProgress("MP4 ቪዲዮ በማቀናበር ላይ… Encoding ${clampedDuration}s MP4")

            val outDir = File(appContext.cacheDir, "videos").apply { mkdirs() }
            val outFile = File(outDir, "qelem_motion_${System.currentTimeMillis()}.mp4")

            val encodedOk = encodeKeyframesToMp4(
                keyframes = keyframes,
                width = width,
                height = height,
                durationSeconds = clampedDuration,
                cameraMotion = cameraMotion,
                outputFile = outFile
            )

            if (!encodedOk || !outFile.exists() || outFile.length() < 8_000L) {
                outFile.delete()
                return@withContext StudioVideoState.Error(
                    "የ MP4 ቪዲዮ ፋይሉን ማቀናበር አልተቻለም።"
                )
            }

            StudioVideoState.Success(
                videoFile = outFile,
                usedPrompt = basePrompt,
                durationSeconds = clampedDuration,
                engineLabel = "Qelem 3D Motion • ${clampedDuration}s"
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(RENDER_TAG, "Failed rendering on-device storyboard MP4", e)
            StudioVideoState.Error(FirebaseQelemAiRepository.formatFriendlyAiError(e))
        } finally {
            keyframes.forEach { if (!it.isRecycled) it.recycle() }
        }
    }

    private fun resolveDimensions(aspectRatio: String): Pair<Int, Int> {
        return when (aspectRatio) {
            "16:9" -> 640 to 368 // multiples of 16
            "9:16" -> 368 to 640
            "4:3" -> 640 to 480
            else -> 512 to 512
        }
    }

    private fun fetchFluxKeyframe(
        prompt: String,
        width: Int,
        height: Int,
        seed: Int
    ): Bitmap? {
        val fetchWidth = (width * 3) / 2
        val fetchHeight = (height * 3) / 2
        val encoded = URLEncoder.encode(prompt.take(750), "UTF-8").replace("+", "%20")
        val url = "https://image.pollinations.ai/prompt/$encoded?width=$fetchWidth&height=$fetchHeight&model=flux&enhance=true&nologo=true&seed=$seed"
        return try {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "image/*")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val bytes = resp.body?.bytes() ?: return null
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            }
        } catch (e: Exception) {
            Log.w(RENDER_TAG, "Failed fetching FLUX keyframe", e)
            null
        }
    }

    private fun scaleCenterCrop(source: Bitmap, targetWidth: Int, targetHeight: Int): Bitmap {
        // Render slightly oversized canvas source (1.22x) so zoom/pan stays razor sharp
        val overW = (targetWidth * 1.24f).toInt()
        val overH = (targetHeight * 1.24f).toInt()
        val out = Bitmap.createBitmap(overW, overH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val scale = maxOf(overW.toFloat() / source.width, overH.toFloat() / source.height)
        val dx = (overW - source.width * scale) / 2f
        val dy = (overH - source.height * scale) / 2f
        val matrix = Matrix().apply {
            setScale(scale, scale)
            postTranslate(dx, dy)
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(source, matrix, paint)
        return out
    }

    private fun encodeKeyframesToMp4(
        keyframes: List<Bitmap>,
        width: Int,
        height: Int,
        durationSeconds: Int,
        cameraMotion: CameraMotion,
        outputFile: File
    ): Boolean {
        val totalFrames = durationSeconds * VIDEO_FPS
        val selected = pickAvcEncoder()
        val codecName = selected.first
        val colorFormat = selected.second

        var encoder: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var frameBitmap: Bitmap? = null

        try {
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, colorFormat)
                setInteger(MediaFormat.KEY_BIT_RATE, 2_200_000)
                setInteger(MediaFormat.KEY_FRAME_RATE, VIDEO_FPS)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }

            encoder = if (codecName != null) {
                MediaCodec.createByCodecName(codecName)
            } else {
                MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            }
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoder.start()

            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

            frameBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(frameBitmap)
            val argbPixels = IntArray(width * height)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            val vignettePaint = createVignettePaint(width, height)

            var trackIndex = -1
            var muxerStarted = false
            val bufferInfo = MediaCodec.BufferInfo()

            for (frameIdx in 0 until totalFrames) {
                renderSceneFrame(
                    canvas = canvas,
                    width = width,
                    height = height,
                    keyframes = keyframes,
                    frameIndex = frameIdx,
                    totalFrames = totalFrames,
                    cameraMotion = cameraMotion,
                    paint = paint,
                    vignettePaint = vignettePaint
                )

                frameBitmap.getPixels(argbPixels, 0, width, 0, 0, width, height)

                val inIndex = encoder.dequeueInputBuffer(20_000L)
                if (inIndex >= 0) {
                    val ptsUs = (frameIdx.toLong() * 1_000_000L) / VIDEO_FPS
                    val inputImage = try {
                        encoder.getInputImage(inIndex)
                    } catch (_: Exception) {
                        null
                    }
                    val byteCount = if (inputImage != null) {
                        fillImageYuv420(argbPixels, width, height, inputImage)
                        inputImage.close()
                        // Byte count hint for BufferInfo; MediaCodec ignores exact size when Image planes used
                        width * height * 3 / 2
                    } else {
                        val inputBuffer = encoder.getInputBuffer(inIndex)
                        if (inputBuffer != null) {
                            inputBuffer.clear()
                            val yuv = encodeArgbToYuvBytes(
                                argb = argbPixels,
                                width = width,
                                height = height,
                                semiPlanar = (colorFormat == MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar)
                            )
                            inputBuffer.put(yuv)
                            yuv.size
                        } else {
                            0
                        }
                    }
                    encoder.queueInputBuffer(inIndex, 0, byteCount, ptsUs, 0)
                }

                val drainState = drainEncoderOutput(
                    encoder = encoder,
                    muxer = muxer,
                    bufferInfo = bufferInfo,
                    trackIndex = trackIndex,
                    muxerStarted = muxerStarted,
                    endOfStream = false
                )
                trackIndex = drainState.first
                muxerStarted = drainState.second
            }

            // Signal end of stream in ByteBuffer mode
            var eosSent = false
            for (attempt in 0 until 20) {
                val inIndex = encoder.dequeueInputBuffer(15_000L)
                if (inIndex >= 0) {
                    val ptsUs = (totalFrames.toLong() * 1_000_000L) / VIDEO_FPS
                    encoder.queueInputBuffer(inIndex, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    eosSent = true
                    break
                }
                val drainState = drainEncoderOutput(encoder, muxer, bufferInfo, trackIndex, muxerStarted, false)
                trackIndex = drainState.first
                muxerStarted = drainState.second
            }

            if (eosSent) {
                val drainState = drainEncoderOutput(encoder, muxer, bufferInfo, trackIndex, muxerStarted, true)
                muxerStarted = drainState.second
            }

            return muxerStarted
        } catch (e: Exception) {
            Log.e(RENDER_TAG, "MediaCodec MP4 encoding failed", e)
            return false
        } finally {
            frameBitmap?.recycle()
            try {
                encoder?.stop()
            } catch (_: Exception) {
            }
            try {
                encoder?.release()
            } catch (_: Exception) {
            }
            try {
                muxer?.stop()
            } catch (_: Exception) {
            }
            try {
                muxer?.release()
            } catch (_: Exception) {
            }
        }
    }

    private fun drainEncoderOutput(
        encoder: MediaCodec,
        muxer: MediaMuxer,
        bufferInfo: MediaCodec.BufferInfo,
        trackIndex: Int,
        muxerStarted: Boolean,
        endOfStream: Boolean
    ): Pair<Int, Boolean> {
        var currentTrack = trackIndex
        var started = muxerStarted
        var spinCount = 0

        while (true) {
            val outIndex = encoder.dequeueOutputBuffer(bufferInfo, if (endOfStream) 15_000L else 0L)
            when {
                outIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (!endOfStream || ++spinCount > 60) break
                }
                outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    if (!started) {
                        currentTrack = muxer.addTrack(encoder.outputFormat)
                        muxer.start()
                        started = true
                    }
                }
                outIndex >= 0 -> {
                    val encodedData = encoder.getOutputBuffer(outIndex)
                    if (encodedData != null) {
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                            bufferInfo.size = 0
                        }
                        if (bufferInfo.size > 0 && started && currentTrack >= 0) {
                            encodedData.position(bufferInfo.offset)
                            encodedData.limit(bufferInfo.offset + bufferInfo.size)
                            muxer.writeSampleData(currentTrack, encodedData, bufferInfo)
                        }
                    }
                    encoder.releaseOutputBuffer(outIndex, false)
                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        break
                    }
                }
            }
        }
        return currentTrack to started
    }

    private fun pickAvcEncoder(): Pair<String?, Int> {
        val list = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
        for (info in list) {
            if (!info.isEncoder) continue
            if (!info.supportedTypes.any { it.equals(MediaFormat.MIMETYPE_VIDEO_AVC, ignoreCase = true) }) continue
            val caps = try {
                info.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC)
            } catch (_: Exception) {
                continue
            }
            val formats = caps.colorFormats
            if (MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible in formats) {
                return info.name to MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible
            }
            if (MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar in formats) {
                return info.name to MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar
            }
            if (MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar in formats) {
                return info.name to MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar
            }
        }
        return null to MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible
    }

    private fun renderSceneFrame(
        canvas: Canvas,
        width: Int,
        height: Int,
        keyframes: List<Bitmap>,
        frameIndex: Int,
        totalFrames: Int,
        cameraMotion: CameraMotion,
        paint: Paint,
        vignettePaint: Paint
    ) {
        canvas.drawColor(android.graphics.Color.BLACK)
        val count = keyframes.size
        val framesPerScene = totalFrames.toFloat() / count.toFloat()
        val exactScene = frameIndex / framesPerScene
        val sceneIdx = exactScene.toInt().coerceIn(0, count - 1)
        val localProgress = (exactScene - sceneIdx).coerceIn(0f, 1f)

        // Draw primary scene with smooth camera motion
        paint.alpha = 255
        drawAnimatedScene(
            canvas = canvas,
            bmp = keyframes[sceneIdx],
            outWidth = width,
            outHeight = height,
            progress = localProgress,
            sceneIndex = sceneIdx,
            cameraMotion = cameraMotion,
            paint = paint
        )

        // Smooth cross-dissolve into next scene over the last 22% of the segment
        val fadeStart = 0.78f
        if (sceneIdx < count - 1 && localProgress > fadeStart) {
            val blend = ((localProgress - fadeStart) / (1f - fadeStart)).coerceIn(0f, 1f)
            val smoothBlend = (0.5f - 0.5f * cos(blend * PI)).toFloat()
            paint.alpha = (smoothBlend * 255f).toInt().coerceIn(0, 255)
            drawAnimatedScene(
                canvas = canvas,
                bmp = keyframes[sceneIdx + 1],
                outWidth = width,
                outHeight = height,
                progress = blend * 0.14f,
                sceneIndex = sceneIdx + 1,
                cameraMotion = cameraMotion,
                paint = paint
            )
            paint.alpha = 255
        }

        // Subtle cinematic vignette polish
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), vignettePaint)
    }

    private fun drawAnimatedScene(
        canvas: Canvas,
        bmp: Bitmap,
        outWidth: Int,
        outHeight: Int,
        progress: Float,
        sceneIndex: Int,
        cameraMotion: CameraMotion,
        paint: Paint
    ) {
        val eased = (0.5f - 0.5f * cos(progress * PI)).toFloat()
        val dir = if (sceneIndex % 2 == 0) 1f else -1f

        val baseScale = minOf(
            outWidth.toFloat() / bmp.width,
            outHeight.toFloat() / bmp.height
        ) * 1.12f

        val zoom: Float
        val panX: Float
        val panY: Float
        val angle: Float

        when (cameraMotion) {
            CameraMotion.DOLLY_IN -> {
                zoom = baseScale * (1.0f + 0.14f * eased)
                panX = outWidth * 0.015f * dir * (eased - 0.5f)
                panY = -outHeight * 0.015f * (eased - 0.5f)
                angle = 0f
            }
            CameraMotion.DRONE_ORBIT -> {
                zoom = baseScale * (1.03f + 0.08f * sin(eased * PI).toFloat())
                panX = outWidth * 0.055f * dir * (eased - 0.5f)
                panY = outHeight * 0.02f * cos(eased * PI).toFloat()
                angle = 1.4f * dir * (eased - 0.5f)
            }
            CameraMotion.TRACKING -> {
                zoom = baseScale * (1.06f + 0.05f * eased)
                panX = outWidth * 0.05f * dir * (eased - 0.5f)
                panY = outHeight * 0.012f * sin(eased * PI * 3.0).toFloat()
                angle = 0.8f * sin(eased * PI * 2.0).toFloat()
            }
            CameraMotion.STATIC_FRAME -> {
                zoom = baseScale * (1.0f + 0.04f * eased)
                panX = 0f
                panY = -outHeight * 0.008f * eased
                angle = 0f
            }
        }

        val matrix = Matrix().apply {
            setTranslate(-bmp.width / 2f, -bmp.height / 2f)
            postScale(zoom, zoom)
            if (angle != 0f) postRotate(angle)
            postTranslate(outWidth / 2f + panX, outHeight / 2f + panY)
        }
        canvas.drawBitmap(bmp, matrix, paint)
    }

    private fun createVignettePaint(width: Int, height: Int): Paint {
        val radius = maxOf(width, height) * 0.72f
        val shader = RadialGradient(
            width / 2f,
            height / 2f,
            radius,
            intArrayOf(0x00000000, 0x00000000, 0x38000000),
            floatArrayOf(0f, 0.68f, 1f),
            Shader.TileMode.CLAMP
        )
        return Paint().apply { this.shader = shader }
    }

    private fun fillImageYuv420(argb: IntArray, width: Int, height: Int, image: Image) {
        val planes = image.planes
        val yPlane = planes[0]
        val uPlane = planes[1]
        val vPlane = planes[2]

        val yBuf = yPlane.buffer
        val uBuf = uPlane.buffer
        val vBuf = vPlane.buffer

        val yRowStride = yPlane.rowStride
        val yPixelStride = yPlane.pixelStride
        val uvRowStride = uPlane.rowStride
        val uvPixelStride = uPlane.pixelStride

        for (j in 0 until height) {
            val yRowOffset = j * yRowStride
            val uvRowOffset = (j shr 1) * uvRowStride
            for (i in 0 until width) {
                val px = argb[j * width + i]
                val r = (px shr 16) and 0xFF
                val g = (px shr 8) and 0xFF
                val b = px and 0xFF

                val y = ((66 * r + 129 * g + 25 * b + 128) shr 8) + 16
                yBuf.put(yRowOffset + i * yPixelStride, y.coerceIn(0, 255).toByte())

                if ((j and 1) == 0 && (i and 1) == 0) {
                    val u = ((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128
                    val v = ((112 * r - 94 * g - 18 * b + 128) shr 8) + 128
                    val uvIndex = uvRowOffset + (i shr 1) * uvPixelStride
                    uBuf.put(uvIndex, u.coerceIn(0, 255).toByte())
                    vBuf.put(uvIndex, v.coerceIn(0, 255).toByte())
                }
            }
        }
    }

    private fun encodeArgbToYuvBytes(
        argb: IntArray,
        width: Int,
        height: Int,
        semiPlanar: Boolean
    ): ByteArray {
        val frameSize = width * height
        val yuv = ByteArray(frameSize * 3 / 2)
        var yIndex = 0
        var uvIndex = frameSize
        val vPlanarStart = frameSize + frameSize / 4

        for (j in 0 until height) {
            for (i in 0 until width) {
                val px = argb[j * width + i]
                val r = (px shr 16) and 0xFF
                val g = (px shr 8) and 0xFF
                val b = px and 0xFF

                val y = ((66 * r + 129 * g + 25 * b + 128) shr 8) + 16
                yuv[yIndex++] = y.coerceIn(0, 255).toByte()

                if ((j and 1) == 0 && (i and 1) == 0) {
                    val u = (((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128).coerceIn(0, 255).toByte()
                    val v = (((112 * r - 94 * g - 18 * b + 128) shr 8) + 128).coerceIn(0, 255).toByte()
                    if (semiPlanar) {
                        yuv[uvIndex++] = u
                        yuv[uvIndex++] = v
                    } else {
                        val chromaOffset = (j shr 1) * (width shr 1) + (i shr 1)
                        yuv[frameSize + chromaOffset] = u
                        yuv[vPlanarStart + chromaOffset] = v
                    }
                }
            }
        }
        return yuv
    }
}
