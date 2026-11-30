package eu.kanade.tachiyomi.ui.reader.viewer.webtoon

import android.view.Choreographer
import androidx.recyclerview.widget.RecyclerView
import kotlin.math.abs
import kotlin.math.sign

/**
 * Scrolls [recycler] every frame while a trigger is held, faster the further it's pressed.
 */
class TriggerScroll(private val recycler: RecyclerView) : Choreographer.FrameCallback {

    /**
     * How far the trigger is pressed, from -1 (fully, scrolling back) to 1 (fully, scrolling forward).
     */
    var amount = 0f
        set(value) {
            field = if (abs(value) < DEAD_ZONE) 0f else value.coerceIn(-1f, 1f)
            if (field != 0f && !running) {
                running = true
                lastFrameNanos = 0L
                Choreographer.getInstance().postFrameCallback(this)
            }
        }

    private var running = false
    private var lastFrameNanos = 0L

    /** Pixels not scrolled yet because a frame's share was under one. */
    private var remainder = 0f

    private val maxSpeed = MAX_SPEED_DP * recycler.resources.displayMetrics.density

    override fun doFrame(frameTimeNanos: Long) {
        if (amount == 0f || !recycler.isAttachedToWindow) {
            running = false
            remainder = 0f
            return
        }
        if (lastFrameNanos != 0L) {
            val seconds = (frameTimeNanos - lastFrameNanos) / 1_000_000_000f
            // Squared, so a light press crawls for reading and a full press flies
            val speed = maxSpeed * amount * amount * sign(amount)
            val distance = speed * seconds.coerceAtMost(0.1f) + remainder
            val pixels = distance.toInt()
            remainder = distance - pixels
            if (pixels != 0) recycler.scrollBy(0, pixels)
        }
        lastFrameNanos = frameTimeNanos
        Choreographer.getInstance().postFrameCallback(this)
    }

    private companion object {
        const val DEAD_ZONE = 0.04f

        /** Speed at a full press, in dp a second. */
        const val MAX_SPEED_DP = 1600f
    }
}
