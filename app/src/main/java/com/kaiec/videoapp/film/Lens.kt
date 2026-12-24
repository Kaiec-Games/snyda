@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.kaiec.videoapp.film

import android.graphics.Bitmap
import android.graphics.Canvas
import android.opengl.GLES20
import androidx.core.graphics.createBitmap
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.util.concurrent.Executors

/**
 * The effects that change the pictures themselves, as shaders. First those for the picture alone, then
 * [draw] lays the texts on it, applies the film's filter, and adds what lies over everything. Every
 * combination gets a program of its own, so what isn't used costs nothing.
 *
 * Whatever looks random is computed from the time of the film: preview and export show the same.
 * Lengths are parts of the shorter side of the frame, so that the size of the picture doesn't matter.
 */
internal class Lens {
    private val programs = HashMap<Pair<Pass, Set<Effect>>, GlProgram>()
    /** Holds the picture between the two passes. */
    private var between = 0; private var fbo = 0

    /** Draws onto the current target. The texture [film] is a picture of the film, [veil] what lies on it. */
    fun draw(film: Int, veil: Int, look: FloatArray, optics: Map<Effect, Optic>, ms: Long, w: Int, h: Int) {
        val (first, second) = optics.entries.partition { it.key.pass == Pass.PICTURE }
        var source = film
        if (first.isNotEmpty()) {
            val target = IntArray(1); val view = IntArray(4)
            GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, target, 0); GLES20.glGetIntegerv(GLES20.GL_VIEWPORT, view, 0)
            if (between == 0) { between = GlUtil.createTexture(w, h, false); fbo = GlUtil.createFboForTexture(between) }
            GlUtil.focusFramebufferUsingCurrentContext(fbo, w, h)
            run(Pass.PICTURE, first, film, veil, look, ms, w, h)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, target[0]); GLES20.glViewport(view[0], view[1], view[2], view[3])
            source = between
        }
        run(Pass.ALL, second, source, veil, look, ms, w, h)
    }

    private fun run(pass: Pass, optics: List<Map.Entry<Effect, Optic>>, film: Int, veil: Int, look: FloatArray, ms: Long, w: Int, h: Int) {
        val gl = programs.getOrPut(pass to optics.map { it.key }.toSet()) {
            GlProgram(VERTEX, optics.joinToString("") { "#define ${it.key}\n" } + COMMON + (if (pass == Pass.PICTURE) PICTURE else ALL)).apply { setBufferAttribute("aPosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE) }
        }
        gl.use()
        gl.setSamplerTexIdUniform("uFilm", film, 0)
        if (pass == Pass.ALL) { gl.setSamplerTexIdUniform("uVeil", veil, 1); gl.setFloatsUniform("uLook", look) }
        val m = minOf(w, h).toFloat()
        fun set(name: String, vararg v: Float) = gl.setFloatsUniformIfPresent(name, v)
        set("uSize", w / m, h / m); set("uPixels", w.toFloat(), h.toFloat()); set("uTime", ms % 3_600_000 / 1000f)
        // a projector shows new dust twelve times a second, a video recorder has new noise in every picture
        fun four(n: Long, k: Int) = FloatArray(4) { chance(n, k + it) }
        set("uSlow", *four(ms / 83, 10)); set("uFast", *four(ms / 40, 20)); set("uTorn", *four(ms / 75, 30))
        for ((k, o) in optics) { set("a$k", o.amount); set("w$k", o.way); set("c$k", (o.color shr 16 and 255) / 255f, (o.color shr 8 and 255) / 255f, (o.color and 255) / 255f) }
        gl.bindAttributesAndUniforms()
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GlUtil.checkGlError()
    }

    fun release() {
        programs.values.forEach { it.delete() }; programs.clear()
        if (between != 0) { GlUtil.deleteFbo(fbo); GlUtil.deleteTexture(between); between = 0 }
    }

    private companion object {
        const val VERTEX = "attribute vec4 aPosition; varying vec2 vAt; void main() { gl_Position = aPosition; vAt = aPosition.xy * 0.5 + 0.5; }"

        /** vAt runs from the lower left corner to the upper right one. */
        const val COMMON = """
            precision highp float;
            varying vec2 vAt; uniform sampler2D uFilm; uniform vec2 uSize; uniform vec2 uPixels; uniform float uTime; uniform vec4 uSlow; uniform vec4 uFast; uniform vec4 uTorn;
            float luma(vec3 c) { return dot(c, vec3(0.2126, 0.7152, 0.0722)); }
            float hash(vec2 p) { vec3 q = fract(vec3(p.xyx) * 0.1031); q += dot(q, q.yzx + 33.33); return fract((q.x + q.y) * q.z); }
            float noise(vec2 p) { vec2 i = floor(p); vec2 f = fract(p); f = f * f * (3.0 - 2.0 * f); return mix(mix(hash(i), hash(i + vec2(1.0, 0.0)), f.x), mix(hash(i + vec2(0.0, 1.0)), hash(i + vec2(1.0, 1.0)), f.x), f.y); }
        """

        const val PICTURE = """
            #ifdef PIXELATE
            uniform float aPIXELATE;
            #endif
            #ifdef BLUR
            uniform float aBLUR;
            #endif
            #ifdef BLOOM
            uniform float aBLOOM;
            #endif
            #ifdef HALFTONE
            uniform float aHALFTONE;
            #endif
            void main() {
                vec2 at = vAt;
                #ifdef PIXELATE
                // from the middle, so that the squares stay in place when their size changes
                float many = exp2(mix(7.0, 3.3, aPIXELATE)); at = (floor((vAt - 0.5) * uSize * many) + 0.5) / many / uSize + 0.5;
                #endif
                vec3 c = texture2D(uFilm, at).rgb;
                #ifdef BLUR
                // rushing towards the middle; the noise hides the steps
                float shift = hash(gl_FragCoord.xy); vec3 sum = vec3(0.0);
                for (int i = 0; i < 16; i++) sum += texture2D(uFilm, 0.5 + (at - 0.5) * (1.0 - 0.42 * aBLUR * (float(i) + shift) / 16.0)).rgb;
                c = sum / 16.0;
                #endif
                #ifdef BLOOM
                float turn = hash(gl_FragCoord.xy) * 6.2832; vec3 light = vec3(0.0); vec3 soft = vec3(0.0);
                for (int i = 0; i < 24; i++) {
                    float r = sqrt((float(i) + 0.5) / 24.0); float a = float(i) * 2.39996 + turn;
                    vec3 s = texture2D(uFilm, at + vec2(cos(a), sin(a)) * r * 0.06 / uSize).rgb; soft += s; light += s * smoothstep(0.35, 0.95, luma(s));
                }
                c = mix(c, soft / 24.0, 0.3 * aBLOOM); c = 1.0 - (1.0 - c) * (1.0 - clamp(light / 24.0 * 1.1 * aBLOOM, 0.0, 1.0));
                #endif
                #ifdef HALFTONE
                // printed: the darker, the larger the dots of ink on the paper
                float cell = mix(0.011, 0.034, aHALFTONE); vec2 p = (vAt - 0.5) * uSize; p = mat2(0.866, 0.5, -0.5, 0.866) * p * 3.14159 / cell;
                float grid = 0.5 + 0.25 * (cos(p.x) + cos(p.y)); float l = pow(luma(c), 0.8); float edge = clamp(6.0 / (cell * min(uPixels.x, uPixels.y)), 0.06, 0.3);
                float ink = smoothstep(l - edge, l + edge, 0.12 + 0.8 * grid);
                vec3 full = clamp(mix(vec3(luma(c)), c, 2.1) * 1.15 + 0.04, 0.0, 1.0);
                c = mix(c, mix(mix(full, vec3(1.0, 0.98, 0.9), 0.45), full * full * 0.75, ink), 0.55 + 0.45 * aHALFTONE);
                #endif
                gl_FragColor = vec4(c, 1.0);
            }"""

        /** Bitmaps are premultiplied and begin at the top. */
        const val ALL = """
            uniform sampler2D uVeil; uniform mat4 uLook;
            #ifdef OLDFILM
            uniform float aOLDFILM;
            #endif
            #ifdef TAPE
            uniform float aTAPE;
            #endif
            #ifdef GLITCH
            uniform float aGLITCH;
            #endif
            #ifdef SPLIT
            uniform float aSPLIT;
            #endif
            #ifdef LEAK
            uniform float aLEAK; uniform vec3 cLEAK;
            #endif
            #ifdef SHINE
            uniform float aSHINE; uniform float wSHINE; uniform vec3 cSHINE;
            #endif
            vec3 seen(vec2 at) {
                vec4 film = texture2D(uFilm, at); vec4 veil = texture2D(uVeil, vec2(at.x, 1.0 - at.y));
                return clamp((uLook * vec4(veil.rgb + film.rgb * (1.0 - veil.a), 1.0)).rgb, 0.0, 1.0);
            }
            void main() {
                vec2 at = vAt; float apart = 0.0;
                #ifdef OLDFILM
                // the strip doesn't sit still in the gate
                at += (uSlow.xy - 0.5) * vec2(0.003, 0.009) * aOLDFILM / uSize; at = 0.5 + (at - 0.5) * (1.0 - 0.01 * aOLDFILM);
                #endif
                #ifdef TAPE
                float line = floor(vAt.y * 240.0);
                at.x += (noise(vec2(vAt.y * 7.0, uTime * 1.7)) - 0.5) * 0.012 * aTAPE + (hash(vec2(line, uFast.x * 91.0)) - 0.5) * 0.004 * aTAPE;
                // where the heads change over, at the bottom, and a band that wanders up
                float foot = smoothstep(0.045, 0.0, vAt.y); at.x += foot * (0.05 + 0.05 * hash(vec2(line, uFast.y * 57.0))) * aTAPE;
                float band = 1.0 - smoothstep(0.0, 0.05, abs(vAt.y - (fract(uTime * 0.17) * 1.3 - 0.15))); at.x -= band * band * 0.03 * aTAPE;
                apart += 0.006 * aTAPE;
                #endif
                #ifdef GLITCH
                float rows = 5.0 + 14.0 * uTorn.x; vec2 row = vec2(floor(vAt.y * rows), uTorn.y * 97.0);
                if (hash(row) > 1.0 - 0.6 * aGLITCH) at.x = fract(at.x + (hash(row + 7.0) - 0.5) * 0.45 * aGLITCH);
                vec2 thin = vec2(floor(vAt.y * 90.0), uTorn.z * 53.0); if (hash(thin) > 1.0 - 0.12 * aGLITCH) at.x = fract(at.x + (hash(thin + 3.0) - 0.5) * 0.2);
                apart += (0.008 + 0.03 * uTorn.w) * aGLITCH;
                #endif
                #ifdef SPLIT
                apart += 0.003 + 0.022 * aSPLIT;
                #endif
                vec3 c = seen(at);
                #if defined(TAPE) || defined(GLITCH) || defined(SPLIT)
                vec2 side = vec2(apart / uSize.x, 0.0); c.r = seen(at - side).r; c.b = seen(at + side).b;
                #endif
                #ifdef TAPE
                // colours are far less sharp than light and dark
                vec3 wide = (seen(at + vec2(0.012, 0.0)) + seen(at - vec2(0.012, 0.0)) + c) / 3.0;
                c = mix(c, wide - luma(wide) + luma(c), 0.8 * aTAPE); c = mix(vec3(luma(c)), c, 1.0 + 0.25 * aTAPE); c = c * (1.0 - 0.1 * aTAPE) + vec3(0.045, 0.04, 0.07) * aTAPE;
                float lines = min(240.0, uPixels.y / 4.0); c *= 1.0 - 0.16 * aTAPE * (0.5 + 0.5 * cos(vAt.y * lines * 6.2832));
                c += (hash(vec2(floor(vAt.x * uSize.x * 200.0) + uFast.z * 311.0, line + uFast.w * 173.0)) - 0.5) * 0.2 * aTAPE;
                c += step(0.93, hash(vec2(floor(vAt.x * 26.0 + hash(vec2(line, uFast.x)) * 9.0), line + uFast.y * 211.0))) * (band * 0.5 + foot * 0.6) * aTAPE;
                #endif
                #ifdef GLITCH
                vec2 block = floor(vAt * vec2(7.0, 22.0)); float lost = hash(block + uTorn.xz * 61.0);
                if (lost > 1.0 - 0.07 * aGLITCH) c = lost > 1.0 - 0.035 * aGLITCH ? c.brg : 1.0 - c.gbr;
                #endif
                #ifdef OLDFILM
                float grey = luma(c); grey = (grey - 0.5) * (1.0 + 0.25 * aOLDFILM) + 0.5;
                c = mix(c, vec3(grey * 1.04 + 0.03, grey * 0.97 + 0.01, grey * 0.82), min(1.0, aOLDFILM * 1.6));
                // brightness wavers by a few percent only: strong flicker isn't safe for everybody
                c *= 1.0 + (uSlow.z - 0.5) * 0.09 * aOLDFILM;
                vec2 u = vAt * uSize; float grain = hash(floor(u * 420.0) + uSlow.xy * 517.0) + hash(floor(u * 230.0) + uSlow.zw * 419.0) - 1.0; c += grain * 0.13 * aOLDFILM * (1.0 - 0.5 * grey);
                for (int i = 0; i < 3; i++) {
                    // scratches stay for a while and tremble, dust is there for one picture
                    float k = float(i); float era = floor(uTime * (0.7 + 0.35 * k)) + k * 37.0;
                    if (hash(vec2(era, k + 2.0)) < 0.35 + 0.5 * aOLDFILM) {
                        float x = hash(vec2(era, k + 11.0)) * uSize.x + (hash(vec2(uSlow.x * 77.0, k)) - 0.5) * 0.006;
                        c += (1.0 - smoothstep(0.0006, 0.0022, abs(u.x - x))) * noise(vec2(u.y * 9.0 + uSlow.y * 40.0, era)) * (k < 1.5 ? 0.45 : -0.45) * aOLDFILM;
                    }
                    vec2 d = u - vec2(hash(vec2(uSlow.x * 131.0, k)), hash(vec2(uSlow.y * 131.0, k + 5.0))) * uSize; float size = 0.004 + 0.012 * hash(vec2(uSlow.z * 131.0, k));
                    c -= (1.0 - smoothstep(0.6, 1.0, length(d) / size + 0.6 * noise(d * 260.0 + k))) * step(0.45, hash(vec2(uSlow.w * 131.0, k))) * 0.7 * aOLDFILM;
                }
                vec2 e = (vAt - 0.5) * 2.0; c *= 1.0 - 0.45 * aOLDFILM * smoothstep(0.55, 1.75, dot(e, e));
                #endif
                #ifdef LEAK
                // light creeps in at the edges, drifts, and goes again
                vec2 v = vAt * uSize; float s = uTime * 0.55;
                vec2 a = vec2(uSize.x * (0.5 + 0.62 * cos(s)), uSize.y * (0.5 + 0.5 * sin(s * 0.7 + 1.0))); vec2 b = vec2(uSize.x * (0.5 - 0.6 * cos(s * 0.6 + 0.5)), uSize.y * (0.5 + 0.55 * sin(s * 0.9 + 3.6)));
                float la = exp(-dot(v - a, v - a) * 3.2) * (0.65 + 0.35 * sin(uTime * 1.3)); float lb = exp(-dot(v - b, v - b) * 4.5) * (0.65 + 0.35 * sin(uTime * 0.9 + 2.0));
                float streak = exp(-pow((v.x - a.x + (v.y - a.y) * 0.35) * 7.0, 2.0)) * 0.35 * (0.5 + 0.5 * sin(uTime * 0.8 + 1.0));
                vec3 glow = cLEAK * la * 1.6 + mix(cLEAK.rbg, cLEAK, 0.45) * lb * 1.4 + mix(cLEAK, vec3(1.0), 0.35) * (streak + la * la * 0.6);
                c = 1.0 - (1.0 - clamp(c, 0.0, 1.0)) * (1.0 - clamp(glow * (0.3 + 1.1 * aLEAK), 0.0, 1.0));
                #endif
                #ifdef SHINE
                float reach = uSize.x + uSize.y * 0.4; float q = vAt.x * uSize.x + (1.0 - vAt.y) * uSize.y * 0.4 - (wSHINE * (reach + 0.5) - 0.25);
                c = 1.0 - (1.0 - clamp(c, 0.0, 1.0)) * (1.0 - cSHINE * clamp((exp(-q * q * 90.0) * 0.75 + exp(-pow((q + 0.17) * 26.0, 2.0)) * 0.35) * (0.3 + 0.7 * aSHINE), 0.0, 1.0));
                #endif
                gl_FragColor = vec4(clamp(c, 0.0, 1.0), 1.0);
            }"""
    }
}

/**
 * Tries effects on a small picture, with the very shaders the film uses. For the samples in the drawer.
 * Has a thread of its own, because a GL context belongs to one.
 */
internal class Lab(private val w: Int, private val h: Int) {
    private val thread = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val lens = Lens()
    private var ready: Triple<android.opengl.EGLDisplay, android.opengl.EGLContext, android.opengl.EGLSurface>? = null
    private var picture = 0; private var empty = 0; private var target = 0; private var fbo = 0
    private val pixels = ByteBuffer.allocateDirect(w * h * 4)

    /** [paint] draws the picture. Kept upside down, as the pictures of a film are. */
    suspend fun load(paint: (Canvas) -> Unit) = withContext(thread) {
        val b = createBitmap(w, h); Canvas(b).let { it.scale(1f, -1f, w / 2f, h / 2f); paint(it) }
        if (ready == null) {
            val display = GlUtil.getDefaultEglDisplay(); val context = GlUtil.createEglContext(display); ready = Triple(display, context, GlUtil.createFocusedPlaceholderEglSurface(context, display))
            empty = GlUtil.createTexture(createBitmap(1, 1)); target = GlUtil.createTexture(w, h, false); fbo = GlUtil.createFboForTexture(target)
        }
        if (picture == 0) picture = GlUtil.createTexture(b) else GlUtil.setTexture(picture, b)
    }

    /** Into [out], which is upside down as well. */
    suspend fun develop(optics: Map<Effect, Optic>, ms: Long, out: Bitmap) = withContext(thread) {
        GlUtil.focusFramebufferUsingCurrentContext(fbo, w, h)
        lens.draw(picture, empty, Look.NONE.gl(1f), optics, ms, w, h)
        pixels.rewind(); GLES20.glReadPixels(0, 0, w, h, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, pixels)
        pixels.rewind(); out.copyPixelsFromBuffer(pixels)
    }

    fun close() {
        thread.executor.execute { runCatching { ready?.let { (d, c, s) ->
            lens.release(); listOf(picture, empty, target).forEach { GlUtil.deleteTexture(it) }; GlUtil.deleteFbo(fbo)
            GlUtil.destroyEglSurface(d, s); GlUtil.destroyEglContext(d, c)
        } } }
        thread.close()
    }
}
