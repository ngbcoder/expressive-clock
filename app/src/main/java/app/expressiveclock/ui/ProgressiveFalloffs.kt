package app.expressiveclock.ui

import android.graphics.RuntimeShader
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
internal fun Modifier.systemBarFalloffs(
    background: Color = MaterialTheme.colorScheme.background,
    enabled: () -> Boolean = { true },
    topPopulated: () -> Boolean = { true },
    bottomPopulated: () -> Boolean = { true },
): Modifier {
    val insets = WindowInsets.safeDrawing
    val density = LocalDensity.current
    val top = insets.getTop(density)
    // Use the physical navigation inset. The keyboard has its own window treatment.
    val bottom = WindowInsets.navigationBars.getBottom(density)
    return progressiveFalloffs(
        background = background,
        startBand = if (top > 0) with(density) { top.toDp() } + 8.dp else 0.dp,
        endBand = if (bottom > 0) with(density) { bottom.toDp() } + 12.dp else 0.dp,
        softenBoundary = false,
        startStrength = { if (topPopulated()) 1f else 0f },
        endStrength = { if (bottomPopulated()) 1f else 0f },
        enabled = enabled,
    )
}

/** Lists' half-resolution Gaussian bands sample a single recording of the sharp viewport. */
@Composable
internal fun Modifier.progressiveFalloffs(
    background: Color = MaterialTheme.colorScheme.background,
    startBand: Dp = 32.dp,
    endBand: Dp = 32.dp,
    radius: Dp = 14.dp,
    vertical: Boolean = true,
    softenBoundary: Boolean = true,
    preserveBackdrop: Boolean = false,
    startStrength: () -> Float = { 1f },
    endStrength: () -> Float = { 1f },
    enabled: () -> Boolean = { true },
): Modifier {
    if (startBand <= 0.dp && endBand <= 0.dp) return this
    val density = LocalDensity.current
    val kernel = with(density) { radius.toPx() }
    val sharp = rememberGraphicsLayer()
    val startLayer = if (startBand > 0.dp) rememberGraphicsLayer() else null
    val endLayer = if (endBand > 0.dp) rememberGraphicsLayer() else null
    val startBlur = remember(startLayer, kernel, vertical, softenBoundary, preserveBackdrop) {
        startLayer?.let { ProgressiveBlurBand(it, kernel, vertical, leading = true, softenBoundary = softenBoundary, preserveBackdrop = preserveBackdrop) }
    }
    val endBlur = remember(endLayer, kernel, vertical, softenBoundary, preserveBackdrop) {
        endLayer?.let { ProgressiveBlurBand(it, kernel, vertical, leading = false, softenBoundary = softenBoundary, preserveBackdrop = preserveBackdrop) }
    }
    val paint = remember { Paint() }
    return drawWithContent {
        if (!enabled()) {
            drawContent()
            return@drawWithContent
        }
        val length = if (vertical) size.height else size.width
        val limit = if (startBlur != null && endBlur != null) (length.toInt() / 2).toFloat() else length
        val start = startBand.toPx().coerceIn(0f, limit).roundToInt().toFloat()
        val end = endBand.toPx().coerceIn(0f, limit).roundToInt().toFloat()
        val first = if (start > 0f) startStrength().coerceIn(0f, 1f) else 0f
        val last = if (end > 0f) endStrength().coerceIn(0f, 1f) else 0f
        if (first <= .001f && last <= .001f) {
            drawContent()
            return@drawWithContent
        }
        val hardware = drawContext.canvas.nativeCanvas.isHardwareAccelerated
        val useShader = hardware && (first > .001f && startBlur?.supported == true ||
            last > .001f && endBlur?.supported == true)
        // Isolate the list so the edge mask only removes list pixels and reveals the
        // continuous lighting already painted by the parent.
        val canvas = drawContext.canvas
        if (preserveBackdrop) canvas.saveLayer(Rect(Offset.Zero, size), paint)
        if (useShader) {
            sharp.record { this@drawWithContent.drawContent() }
            drawLayer(sharp)
        } else {
            drawContent()
        }
        if (first > .001f) startBlur?.let { with(it) { drawBand(sharp, background, 0f, start, first, hardware) } }
        if (last > .001f) endBlur?.let { with(it) { drawBand(sharp, background, length - end, end, last, hardware) } }
        if (preserveBackdrop) canvas.restore()
    }
}

private class ProgressiveBlurBand(
    private val layer: GraphicsLayer,
    private val radius: Float,
    private val vertical: Boolean,
    private val leading: Boolean,
    private val softenBoundary: Boolean,
    private val preserveBackdrop: Boolean,
) {
    private val shader = if (Build.VERSION.SDK_INT >= 33) runCatching { VariableGaussian(vertical, leading, preserveBackdrop) }
        .onFailure { Log.w("ProgressiveBlur", "Using edge fade fallback", it) }.getOrNull() else null
    val supported get() = shader != null

    fun DrawScope.drawBand(
        source: GraphicsLayer, background: Color, start: Float, band: Float, amount: Float, hardware: Boolean,
    ) {
        if (size.width <= 0f || size.height <= 0f) return
        if (!hardware || shader == null || Build.VERSION.SDK_INT < 33) {
            val outer = background.copy(alpha = amount)
            val clear = background.copy(alpha = 0f)
            val colors = if (leading) listOf(outer, clear) else listOf(clear, outer)
            val brush = if (vertical) Brush.verticalGradient(colors, start, start + band)
                else Brush.horizontalGradient(colors, start, start + band)
            drawRect(
                brush,
                topLeft = if (vertical) Offset(0f, start) else Offset(start, 0f),
                size = if (vertical) Size(size.width, band) else Size(band, size.height),
                blendMode = if (preserveBackdrop) BlendMode.DstOut else BlendMode.SrcOver,
            )
            return
        }

        // Include real pixels up to one kernel radius on the interior side of the band.
        val length = if (vertical) size.height else size.width
        val sourceStart = if (leading) start else (start - radius).coerceAtLeast(0f)
        val sourceEnd = if (leading) (start + band + radius).coerceAtMost(length) else start + band
        val sampledLength = sourceEnd - sourceStart
        val width = if (vertical) size.width else sampledLength
        val height = if (vertical) sampledLength else size.height
        val buffer = IntSize(
            (width * .5f).roundToInt().coerceAtLeast(1),
            (height * .5f).roundToInt().coerceAtLeast(1),
        )
        val sx = buffer.width / width
        val sy = buffer.height / height
        val x = if (vertical) 0f else sourceStart
        val y = if (vertical) sourceStart else 0f
        layer.clip = true
        layer.record(size = buffer) {
            if (!preserveBackdrop) drawRect(background)
            scale(sx, sy, pivot = Offset.Zero) { translate(left = -x, top = -y) { drawLayer(source) } }
        }
        layer.renderEffect = shader.effectFor(buffer, sx, sy, band, start - sourceStart, radius, background, softenBoundary)
        layer.alpha = amount
        layer.blendMode = if (preserveBackdrop) BlendMode.Plus else BlendMode.SrcOver
        if (preserveBackdrop) {
            drawRect(
                shader.edgeMask(start, band),
                alpha = amount,
                topLeft = if (vertical) Offset(0f, start) else Offset(start, 0f),
                size = if (vertical) Size(size.width, band) else Size(band, size.height),
                blendMode = BlendMode.DstOut,
            )
        }
        clipRect(
            left = if (vertical) 0f else start,
            top = if (vertical) start else 0f,
            right = if (vertical) size.width else start + band,
            bottom = if (vertical) start + band else size.height,
        ) {
            translate(left = x, top = y) { scale(1f / sx, 1f / sy, pivot = Offset.Zero) { drawLayer(layer) } }
        }
    }
}

@RequiresApi(33)
private class VariableGaussian(
    private val vertical: Boolean,
    private val leading: Boolean,
    private val preserveBackdrop: Boolean,
) {
    private val mask = if (preserveBackdrop) RuntimeShader("""
        uniform float start;
        uniform float band;
        half4 main(float2 p) {
            float position = ${if (vertical) "p.y" else "p.x"} - start;
            float distance = ${if (leading) "band - position" else "position"};
            return half4(0.0, 0.0, 0.0, smoothstep(0.0, 0.28, distance / max(1.0, band)));
        }
    """.trimIndent()) else null

    private val maskBrush = mask?.let(::ShaderBrush)

    fun edgeMask(start: Float, band: Float): ShaderBrush {
        checkNotNull(mask).setFloatUniform("start", start)
        mask.setFloatUniform("band", band)
        return checkNotNull(maskBrush)
    }

    private val shaders = createShaders()
    private var effect: RenderEffect? = null
    private var lastBuffer = IntSize.Zero
    private var lastSx = Float.NaN
    private var lastSy = Float.NaN
    private var lastBand = Float.NaN
    private var lastOrigin = Float.NaN
    private var lastBackground = Color.Unspecified

    fun effectFor(
        buffer: IntSize, sx: Float, sy: Float, band: Float, origin: Float,
        radius: Float, background: Color, softenBoundary: Boolean,
    ): RenderEffect? {
        if (lastBuffer == buffer && lastSx == sx && lastSy == sy && lastBand == band &&
            lastOrigin == origin && lastBackground == background) return effect
        val axisScale = if (vertical) sy else sx
        shaders.forEachIndexed { index, shader ->
            shader.setFloatUniform("band", band * axisScale)
            shader.setFloatUniform("bandOrigin", origin * axisScale)
            shader.setFloatUniform("boundaryFade", if (index == 1 && softenBoundary)
                minOf(radius * 1.5f, band * .45f) * axisScale else 0f)
            shader.setFloatUniform("background", background.red, background.green, background.blue, 1f)
            shader.setFloatUniform("radius", radius * if (index == 0) sx else sy)
            shader.setFloatUniform("atTop", if (leading) 1f else 0f)
            shader.setFloatUniform("bufW", buffer.width.toFloat())
            shader.setFloatUniform("bufH", buffer.height.toFloat())
        }
        val horizontal = android.graphics.RenderEffect.createRuntimeShaderEffect(shaders[0], "content")
        val verticalPass = android.graphics.RenderEffect.createRuntimeShaderEffect(shaders[1], "content")
        effect = android.graphics.RenderEffect.createChainEffect(verticalPass, horizontal).asComposeRenderEffect()
        lastBuffer = buffer
        lastSx = sx
        lastSy = sy
        lastBand = band
        lastOrigin = origin
        lastBackground = background
        return effect
    }

    private fun createShaders(): List<RuntimeShader> {
        val source = """
            uniform shader content;
            uniform float band;
            uniform float bandOrigin;
            uniform float boundaryFade;
            uniform half4 background;
            uniform float radius;
            uniform float atTop;
            uniform float bufW;
            uniform float bufH;
            half4 main(float2 p) {
                float ramp = max(1.0, band);
                float t = clamp(atTop > 0.5 ? (band - (POSITION - bandOrigin)) / ramp : (POSITION - bandOrigin) / ramp, 0.0, 1.0);
                float edgeAlpha = EDGE_ALPHA;
                if (edgeAlpha <= 0.001) return half4(0.0);
                float step = radius * t * t / 12.0;
                float2 minB = float2(0.5, 0.5);
                float2 maxB = float2(bufW - 0.5, bufH - 0.5);
                if (step < 0.015) {
                    half4 c = content.eval(clamp(p, minB, maxB));
                    return RESULT(c);
                }
                float2 d1 = AXIS * step;
                half4 colour = content.eval(clamp(p, minB, maxB)) * 0.089133;
                colour += (content.eval(clamp(p + d1, minB, maxB)) + content.eval(clamp(p - d1, minB, maxB))) * 0.086959;
                colour += (content.eval(clamp(p + d1 * 2.0, minB, maxB)) + content.eval(clamp(p - d1 * 2.0, minB, maxB))) * 0.080751;
                colour += (content.eval(clamp(p + d1 * 3.0, minB, maxB)) + content.eval(clamp(p - d1 * 3.0, minB, maxB))) * 0.071372;
                colour += (content.eval(clamp(p + d1 * 4.0, minB, maxB)) + content.eval(clamp(p - d1 * 4.0, minB, maxB))) * 0.060044;
                colour += (content.eval(clamp(p + d1 * 5.0, minB, maxB)) + content.eval(clamp(p - d1 * 5.0, minB, maxB))) * 0.048079;
                colour += (content.eval(clamp(p + d1 * 6.0, minB, maxB)) + content.eval(clamp(p - d1 * 6.0, minB, maxB))) * 0.036644;
                colour += (content.eval(clamp(p + d1 * 7.0, minB, maxB)) + content.eval(clamp(p - d1 * 7.0, minB, maxB))) * 0.026583;
                colour += (content.eval(clamp(p + d1 * 8.0, minB, maxB)) + content.eval(clamp(p - d1 * 8.0, minB, maxB))) * 0.018355;
                colour += (content.eval(clamp(p + d1 * 9.0, minB, maxB)) + content.eval(clamp(p - d1 * 9.0, minB, maxB))) * 0.012063;
                colour += (content.eval(clamp(p + d1 * 10.0, minB, maxB)) + content.eval(clamp(p - d1 * 10.0, minB, maxB))) * 0.007546;
                colour += (content.eval(clamp(p + d1 * 11.0, minB, maxB)) + content.eval(clamp(p - d1 * 11.0, minB, maxB))) * 0.004493;
                colour += (content.eval(clamp(p + d1 * 12.0, minB, maxB)) + content.eval(clamp(p - d1 * 12.0, minB, maxB))) * 0.002546;
                float distanceFromEdge = atTop > 0.5 ? POSITION - bandOrigin : band - (POSITION - bandOrigin);
                float boundaryMix = boundaryFade > 0.0 ? smoothstep(0.0, boundaryFade, distanceFromEdge) : 1.0;
                return RESULT(mix(BACKDROP, colour, boundaryMix));
            }
        """
        val orientedSource = source
            .replace("POSITION", if (vertical) "p.y" else "p.x")
            .replace("BACKDROP", if (preserveBackdrop) "half4(0.0)" else "background")
            .replace("RESULT(", "applyOpacity(edgeAlpha, ")
        val opacity = if (preserveBackdrop) "return c * alpha;" else "return half4(c.rgb * alpha, alpha);"
        val shaderSource = "half4 applyOpacity(float alpha, half4 c) { $opacity }\n$orientedSource"
        return listOf(
            RuntimeShader(shaderSource.replace("AXIS", "float2(1.0, 0.0)").replace("EDGE_ALPHA", "1.0")),
            RuntimeShader(shaderSource.replace("AXIS", "float2(0.0, 1.0)")
                .replace("EDGE_ALPHA", "smoothstep(0.0, 0.28, t)")),
        )
    }
}
