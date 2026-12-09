package com.sebialex.servly.server

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES20

/** Queries the system GLES driver (the GPU the Linux guest would eventually use). */
object GpuInfo {
    /** The llama.cpp Vulkan path is only validated on these two Samsung GPUs. */
    fun supported(info: String = query()): Boolean =
        info.contains("Xclipse 920") || info.contains("Xclipse 940")

    fun query(): String {
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (display == EGL14.EGL_NO_DISPLAY) return "no EGL display"
        val version = IntArray(2)
        if (!EGL14.eglInitialize(display, version, 0, version, 1)) return "EGL init failed"
        try {
            val configAttribs = intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_NONE,
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val count = IntArray(1)
            EGL14.eglChooseConfig(display, configAttribs, 0, configs, 0, 1, count, 0)
            if (count[0] == 0) return "no EGL config"
            val context = EGL14.eglCreateContext(
                display,
                configs[0],
                EGL14.EGL_NO_CONTEXT,
                intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE),
                0,
            )
            val surface = EGL14.eglCreatePbufferSurface(
                display,
                configs[0],
                intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE),
                0,
            )
            if (!EGL14.eglMakeCurrent(display, surface, surface, context)) return "EGL make-current failed"
            try {
                val renderer = GLES20.glGetString(GLES20.GL_RENDERER) ?: "?"
                val vendor = GLES20.glGetString(GLES20.GL_VENDOR) ?: "?"
                val glVersion = GLES20.glGetString(GLES20.GL_VERSION) ?: "?"
                return "$renderer | $vendor | GL $glVersion"
            } finally {
                EGL14.eglMakeCurrent(
                    display,
                    EGL14.EGL_NO_SURFACE,
                    EGL14.EGL_NO_SURFACE,
                    EGL14.EGL_NO_CONTEXT,
                )
                EGL14.eglDestroySurface(display, surface)
                EGL14.eglDestroyContext(display, context)
            }
        } finally {
            EGL14.eglTerminate(display)
        }
    }
}
