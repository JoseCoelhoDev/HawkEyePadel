package com.padel.impactdetector.camera

import android.content.Context
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraConstrainedHighSpeedCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.CamcorderProfile
import android.media.MediaMetadataRetriever
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.Range
import android.util.Size
import android.view.Surface
import android.view.WindowManager
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import java.io.File
import java.text.SimpleDateFormat
import java.util.*

private const val TAG               = "CameraHelper"
private const val CHUNK_DURATION_MS = 5_000L
private const val MAX_CHUNKS        = 3

object CameraHelper {

    private var cameraDevice: CameraDevice?                                      = null
    private var camera2Session: android.hardware.camera2.CameraCaptureSession?  = null
    private var mediaRecorder: MediaRecorder?                                    = null
    private var cameraProvider: ProcessCameraProvider?                           = null
    private var currentChunkFile: File?                                           = null
    private var activeOrientationHint: Int                                        = 0
    private var activeFpsRange: Range<Int>                                        = Range(120, 120)
    private var highSpeedConfigs: List<HighSpeedConfig>                           = emptyList()
    private var activeConfigIndex: Int                                             = 0
    private var regularHighFpsMode: Boolean                                       = false

    private val chunkFiles          = ArrayDeque<File>(MAX_CHUNKS + 1)
    private var chunkDir: File?     = null
    private val mainHandler         = Handler(Looper.getMainLooper())
    private var chunkRotateRunnable: Runnable? = null

    // ─────────────────────────────────────────────────────────
    // Preview simples — ecrã de Setup (usa CameraX)
    // ─────────────────────────────────────────────────────────
    fun startPreview(context: Context, lifecycleOwner: LifecycleOwner, previewView: PreviewView) {
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            val provider = future.get()
            cameraProvider = provider
            val preview  = Preview.Builder().build()
                .also { it.setSurfaceProvider(previewView.surfaceProvider) }
            provider.unbindAll()
            provider.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview)
        }, ContextCompat.getMainExecutor(context))
    }

    fun stopPreview() {
        runCatching { cameraProvider?.unbindAll() }
        cameraProvider = null
    }

    // ─────────────────────────────────────────────────────────
    // Gravação — chamado a partir do RecordingScreen
    // Recebe SurfaceTexture de um TextureView para preview real
    // ─────────────────────────────────────────────────────────
    @androidx.annotation.RequiresPermission(android.Manifest.permission.CAMERA)
    fun startRollingRecord(
        context: Context,
        lifecycleOwner: LifecycleOwner,
        surfaceTexture: android.graphics.SurfaceTexture,
        outputBaseDir: File
    ) {
        chunkDir = File(outputBaseDir, "chunks").also {
            it.deleteRecursively()
            it.mkdirs()
        }
        chunkFiles.clear()
        stopPreview()
        regularHighFpsMode = true

        highSpeedConfigs = findHighSpeedConfigs(context)
        Log.i(TAG, "120fps candidates: ${highSpeedConfigs.size}")
        openRegularHighFpsRecord(context, surfaceTexture)
        return

        val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val highSpeedConfig = findHighSpeedConfigs(context).first()
        val cameraId = highSpeedConfig.cameraId
        val chars = manager.getCameraCharacteristics(cameraId)
        val configMap = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)!!

        Log.i(TAG, "Camera selected = $cameraId")

        configMap.highSpeedVideoFpsRanges.forEach {
            Log.i(TAG, "Supported FPS = $it")
        }
        val hsSizes = configMap.getHighSpeedVideoSizesFor(highSpeedConfig.fpsRange)
        Log.d(TAG, "High-speed sizes @ ${highSpeedConfig.fpsRange}: ${hsSizes.toList()}")
        for (size in hsSizes) {

            val ranges =
                configMap.getHighSpeedVideoFpsRangesFor(size)

            Log.i(
                TAG,
                "Size ${size.width}x${size.height} -> ${
                    ranges.joinToString()
                }"
            )
        }
        Log.i(
            TAG,
            "Hardware level = " +
                    chars.get(
                        CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL
                    )
        )

        // Escolhe o tamanho mais próximo de 720p
        val hsSize = highSpeedConfig.size
        activeFpsRange = highSpeedConfig.fpsRange
        activeOrientationHint = getVideoOrientationHint(context, chars)
        Log.i(TAG, "Using high-speed size: $hsSize")
        Log.i(TAG, "Using FPS range: $activeFpsRange")
        Log.i(TAG, "Using orientation hint: $activeOrientationHint")

        // Ajusta o buffer do TextureView ao tamanho correto
        surfaceTexture.setDefaultBufferSize(hsSize.width, hsSize.height)
        val previewSurface = android.view.Surface(surfaceTexture)

        manager.openCamera(cameraId, object : CameraDevice.StateCallback() {
            override fun onOpened(camera: CameraDevice) {
                cameraDevice = camera
                startNextChunk(context, camera, surfaceTexture, previewSurface, highSpeedConfig)
            }
            override fun onDisconnected(camera: CameraDevice) { camera.close() }
            override fun onError(camera: CameraDevice, error: Int) {
                Log.e(TAG, "Camera error: $error")
                camera.close()
            }
        }, mainHandler)
    }

    // ─────────────────────────────────────────────────────────
    // Grava um chunk a 120fps e agenda a rotação
    // ─────────────────────────────────────────────────────────
    @androidx.annotation.RequiresPermission(android.Manifest.permission.CAMERA)
    private fun openActiveHighSpeedConfig(
        context: Context,
        surfaceTexture: android.graphics.SurfaceTexture
    ) {
        val config = highSpeedConfigs.getOrNull(activeConfigIndex)
        if (config == null) {
            Log.e(TAG, "No constrained 120fps config worked; trying regular 120fps session")
            openRegularHighFpsRecord(context, surfaceTexture)
            return
        }

        val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val chars = manager.getCameraCharacteristics(config.cameraId)

        activeFpsRange = config.fpsRange
        activeOrientationHint = getVideoOrientationHint(context, chars)
        surfaceTexture.setDefaultBufferSize(config.size.width, config.size.height)
        val previewSurface = android.view.Surface(surfaceTexture)

        Log.i(
            TAG,
            "Trying high-speed ${activeConfigIndex + 1}/${highSpeedConfigs.size}: " +
                    "camera=${config.cameraId}, size=${config.size.width}x${config.size.height}, " +
                    "fps=${config.fpsRange}, preview=${config.includePreview}"
        )

        manager.openCamera(config.cameraId, object : CameraDevice.StateCallback() {
            override fun onOpened(camera: CameraDevice) {
                cameraDevice = camera
                startNextChunk(context, camera, surfaceTexture, previewSurface, config)
            }

            override fun onDisconnected(camera: CameraDevice) {
                camera.close()
                tryNextHighSpeedConfig(context, surfaceTexture)
            }

            override fun onError(camera: CameraDevice, error: Int) {
                Log.e(TAG, "Camera error on high-speed candidate: $error")
                camera.close()
                tryNextHighSpeedConfig(context, surfaceTexture)
            }
        }, mainHandler)
    }

    @androidx.annotation.RequiresPermission(android.Manifest.permission.CAMERA)
    private fun tryNextHighSpeedConfig(
        context: Context,
        surfaceTexture: android.graphics.SurfaceTexture
    ) {
        runCatching { mediaRecorder?.release() }
        mediaRecorder = null
        currentChunkFile?.let { file ->
            if (!chunkFiles.contains(file)) {
                runCatching { file.delete() }
            }
        }
        currentChunkFile = null
        runCatching { camera2Session?.close() }
        camera2Session = null
        runCatching { cameraDevice?.close() }
        cameraDevice = null
        activeConfigIndex++
        mainHandler.postDelayed({
            openActiveHighSpeedConfig(context, surfaceTexture)
        }, 250L)
    }

    private fun startNextChunk(
        context: Context,
        camera: CameraDevice,
        surfaceTexture: android.graphics.SurfaceTexture,
        previewSurface: android.view.Surface,
        config: HighSpeedConfig
    ) {
        val dir  = chunkDir ?: return
        val name = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        val file = File(dir, "chunk_$name.mp4")
        currentChunkFile = file

        val mr = createHighFpsMediaRecorder(context, file, config)
        mediaRecorder = mr

        val recorderSurface = mr.surface
        val sessionSurfaces = if (config.includePreview) {
            listOf(previewSurface, recorderSurface)
        } else {
            listOf(recorderSurface)
        }

        // Sessão high-speed só com o recorder — sem preview surface
        // O preview fica preto mas grava a 120fps corretamente
        camera.createConstrainedHighSpeedCaptureSession(
            sessionSurfaces,
            object : android.hardware.camera2.CameraCaptureSession.StateCallback() {

                override fun onConfigured(session: android.hardware.camera2.CameraCaptureSession) {
                    camera2Session = session
                    val hSession = session as CameraConstrainedHighSpeedCaptureSession

                    val req = camera.createCaptureRequest(
                        CameraDevice.TEMPLATE_RECORD
                    ).apply {

                        addTarget(recorderSurface)
                        if (config.includePreview) addTarget(previewSurface)

                        set(
                            CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE,
                            activeFpsRange
                        )
                    }
                    Log.i(TAG, "Preview surface = $previewSurface")
                    Log.i(TAG, "Recorder surface = $recorderSurface")
                    Log.i(TAG, "High-speed surfaces = ${if (config.includePreview) "preview + recorder" else "recorder only"}")
                    hSession.setRepeatingBurst(
                        hSession.createHighSpeedRequestList(req.build()), null, mainHandler
                    )

                    mr.start()
                    Log.i(TAG, "REC ${file.name} @ 120fps ${config.size.width}x${config.size.height}")

                    chunkRotateRunnable = Runnable {
                        rotateChunk(context, camera, surfaceTexture, previewSurface, config, session, mr, file)
                    }
                    mainHandler.postDelayed(chunkRotateRunnable!!, CHUNK_DURATION_MS)
                }

                override fun onConfigureFailed(session: CameraCaptureSession
                ) {

                    Log.e(
                        TAG,
                        "High-speed config failed"
                    )

                    Log.e(
                        TAG,
                        "Requested size = ${config.size.width}x${config.size.height}"
                    )

                    Log.e(
                        TAG,
                        "Requested FPS = 120"
                    )
                    Log.e(TAG, "Requested range = ${config.fpsRange}, preview=${config.includePreview}")
                    runCatching { mr.release() }
                    runCatching { session.close() }
                    if (!chunkFiles.contains(file)) {
                        runCatching { file.delete() }
                    }
                    if (currentChunkFile == file) currentChunkFile = null
                    tryNextHighSpeedConfig(context, surfaceTexture)
                }
            },
            mainHandler
        )
    }

    // ─────────────────────────────────────────────────────────
    // Fallback — fps normal se o dispositivo não suportar
    // ─────────────────────────────────────────────────────────
    private fun createHighFpsMediaRecorder(
        context: Context,
        file: File,
        config: HighSpeedConfig
    ): MediaRecorder {
        val mr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
            MediaRecorder(context)
        else
            @Suppress("DEPRECATION") MediaRecorder()

        mr.apply {
            setVideoSource(MediaRecorder.VideoSource.SURFACE)
            val profile = getCamcorderProfile(config)
            if (profile != null) {
                setOutputFormat(profile.fileFormat)
                setVideoEncoder(profile.videoCodec)
                setVideoSize(profile.videoFrameWidth, profile.videoFrameHeight)
                setVideoFrameRate(profile.videoFrameRate.coerceAtLeast(120))
                setCaptureRate(120.0)
                setVideoEncodingBitRate(profile.videoBitRate)
                Log.i(
                    TAG,
                    "Using CamcorderProfile ${profileName(config.profileQuality)}: " +
                            "${profile.videoFrameWidth}x${profile.videoFrameHeight} @ ${profile.videoFrameRate}, " +
                            "bitrate=${profile.videoBitRate}, codec=${profile.videoCodec}"
                )
            } else {
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setVideoEncoder(MediaRecorder.VideoEncoder.H264)
                setVideoSize(config.size.width, config.size.height)
                setVideoFrameRate(120)
                setCaptureRate(120.0)
                setVideoEncodingBitRate(16_000_000)
                Log.i(TAG, "Using manual recorder config: ${config.size.width}x${config.size.height} @ 120")
            }
            setOutputFile(file.absolutePath)
            setOrientationHint(activeOrientationHint)
            prepare()
            Log.i(TAG, "Recorder surface = ${mr.surface}")
            Log.i(TAG, "Recorder valid = ${mr.surface.isValid}")
        }

        return mr
    }

    @androidx.annotation.RequiresPermission(android.Manifest.permission.CAMERA)
    private fun openRegularHighFpsRecord(
        context: Context,
        surfaceTexture: android.graphics.SurfaceTexture
    ) {
        regularHighFpsMode = true
        val config = highSpeedConfigs.firstOrNull()
        if (config == null) {
            openFallbackRecord(context, surfaceTexture)
            return
        }

        val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val chars = manager.getCameraCharacteristics(config.cameraId)
        activeFpsRange = config.fpsRange
        activeOrientationHint = getVideoOrientationHint(context, chars)
        surfaceTexture.setDefaultBufferSize(config.size.width, config.size.height)
        val previewSurface = android.view.Surface(surfaceTexture)

        Log.i(
            TAG,
            "Trying regular 120fps session: camera=${config.cameraId}, " +
                    "size=${config.size.width}x${config.size.height}, fps=${config.fpsRange}"
        )

        manager.openCamera(config.cameraId, object : CameraDevice.StateCallback() {
            override fun onOpened(camera: CameraDevice) {
                cameraDevice = camera
                startRegularHighFpsChunk(context, camera, surfaceTexture, previewSurface, config)
            }

            override fun onDisconnected(camera: CameraDevice) {
                camera.close()
                openFallbackRecord(context, surfaceTexture)
            }

            override fun onError(camera: CameraDevice, error: Int) {
                Log.e(TAG, "Regular 120fps camera error: $error")
                camera.close()
                openFallbackRecord(context, surfaceTexture)
            }
        }, mainHandler)
    }

    private fun startRegularHighFpsChunk(
        context: Context,
        camera: CameraDevice,
        surfaceTexture: android.graphics.SurfaceTexture,
        previewSurface: android.view.Surface,
        config: HighSpeedConfig
    ) {
        val dir = chunkDir ?: return
        val name = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        val file = File(dir, "chunk_$name.mp4")
        currentChunkFile = file

        val mr = createHighFpsMediaRecorder(context, file, config)
        mediaRecorder = mr
        val recorderSurface = mr.surface

        camera.createCaptureSession(
            listOf(previewSurface, recorderSurface),
            object : android.hardware.camera2.CameraCaptureSession.StateCallback() {
                override fun onConfigured(session: android.hardware.camera2.CameraCaptureSession) {
                    camera2Session = session
                    val req = camera.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                        addTarget(previewSurface)
                        addTarget(recorderSurface)
                        set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, config.fpsRange)
                    }
                    session.setRepeatingRequest(req.build(), null, mainHandler)
                    mr.start()
                    Log.i(TAG, "REGULAR REC ${file.name} @ requested 120fps ${config.size.width}x${config.size.height}")
                    chunkRotateRunnable = Runnable {
                        rotateChunk(context, camera, surfaceTexture, previewSurface, config, session, mr, file)
                    }
                    mainHandler.postDelayed(chunkRotateRunnable!!, CHUNK_DURATION_MS)
                }

                override fun onConfigureFailed(session: android.hardware.camera2.CameraCaptureSession) {
                    Log.e(TAG, "Regular 120fps session failed")
                    runCatching { mr.release() }
                    runCatching { session.close() }
                    if (!chunkFiles.contains(file)) runCatching { file.delete() }
                    if (currentChunkFile == file) currentChunkFile = null
                    openFallbackRecord(context, surfaceTexture)
                }
            },
            mainHandler
        )
    }

    @androidx.annotation.RequiresPermission(android.Manifest.permission.CAMERA)
    private fun openFallbackRecord(
        context: Context,
        surfaceTexture: android.graphics.SurfaceTexture
    ) {
        regularHighFpsMode = false
        val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val cameraId = highSpeedConfigs.firstOrNull()?.cameraId ?: manager.cameraIdList.first()
        val chars = manager.getCameraCharacteristics(cameraId)
        val size = highSpeedConfigs.firstOrNull()?.size ?: Size(1280, 720)
        val config = HighSpeedConfig(cameraId, Range(30, 30), size, includePreview = true, profileQuality = null)

        activeFpsRange = config.fpsRange
        activeOrientationHint = getVideoOrientationHint(context, chars)
        surfaceTexture.setDefaultBufferSize(size.width, size.height)
        val previewSurface = android.view.Surface(surfaceTexture)

        manager.openCamera(cameraId, object : CameraDevice.StateCallback() {
            override fun onOpened(camera: CameraDevice) {
                cameraDevice = camera
                startFallbackChunk(context, camera, surfaceTexture, previewSurface, config)
            }

            override fun onDisconnected(camera: CameraDevice) { camera.close() }

            override fun onError(camera: CameraDevice, error: Int) {
                Log.e(TAG, "Fallback camera error: $error")
                camera.close()
            }
        }, mainHandler)
    }

    private fun startFallbackChunk(
        context: Context,
        camera: CameraDevice,
        surfaceTexture: android.graphics.SurfaceTexture,
        previewSurface: android.view.Surface,
        config: HighSpeedConfig
    ) {
        val dir = chunkDir ?: return
        val name = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        val file = File(dir, "chunk_$name.mp4")
        currentChunkFile = file

        val mr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
            MediaRecorder(context)
        else
            @Suppress("DEPRECATION") MediaRecorder()

        mr.apply {
            setVideoSource(MediaRecorder.VideoSource.SURFACE)
            setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            setOutputFile(file.absolutePath)
            setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            setVideoSize(config.size.width, config.size.height)
            setVideoFrameRate(30)
            setVideoEncodingBitRate(8_000_000)
            setOrientationHint(activeOrientationHint)
            prepare()
        }
        mediaRecorder = mr

        val recorderSurface = mr.surface
        camera.createCaptureSession(
            listOf(previewSurface, recorderSurface),
            object : android.hardware.camera2.CameraCaptureSession.StateCallback() {
                override fun onConfigured(session: android.hardware.camera2.CameraCaptureSession) {
                    camera2Session = session
                    val req = camera.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                        addTarget(previewSurface)
                        addTarget(recorderSurface)
                    }
                    session.setRepeatingRequest(req.build(), null, mainHandler)
                    mr.start()
                    Log.i(TAG, "Fallback recording: ${file.name}")
                    chunkRotateRunnable = Runnable {
                        rotateChunk(context, camera, surfaceTexture, previewSurface, config, session, mr, file)
                    }
                    mainHandler.postDelayed(chunkRotateRunnable!!, CHUNK_DURATION_MS)
                }

                override fun onConfigureFailed(session: android.hardware.camera2.CameraCaptureSession) {
                    Log.e(TAG, "Fallback session also failed")
                }
            },
            mainHandler
        )
    }

    private fun startNextChunkFallback(
        context: Context,
        camera: CameraDevice,
        previewSurface: android.view.Surface,
        hsSize: Size,
        file: File,
        mr: MediaRecorder
    ) {
        val recorderSurface = mr.surface
        camera.createCaptureSession(
            listOf(previewSurface, recorderSurface),
            object : android.hardware.camera2.CameraCaptureSession.StateCallback() {
                override fun onConfigured(session: android.hardware.camera2.CameraCaptureSession) {
                    camera2Session = session
                    val req = camera.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                        addTarget(previewSurface)
                        addTarget(recorderSurface)
                    }
                    session.setRepeatingRequest(req.build(), null, mainHandler)
                    mr.start()
                    Log.i(TAG, "Fallback recording: ${file.name}")
                    val fallbackConfig = HighSpeedConfig(
                        camera.id,
                        Range(30, 30),
                        hsSize,
                        includePreview = true,
                        profileQuality = null
                    )
                    chunkRotateRunnable = Runnable {
                        rotateChunk(context, camera, android.graphics.SurfaceTexture(0), previewSurface, fallbackConfig, session, mr, file)
                    }
                    mainHandler.postDelayed(chunkRotateRunnable!!, CHUNK_DURATION_MS)
                }
                override fun onConfigureFailed(session: android.hardware.camera2.CameraCaptureSession) {
                    Log.e(TAG, "Fallback session also failed")
                }
            },
            mainHandler
        )
    }

    // ─────────────────────────────────────────────────────────
    // Fecha chunk, atualiza buffer circular, começa o próximo
    // ─────────────────────────────────────────────────────────
    private fun rotateChunk(
        context: Context,
        camera: CameraDevice,
        surfaceTexture: android.graphics.SurfaceTexture,
        previewSurface: android.view.Surface,
        config: HighSpeedConfig,
        session: android.hardware.camera2.CameraCaptureSession,
        mr: MediaRecorder,
        file: File
    ) {
        runCatching { mr.stop() }
        runCatching { mr.release() }
        currentChunkFile = null
        runCatching { session.close() }
        try {

            val retriever = MediaMetadataRetriever()

            retriever.setDataSource(file.absolutePath)

            val fps = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE
            )

            Log.i(TAG, "Recorded FPS = $fps")

            retriever.release()

        } catch (e: Exception) {

            Log.e(TAG, "FPS read failed")
        }
        chunkFiles.addLast(file)
        Log.d(TAG, "Chunk saved: ${file.name} (${file.length() / 1024}KB)")
        while (chunkFiles.size > MAX_CHUNKS) {
            val old = chunkFiles.removeFirst()
            Log.d(TAG, "Deleted: ${old.name} — ${old.delete()}")
        }
        Log.d(TAG, "Buffer: ${chunkFiles.size}/$MAX_CHUNKS")

        if (regularHighFpsMode) {
            startRegularHighFpsChunk(context, camera, surfaceTexture, previewSurface, config)
        } else if (config.fpsRange.upper >= 120) {
            startNextChunk(context, camera, surfaceTexture, previewSurface, config)
        } else {
            startFallbackChunk(context, camera, surfaceTexture, previewSurface, config)
        }
    }

    // ─────────────────────────────────────────────────────────
    // Para tudo e devolve os chunks para análise
    // ─────────────────────────────────────────────────────────
    fun freezeAndGetChunks(): List<File> {
        chunkRotateRunnable?.let { mainHandler.removeCallbacks(it) }
        chunkRotateRunnable = null
        runCatching { mediaRecorder?.stop() }
        runCatching { mediaRecorder?.release() }
        mediaRecorder = null
        currentChunkFile?.let { file ->
            if (file.exists() && file.length() > 0L && !chunkFiles.contains(file)) {
                chunkFiles.addLast(file)
            }
        }
        currentChunkFile = null
        runCatching { camera2Session?.close() }
        camera2Session = null
        return chunkFiles.toList()
    }

    // ─────────────────────────────────────────────────────────
    // Junta os chunks num único ficheiro MP4
    // ─────────────────────────────────────────────────────────
    fun mergeChunksToFile(outputFile: File): Boolean {
        val chunks = chunkFiles.toList().sortedBy { it.name }
        if (chunks.isEmpty()) { Log.w(TAG, "No chunks to merge"); return false }
        Log.i(TAG, "Merging ${chunks.size} chunks → ${outputFile.name}")

        return try {
            val muxer = android.media.MediaMuxer(
                outputFile.absolutePath,
                android.media.MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
            )
            muxer.setOrientationHint(activeOrientationHint)
            var videoTrack = -1
            var audioTrack = -1
            var totalUs    = 0L

            for (chunk in chunks) {
                val ex = android.media.MediaExtractor().also { it.setDataSource(chunk.absolutePath) }
                for (i in 0 until ex.trackCount) {
                    val fmt  = ex.getTrackFormat(i)
                    val mime = fmt.getString(android.media.MediaFormat.KEY_MIME) ?: continue
                    if (mime.startsWith("video/") && videoTrack == -1) videoTrack = muxer.addTrack(fmt)
                    else if (mime.startsWith("audio/") && audioTrack == -1) audioTrack = muxer.addTrack(fmt)
                }
                ex.release()
            }

            muxer.start()
            val buf  = java.nio.ByteBuffer.allocate(2 * 1024 * 1024)
            val info = android.media.MediaCodec.BufferInfo()

            for (chunk in chunks) {
                val ex = android.media.MediaExtractor().also { it.setDataSource(chunk.absolutePath) }
                var chunkMaxUs = 0L

                for (i in 0 until ex.trackCount) {
                    val mime  = ex.getTrackFormat(i).getString(android.media.MediaFormat.KEY_MIME) ?: continue
                    val track = when {
                        mime.startsWith("video/") -> videoTrack
                        mime.startsWith("audio/") -> audioTrack
                        else -> continue
                    }
                    if (track == -1) continue
                    ex.selectTrack(i)
                    while (true) {
                        val size = ex.readSampleData(buf, 0)
                        if (size < 0) break
                        info.offset             = 0
                        info.size               = size
                        info.presentationTimeUs = ex.sampleTime + totalUs
                        info.flags              = android.media.MediaCodec.BUFFER_FLAG_KEY_FRAME
                        muxer.writeSampleData(track, buf, info)
                        if (ex.sampleTime > chunkMaxUs) chunkMaxUs = ex.sampleTime
                        ex.advance()
                    }
                    ex.unselectTrack(i)
                }
                totalUs += chunkMaxUs + (1_000_000L / 120L)
                ex.release()
            }

            muxer.stop()
            muxer.release()
            Log.i(TAG, "Merge complete: ${outputFile.length() / 1024}KB")
            true
        } catch (e: Exception) {
            Log.e(TAG, "Merge failed: ${e.message}")
            false
        }
    }

    // ─────────────────────────────────────────────────────────
    // Para tudo — chamar no onDispose
    // ─────────────────────────────────────────────────────────
    fun stopAll() {
        chunkRotateRunnable?.let { mainHandler.removeCallbacks(it) }
        chunkRotateRunnable = null
        runCatching { mediaRecorder?.stop() }
        runCatching { mediaRecorder?.release() }
        mediaRecorder = null
        currentChunkFile = null
        runCatching { camera2Session?.close() }
        camera2Session = null
        runCatching { cameraDevice?.close() }
        cameraDevice = null
    }

    // ─────────────────────────────────────────────────────────
    // Verifica suporte a high-speed
    // ─────────────────────────────────────────────────────────
    fun supportsHighSpeed(context: Context): Boolean {
        return runCatching { findHighSpeedConfigs(context).isNotEmpty() }.getOrDefault(false)
    }

    private data class HighSpeedConfig(
        val cameraId: String,
        val fpsRange: Range<Int>,
        val size: Size,
        val includePreview: Boolean,
        val profileQuality: Int?
    )

    @Suppress("DEPRECATION")
    private fun getCamcorderProfile(config: HighSpeedConfig): CamcorderProfile? {
        val cameraId = config.cameraId.toIntOrNull() ?: return null
        val quality = config.profileQuality ?: return null
        return if (CamcorderProfile.hasProfile(cameraId, quality)) {
            CamcorderProfile.get(cameraId, quality)
        } else {
            null
        }
    }

    @Suppress("DEPRECATION")
    private fun highSpeedProfileQuality(cameraId: String, size: Size): Int? {
        val id = cameraId.toIntOrNull() ?: return null
        val candidates = listOf(
            CamcorderProfile.QUALITY_HIGH_SPEED_2160P,
            CamcorderProfile.QUALITY_HIGH_SPEED_1080P,
            CamcorderProfile.QUALITY_HIGH_SPEED_720P,
            CamcorderProfile.QUALITY_HIGH_SPEED_480P,
            CamcorderProfile.QUALITY_HIGH_SPEED_HIGH,
            CamcorderProfile.QUALITY_HIGH_SPEED_LOW
        )

        return candidates.firstOrNull { quality ->
            if (!CamcorderProfile.hasProfile(id, quality)) return@firstOrNull false
            val profile = CamcorderProfile.get(id, quality)
            profile.videoFrameWidth == size.width && profile.videoFrameHeight == size.height
        }
    }

    private fun profileName(quality: Int?): String {
        return when (quality) {
            CamcorderProfile.QUALITY_HIGH_SPEED_2160P -> "HIGH_SPEED_2160P"
            CamcorderProfile.QUALITY_HIGH_SPEED_1080P -> "HIGH_SPEED_1080P"
            CamcorderProfile.QUALITY_HIGH_SPEED_720P -> "HIGH_SPEED_720P"
            CamcorderProfile.QUALITY_HIGH_SPEED_480P -> "HIGH_SPEED_480P"
            CamcorderProfile.QUALITY_HIGH_SPEED_HIGH -> "HIGH_SPEED_HIGH"
            CamcorderProfile.QUALITY_HIGH_SPEED_LOW -> "HIGH_SPEED_LOW"
            null -> "none"
            else -> quality.toString()
        }
    }

    private fun findHighSpeedConfigs(
        context: Context
    ): List<HighSpeedConfig> {

        val manager =
            context.getSystemService(Context.CAMERA_SERVICE) as CameraManager

        val backConfigs = mutableListOf<HighSpeedConfig>()
        val otherConfigs = mutableListOf<HighSpeedConfig>()

        for (cameraId in manager.cameraIdList) {

            val chars =
                manager.getCameraCharacteristics(cameraId)

            val map =
                chars.get(
                    CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP
                ) ?: continue

            Log.i(TAG, "==========")
            Log.i(TAG, "Camera ID: $cameraId")

            map.highSpeedVideoFpsRanges.forEach {
                Log.i(TAG, "FPS Range: $it")
            }

            val lensFacing = chars.get(CameraCharacteristics.LENS_FACING)
            val candidateRanges = map.highSpeedVideoFpsRanges
                .filter { it.lower <= 120 && it.upper >= 120 }
                .sortedWith(
                    compareByDescending<Range<Int>> { it.lower == 120 && it.upper == 120 }
                        .thenByDescending { it.upper == 120 }
                        .thenBy { kotlin.math.abs(it.upper - 120) }
                        .thenByDescending { it.lower }
            )

            for (range in candidateRanges) {
                val sizes = map.getHighSpeedVideoSizesFor(range)
                    .sortedBy { kotlin.math.abs(it.height - 720) + kotlin.math.abs(it.width - 1280) }

                for (size in sizes) {
                    val profileQuality = highSpeedProfileQuality(cameraId, size)
                    val configs = listOf(
                        HighSpeedConfig(cameraId, range, size, includePreview = false, profileQuality = profileQuality),
                        HighSpeedConfig(cameraId, range, size, includePreview = true, profileQuality = profileQuality)
                    )
                    if (lensFacing == CameraCharacteristics.LENS_FACING_BACK) {
                        backConfigs.addAll(configs)
                    } else {
                        otherConfigs.addAll(configs)
                    }
                }
            }
        }

        return (backConfigs + otherConfigs)
            .sortedWith(
                compareByDescending<HighSpeedConfig> { it.profileQuality != null }
                    .thenBy { it.includePreview }
                    .thenBy { kotlin.math.abs(it.size.height - 720) + kotlin.math.abs(it.size.width - 1280) }
            )
            .also { configs ->
            configs.forEachIndexed { index, config ->
                Log.i(
                    TAG,
                    "Candidate ${index + 1}: camera=${config.cameraId}, " +
                            "range=${config.fpsRange}, size=${config.size}, preview=${config.includePreview}, " +
                            "profile=${profileName(config.profileQuality)}"
                )
            }
        }
    }

    private fun getVideoOrientationHint(
        context: Context,
        chars: CameraCharacteristics
    ): Int {
        val sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        val lensFacing = chars.get(CameraCharacteristics.LENS_FACING)
        val displayRotation = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            context.display?.rotation ?: Surface.ROTATION_0
        } else {
            @Suppress("DEPRECATION")
            (context.getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.rotation
        }
        val deviceDegrees = when (displayRotation) {
            Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 270
            else -> 0
        }

        return if (lensFacing == CameraCharacteristics.LENS_FACING_FRONT) {
            (sensorOrientation + deviceDegrees) % 360
        } else {
            (sensorOrientation - deviceDegrees + 360) % 360
        }
    }
}
