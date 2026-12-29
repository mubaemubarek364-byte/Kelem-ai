package com.example.data.ai

import android.content.Context
import android.util.Log
import com.example.domain.CameraMotion
import com.example.domain.StudioVideoState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.net.URLEncoder
import kotlin.random.Random

private const val VIDEO_TAG = "QelemVideoGen"
private const val USER_AGENT = "QelemAI/1.0 (Android; Mobile)"
private const val SPACE_TIMEOUT_MS = 160_000L
private const val POLLINATIONS_TIMEOUT_MS = 180_000L

internal data class VideoSpaceCandidate(
    val repoId: String,
    val baseUrl: String,
    val displayName: String,
    val stage: String,
    val preferredEndpoints: List<String> = listOf(
        "/text_to_video",
        "/generate_video",
        "/t2v_generation",
        "/generate",
        "/predict"
    )
)

internal class FreeVideoGenerator(
    private val appContext: Context,
    private val httpClient: OkHttpClient
) {
    private val curatedSpaces = listOf(
        VideoSpaceCandidate(
            repoId = "Lightricks/ltx-video-distilled",
            baseUrl = "https://lightricks-ltx-video-distilled.hf.space",
            displayName = "LTX-Video Fast",
            stage = "UNKNOWN"
        ),
        VideoSpaceCandidate(
            repoId = "Lightricks/LTX-2-3",
            baseUrl = "https://lightricks-ltx-2-3.hf.space",
            displayName = "LTX-2.3",
            stage = "UNKNOWN"
        ),
        VideoSpaceCandidate(
            repoId = "linoyts/ltx-video-distilled",
            baseUrl = "https://linoyts-ltx-video-distilled.hf.space",
            displayName = "LTX-Video Distilled",
            stage = "UNKNOWN"
        ),
        VideoSpaceCandidate(
            repoId = "OpenKing/wan2-video-generation",
            baseUrl = "https://openking-wan2-video-generation.hf.space",
            displayName = "Wan 2.2",
            stage = "UNKNOWN"
        ),
        VideoSpaceCandidate(
            repoId = "multimodalart/wan2-1-fast",
            baseUrl = "https://multimodalart-wan2-1-fast.hf.space",
            displayName = "Wan 2.1 Fast",
            stage = "UNKNOWN"
        ),
        VideoSpaceCandidate(
            repoId = "DeepRat/LTX-Video-ZeroGPU-Optimized",
            baseUrl = "https://deeprat-ltx-video-zerogpu-optimized.hf.space",
            displayName = "LTX-Video ZeroGPU",
            stage = "UNKNOWN"
        ),
        VideoSpaceCandidate(
            repoId = "fffiloni/Wan2.1",
            baseUrl = "https://fffiloni-wan2-1.hf.space",
            displayName = "Wan 2.1",
            stage = "UNKNOWN"
        )
    )

    private val storyboardRenderer by lazy {
        OnDeviceStoryboardVideoRenderer(appContext = appContext, httpClient = httpClient)
    }

    suspend fun generateVideo(
        englishPrompt: String,
        scenePrompts: List<String>,
        aspectRatio: String,
        durationSeconds: Int,
        cameraMotion: CameraMotion,
        hfToken: String?,
        pollinationsKey: String?,
        onProgress: suspend (String) -> Unit
    ): StudioVideoState {
        val clampedDuration = durationSeconds.coerceIn(4, 10)
        var lastErrorMessage: String? = null

        // 1. Try Pollinations Video API (supports google/veo-3.1-fast, ltx-2.3, seedance-2.0)
        val pollinationsModels = if (!pollinationsKey.isNullOrBlank()) {
            listOf(
                "google/veo-3.1-fast" to "Veo 3.1 Fast",
                "ltx-2.3" to "LTX-2.3",
                "seedance-2.0" to "Seedance 2.0"
            )
        } else {
            listOf("ltx-2.3" to "LTX-2.3")
        }

        for ((modelId, modelLabel) in pollinationsModels) {
            currentCoroutineContext().ensureActive()
            onProgress("በ $modelLabel ቪዲዮ በማመንጨት ላይ… Generating ${clampedDuration}s video")
            when (val res = tryPollinationsVideo(
                prompt = englishPrompt,
                modelId = modelId,
                modelLabel = modelLabel,
                aspectRatio = aspectRatio,
                durationSeconds = clampedDuration,
                apiKey = pollinationsKey
            )) {
                is PollinationsOutcome.Success -> return res.state
                is PollinationsOutcome.AuthRequired -> {
                    break
                }
                is PollinationsOutcome.Failure -> {
                    lastErrorMessage = res.message
                }
            }
        }

        // 2. Try live RUNNING Gradio video Spaces (limit anonymous tries so fallback stays fast)
        onProgress("ንቁ የሆነ ነጻ የቪዲዮ አገልጋይ በመፈለግ ላይ… Checking live video servers")
        val allCandidates = resolveActiveVideoSpaces(hfToken)
        val candidatesToTry = if (!hfToken.isNullOrBlank()) allCandidates else allCandidates.take(2)

        for (candidate in candidatesToTry) {
            currentCoroutineContext().ensureActive()
            onProgress("ከ ${candidate.displayName} ጋር በመገናኘት ላይ… Connecting to ${candidate.displayName}")

            val attempt = tryGradioSpace(
                target = candidate,
                englishPrompt = englishPrompt,
                aspectRatio = aspectRatio,
                durationSeconds = clampedDuration,
                hfToken = hfToken
            )
            if (attempt is StudioVideoState.Success) {
                return attempt
            }
            if (attempt is StudioVideoState.Error) {
                lastErrorMessage = attempt.message
                val lower = attempt.message.lowercase()
                if (hfToken.isNullOrBlank() && ("quota" in lower || "gpu" in lower || "429" in lower)) {
                    // Anonymous ZeroGPU quota exhausted on this IP — immediately render storyboard MP4
                    break
                }
            }
        }

        // 3. Automatic zero-key fallback: Gemini multi-scene 3D FLUX keyframes -> real H.264 MP4 clip
        val storyboardResult = storyboardRenderer.renderMotionClip(
            basePrompt = englishPrompt,
            scenePrompts = scenePrompts,
            aspectRatio = aspectRatio,
            durationSeconds = clampedDuration,
            cameraMotion = cameraMotion,
            onProgress = onProgress
        )
        if (storyboardResult is StudioVideoState.Success) {
            return storyboardResult
        }

        return StudioVideoState.Error(
            (storyboardResult as? StudioVideoState.Error)?.message
                ?: lastErrorMessage
                ?: "ቪዲዮ ማመንጨት አልተቻለም። እባክዎ ኢንተርኔትዎን አረጋግጠው እንደገና ይሞክሩ።"
        )
    }

    private sealed interface PollinationsOutcome {
        data class Success(val state: StudioVideoState.Success) : PollinationsOutcome
        data object AuthRequired : PollinationsOutcome
        data class Failure(val message: String) : PollinationsOutcome
    }

    private suspend fun tryPollinationsVideo(
        prompt: String,
        modelId: String,
        modelLabel: String,
        aspectRatio: String,
        durationSeconds: Int,
        apiKey: String?
    ): PollinationsOutcome = withContext(Dispatchers.IO) {
        val candidateDurations = buildList {
            add(durationSeconds)
            if (modelId.contains("veo") && durationSeconds > 8) add(8)
            if (durationSeconds != 6) add(6)
            if (durationSeconds != 4) add(4)
        }.distinct()

        for (dur in candidateDurations) {
            try {
                val encodedPrompt = URLEncoder.encode(prompt.take(700), "UTF-8").replace("+", "%20")
                val urlBuilder = StringBuilder(
                    "https://gen.pollinations.ai/video/$encodedPrompt?model=${URLEncoder.encode(modelId, "UTF-8")}&duration=$dur&aspectRatio=$aspectRatio&nologo=true"
                )
                if (!apiKey.isNullOrBlank()) {
                    urlBuilder.append("&key=").append(URLEncoder.encode(apiKey, "UTF-8"))
                }

                val reqBuilder = Request.Builder()
                    .url(urlBuilder.toString())
                    .header("User-Agent", USER_AGENT)
                    .header("Accept", "video/mp4, video/*, */*")
                    .get()
                if (!apiKey.isNullOrBlank()) {
                    reqBuilder.header("Authorization", "Bearer $apiKey")
                }

                val result = withTimeout(POLLINATIONS_TIMEOUT_MS) {
                    httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                        val code = resp.code
                        if (code == 401 || code == 402 || code == 403) {
                            return@withTimeout PollinationsOutcome.AuthRequired
                        }
                        if (code == 400) {
                            val errBody = resp.body?.string().orEmpty()
                            Log.w(VIDEO_TAG, "Pollinations $modelId rejected duration=$dur: $errBody")
                            return@withTimeout null // retry smaller duration
                        }
                        if (!resp.isSuccessful) {
                            val errBody = resp.body?.string().orEmpty().take(160)
                            return@withTimeout PollinationsOutcome.Failure(
                                "$modelLabel አገልጋይ ስህተት (HTTP $code): $errBody"
                            )
                        }
                        val contentType = resp.header("Content-Type").orEmpty().lowercase()
                        if (contentType.contains("text/html") || contentType.contains("application/json")) {
                            val txt = resp.body?.string().orEmpty().take(160)
                            return@withTimeout PollinationsOutcome.Failure("$modelLabel ቪዲዮ አልመለሰም: $txt")
                        }
                        val dir = File(appContext.cacheDir, "videos").apply { mkdirs() }
                        val outFile = File(dir, "qelem_video_${System.currentTimeMillis()}.mp4")
                        resp.body?.byteStream()?.use { input ->
                            FileOutputStream(outFile).use { output ->
                                input.copyTo(output)
                            }
                        }
                        if (outFile.exists() && outFile.length() > 12_000L) {
                            PollinationsOutcome.Success(
                                StudioVideoState.Success(
                                    videoFile = outFile,
                                    usedPrompt = prompt,
                                    durationSeconds = dur,
                                    engineLabel = "$modelLabel • ${dur}s"
                                )
                            )
                        } else {
                            outFile.delete()
                            PollinationsOutcome.Failure("$modelLabel ባዶ ቪዲዮ መልሷል።")
                        }
                    }
                }
                if (result != null) return@withContext result
            } catch (e: TimeoutCancellationException) {
                return@withContext PollinationsOutcome.Failure("$modelLabel ቪዲዮ ማመንጨቱ ጊዜ ወስዷል።")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(VIDEO_TAG, "Pollinations $modelId failed", e)
                return@withContext PollinationsOutcome.Failure(
                    FirebaseQelemAiRepository.formatFriendlyAiError(e)
                )
            }
        }
        PollinationsOutcome.Failure("$modelLabel የቪዲዮ ርዝመት አልተቀበለም።")
    }

    private suspend fun resolveActiveVideoSpaces(hfToken: String?): List<VideoSpaceCandidate> =
        withContext(Dispatchers.IO) {
            val discovered = linkedMapOf<String, VideoSpaceCandidate>()

            // First check live runtime stage + exact subdomain for curated Spaces
            for (space in curatedSpaces) {
                val updated = inspectSpaceMetadata(space.repoId, hfToken)
                if (updated != null) {
                    if (updated.stage !in setOf("PAUSED", "STOPPED", "RUNTIME_ERROR", "BUILD_ERROR")) {
                        discovered[updated.repoId] = updated
                    }
                } else {
                    discovered[space.repoId] = space
                }
            }

            // Dynamically search Hugging Face Hub for currently RUNNING Gradio text-to-video Spaces
            val searchQueries = listOf("ltx-video", "text-to-video", "wan2.1")
            for (query in searchQueries) {
                try {
                    val url = "https://huggingface.co/api/spaces?search=$query&sort=likes&direction=-1&limit=15&full=true"
                    val req = Request.Builder()
                        .url(url)
                        .header("User-Agent", USER_AGENT)
                        .apply {
                            if (!hfToken.isNullOrBlank()) header("Authorization", "Bearer $hfToken")
                        }
                        .build()
                    httpClient.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) return@use
                        val raw = resp.body?.string().orEmpty()
                        if (!raw.startsWith("[")) return@use
                        val arr = JSONArray(raw)
                        for (i in 0 until arr.length()) {
                            val obj = arr.optJSONObject(i) ?: continue
                            if (obj.optBoolean("private", false)) continue
                            val sdk = obj.optString("sdk").lowercase()
                            if (sdk != "gradio") continue
                            val id = obj.optString("id")
                            if (id.isBlank()) continue
                            val runtime = obj.optJSONObject("runtime")
                            val stage = runtime?.optString("stage").orEmpty().ifBlank { "UNKNOWN" }
                            if (stage != "RUNNING") continue
                            val subdomain = obj.optString("subdomain")
                            val baseUrl = when {
                                subdomain.isNotBlank() -> "https://$subdomain.hf.space"
                                else -> "https://${id.replace('/', '-').replace('.', '-').lowercase()}.hf.space"
                            }
                            if (!discovered.containsKey(id)) {
                                discovered[id] = VideoSpaceCandidate(
                                    repoId = id,
                                    baseUrl = baseUrl,
                                    displayName = id.substringAfter('/'),
                                    stage = stage
                                )
                            }
                        }
                    }
                } catch (e: Exception) {
                    Log.w(VIDEO_TAG, "HF space discovery failed for $query", e)
                }
            }

            // Sort RUNNING spaces first, then SLEEPING/UNKNOWN
            discovered.values
                .sortedBy { candidate ->
                    when (candidate.stage.uppercase()) {
                        "RUNNING" -> 0
                        "RUNNING_BUILDING" -> 1
                        "SLEEPING" -> 2
                        else -> 3
                    }
                }
                .take(7)
        }

    private fun inspectSpaceMetadata(repoId: String, hfToken: String?): VideoSpaceCandidate? {
        return try {
            val req = Request.Builder()
                .url("https://huggingface.co/api/spaces/$repoId")
                .header("User-Agent", USER_AGENT)
                .apply {
                    if (!hfToken.isNullOrBlank()) header("Authorization", "Bearer $hfToken")
                }
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val raw = resp.body?.string().orEmpty()
                if (!raw.startsWith("{")) return null
                val obj = JSONObject(raw)
                if (obj.optBoolean("private", false)) return null
                val sdk = obj.optString("sdk").lowercase()
                if (sdk.isNotBlank() && sdk != "gradio") return null
                val stage = obj.optJSONObject("runtime")?.optString("stage").orEmpty().ifBlank { "UNKNOWN" }
                val subdomain = obj.optString("subdomain")
                val baseUrl = if (subdomain.isNotBlank()) {
                    "https://$subdomain.hf.space"
                } else {
                    "https://${repoId.replace('/', '-').replace('.', '-').lowercase()}.hf.space"
                }
                VideoSpaceCandidate(
                    repoId = repoId,
                    baseUrl = baseUrl,
                    displayName = curatedSpaces.find { it.repoId == repoId }?.displayName ?: repoId.substringAfter('/'),
                    stage = stage
                )
            }
        } catch (e: Exception) {
            Log.w(VIDEO_TAG, "Failed inspecting HF space $repoId", e)
            null
        }
    }

    private suspend fun tryGradioSpace(
        target: VideoSpaceCandidate,
        englishPrompt: String,
        aspectRatio: String,
        durationSeconds: Int,
        hfToken: String?
    ): StudioVideoState = withContext(Dispatchers.IO) {
        try {
            withTimeout(SPACE_TIMEOUT_MS) {
                if (target.stage.equals("SLEEPING", ignoreCase = true)) {
                    wakeSleepingSpace(target.baseUrl, hfToken)
                }

                val infoJson = fetchGradioInfo(target.baseUrl, hfToken)
                    ?: return@withTimeout StudioVideoState.Error(
                        "${target.displayName} አገልጋዩ አልተገኘም ወይም እንቅልፍ ላይ ነው።"
                    )

                val namedEndpoints = infoJson.optJSONObject("named_endpoints")
                val unnamedEndpoints = infoJson.optJSONObject("unnamed_endpoints")
                val selected = selectVideoEndpoint(
                    namedEndpoints = namedEndpoints,
                    unnamedEndpoints = unnamedEndpoints,
                    preferred = target.preferredEndpoints
                ) ?: return@withTimeout StudioVideoState.Error(
                    "${target.displayName} text-to-video endpoint አልተገኘም።"
                )

                var uploadedImagePath: String? = null
                if (selected.requiresImage) {
                    val keyframeBytes = fetchKeyframeBytes(englishPrompt, aspectRatio)
                        ?: return@withTimeout StudioVideoState.Error(
                            "${target.displayName} የመነሻ ምስል ማዘጋጀት አልተቻለም።"
                        )
                    uploadedImagePath = uploadImageToGradio(target.baseUrl, keyframeBytes, hfToken)
                        ?: return@withTimeout StudioVideoState.Error(
                            "${target.displayName} ምስሉን መጫን አልተቻለም።"
                        )
                }

                // Try requested duration first, then safe 5s fallback if the Space rejects >5s
                val durationsToTry = if (durationSeconds > 5) listOf(durationSeconds, 5) else listOf(durationSeconds)
                var lastSpaceErr: String? = null
                for (dur in durationsToTry) {
                    val dataPayload = buildGradioDataPayload(
                        parameters = selected.parameters,
                        prompt = englishPrompt,
                        aspectRatio = aspectRatio,
                        durationSeconds = dur,
                        uploadedImagePath = uploadedImagePath
                    )
                    val res = invokeGradioCallAndStream(
                        target = target,
                        endpointKey = selected.endpointKey,
                        dataPayload = dataPayload,
                        englishPrompt = englishPrompt,
                        durationSeconds = dur,
                        hfToken = hfToken
                    )
                    if (res is StudioVideoState.Success) return@withTimeout res
                    if (res is StudioVideoState.Error) {
                        lastSpaceErr = res.message
                        val lower = res.message.lowercase()
                        val isQuotaOrSleep = "quota" in lower || "gpu" in lower || "429" in lower || "sleep" in lower
                        if (isQuotaOrSleep) return@withTimeout res
                    }
                }
                StudioVideoState.Error(
                    lastSpaceErr ?: "${target.displayName} ቪዲዮ ማመንጨት አልቻለም።"
                )
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(VIDEO_TAG, "Video generation timed out on ${target.displayName}", e)
            StudioVideoState.Error(
                "የ ${target.displayName} ወረፋ ጊዜው አልፏል። እባክዎ ትንሽ ቆይተው ይሞክሩ።"
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(VIDEO_TAG, "Video generation failed on ${target.displayName}", e)
            StudioVideoState.Error(FirebaseQelemAiRepository.formatFriendlyAiError(e))
        }
    }

    private fun wakeSleepingSpace(baseUrl: String, hfToken: String?) {
        try {
            val req = Request.Builder()
                .url(baseUrl)
                .header("User-Agent", USER_AGENT)
                .apply {
                    if (!hfToken.isNullOrBlank()) header("Authorization", "Bearer $hfToken")
                }
                .get()
                .build()
            httpClient.newCall(req).execute().close()
        } catch (_: Exception) {
        }
    }

    private fun fetchGradioInfo(baseUrl: String, hfToken: String?): JSONObject? {
        for (path in listOf("/gradio_api/info", "/info")) {
            try {
                val req = Request.Builder()
                    .url("$baseUrl$path")
                    .header("User-Agent", USER_AGENT)
                    .header("Accept", "application/json")
                    .get()
                    .apply {
                        if (!hfToken.isNullOrBlank()) header("Authorization", "Bearer $hfToken")
                    }
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val raw = resp.body?.string().orEmpty().trim()
                        if (raw.startsWith("{")) {
                            return JSONObject(raw)
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(VIDEO_TAG, "Failed reading $baseUrl$path", e)
            }
        }
        return null
    }

    private data class SelectedGradioEndpoint(
        val endpointKey: String,
        val parameters: JSONArray,
        val requiresImage: Boolean
    )

    private fun selectVideoEndpoint(
        namedEndpoints: JSONObject?,
        unnamedEndpoints: JSONObject?,
        preferred: List<String>
    ): SelectedGradioEndpoint? {
        // 1. Prefer named text-to-video endpoints
        if (namedEndpoints != null) {
            for (candidate in preferred) {
                val obj = namedEndpoints.optJSONObject(candidate) ?: continue
                val params = obj.optJSONArray("parameters") ?: continue
                if (!endpointRequiresImageOrVideo(params)) {
                    return SelectedGradioEndpoint(candidate, params, requiresImage = false)
                }
            }
            // Any pure text-to-video endpoint
            findMatchingEndpoint(namedEndpoints, allowImage = false)?.let { return it }
            // Fallback to image-to-video endpoint if space only supports I2V
            findMatchingEndpoint(namedEndpoints, allowImage = true)?.let { return it }
        }
        if (unnamedEndpoints != null) {
            findMatchingEndpoint(unnamedEndpoints, allowImage = false)?.let { return it }
            findMatchingEndpoint(unnamedEndpoints, allowImage = true)?.let { return it }
        }
        return null
    }

    private fun endpointRequiresImageOrVideo(params: JSONArray): Boolean {
        for (i in 0 until params.length()) {
            val p = params.optJSONObject(i) ?: continue
            val component = p.optString("component").lowercase()
            if ("image" in component || "video" in component) return true
        }
        return false
    }

    private fun findMatchingEndpoint(
        endpointsObj: JSONObject,
        allowImage: Boolean
    ): SelectedGradioEndpoint? {
        val keys = endpointsObj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val obj = endpointsObj.optJSONObject(key) ?: continue
            val params = obj.optJSONArray("parameters") ?: continue
            var hasPrompt = false
            var hasImage = false
            var hasVideo = false
            for (i in 0 until params.length()) {
                val p = params.optJSONObject(i) ?: continue
                val name = p.optString("parameter_name").lowercase()
                val label = p.optString("label").lowercase()
                val component = p.optString("component").lowercase()
                if ("prompt" in name || "prompt" in label) hasPrompt = true
                if ("image" in component) hasImage = true
                if ("video" in component) hasVideo = true
            }
            if (hasPrompt && !hasVideo && (!hasImage || allowImage)) {
                return SelectedGradioEndpoint(key, params, requiresImage = hasImage)
            }
        }
        return null
    }

    private fun fetchKeyframeBytes(prompt: String, aspectRatio: String): ByteArray? {
        return try {
            val (w, h) = when (aspectRatio) {
                "16:9" -> 896 to 512
                "9:16" -> 512 to 896
                "4:3" -> 768 to 576
                else -> 768 to 768
            }
            val encoded = URLEncoder.encode(prompt.take(650), "UTF-8").replace("+", "%20")
            val url = "https://image.pollinations.ai/prompt/$encoded?width=$w&height=$h&model=flux&enhance=true&nologo=true&seed=${Random.nextInt(1, 999_999)}"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "image/*")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val bytes = resp.body?.bytes() ?: return null
                if (bytes.size > 5_000) bytes else null
            }
        } catch (e: Exception) {
            Log.w(VIDEO_TAG, "Failed fetching keyframe for I2V", e)
            null
        }
    }

    private fun uploadImageToGradio(
        baseUrl: String,
        imageBytes: ByteArray,
        hfToken: String?
    ): String? {
        return try {
            val body = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart(
                    "files",
                    "keyframe.png",
                    imageBytes.toRequestBody("image/png".toMediaType())
                )
                .build()
            val req = Request.Builder()
                .url("$baseUrl/gradio_api/upload")
                .header("User-Agent", USER_AGENT)
                .apply {
                    if (!hfToken.isNullOrBlank()) header("Authorization", "Bearer $hfToken")
                }
                .post(body)
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val raw = resp.body?.string().orEmpty()
                if (!raw.startsWith("[")) return null
                JSONArray(raw).optString(0).takeIf { it.isNotBlank() }
            }
        } catch (e: Exception) {
            Log.w(VIDEO_TAG, "Failed uploading keyframe to $baseUrl", e)
            null
        }
    }

    private suspend fun invokeGradioCallAndStream(
        target: VideoSpaceCandidate,
        endpointKey: String,
        dataPayload: JSONArray,
        englishPrompt: String,
        durationSeconds: Int,
        hfToken: String?
    ): StudioVideoState {
        val cleanEndpoint = endpointKey.trimStart('/')
        val callUrl = "${target.baseUrl}/gradio_api/call/$cleanEndpoint"
        val postBody = JSONObject().put("data", dataPayload).toString()
            .toRequestBody("application/json; charset=utf-8".toMediaType())

        val postRequest = Request.Builder()
            .url(callUrl)
            .header("User-Agent", USER_AGENT)
            .post(postBody)
            .apply {
                if (!hfToken.isNullOrBlank()) header("Authorization", "Bearer $hfToken")
            }
            .build()

        val eventId = httpClient.newCall(postRequest).execute().use { resp ->
            val bodyStr = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                return StudioVideoState.Error(formatGradioError(target.displayName, resp.code, bodyStr))
            }
            JSONObject(bodyStr).optString("event_id")
        }

        if (eventId.isBlank()) {
            return StudioVideoState.Error("${target.displayName} event_id አልሰጠም።")
        }

        val sseUrl = "$callUrl/$eventId"
        val sseRequest = Request.Builder()
            .url(sseUrl)
            .header("User-Agent", USER_AGENT)
            .get()
            .apply {
                if (!hfToken.isNullOrBlank()) header("Authorization", "Bearer $hfToken")
            }
            .build()

        var remoteVideoUrl: String? = null
        var sseErrorMessage: String? = null

        httpClient.newCall(sseRequest).execute().use { resp ->
            if (!resp.isSuccessful) {
                val err = resp.body?.string().orEmpty()
                return StudioVideoState.Error(formatGradioError(target.displayName, resp.code, err))
            }
            val stream = resp.body?.byteStream()
                ?: return StudioVideoState.Error("Empty SSE stream from ${target.displayName}")

            BufferedReader(InputStreamReader(stream)).use { reader ->
                var currentEvent = ""
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val line = reader.readLine() ?: break
                    if (line.startsWith("event:")) {
                        currentEvent = line.removePrefix("event:").trim()
                    } else if (line.startsWith("data:")) {
                        val dataRaw = line.removePrefix("data:").trim()
                        if (currentEvent == "error") {
                            sseErrorMessage = parseGradioSseError(dataRaw)
                            break
                        } else if (currentEvent == "complete") {
                            remoteVideoUrl = extractVideoUrlFromGradioData(
                                baseUrl = target.baseUrl,
                                dataJson = dataRaw
                            )
                            break
                        }
                    }
                }
            }
        }

        if (!sseErrorMessage.isNullOrBlank()) {
            return StudioVideoState.Error(
                translateVideoSpaceError(target.displayName, sseErrorMessage!!)
            )
        }

        val videoUrl = remoteVideoUrl
            ?: return StudioVideoState.Error("${target.displayName} የቪዲዮ ፋይል አልመለሰም።")

        val savedFile = downloadMp4ToCache(videoUrl, hfToken)
            ?: return StudioVideoState.Error("የተፈጠረውን ቪዲዮ ማውረድ አልተቻለም።")

        return StudioVideoState.Success(
            videoFile = savedFile,
            usedPrompt = englishPrompt,
            durationSeconds = durationSeconds,
            engineLabel = "${target.displayName} • ${durationSeconds}s"
        )
    }

    private fun buildGradioDataPayload(
        parameters: JSONArray,
        prompt: String,
        aspectRatio: String,
        durationSeconds: Int,
        uploadedImagePath: String?
    ): JSONArray {
        val (targetWidth, targetHeight) = when (aspectRatio) {
            "16:9" -> 768 to 448
            "9:16" -> 448 to 768
            "4:3" -> 640 to 480
            else -> 512 to 512
        }
        val payload = JSONArray()
        for (i in 0 until parameters.length()) {
            val param = parameters.optJSONObject(i) ?: continue
            val name = param.optString("parameter_name").lowercase()
            val label = param.optString("label").lowercase()
            val component = param.optString("component").lowercase()
            val pythonType = param.optJSONObject("python_type")?.optString("type").orEmpty().lowercase()
            val combined = "$name $label"
            val defaultValue = param.opt("parameter_default")

            val value: Any = when {
                "image" in component && uploadedImagePath != null ->
                    JSONObject().put("path", uploadedImagePath)
                "negative" in combined ->
                    "worst quality, blurry, jittery, distorted anatomy, watermark, text overlay"
                "prompt" in combined -> prompt
                "duration" in combined || "seconds" in combined || "length" in combined -> {
                    if (pythonType == "int") durationSeconds else durationSeconds.toDouble()
                }
                "width" in combined -> targetWidth
                "height" in combined -> targetHeight
                "randomize" in combined -> true
                "seed" in combined -> Random.nextInt(1, 999_999)
                "aspect" in combined -> aspectRatio
                defaultValue != null && defaultValue != JSONObject.NULL -> defaultValue
                else -> JSONObject.NULL
            }
            payload.put(value)
        }
        return payload
    }

    private fun extractVideoUrlFromGradioData(baseUrl: String, dataJson: String): String? {
        return try {
            val array = JSONArray(dataJson)
            for (i in 0 until array.length()) {
                val found = findVideoUrlRecursive(baseUrl, array.opt(i))
                if (found != null) return found
            }
            null
        } catch (e: Exception) {
            Log.w(VIDEO_TAG, "Failed parsing Gradio data JSON: $dataJson", e)
            null
        }
    }

    private fun findVideoUrlRecursive(baseUrl: String, node: Any?): String? {
        return when (node) {
            is JSONObject -> {
                val url = node.optString("url")
                if (url.startsWith("http") && (".mp4" in url || "file=" in url || "video" in url.lowercase())) {
                    return url
                }
                val path = node.optString("path")
                if (path.endsWith(".mp4", ignoreCase = true) || path.endsWith(".webm", ignoreCase = true)) {
                    return "$baseUrl/gradio_api/file=$path"
                }
                val keys = node.keys()
                while (keys.hasNext()) {
                    val nested = findVideoUrlRecursive(baseUrl, node.opt(keys.next()))
                    if (nested != null) return nested
                }
                null
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    val nested = findVideoUrlRecursive(baseUrl, node.opt(i))
                    if (nested != null) return nested
                }
                null
            }
            is String -> {
                if (node.startsWith("http") && (".mp4" in node || ".webm" in node)) node else null
            }
            else -> null
        }
    }

    private fun parseGradioSseError(raw: String): String {
        return try {
            if (raw.startsWith("{")) {
                val obj = JSONObject(raw)
                obj.optString("error").ifBlank { obj.optString("message").ifBlank { raw } }
            } else {
                raw
            }
        } catch (_: Exception) {
            raw
        }
    }

    private fun translateVideoSpaceError(spaceName: String, rawError: String): String {
        val lower = rawError.lowercase()
        return when {
            "quota" in lower || "gpu" in lower || "exceeded" in lower || "429" in lower ->
                "የ $spaceName ነጻ GPU ወረፋ/ገደብ ተሞልቷል። ($rawError)"
            "sleep" in lower || "building" in lower || "starting" in lower ->
                "$spaceName አገልጋዩ በመነሳት ላይ ነው፤ እባክዎ ትንሽ ቆይተው ይሞክሩ።"
            else ->
                "$spaceName ቪዲዮ ማመንጨት አልቻለም፦ $rawError"
        }
    }

    private fun formatGradioError(spaceName: String, code: Int, body: String): String {
        return if (code == 429 || code == 503) {
            "የ $spaceName ነጻ አገልጋይ ለጊዜው ተጨናንቋል (HTTP $code)።"
        } else {
            "$spaceName ስህተት (HTTP $code): ${body.take(140)}"
        }
    }

    private fun downloadMp4ToCache(videoUrl: String, hfToken: String?): File? {
        return try {
            val req = Request.Builder()
                .url(videoUrl)
                .header("User-Agent", USER_AGENT)
                .get()
                .apply {
                    if (!hfToken.isNullOrBlank()) header("Authorization", "Bearer $hfToken")
                }
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    Log.w(VIDEO_TAG, "MP4 download HTTP ${resp.code} for $videoUrl")
                    return null
                }
                val dir = File(appContext.cacheDir, "videos").apply { mkdirs() }
                val outFile = File(dir, "qelem_video_${System.currentTimeMillis()}.mp4")
                resp.body?.byteStream()?.use { input ->
                    FileOutputStream(outFile).use { output ->
                        input.copyTo(output)
                    }
                }
                if (outFile.exists() && outFile.length() > 10_000L) outFile else null
            }
        } catch (e: Exception) {
            Log.e(VIDEO_TAG, "Failed downloading MP4 from $videoUrl", e)
            null
        }
    }
}
