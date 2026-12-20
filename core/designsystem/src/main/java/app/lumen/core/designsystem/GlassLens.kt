package app.lumen.core.designsystem

import android.graphics.BitmapShader
import android.graphics.Matrix
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.unit.IntSize

/** Called by the stage worker. Only construct shaders here, never mutate
 * uniforms or texture bindings off the UI thread. */
fun prepareFrostShader() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) GlassLens.prepare()
}

/**
 * Frost bent the way a thick sheet of glass bends light: near the edge each pixel looks further
 * outward, in one smooth curve, and catches a little light. Past the bend the frost is drawn as it is.
 *
 * One shader serves all the glass on screen, since compiling one for each would make Control Center
 * stumble as it opens. That's safe to reuse between draws: a recorded draw keeps its own copy of the values.
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal object GlassLens {
    // Compile the edge-only effect independently. A clock drawn before
    // the first background arrives shouldn't compile the full lens too.
    private val bentFrost by lazy { RuntimeShader(BENT_FROST_SHADER) }
    private val bentFrostBrush by lazy { ShaderBrush(bentFrost) }
    private val light by lazy { RuntimeShader(EDGE_LIGHT_SHADER) }
    private val lightBrush by lazy { ShaderBrush(light) }

    fun prepare() {
        bentFrostBrush
    }

    private val frosts = object : LinkedHashMap<Pair<ImageBitmap, IntSize>, BitmapShader>(MAX_FROSTS, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<ImageBitmap, IntSize>, BitmapShader>?) =
            size > MAX_FROSTS
    }

    // A vertical scroll usually changes only the origin. Other glass,
    // including the clock, shares these bindings.
    private var boundImage: ImageBitmap? = null
    private var boundPrevious: ImageBitmap? = null
    private var boundFade = Float.NaN
    private var boundWindow = IntSize.Zero
    private var boundSize = Size.Zero
    private var boundRadius = Float.NaN
    private var boundBend = Float.NaN
    private var boundDock: Boolean? = null

    fun bent(
        image: ImageBitmap, window: IntSize, origin: Offset, size: Size,
        radius: Float, bend: Float, dock: Boolean = false,
        previous: ImageBitmap? = null, fade: Float = 1f,
    ): ShaderBrush {
        // Bind both inputs once per transition. Only the mix changes during
        // a stationary fade. Clock and panel draws reset the mix to opaque.
        val outgoing = previous ?: image
        if (outgoing !== boundPrevious || window != boundWindow) {
            bentFrost.setInputShader("outgoing", texture(outgoing, window))
            boundPrevious = outgoing
        }
        if (fade != boundFade) {
            bentFrost.setFloatUniform("progress", fade)
            boundFade = fade
        }
        if (image !== boundImage || window != boundWindow) {
            bentFrost.setInputShader("frost", texture(image, window))
            boundImage = image
            boundWindow = window
        }
        if (dock != boundDock) {
            bentFrost.setFloatUniform("dockTint", if (dock) LumenColors.GlassTintClear.alpha else 0f)
            boundDock = dock
        }
        if (size != boundSize || radius != boundRadius || bend != boundBend) {
            bentFrost.setShape(size, radius, bend)
            boundSize = size
            boundRadius = radius
            boundBend = bend
        }
        bentFrost.setFloatUniform("origin", origin.x, origin.y)
        return bentFrostBrush
    }

    private fun texture(image: ImageBitmap, window: IntSize): BitmapShader {
        // A hit on a full cache must keep the other textures for the reverse fade.
        return frosts.getOrPut(image to window) {
            BitmapShader(image.asAndroidBitmap(), Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                filterMode = BitmapShader.FILTER_MODE_LINEAR
                setLocalMatrix(Matrix().apply { setScale(window.width.toFloat() / image.width, window.height.toFloat() / image.height) })
            }
        }
    }

    fun edgeLight(size: Size, radius: Float, bend: Float): ShaderBrush {
        light.setShape(size, radius, bend)
        return lightBrush
    }

    private fun RuntimeShader.setShape(size: Size, radius: Float, bend: Float) {
        setFloatUniform("size", size.width, size.height)
        setFloatUniform("radius", radius)
        setFloatUniform("bend", bend)
    }
}

private const val MAX_FROSTS = 4

private const val GLASS_EDGE_SHADER = """
uniform float2 size;
uniform float radius;
uniform float bend;

// How near the edge this is, from 0 inside the bend to 1 at the edge, and which way is out.
float edgeAt(float2 coord, out float2 outward) {
    float2 p = coord - size * 0.5;
    float2 q = abs(p) - size * 0.5 + radius;
    float2 corner = max(q, 0.0);
    float extent = length(corner);
    outward = extent > 0.0 ? (corner / extent) * sign(p) : float2(0.0);
    float depth = radius - extent - min(max(q.x, q.y), 0.0);
    return 1.0 - clamp(depth / bend, 0.0, 1.0);
}

// Brightest where the light lands at the top left.
float lightAt(float edge, float2 outward) {
    return edge * edge * (0.05 + 0.09 * max(dot(outward, float2(-0.5, -0.85)), 0.0));
}
"""

internal const val CLEAR_GLASS_DIM = 0.08f
internal const val HIGHLIGHT_ALPHA = 0.14f

private const val BENT_FROST_SHADER = GLASS_EDGE_SHADER + """
uniform shader frost;
uniform shader outgoing;
uniform float progress;
uniform float2 origin;
uniform float dockTint;

half4 main(float2 coord) {
    float2 outward;
    float edge = edgeAt(coord, outward);
    float2 sampleAt = coord + origin + outward * edge * edge * edge * bend * 1.45;
    float3 color = frost.eval(sampleAt).rgb;
    if (progress < 1.0) {
        color = mix(float3(outgoing.eval(sampleAt).rgb), color, progress);
    }
    color += lightAt(edge, outward);
    // Dithered, so a slow fade in a dark picture can't show as steps.
    color += (fract(52.9829189 * fract(dot(coord, float2(0.06711056, 0.00583715)))) - 0.5) / 255.0;
    if (dockTint > 0.0) {
        float bounce = 0.07 * clamp((coord.y / size.y - 0.6) / 0.4, 0.0, 1.0);
        color = mix(clamp(color, 0.0, 1.0) * (1.0 - $CLEAR_GLASS_DIM) * (1.0 - dockTint), float3(1.0), bounce);
        float radius = min(size.x * 0.5, size.y * 3.0);
        float highlight = $HIGHLIGHT_ALPHA * max(0.0, 1.0 - distance(coord, float2(size.x * 0.15, 0.0)) / radius);
        color = mix(color, float3(1.0), highlight);
    }
    return half4(half3(color), 1.0);
}
"""

private const val EDGE_LIGHT_SHADER = GLASS_EDGE_SHADER + """
half4 main(float2 coord) {
    float2 outward;
    float edge = edgeAt(coord, outward);
    return half4(half(lightAt(edge, outward)));
}
"""
