/*
 * Vendored from Kyant0/backdrop v2.0.0 (io.github.kyant0:backdrop)
 * https://github.com/Kyant0/backdrop — Copyright 2025 Kyant0, Apache License 2.0
 */
package com.saurav.pixelmusic.ui.liquidglass.backdrop.effects

import androidx.compose.ui.graphics.RenderEffect
import com.saurav.pixelmusic.ui.liquidglass.backdrop.BackdropEffectScope
import com.saurav.pixelmusic.ui.liquidglass.backdrop.RuntimeShader
import com.saurav.pixelmusic.ui.liquidglass.backdrop.internal.RuntimeShaderEffect
import com.saurav.pixelmusic.ui.liquidglass.backdrop.internal.chain
import com.saurav.pixelmusic.ui.liquidglass.backdrop.isRenderEffectSupported
import com.saurav.pixelmusic.ui.liquidglass.backdrop.isRuntimeShaderSupported
import org.intellij.lang.annotations.Language
import kotlin.contracts.ExperimentalContracts

fun BackdropEffectScope.effect(effect: RenderEffect) {
    if (!isRenderEffectSupported()) return

    renderEffect = renderEffect.chain(effect)
}

@OptIn(ExperimentalContracts::class)
fun BackdropEffectScope.runtimeShaderEffect(
    key: String,
    @Language("AGSL") shaderString: String,
    uniformShaderName: String,
    block: RuntimeShader.() -> Unit
) {
    if (!isRuntimeShaderSupported()) return

    val effect =
        RuntimeShaderEffect(
            runtimeShader = obtainRuntimeShader(key, shaderString).apply(block),
            uniformShaderName = uniformShaderName
        )
    renderEffect = renderEffect.chain(effect)
}
