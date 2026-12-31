package app.capgo.barcode_scanner

import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLExt
import android.opengl.GLES11Ext.GL_TEXTURE_EXTERNAL_OES
import android.opengl.GLES20.*
import android.opengl.Matrix
import android.os.Handler
import android.util.Size
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder

// Shared across preview replacements because camera timestamps can use a different time base.
internal class PresentationClock {
    private var lastNs = Long.MIN_VALUE

    fun next(nowNs: Long = System.nanoTime()): Long {
        lastNs = maxOf(lastNs, nowNs)
        return lastNs
    }
}

/** Camera-thread-only EGL bridge from a supported Camera2 stream to an arbitrary encoder size. */
internal class CameraPreview(private val clock: PresentationClock) {
    private val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    private var context = EGL14.EGL_NO_CONTEXT
    private var window = EGL14.EGL_NO_SURFACE
    private var texture: SurfaceTexture? = null
    private var input: Surface? = null
    private val transform = FloatArray(16)
    private val rotation = FloatArray(16)

    fun connect(
        encoder: Surface,
        source: Size,
        target: Size,
        handler: Handler,
        sensorOrientation: Int,
        fps: Int,
        displayRotation: () -> Int,
        submitted: () -> Unit,
        failed: () -> Unit
    ): Surface {
        initializeEgl(encoder)
        val program = glCreateProgram()
        attach(program, GL_VERTEX_SHADER, """
            attribute vec2 position;
            uniform mat4 rotation;
            uniform mat4 transform;
            varying vec2 uv;
            void main() {
                gl_Position = rotation * vec4(position, 0.0, 1.0);
                uv = (transform * vec4(position * 0.5 + 0.5, 0.0, 1.0)).xy;
            }
        """.trimIndent())
        attach(program, GL_FRAGMENT_SHADER, """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            uniform samplerExternalOES camera;
            varying vec2 uv;
            void main() { gl_FragColor = texture2D(camera, uv); }
        """.trimIndent())
        glLinkProgram(program)
        val status = IntArray(1)
        glGetProgramiv(program, GL_LINK_STATUS, status, 0)
        check(status[0] == GL_TRUE) { glGetProgramInfoLog(program) }
        glUseProgram(program)
        val vertices = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer()
        vertices.put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)).rewind()
        val position = glGetAttribLocation(program, "position")
        glEnableVertexAttribArray(position)
        val transformId = glGetUniformLocation(program, "transform")
        val rotationId = glGetUniformLocation(program, "rotation")
        glViewport(0, 0, target.width, target.height)
        val names = IntArray(1)
        glGenTextures(1, names, 0)
        glBindTexture(GL_TEXTURE_EXTERNAL_OES, names[0])
        glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GL_TEXTURE_MIN_FILTER, GL_LINEAR)
        glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
        val stream = SurfaceTexture(names[0])
        texture = stream
        stream.setDefaultBufferSize(source.width, source.height)
        val pacer = FramePacer(fps)
        stream.setOnFrameAvailableListener({ frame ->
            if (texture !== frame) return@setOnFrameAvailableListener
            try {
                frame.updateTexImage()
                if (!pacer.shouldSubmit(frame.timestamp)) return@setOnFrameAvailableListener
                // Camera2 already includes sensor rotation and front mirroring in this matrix.
                frame.getTransformMatrix(transform)
                val angle = previewRotation(displayRotation())
                val aspect = if (!swapsAxes(sensorOrientation, angle)) source.width.toFloat() / source.height
                    else source.height.toFloat() / source.width
                val scale = aspect * target.height / target.width
                Matrix.setIdentityM(rotation, 0)
                Matrix.scaleM(rotation, 0, maxOf(1f, scale), maxOf(1f, 1f / scale), 1f)
                Matrix.rotateM(rotation, 0, -angle.toFloat(), 0f, 0f, 1f)
                glUniformMatrix4fv(transformId, 1, false, transform, 0)
                glUniformMatrix4fv(rotationId, 1, false, rotation, 0)
                // Keep the direct vertex buffer alive for the lifetime of the draw calls.
                glVertexAttribPointer(position, 2, GL_FLOAT, false, 0, vertices)
                glDrawArrays(GL_TRIANGLE_STRIP, 0, 4)
                check(glGetError() == GL_NO_ERROR)
                present()
                submitted()
            } catch (_: RuntimeException) {
                failed()
            }
        }, handler)
        return Surface(stream).also { input = it }
    }

    private fun attach(program: Int, type: Int, code: String) {
        val shader = glCreateShader(type)
        glShaderSource(shader, code)
        glCompileShader(shader)
        val status = IntArray(1)
        glGetShaderiv(shader, GL_COMPILE_STATUS, status, 0)
        check(status[0] == GL_TRUE) { glGetShaderInfoLog(shader) }
        glAttachShader(program, shader)
        glDeleteShader(shader)
    }

    fun drawPattern(width: Int, height: Int, scanY: Int) {
        glEnable(GL_SCISSOR_TEST)
        for (index in 0 until 7) {
            val left = index * width / 7
            glScissor(left, 0, (index + 1) * width / 7 - left, height)
            glClearColor(
                if (index and 2 == 0) 235f / 255 else 16f / 255,
                if (index and 4 == 0) 235f / 255 else 16f / 255,
                if (index and 1 == 0) 235f / 255 else 16f / 255,
                1f
            )
            glClear(GL_COLOR_BUFFER_BIT)
        }
        glScissor(0, height - scanY - 3, width, 6)
        glClearColor(72f / 255, 1f, 128f / 255, 1f)
        glClear(GL_COLOR_BUFFER_BIT)
        check(glGetError() == GL_NO_ERROR)
        present()
    }

    private fun present() {
        EGLExt.eglPresentationTimeANDROID(display, window, clock.next())
        check(EGL14.eglSwapBuffers(display, window))
    }

    fun initializeEgl(encoder: Surface) {
        check(EGL14.eglInitialize(display, null, 0, null, 0))
        val attributes = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
            0x3142, 1, // EGL_RECORDABLE_ANDROID
            EGL14.EGL_NONE
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        check(EGL14.eglChooseConfig(display, attributes, 0, configs, 0, 1, IntArray(1), 0))
        val config = checkNotNull(configs[0])
        context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
        check(context != EGL14.EGL_NO_CONTEXT)
        window = EGL14.eglCreateWindowSurface(display, config, encoder, intArrayOf(EGL14.EGL_NONE), 0)
        check(window != EGL14.EGL_NO_SURFACE)
        check(EGL14.eglMakeCurrent(display, window, window, context))
    }

    fun close() {
        texture?.setOnFrameAvailableListener(null)
        input?.release()
        texture?.release()
        texture = null
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        if (window != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, window)
        if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
        EGL14.eglReleaseThread()
        EGL14.eglTerminate(display)
    }
}

internal fun previewRotation(displayRotation: Int) = (360 - displayRotation * 90) % 360

internal fun swapsAxes(sensorOrientation: Int, angle: Int) = (sensorOrientation + angle) % 180 != 0

internal class FramePacer(fps: Int) {
    private val interval = 1_000_000_000L / fps.coerceIn(1, 60)
    private var next = 0L

    fun shouldSubmit(timestamp: Long): Boolean {
        // Allow sub-millisecond camera jitter without dropping every other frame.
        if (timestamp + 1_000_000L < next) return false
        next = if (next == 0L || timestamp - next >= interval) timestamp + interval else next + interval
        return true
    }
}
