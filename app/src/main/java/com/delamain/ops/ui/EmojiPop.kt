package com.delamain.ops.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.airbnb.lottie.compose.LottieAnimation
import com.airbnb.lottie.compose.LottieCompositionSpec
import com.airbnb.lottie.compose.animateLottieCompositionAsState
import com.airbnb.lottie.compose.rememberLottieComposition
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Del's little animated reactions (Google Noto Emoji Animation, CC BY 4.0). */
enum class Pop(val code: String, val fallback: String) {
    IDEA("1f4a1", "💡"),        // figured something out
    SWEAT("1f605", "😅"),       // a tap was ignored
    SPARKLES("2728", "✨"),     // task done
    HEARTS("1f970", "🥰"),      // thanks / love
    MIND_BLOWN("1f92f", "🤯"),  // surprise
    SLEEPY("1f634", "😴"),      // idle
    PARTY("1f389", "🎉"),       // another AI finished
    THINKING("1f914", "🤔"),    // working it out
    SAD("1f622", "😢"),         // something failed
    HAPPY("1f604", "😄"),
    EYES("1f440", "👀"),        // listening / you interrupted
    ROCKET("1f680", "🚀"),      // sent to another AI
    THUMBS_UP("1f44d", "👍"),
    GRIMACE("1f62c", "😬"),     // delete guard / held
    BELL("1f514", "🔔")         // heads-up
}

data class PopEvent(val pop: Pop, val at: Long = System.currentTimeMillis())

object Pops {
    private val _current = MutableStateFlow<PopEvent?>(null)
    val current: StateFlow<PopEvent?> = _current
    fun show(pop: Pop) { _current.value = PopEvent(pop) }
}

/** Shows the latest pop for a couple of seconds with a springy entrance, then fades out. */
@Composable
fun EmojiPopView(modifier: Modifier = Modifier, size: Dp = 40.dp) {
    val event by Pops.current.collectAsState()
    val ev = event ?: return
    val scale = remember(ev) { Animatable(0f) }
    LaunchedEffect(ev) {
        scale.animateTo(1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow))
        delay(1900)
        scale.animateTo(0f, tween(260))
    }
    if (System.currentTimeMillis() - ev.at > 4_000 && scale.value == 0f) return
    Box(modifier.size(size).graphicsLayer { scaleX = scale.value; scaleY = scale.value; alpha = scale.value.coerceIn(0f, 1f) },
        contentAlignment = Alignment.Center) {
        val result = rememberLottieComposition(LottieCompositionSpec.Asset("emoji/${ev.pop.code}.json"))
        val comp = result.value
        if (comp != null) {
            val progress by animateLottieCompositionAsState(comp, iterations = 2)
            LottieAnimation(comp, { progress }, Modifier.size(size))
        } else if (result.isFailure || result.isComplete) {
            Text(ev.pop.fallback, fontSize = (size.value * 0.7f).sp)
        }
    }
}
