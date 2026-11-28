package com.virtualstage.ui.theme

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MotionScheme
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
internal object AppMotion {
    private val scheme = MotionScheme.expressive()

    fun content(): ContentTransform =
        (fadeIn(scheme.defaultEffectsSpec()) +
            scaleIn(initialScale = 0.96f, animationSpec = scheme.defaultSpatialSpec())) togetherWith
            fadeOut(scheme.fastEffectsSpec())

    fun itemFade(): FiniteAnimationSpec<Float> = scheme.fastEffectsSpec()
    fun itemPlacement(): FiniteAnimationSpec<IntOffset> = scheme.defaultSpatialSpec()

    val size = scheme.defaultSpatialSpec<IntSize>()

    fun expand(): EnterTransition =
        expandVertically(size, expandFrom = Alignment.Top) + fadeIn(scheme.fastEffectsSpec())

    fun collapse(): ExitTransition =
        shrinkVertically(size, shrinkTowards = Alignment.Top) + fadeOut(scheme.fastEffectsSpec())
}
