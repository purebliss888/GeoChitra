package com.geochitra.watermark

import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLUtils
import com.geochitra.model.Watermark
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/**
 * Composites a camera frame (delivered as a GL_TEXTURE_EXTERNAL_OES SurfaceTexture) with
 * a watermark overlay built via [WatermarkBitmapRenderer], entirely on the GPU, into
 * whatever GL surface is currently bound.
 *
 * This class only issues draw calls — it does not own an EGL context or output surface.
 * The video-processing pipeline that wires a camera SurfaceTexture to a MediaCodec
 * encoder input surface owns the EGL context and must call [init] once that context is
 * current, [drawFrame] once per frame, and [release] when done.
 */
class VideoWatermarkRenderer {

    private var cameraProgram = 0
    private var cameraPositionHandle = 0
    private var cameraTexCoordHandle = 0
    private var cameraTextureMatrixHandle = 0
    private var cameraTextureHandle = 0

    private var overlayProgram = 0
    private var overlayPositionHandle = 0
    private var overlayTexCoordHandle = 0
    private var overlayTextureHandle = 0
    private var overlayAlphaHandle = 0

    private var overlayTextureId = -1
    private var overlayWidth = 0
    private var overlayHeight = 0
    private var lastWatermark: Watermark? = null

    private val vertexBuffer = createFloatBuffer(FULL_RECT_VERTICES)
    private val texCoordBuffer = createFloatBuffer(FULL_RECT_TEX_COORDS)

    // Same four texture coordinates as texCoordBuffer, rotated 90/180/270 degrees
    // (u,v) -> (v, 1-u) / (1-u, 1-v) / (1-v, u) respectively, around the texture's own
    // center. Screen positions (vertexBuffer) stay fixed for every rotation — only which
    // part of the texture lands on which screen corner changes. Used for the camera pass
    // only; the overlay is never drawn on the preview path (watermark == null there).
    //
    // NOTE: the rotation *direction* (CW vs CCW) that "rotationDegrees" should mean here
    // depends on how the device's sensor orientation interacts with SurfaceTexture's own
    // transform matrix, which varies by device and isn't something I can verify without
    // running this on hardware. Test against all four physical orientations; if the
    // preview rotates the wrong way, swap the 90/270 buffers below.
    private val rotatedTexCoordBuffer90 = createFloatBuffer(
        floatArrayOf(
            1f, 1f,
            1f, 0f,
            0f, 1f,
            0f, 0f
        )
    )

    private val rotatedTexCoordBuffer180 = createFloatBuffer(
        floatArrayOf(
            1f, 0f,
            0f, 0f,
            1f, 1f,
            0f, 1f
        )
    )

    private val rotatedTexCoordBuffer270 = createFloatBuffer(
        floatArrayOf(
            0f, 0f,
            0f, 1f,
            1f, 0f,
            1f, 1f
        )
    )

    private var initialized = false

    /** Compiles shaders and allocates GL objects. Requires a current EGL context. */
    fun init() {
        if (initialized) return

        cameraProgram = buildProgram(CAMERA_VERTEX_SHADER, CAMERA_FRAGMENT_SHADER)
        cameraPositionHandle = GLES20.glGetAttribLocation(cameraProgram, "aPosition")
        cameraTexCoordHandle = GLES20.glGetAttribLocation(cameraProgram, "aTexCoord")
        cameraTextureMatrixHandle = GLES20.glGetUniformLocation(cameraProgram, "uTexMatrix")
        cameraTextureHandle = GLES20.glGetUniformLocation(cameraProgram, "uTexture")

        overlayProgram = buildProgram(OVERLAY_VERTEX_SHADER, OVERLAY_FRAGMENT_SHADER)
        overlayPositionHandle = GLES20.glGetAttribLocation(overlayProgram, "aPosition")
        overlayTexCoordHandle = GLES20.glGetAttribLocation(overlayProgram, "aTexCoord")
        overlayTextureHandle = GLES20.glGetUniformLocation(overlayProgram, "uTexture")
        overlayAlphaHandle = GLES20.glGetUniformLocation(overlayProgram, "uAlpha")

        overlayTextureId = createTexture2D()

        initialized = true
    }

    /**
     * Draws the camera frame identified by [cameraTextureId] (an OES texture updated via
     * SurfaceTexture) using [textureMatrix] (from SurfaceTexture.getTransformMatrix),
     * scaled to [viewportWidth] x [viewportHeight], then composites [watermark] on top.
     * Pass a null [watermark] to draw the camera frame only.
     *
     * @param rotationDegrees Additional in-plane rotation (0/90/180/270) to apply to the
     * camera image only, on top of [textureMatrix]. SurfaceTexture's own transform matrix
     * corrects for buffer stride/crop, not device orientation — PreviewView normally
     * applies that separately and invisibly, which this pipeline bypasses by using a raw
     * Surface. Pass the caller's current device rotation for a live preview so it matches
     * how the phone is actually held; pass 0 for the recording path, since the recorded
     * pixels are deliberately left in the sensor's native orientation and tagged with a
     * container-level rotation hint instead (see VideoEncoderCore) — rotating both here
     * would double-rotate the encoded output.
     */
    fun drawFrame(
        cameraTextureId: Int,
        textureMatrix: FloatArray,
        viewportWidth: Int,
        viewportHeight: Int,
        watermark: Watermark?,
        rotationDegrees: Int = 0
    ) {
        check(initialized) { "VideoWatermarkRenderer.init() must be called before drawFrame()" }

        GLES20.glViewport(0, 0, viewportWidth, viewportHeight)
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

        drawCameraFrame(cameraTextureId, textureMatrix, rotationDegrees)

        if (watermark != null) {
            drawOverlay(watermark, viewportWidth, viewportHeight)
        }
    }

    /** Releases GL programs and textures. Requires the same EGL context used in [init]. */
    fun release() {
        if (!initialized) return

        GLES20.glDeleteProgram(cameraProgram)
        GLES20.glDeleteProgram(overlayProgram)
        GLES20.glDeleteTextures(1, intArrayOf(overlayTextureId), 0)

        overlayWidth = 0
        overlayHeight = 0
        initialized = false
    }

    private fun drawCameraFrame(textureId: Int, textureMatrix: FloatArray, rotationDegrees: Int) {
        GLES20.glUseProgram(cameraProgram)

        vertexBuffer.position(0)
        GLES20.glEnableVertexAttribArray(cameraPositionHandle)
        GLES20.glVertexAttribPointer(
            cameraPositionHandle,
            2,
            GLES20.GL_FLOAT,
            false,
            0,
            vertexBuffer
        )

        val cameraTexCoordBuffer = texCoordBufferForRotation(rotationDegrees)

        cameraTexCoordBuffer.position(0)
        GLES20.glEnableVertexAttribArray(cameraTexCoordHandle)
        GLES20.glVertexAttribPointer(
            cameraTexCoordHandle,
            2,
            GLES20.GL_FLOAT,
            false,
            0,
            cameraTexCoordBuffer
        )

        GLES20.glUniformMatrix4fv(cameraTextureMatrixHandle, 1, false, textureMatrix, 0)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)
        GLES20.glUniform1i(cameraTextureHandle, 0)

        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        GLES20.glDisableVertexAttribArray(cameraPositionHandle)
        GLES20.glDisableVertexAttribArray(cameraTexCoordHandle)
    }

    private fun texCoordBufferForRotation(rotationDegrees: Int): FloatBuffer {
        // NOTE: this dispatch is only meaningful for the RECORDING pass now. The preview
        // pass always passes 0 explicitly (see renderDisplayFrame in
        // WatermarkedVideoRecorder) — confirmed by testing all four physical orientations
        // that preview needs no rotation here at all, since its fixed-shape SurfaceView
        // viewport already gets correctly-oriented content from uTexMatrix alone (the
        // same mechanism PreviewView relies on internally).
        //
        // Recording is different: its viewport shape is one we choose ourselves (raw
        // sensor dimensions, conditionally swapped — see CameraManager's
        // isPortraitRecording), not the same shape uTexMatrix's correction implicitly
        // assumes, so it needs an explicit rotation on top. This mapping was solved
        // directly from device-test recording results (not re-derived abstractly):
        // input degrees are Surface.ROTATION_* ordinal * 90 (i.e. the literal degree
        // value baked into each constant's name), and 90 maps to the buffer here labeled
        // 270 (and vice versa) per that solved system.
        return when (((rotationDegrees % 360) + 360) % 360) {
            90 -> rotatedTexCoordBuffer270
            180 -> rotatedTexCoordBuffer180
            270 -> rotatedTexCoordBuffer90
            else -> texCoordBuffer
        }
    }

    private fun drawOverlay(watermark: Watermark, viewportWidth: Int, viewportHeight: Int) {
        uploadOverlayBitmap(viewportWidth, viewportHeight, watermark)

        GLES20.glUseProgram(overlayProgram)

        vertexBuffer.position(0)
        GLES20.glEnableVertexAttribArray(overlayPositionHandle)
        GLES20.glVertexAttribPointer(
            overlayPositionHandle,
            2,
            GLES20.GL_FLOAT,
            false,
            0,
            vertexBuffer
        )

        texCoordBuffer.position(0)
        GLES20.glEnableVertexAttribArray(overlayTexCoordHandle)
        GLES20.glVertexAttribPointer(
            overlayTexCoordHandle,
            2,
            GLES20.GL_FLOAT,
            false,
            0,
            texCoordBuffer
        )

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, overlayTextureId)
        GLES20.glUniform1i(overlayTextureHandle, 0)
        GLES20.glUniform1f(overlayAlphaHandle, 1f)

        // Overlay bitmaps come out of Android's Canvas as premultiplied alpha, so the
        // blend equation must assume premultiplied source, not straight alpha.
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisable(GLES20.GL_BLEND)

        GLES20.glDisableVertexAttribArray(overlayPositionHandle)
        GLES20.glDisableVertexAttribArray(overlayTexCoordHandle)
    }

    private fun uploadOverlayBitmap(width: Int, height: Int, watermark: Watermark) {
        // The watermark (and its QR code) only actually changes about once a second, but
        // this is called for every recorded frame (~30/sec). Rebuilding the bitmap
        // (including a fresh QR encode) and re-uploading a full-frame texture on every
        // single frame was the dominant cause of dropped frames/choppy video — skip all
        // of that work when the content hasn't changed since the last frame.
        if (watermark == lastWatermark && overlayWidth == width && overlayHeight == height) {
            return
        }

        val bitmap = WatermarkBitmapRenderer.buildOverlayBitmap(width, height, watermark)

        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, overlayTextureId)

        if (overlayWidth != width || overlayHeight != height) {
            GLES20.glTexParameteri(
                GLES20.GL_TEXTURE_2D,
                GLES20.GL_TEXTURE_MIN_FILTER,
                GLES20.GL_LINEAR
            )
            GLES20.glTexParameteri(
                GLES20.GL_TEXTURE_2D,
                GLES20.GL_TEXTURE_MAG_FILTER,
                GLES20.GL_LINEAR
            )
            GLES20.glTexParameteri(
                GLES20.GL_TEXTURE_2D,
                GLES20.GL_TEXTURE_WRAP_S,
                GLES20.GL_CLAMP_TO_EDGE
            )
            GLES20.glTexParameteri(
                GLES20.GL_TEXTURE_2D,
                GLES20.GL_TEXTURE_WRAP_T,
                GLES20.GL_CLAMP_TO_EDGE
            )
            overlayWidth = width
            overlayHeight = height
        }

        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
        bitmap.recycle()

        lastWatermark = watermark
    }

    private fun createTexture2D(): Int {
        val textures = IntArray(1)
        GLES20.glGenTextures(1, textures, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textures[0])
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(
            GLES20.GL_TEXTURE_2D,
            GLES20.GL_TEXTURE_WRAP_S,
            GLES20.GL_CLAMP_TO_EDGE
        )
        GLES20.glTexParameteri(
            GLES20.GL_TEXTURE_2D,
            GLES20.GL_TEXTURE_WRAP_T,
            GLES20.GL_CLAMP_TO_EDGE
        )
        return textures[0]
    }

    private fun buildProgram(vertexSrc: String, fragmentSrc: String): Int {
        val vertexShader = compileShader(GLES20.GL_VERTEX_SHADER, vertexSrc)
        val fragmentShader = compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentSrc)

        val program = GLES20.glCreateProgram()
        GLES20.glAttachShader(program, vertexShader)
        GLES20.glAttachShader(program, fragmentShader)
        GLES20.glLinkProgram(program)

        val linkStatus = IntArray(1)
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, linkStatus, 0)
        if (linkStatus[0] == 0) {
            val log = GLES20.glGetProgramInfoLog(program)
            GLES20.glDeleteProgram(program)
            throw RuntimeException("Unable to link GL program: $log")
        }

        GLES20.glDeleteShader(vertexShader)
        GLES20.glDeleteShader(fragmentShader)

        return program
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)

        val compileStatus = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, compileStatus, 0)
        if (compileStatus[0] == 0) {
            val log = GLES20.glGetShaderInfoLog(shader)
            GLES20.glDeleteShader(shader)
            throw RuntimeException("Unable to compile shader: $log")
        }

        return shader
    }

    private fun createFloatBuffer(values: FloatArray): FloatBuffer {
        return ByteBuffer.allocateDirect(values.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {
                put(values)
                position(0)
            }
    }

    private companion object {

        val FULL_RECT_VERTICES = floatArrayOf(
            -1f, -1f,
            1f, -1f,
            -1f, 1f,
            1f, 1f
        )

        // Watermark bitmaps are drawn with a top-left origin (Android Canvas convention);
        // flip the V coordinate here so the overlay lands right-side up once sampled.
        val FULL_RECT_TEX_COORDS = floatArrayOf(
            0f, 1f,
            1f, 1f,
            0f, 0f,
            1f, 0f
        )

        const val CAMERA_VERTEX_SHADER = """
            attribute vec4 aPosition;
            attribute vec4 aTexCoord;
            uniform mat4 uTexMatrix;
            varying vec2 vTexCoord;
            void main() {
                gl_Position = aPosition;
                vTexCoord = (uTexMatrix * aTexCoord).xy;
            }
        """

        const val CAMERA_FRAGMENT_SHADER = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            varying vec2 vTexCoord;
            uniform samplerExternalOES uTexture;
            void main() {
                // Horizontal mirror correction: confirmed via device testing that the
                // raw camera buffer (after uTexMatrix and rotation) is left-right
                // flipped relative to the physical scene. Applied last, after rotation,
                // so it's independent of whichever rotation buffer was selected.
                gl_FragColor = texture2D(uTexture, vec2(1.0 - vTexCoord.x, vTexCoord.y));
            }
        """

        const val OVERLAY_VERTEX_SHADER = """
            attribute vec4 aPosition;
            attribute vec2 aTexCoord;
            varying vec2 vTexCoord;
            void main() {
                gl_Position = aPosition;
                vTexCoord = aTexCoord;
            }
        """

        const val OVERLAY_FRAGMENT_SHADER = """
            precision mediump float;
            varying vec2 vTexCoord;
            uniform sampler2D uTexture;
            uniform float uAlpha;
            void main() {
                vec4 color = texture2D(uTexture, vTexCoord);
                gl_FragColor = vec4(color.rgb, color.a * uAlpha);
            }
        """
    }
}
