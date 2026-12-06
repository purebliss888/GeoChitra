package com.geochitra.video

import android.graphics.SurfaceTexture
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface

/**
 * Wraps a [SurfaceTexture] bound to a dedicated external GL texture, plus its own
 * [Surface] that a camera use case (e.g. CameraX's [Preview]) can render frames into.
 *
 * Must be constructed on a thread with a current EGL context (texture creation requires
 * it), and [updateTexImage]/[getTransformMatrix] must always be called from that same
 * thread afterwards.
 */
class CameraFrameTexture {

    val textureId: Int = createExternalTexture()

    private val surfaceTexture = SurfaceTexture(textureId).apply {
        setDefaultBufferSize(DEFAULT_BUFFER_WIDTH, DEFAULT_BUFFER_HEIGHT)
    }

    val surface: Surface = Surface(surfaceTexture)

    private val listenerThread = HandlerThread("CameraFrameTextureListener").apply { start() }
    private val listenerHandler = Handler(listenerThread.looper)

    private val frameLock = Object()
    private var frameAvailable = false

    init {
        surfaceTexture.setOnFrameAvailableListener({
            synchronized(frameLock) {
                frameAvailable = true
                frameLock.notifyAll()
            }
        }, listenerHandler)
    }

    fun setDefaultBufferSize(width: Int, height: Int) {
        surfaceTexture.setDefaultBufferSize(width, height)
    }

    /**
     * Blocks the calling thread until a new camera frame has arrived, or [timeoutMs]
     * elapses (whichever comes first — a timeout just means the caller re-checks its own
     * state and calls this again, so it's a safety net rather than an error case).
     */
    fun awaitNewFrame(timeoutMs: Long = FRAME_WAIT_TIMEOUT_MS) {
        synchronized(frameLock) {
            if (!frameAvailable) {
                frameLock.wait(timeoutMs)
            }
            frameAvailable = false
        }
    }

    fun updateTexImage() {
        surfaceTexture.updateTexImage()
    }

    fun getTransformMatrix(matrix: FloatArray) {
        surfaceTexture.getTransformMatrix(matrix)
    }

    /** The camera-supplied timestamp (nanoseconds) of the frame last consumed via [updateTexImage]. */
    val timestampNs: Long
        get() = surfaceTexture.timestamp

    fun release() {
        surface.release()
        surfaceTexture.release()
        listenerThread.quitSafely()
    }

    private fun createExternalTexture(): Int {
        val textures = IntArray(1)
        GLES20.glGenTextures(1, textures, 0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textures[0])
        GLES20.glTexParameteri(
            GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
            GLES20.GL_TEXTURE_MIN_FILTER,
            GLES20.GL_LINEAR
        )
        GLES20.glTexParameteri(
            GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
            GLES20.GL_TEXTURE_MAG_FILTER,
            GLES20.GL_LINEAR
        )
        GLES20.glTexParameteri(
            GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
            GLES20.GL_TEXTURE_WRAP_S,
            GLES20.GL_CLAMP_TO_EDGE
        )
        GLES20.glTexParameteri(
            GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
            GLES20.GL_TEXTURE_WRAP_T,
            GLES20.GL_CLAMP_TO_EDGE
        )
        return textures[0]
    }

    private companion object {
        const val FRAME_WAIT_TIMEOUT_MS = 2500L
        const val DEFAULT_BUFFER_WIDTH = 1920
        const val DEFAULT_BUFFER_HEIGHT = 1080
    }
}
