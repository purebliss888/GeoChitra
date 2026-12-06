package com.geochitra.video

import android.opengl.EGLSurface
import android.view.Surface

/**
 * Wraps a single EGL surface created via [eglCore] — either a window surface backed by
 * an Android [Surface] (e.g. a MediaCodec encoder's input surface), or an offscreen
 * pbuffer surface used purely to keep the GL context current when nothing needs to be
 * displayed or encoded.
 */
class WindowSurface private constructor(
    private val eglCore: EglCore,
    private var eglSurface: EGLSurface?,
    private val surface: Surface?,
    private val releaseSurfaceOnRelease: Boolean
) {

    companion object {

        fun forSurface(
            eglCore: EglCore,
            surface: Surface,
            releaseSurfaceOnRelease: Boolean = false
        ): WindowSurface {
            val eglSurface = eglCore.createWindowSurface(surface)
            return WindowSurface(eglCore, eglSurface, surface, releaseSurfaceOnRelease)
        }

        fun offscreen(eglCore: EglCore, width: Int, height: Int): WindowSurface {
            val eglSurface = eglCore.createOffscreenSurface(width, height)
            return WindowSurface(
                eglCore,
                eglSurface,
                surface = null,
                releaseSurfaceOnRelease = false
            )
        }
    }

    fun makeCurrent() {
        eglSurface?.let { eglCore.makeCurrent(it) }
    }

    fun swapBuffers(): Boolean {
        return eglSurface?.let { eglCore.swapBuffers(it) } ?: false
    }

    fun setPresentationTime(secs: Long) {
        eglSurface?.let { eglCore.setPresentationTime(it, secs) }
    }

    fun release() {
        eglSurface?.let { eglCore.releaseSurface(it) }
        eglSurface = null
        if (releaseSurfaceOnRelease) {
            surface?.release()
        }
    }
}
