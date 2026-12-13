package com.itsaky.androidide.dialogs.ai

import android.annotation.SuppressLint
import android.content.Context
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.ScrollView
import android.widget.TextView
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import kotlin.math.abs

object ScrollablePlaceholderHelper {

    @SuppressLint("ClickableViewAccessibility")
    fun attach(
        inputLayout: TextInputLayout,
        editText: TextInputEditText,
        placeholderText: String
    ) {
        // Clear Material's non-scrolling placeholder so only our bounded scrollable one renders
        inputLayout.placeholderText = null
        inputLayout.isExpandedHintEnabled = false

        val parentFrame = editText.parent as? FrameLayout ?: return
        val context = editText.context

        val baseSp = editText.textSize / context.resources.displayMetrics.scaledDensity
        val smallerSp = (baseSp - 2f).coerceIn(11f, 13f)

        val placeholderTv = TextView(context).apply {
            text = placeholderText
            setTextSize(TypedValue.COMPLEX_UNIT_SP, smallerSp)
            setTextColor(editText.currentHintTextColor)
            setLineSpacing(0f, 1.15f)
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val scrollView = ScrollView(context).apply {
            isVerticalScrollBarEnabled = true
            isScrollbarFadingEnabled = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            clipToPadding = true
            // Start at height 0 so editText's minLines/maxLines alone control the box height
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, 0)
            addView(placeholderTv)
        }

        parentFrame.addView(scrollView)

        fun syncBounds() {
            val w = editText.width
            val h = editText.height
            if (w <= 0 || h <= 0) return

            val lp = scrollView.layoutParams as FrameLayout.LayoutParams
            if (lp.width != w || lp.height != h || lp.leftMargin != editText.left || lp.topMargin != editText.top) {
                lp.width = w
                lp.height = h
                lp.leftMargin = editText.left
                lp.topMargin = editText.top
                scrollView.layoutParams = lp
            }

            if (scrollView.paddingLeft != editText.paddingLeft ||
                scrollView.paddingTop != editText.paddingTop ||
                scrollView.paddingRight != editText.paddingRight ||
                scrollView.paddingBottom != editText.paddingBottom
            ) {
                scrollView.setPadding(
                    editText.paddingLeft,
                    editText.paddingTop,
                    editText.paddingRight,
                    editText.paddingBottom
                )
            }
        }

        editText.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            scrollView.post { syncBounds() }
        }
        scrollView.post { syncBounds() }

        val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        var downX = 0f
        var downY = 0f
        var dragged = false

        scrollView.setOnTouchListener { v, event ->
            val canScroll = v.canScrollVertically(1) || v.canScrollVertically(-1)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.x
                    downY = event.y
                    dragged = false
                    if (canScroll) v.parent.requestDisallowInterceptTouchEvent(true)
                }
                MotionEvent.ACTION_MOVE -> {
                    if (abs(event.x - downX) > touchSlop || abs(event.y - downY) > touchSlop) {
                        dragged = true
                    }
                    if (canScroll) v.parent.requestDisallowInterceptTouchEvent(true)
                }
                MotionEvent.ACTION_UP -> {
                    v.parent.requestDisallowInterceptTouchEvent(false)
                    if (!dragged && editText.isEnabled) {
                        editText.requestFocus()
                        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                        imm?.showSoftInput(editText, InputMethodManager.SHOW_IMPLICIT)
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    v.parent.requestDisallowInterceptTouchEvent(false)
                }
            }
            false
        }

        fun updateVisibility(text: CharSequence?) {
            val isEmpty = text.isNullOrEmpty()
            scrollView.visibility = if (isEmpty) View.VISIBLE else View.GONE
            if (isEmpty) {
                scrollView.scrollTo(0, 0)
            }
        }

        editText.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                updateVisibility(s)
            }
        })
        updateVisibility(editText.text)
    }
}