package com.geochitra.video

import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.view.Surface
import com.geochitra.model.Watermark
import com.geochitra.watermark.VideoWatermarkRenderer
import java.io.File
import java.util.concurrent.CountDownLatch
import kotlin.math.abs

/**
 * Orchestrates the full record pipeline on a dedicated GL thread:
 *
 * 1. [prepare] starts a persistent GL/EGL context and a [CameraFrameTexture], and returns
 *    the [Surface] a camera use case should render into. Frames are consumed continuously
 *    from this point on — whether a recording is active — so the camera never
 *    stalls waiting for a consumer. Blocks the calling thread; call this from a
 *    background thread/executor only.
 * 2. [attachDisplaySurface] points a live, camera-only (no watermark baked in) preview at
 *    a [Surface] such as a [android.view.SurfaceView]'s — this is what the user sees on
 *    screen. [detachDisplaySurface] stops that without affecting the camera feed itself.
 * 3. [startRecording] spins up a [VideoEncoderCore] (and, if requested and the microphone
 *    is available, an [AudioEncoderCore]) writing into one shared [MuxerSink], and starts
 *    compositing each incoming frame with a single, fixed [Watermark] (captured once, at
 *    the moment recording starts) before it reaches the encoder.
 * 4. [stopRecording] finalizes and releases those encoders; the camera frame feed itself
 *    keeps running (a subsequent [startRecording] can begin immediately).
 * 5. [release] tears down the camera feed and GL context entirely. Also blocks the
 *    calling thread — call this from a background thread/executor only.
 *
 * If audio can't be started for any reason the recording simply proceeds video-only.
 */
class WatermarkedVideoRecorder {

    private val glThread = HandlerThread("WatermarkedVideoRecorder").apply { start() }
    private val glHandler = Handler(glThread.looper)
    private val mainHandler = Handler(Looper.getMainLooper())

    private val eglCore = EglCore()
    private var keepAliveSurface: WindowSurface? = null
    private var cameraFrameTexture: CameraFrameTexture? = null
    private val watermarkRenderer = VideoWatermarkRenderer()

    private var displaySurface: WindowSurface? = null
    private var displayWidth = 0
    private var displayHeight = 0

    // The Android Surface displaySurface was created from, so a resize of that same surface
    // can be told apart from being handed a different one.
    private var displayAndroidSurface: Surface? = null
    private var firstDisplayFrameDelivered = false

    /**
     * Called once, on the main thread, after this recorder's first frame has been drawn into
     * the on-screen preview. Lets the UI hide the gap while the camera restarts.
     */
    @Volatile
    var onFirstDisplayFrame: (() -> Unit)? = null

    private var encoderCore: VideoEncoderCore? = null
    private var encoderSurface: WindowSurface? = null
    private var audioCore: AudioEncoderCore? = null
    private var muxerSink: MuxerSink? = null
    private var videoStartMarked = false

    private var frameWidth = 0
    private var frameHeight = 0

    // The recording's actual output dimensions, which may be frameWidth/frameHeight
    // swapped (see startRecording's deviceRotation param) — used for the encoder's
    // MediaFormat and as the GL viewport size for the recording draw pass.
    private var recordWidth = 0
    private var recordHeight = 0
    private var recordRotationDegrees = 0

    private var currentWatermark: Watermark? = null

    // Reused every frame: allocating a fresh array 30 times a second only creates garbage.
    // Only ever touched on the GL thread.
    private val transformMatrix = FloatArray(16)

    @Volatile
    private var isPrepared = false

    @Volatile
    private var isRunning = false

    @Volatile
    private var isRecording = false

    /**
     * Starts the GL pipeline and camera frame feed for a [width] x [height] stream, and
     * returns the [Surface] the camera should render into. Blocks the calling thread
     * until GL setup completes — call this off the main thread.
     */
    fun prepare(width: Int, height: Int): Surface {
        frameWidth = width
        frameHeight = height

        val latch = CountDownLatch(1)
        var resultSurface: Surface? = null
        var error: Throwable? = null

        glHandler.post {
            try {
                eglCore.start()

                val keepAlive = WindowSurface.offscreen(eglCore, 1, 1)
                keepAlive.makeCurrent()

                watermarkRenderer.init()

                val frameTexture = CameraFrameTexture()
                frameTexture.setDefaultBufferSize(width, height)

                keepAliveSurface = keepAlive
                cameraFrameTexture = frameTexture
                resultSurface = frameTexture.surface

                isPrepared = true
                isRunning = true

                // Must be posted, not called inline: prepare() hasn't returned the
                // Surface to the caller yet at this point, so the camera can't possibly
                // have produced a frame into it — calling pumpFrames() synchronously
                // here meant its first awaitNewFrame() always burned the full
                // FRAME_WAIT_TIMEOUT_MS (2.5s) waiting for a frame that couldn't exist
                // yet, on every single prepare() call. Posting lets this Runnable (and
                // therefore prepare()'s latch) complete immediately, so the Surface
                // actually reaches the camera before anything waits on it.
                glHandler.post { pumpFrames() }
            } catch (t: Throwable) {
                error = t
            } finally {
                latch.countDown()
            }
        }

        latch.await()
        error?.let { throw it }

        return resultSurface
            ?: throw IllegalStateException("Failed to prepare camera frame surface")
    }

    /**
     * Points a live, watermark-free camera preview at [surface] (e.g. a SurfaceView's),
     * sized to [width] x [height] — this should match the surface's actual pixel
     * dimensions, not necessarily the recording resolution. [prepare] must run first.
     */
    fun attachDisplaySurface(surface: Surface, width: Int, height: Int) {
        glHandler.post {
            if (!isPrepared) return@post

            // Same Surface, new size: the SurfaceView is being resized (e.g. during the
            // aspect-ratio transition, which does so every frame). The EGL window surface
            // follows the native window's size by itself, so only the viewport needs
            // updating — recreating it for each animation frame would be wasteful and
            // prone to flicker.
            if (displaySurface != null && displayAndroidSurface === surface) {
                displayWidth = width
                displayHeight = height
                return@post
            }

            if (!surface.isValid) return@post

            displaySurface?.release()
            displaySurface = null
            displayAndroidSurface = null

            try {
                displaySurface = WindowSurface.forSurface(eglCore, surface)
                displayAndroidSurface = surface
                displayWidth = width
                displayHeight = height
            } catch (_: RuntimeException) {
                // Went invalid at the last moment: carry on without an on-screen preview.
            }
        }
    }

    /** Stops rendering into the display surface. The camera frame feed keeps running. */
    fun detachDisplaySurface() {
        glHandler.post {
            displaySurface?.release()
            displaySurface = null
            displayAndroidSurface = null
        }
    }

    /**
     * Begins encoding into [outputFile], baking in [watermark] (captured once, applied to
     * every frame of this recording — no live updates mid-clip). [prepare] must have
     * already been called. [onError] fires on the main thread if the encoder itself fails
     * to start (e.g. codec allocation failure) — this can't be caught synchronously by
     * the caller since the actual construction happens asynchronously on the GL thread.
     *
     * @param deviceRotation The current [Surface.ROTATION_0]-style ordinal (0/1/2/3, NOT
     * degrees) from CameraManager's orientation tracking. Fixed for the whole recording —
     * rotating the device mid-clip is not handled; the output may look wrong for the
     * remainder of a clip if that happens. Two things are derived from this, both solved
     * directly from device-test recording results rather than re-derived abstractly:
     * whether the encoder's output dimensions need frameWidth/frameHeight swapped (a
     * portrait recording needs a portrait-shaped output; the raw sensor buffer is always
     * landscape-shaped), and which explicit rotation (if any) the recorded pixels
     * themselves need — see [VideoWatermarkRenderer.texCoordBufferForRotation].
     *
     * @param recordAudio Whether to also capture microphone audio. The caller is
     * responsible for holding RECORD_AUDIO; if the microphone can't be opened anyway the
     * recording continues video-only rather than failing.
     */
    fun startRecording(
        outputFile: File,
        watermark: Watermark,
        deviceRotation: Int,
        recordAudio: Boolean,
        onError: (Throwable) -> Unit = {}
    ) {
        check(isPrepared) { "prepare() must be called before startRecording()" }

        val isPortraitRecording =
            deviceRotation == Surface.ROTATION_0 || deviceRotation == Surface.ROTATION_180

        glHandler.post {
            var audio: AudioEncoderCore? = null
            var sink: MuxerSink? = null

            try {
                val outputWidth = if (isPortraitRecording) frameHeight else frameWidth
                val outputHeight = if (isPortraitRecording) frameWidth else frameHeight

                audio = if (recordAudio) createAudioEncoder() else null

                val newSink = MuxerSink(outputFile, expectedTracks = if (audio != null) 2 else 1)
                sink = newSink

                val encoder = VideoEncoderCore(newSink, outputWidth, outputHeight)
                val surface = WindowSurface.forSurface(eglCore, encoder.inputSurface)

                // Started after the video encoder is ready so capture begins as close as
                // possible to the first video frame; if the microphone refuses to start,
                // carry on without audio.
                val startedAudio = audio?.let { startAudio(it, newSink) }
                audio = startedAudio

                encoderCore = encoder
                encoderSurface = surface
                audioCore = startedAudio
                muxerSink = newSink
                videoStartMarked = false
                recordWidth = outputWidth
                recordHeight = outputHeight
                recordRotationDegrees = deviceRotation * 90
                currentWatermark = watermark
                isRecording = true
            } catch (t: Throwable) {
                audio?.discard()
                sink?.forceRelease()
                mainHandler.post { onError(t) }
            }
        }
    }

    // Returns null (video-only) if the microphone can't be opened.
    private fun createAudioEncoder(): AudioEncoderCore? {
        return try {
            AudioEncoderCore(useBootTimeClock = cameraUsesBootTimeClock())
        } catch (_: Throwable) {
            null
        }
    }

    private fun startAudio(audio: AudioEncoderCore, sink: MuxerSink): AudioEncoderCore? {
        return try {
            audio.start(sink)
            audio
        } catch (_: Throwable) {
            audio.discard()
            sink.abandonTrack()
            // This encoder will never call release() itself, so settle its share here.
            sink.release()
            null
        }
    }

    /**
     * Camera frame timestamps come from either the monotonic clock or the boot-time clock
     * depending on the device, and audio timestamps must use the same one or audio and
     * video end up offset by however long the device has spent asleep. Rather than query
     * camera characteristics, compare a recent frame's timestamp against both clocks and
     * pick the closer one: delivery latency is well under a second, while the two clocks
     * differ by total sleep time. If the device has never slept they're identical and
     * either choice is correct.
     */
    private fun cameraUsesBootTimeClock(): Boolean {
        val frameTimestampNs = cameraFrameTexture?.timestampNs ?: return false
        if (frameTimestampNs <= 0L) return false

        val monotonicGap = abs(frameTimestampNs - System.nanoTime())
        val bootTimeGap = abs(frameTimestampNs - SystemClock.elapsedRealtimeNanos())

        return bootTimeGap < monotonicGap
    }

    /**
     * Stops encoding and finalizes the output file. Invokes [onFinished] (on the main
     * thread) once the muxer has flushed, or [onError] (also main thread) if finalizing
     * failed. The camera frame feed (and display surface, if attached) keep running
     * afterward — call [release] only when leaving video mode.
     */
    fun stopRecording(onFinished: () -> Unit, onError: (Throwable) -> Unit = {}) {
        glHandler.post {
            isRecording = false

            var failure: Throwable? = null

            // Audio first: it flushes and writes on its own thread, and the file can only
            // be finalized once both it and the video encoder have released.
            audioCore?.stop()

            try {
                encoderCore?.drainEncoder(true)
            } catch (t: Throwable) {
                failure = t
            }

            try {
                encoderCore?.release()
            } catch (t: Throwable) {
                if (failure == null) failure = t
            }

            encoderSurface?.release()

            encoderCore = null
            encoderSurface = null
            audioCore = null
            muxerSink = null
            currentWatermark = null

            // onFinished/onError almost certainly touch UI/ViewModel state, which is
            // not safe to do from this background GL thread — and an exception thrown
            // here would otherwise kill pumpFrames() too, since it lives on this same
            // Handler.
            mainHandler.post {
                val error = failure
                if (error != null) onError(error) else onFinished()
            }
        }
    }

    /** Stops the camera frame feed and releases all GL/camera resources permanently.
     * Blocks the calling thread — call this off the main thread. */
    fun release() {
        val latch = CountDownLatch(1)

        glHandler.post {
            isRunning = false
            isRecording = false

            // Best-effort during teardown: each step is independent so one failing
            // can't leave the others (and the muxer) un-released.
            audioCore?.stop()

            try {
                encoderCore?.drainEncoder(true)
            } catch (_: Throwable) {
            }

            try {
                encoderCore?.release()
            } catch (_: Throwable) {
            }

            encoderSurface?.release()

            displaySurface?.release()
            cameraFrameTexture?.release()
            keepAliveSurface?.release()
            eglCore.release()

            latch.countDown()
        }

        latch.await()
        glThread.quitSafely()
    }

    private fun pumpFrames() {
        if (!isRunning) return

        try {
            val frameTexture = cameraFrameTexture ?: return
            frameTexture.awaitNewFrame()

            if (!isRunning) return

            // Some EGL surface must be current before touching the texture; prefer
            // whichever is already the "live" one so the very next draw below doesn't
            // need to switch.
            (displaySurface ?: keepAliveSurface)?.makeCurrent()
            frameTexture.updateTexImage()

            frameTexture.getTransformMatrix(transformMatrix)

            renderDisplayFrame(frameTexture, transformMatrix)

            if (isRecording) {
                renderRecordedFrame(frameTexture, transformMatrix)
            }
        } catch (_: Throwable) {
            // A single bad frame (e.g. a transient EGL/texture hiccup) must never
            // silently kill this loop — without this catch, an uncaught exception here
            // stops the recursive glHandler.post below from ever running again, which
            // permanently freezes the preview with no crash and no visible signal.
        }

        // Always re-arm the loop, even if the frame above failed, as long as we're
        // still supposed to be running.
        if (isRunning) {
            glHandler.post { pumpFrames() }
        }
    }

    private fun renderDisplayFrame(frameTexture: CameraFrameTexture, transformMatrix: FloatArray) {
        val display = displaySurface ?: return

        display.makeCurrent()

        watermarkRenderer.drawFrame(
            cameraTextureId = frameTexture.textureId,
            textureMatrix = transformMatrix,
            viewportWidth = displayWidth,
            viewportHeight = displayHeight,
            watermark = null,
            rotationDegrees = 0
        )

        display.swapBuffers()

        if (!firstDisplayFrameDelivered) {
            firstDisplayFrameDelivered = true
            onFirstDisplayFrame?.let { callback -> mainHandler.post { callback() } }
        }
    }

    private fun renderRecordedFrame(frameTexture: CameraFrameTexture, transformMatrix: FloatArray) {
        val surface = encoderSurface ?: return
        val encoder = encoderCore ?: return

        surface.makeCurrent()

        if (!videoStartMarked) {
            muxerSink?.markVideoStart(frameTexture.timestampNs / 1_000)
            videoStartMarked = true
        }

        watermarkRenderer.drawFrame(
            cameraTextureId = frameTexture.textureId,
            textureMatrix = transformMatrix,
            viewportWidth = recordWidth,
            viewportHeight = recordHeight,
            watermark = currentWatermark,
            rotationDegrees = recordRotationDegrees
        )

        surface.setPresentationTime(frameTexture.timestampNs)
        surface.swapBuffers()

        encoder.drainEncoder(false)
    }
}
