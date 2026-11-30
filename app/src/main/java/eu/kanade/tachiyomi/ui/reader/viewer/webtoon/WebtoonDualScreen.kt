package eu.kanade.tachiyomi.ui.reader.viewer.webtoon

import android.app.Activity
import android.app.Presentation
import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.util.DisplayMetrics
import android.view.Display
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewTreeObserver
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.WebtoonLayoutManager
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import kotlin.math.min

/**
 * Continues the long strip of a [WebtoonViewer] on a second display, so the strip reads from the first screen into
 * the second as one. The second recycler only mirrors the first one's position; touches on it scroll the first.
 */
class WebtoonDualScreen(
    private val viewer: WebtoonViewer,
    display: Display,
    extraLayoutSpace: Int,
) : Presentation(viewer.activity, display) {

    private val primary = viewer.recycler
    private val secondary = WebtoonRecyclerView(context)
    private val secondaryLayoutManager = WebtoonLayoutManager(context, extraLayoutSpace)
    private val adapter = viewer.createMirrorAdapter()

    /** Width both screens draw the strip at, so a page is as wide on one screen as on the other. */
    val contentWidth: Int

    init {
        val primaryMetrics = DisplayMetrics().also { viewer.activity.windowManager.defaultDisplay.getRealMetrics(it) }
        val secondaryMetrics = DisplayMetrics().also { display.getRealMetrics(it) }
        contentWidth = min(primaryMetrics.widthPixels, secondaryMetrics.widthPixels)
    }

    /**
     * Once the bottom screen has been touched it holds the controller focus, so pass the triggers on to the reader.
     */
    override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean {
        return viewer.activity.dispatchGenericMotionEvent(ev)
    }

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        return when (event.keyCode) {
            android.view.KeyEvent.KEYCODE_BUTTON_R2, android.view.KeyEvent.KEYCODE_BUTTON_L2 ->
                viewer.activity.dispatchKeyEvent(event)
            else -> super.dispatchKeyEvent(event)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        secondary.sidePaddingPercent = viewer.simpleLongStrip.page.sidePadding
        secondary.setItemViewCacheSize(4)
        secondary.itemAnimator = null
        secondary.isFocusable = false
        secondary.layoutManager = secondaryLayoutManager
        secondary.adapter = adapter

        val touchOverlay = View(context)
        val detector = GestureDetector(
            context,
            object : GestureDetector.SimpleOnGestureListener() {
                override fun onDown(e: MotionEvent): Boolean {
                    primary.stopScroll()
                    return true
                }

                override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
                    primary.scrollBy(0, distanceY.toInt())
                    return true
                }

                override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
                    return primary.fling(0, -velocityY.toInt())
                }
            },
        )
        touchOverlay.setOnTouchListener { _, event -> detector.onTouchEvent(event) }

        // Page views use Compose, which looks these up from the window they're in
        val root = FrameLayout(context).apply {
            setViewTreeLifecycleOwner(viewer.activity)
            setViewTreeViewModelStoreOwner(viewer.activity)
            setViewTreeSavedStateRegistryOwner(viewer.activity)
        }
        root.addView(secondary, FrameLayout.LayoutParams(contentWidth, MATCH_PARENT, Gravity.CENTER_HORIZONTAL))
        root.addView(touchOverlay, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        setContentView(root)

        primary.viewTreeObserver.addOnGlobalLayoutListener(layoutListener)
        secondary.viewTreeObserver.addOnGlobalLayoutListener(layoutListener)
        // Same layout pass as the first screen has finished by now: place the second one beside it
        primary.post { sync() }
    }

    /**
     * Shows on the second screen what comes right after the last pixel row of the first one.
     */
    fun sync() {
        if (!isShowing || adapter.itemCount == 0 || primary.width == 0) return
        // Pages fit the strip's width, so when the first screen draws it wider, everything on it is taller by as much
        val scale = (secondary.width.takeIf { it > 0 } ?: contentWidth).toFloat() / primary.width
        val bottom = primary.height
        for (i in 0 until primary.childCount) {
            val child = primary.getChildAt(i)
            if (child.bottom <= bottom) continue
            val position = primary.getChildAdapterPosition(child)
            if (position == RecyclerView.NO_POSITION) continue
            place(position, ((child.top - bottom) * scale).toInt())
            return
        }
        // The strip ends within the first screen
        val last = (primary.layoutManager as LinearLayoutManager).findLastVisibleItemPosition()
        if (last in 0 until adapter.itemCount - 1) {
            place(last + 1, 0)
        }
    }

    /**
     * Puts the top of the item at [position] at [offset] on the second screen. Placed again whenever that item's
     * height changes, like when its image loads in place of a shorter placeholder, but not otherwise, so a layout
     * this causes doesn't cause another one.
     */
    private fun place(position: Int, offset: Int) {
        val height = secondaryLayoutManager.findViewByPosition(position)?.height ?: -1
        val key = Triple(position, offset, height)
        if (key == lastPlaced) return
        lastPlaced = key
        secondaryLayoutManager.scrollToPositionWithOffset(position, offset)
    }

    private var lastPlaced: Triple<Int, Int, Int>? = null

    /** Lines the second screen up again after either screen lays out, as pages load and change height. */
    private val layoutListener = ViewTreeObserver.OnGlobalLayoutListener { sync() }

    override fun onStop() {
        primary.viewTreeObserver.removeOnGlobalLayoutListener(layoutListener)
        secondary.viewTreeObserver.removeOnGlobalLayoutListener(layoutListener)
        super.onStop()
    }

    companion object {

        /**
         * The display to continue on: the first one, other than the one [activity] is shown on, that can take a
         * [Presentation]. The activity's display is used rather than a view's, which has none until it's attached.
         */
        fun findDisplay(activity: Activity): Display? {
            val displayManager = activity.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
            @Suppress("DEPRECATION")
            val current = activity.windowManager.defaultDisplay
            return displayManager.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
                .firstOrNull { it.displayId != current.displayId }
        }
    }
}
