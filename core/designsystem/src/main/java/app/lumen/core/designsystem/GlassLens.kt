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

/**
 * Frost bent the way a thick sheet of glass bends light: near the edge each pixel looks further
 * outward, in one smooth curve, and catches a little light. Past the bend the frost is drawn as it is.
 *
 * One shader serves all the glass on screen, since compiling one for each would make Control Center
 * stumble as it opens. That's safe to reuse between draws: a recorded draw keeps its own copy of the values.
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal object GlassLens {
    private val bentFrost = RuntimeShader(BENT_FROST_SHADER)
    private val bentFrostBrush = ShaderBrush(bentFrost)
    private val light = RuntimeShader(EDGE_LIGHT_SHADER)
    private val lightBrush = ShaderBrush(light)
    private val frosts = HashMap<Pair<ImageBitmap, IntSize>, BitmapShader>()

    fun bent(image: ImageBitmap, window: IntSize, origin: Offset, size: Size, radius: Float, bend: Float): ShaderBrush {
        // Few are in use at once. Cleared rather than kept, so replaced artwork doesn't stay in memory.
        if (frosts.size >= MAX_FROSTS) frosts.keys.retainAll { it.first === image }
        val frost = frosts.getOrPut(image to window) {
            BitmapShader(image.asAndroidBitmap(), Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                // Inside a shader, the paint's own filtering doesn't reach it.
                filterMode = BitmapShader.FILTER_MODE_LINEAR
                setLocalMatrix(Matrix().apply { setScale(window.width.toFloat() / image.width, window.height.toFloat() / image.height) })
            }
        }
        bentFrost.setInputShader("frost", frost)
        bentFrost.setFloatUniform("origin", origin.x, origin.y)
        bentFrost.setShape(size, radius, bend)
        return bentFrostBrush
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
    outward = corner.x + corner.y > 0.0 ? normalize(corner) * sign(p) : float2(0.0);
    float depth = radius - length(corner) - min(max(q.x, q.y), 0.0);
    return 1.0 - clamp(depth / bend, 0.0, 1.0);
}

// Brightest where the light lands at the top left.
float lightAt(float edge, float2 outward) {
    return edge * edge * (0.05 + 0.09 * max(dot(outward, float2(-0.5, -0.85)), 0.0));
}
"""

private const val BENT_FROST_SHADER = GLASS_EDGE_SHADER + """
uniform shader frost;
uniform float2 origin;

half4 main(float2 coord) {
    float2 outward;
    float edge = edgeAt(coord, outward);
    float3 color = frost.eval(coord + origin + outward * edge * edge * edge * bend * 1.45).rgb + lightAt(edge, outward);
    // Dithered, so a slow fade in a dark picture can't show as steps.
    color += (fract(52.9829189 * fract(dot(coord, float2(0.06711056, 0.00583715)))) - 0.5) / 255.0;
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
