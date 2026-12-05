package com.itsaky.androidide.dialogs.ai

import android.content.Context
import android.view.View
import android.view.ViewTreeObserver
import android.view.inputmethod.InputMethodManager
import androidx.core.widget.NestedScrollView
import com.google.android.material.tabs.TabLayout

class FileEditorScrollController(
    private val context: Context,
    private val sectionTabs: TabLayout,
    private val setupScroll: NestedScrollView,
    private val logScroll: NestedScrollView,
    private val resultScroll: NestedScrollView,
    private val railTopButton: View,
    private val railEndButton: View,
    private val bottomBar: View,
    private val bottomBarHandle: View
) {
    companion object {
        const val SECTION_SETUP = 0
        const val SECTION_LOG = 1
        const val SECTION_RESULT = 2
    }

    private val setupSection = ScrollSection(setupScroll, followsTail = false)
    private val logSection = ScrollSection(logScroll, followsTail = true)
    private val resultSection = ScrollSection(resultScroll, followsTail = false)
    private var currentSection: ScrollSection = setupSection
    private var barShown = true

    val selectedTabPosition: Int
        get() = sectionTabs.selectedTabPosition

    init {
        sectionTabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab?) {
                tab?.let { applySection(it.position) }
            }
            override fun onTabUnselected(tab: TabLayout.Tab?) {}
            override fun onTabReselected(tab: TabLayout.Tab?) {
                currentSection.scrollToTop(animated = true)
            }
        })

        railTopButton.setOnClickListener { currentSection.scrollToTop(animated = true) }
        railEndButton.setOnClickListener { currentSection.scrollToEnd(animated = true) }
        bottomBarHandle.setOnClickListener { showBottomBar() }

        bottomBar.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            val height = bottom - top
            val oldHeight = oldBottom - oldTop
            if (height != oldHeight) {
                bottomBar.post { syncContentInsets(height) }
                if (height > oldHeight && oldHeight > 0) {
                    showBottomBar()
                } else if (!barShown) {
                    bottomBar.translationY = (height + dp(12)).toFloat()
                }
            }
        }
    }

    fun selectSection(index: Int) {
        sectionTabs.getTabAt(index)?.select()
    }

    fun scrollToViewInSetup(targetView: View) {
        setupScroll.post { setupScroll.smoothScrollTo(0, targetView.top) }
    }

    fun onLogTextUpdated() {
        if (logSection.followTail) logSection.scrollToEndAfterLayout()
        else afterNextLayout(logScroll) { refreshRail() }
    }

    fun onResultUpdated(hasConclusion: Boolean, autoSwitch: Boolean) {
        sectionTabs.getTabAt(SECTION_RESULT)?.text = if (hasConclusion) "Result •" else "Result"
        if (hasConclusion) {
            resultSection.scrollToTop(animated = false)
            if (autoSwitch) selectSection(SECTION_RESULT)
        }
    }

    fun hideKeyboard() {
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(sectionTabs.windowToken, 0)
    }

    private fun dp(value: Int): Int = (value * context.resources.displayMetrics.density).toInt()

    private fun afterNextLayout(view: View, block: () -> Unit) {
        val observer = view.viewTreeObserver
        if (!observer.isAlive) {
            view.post { block() }
            return
        }
        observer.addOnGlobalLayoutListener(object : ViewTreeObserver.OnGlobalLayoutListener {
            override fun onGlobalLayout() {
                val vto = view.viewTreeObserver
                if (vto.isAlive) vto.removeOnGlobalLayoutListener(this)
                block()
            }
        })
        view.requestLayout()
    }

    private fun syncContentInsets(barHeight: Int) {
        val bottomPadding = barHeight + dp(12)
        for (section in listOf(setupSection, logSection, resultSection)) {
            val v = section.scroll
            if (v.paddingBottom != bottomPadding) {
                v.setPadding(v.paddingLeft, v.paddingTop, v.paddingRight, bottomPadding)
            }
        }
        if (logSection.followTail) logSection.scrollToEndAfterLayout()
        afterNextLayout(logScroll) { refreshRail() }
    }

    private fun applySection(index: Int) {
        setupScroll.visibility = if (index == SECTION_SETUP) View.VISIBLE else View.GONE
        logScroll.visibility = if (index == SECTION_LOG) View.VISIBLE else View.GONE
        resultScroll.visibility = if (index == SECTION_RESULT) View.VISIBLE else View.GONE
        currentSection = when (index) {
            SECTION_LOG -> logSection
            SECTION_RESULT -> resultSection
            else -> setupSection
        }
        if (index != SECTION_SETUP) hideKeyboard()
        showBottomBar()
        if (currentSection.followsTail && currentSection.followTail) {
            currentSection.scrollToEndAfterLayout()
        }
        afterNextLayout(currentSection.scroll) { refreshRail() }
    }

    private fun showBottomBar() {
        if (barShown) return
        barShown = true
        bottomBarHandle.visibility = View.GONE
        bottomBar.animate().cancel()
        bottomBar.animate().translationY(0f).setDuration(160).start()
    }

    private fun hideBottomBar() {
        if (!barShown) return
        barShown = false
        bottomBarHandle.visibility = View.VISIBLE
        bottomBar.animate().cancel()
        bottomBar.animate().translationY((bottomBar.height + dp(12)).toFloat()).setDuration(160).start()
    }

    private fun refreshRail() {
        val y = currentSection.scroll.scrollY
        val remaining = currentSection.maxScroll() - y
        railTopButton.visibility = if (y > dp(64)) View.VISIBLE else View.GONE
        railEndButton.visibility = if (remaining > dp(64)) View.VISIBLE else View.GONE
    }

    private inner class ScrollSection(
        val scroll: NestedScrollView,
        val followsTail: Boolean
    ) {
        var followTail: Boolean = followsTail
            private set
        private var programmatic = false
        private var accumulatedDy = 0

        init {
            scroll.setOnScrollChangeListener(
                NestedScrollView.OnScrollChangeListener { _, _, scrollY, _, oldScrollY ->
                    if (!scroll.isShown) return@OnScrollChangeListener
                    if (!programmatic) {
                        if (followsTail) followTail = isAtEnd()
                        reactToUserScroll(scrollY, scrollY - oldScrollY)
                    }
                    if (currentSection === this) refreshRail()
                }
            )
        }

        fun maxScroll(): Int {
            val child = scroll.getChildAt(0) ?: return 0
            val viewport = scroll.height - scroll.paddingTop - scroll.paddingBottom
            return maxOf(0, child.height - viewport)
        }

        fun isAtEnd(): Boolean = scroll.scrollY >= maxScroll() - dp(32)

        fun scrollToTop(animated: Boolean) {
            if (animated) scroll.smoothScrollTo(0, 0) else jumpTo(0)
        }

        fun scrollToEnd(animated: Boolean) {
            val target = maxScroll()
            if (animated) scroll.smoothScrollTo(0, target) else jumpTo(target)
        }

        fun scrollToEndAfterLayout() {
            afterNextLayout(scroll) {
                if (followTail) scrollToEnd(animated = false)
                if (currentSection === this) refreshRail()
            }
        }

        private fun jumpTo(y: Int) {
            programmatic = true
            scroll.scrollTo(0, y)
            programmatic = false
        }

        private fun reactToUserScroll(scrollY: Int, dy: Int) {
            if (dy == 0) return
            if (scrollY <= 0 || isAtEnd()) {
                accumulatedDy = 0
                showBottomBar()
                return
            }
            if ((dy > 0) != (accumulatedDy > 0)) accumulatedDy = 0
            accumulatedDy += dy
            if (accumulatedDy > dp(24)) hideBottomBar()
            else if (accumulatedDy < -dp(12)) showBottomBar()
        }
    }
}