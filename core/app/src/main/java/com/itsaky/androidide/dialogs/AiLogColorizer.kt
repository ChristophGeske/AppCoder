package com.itsaky.androidide.dialogs

import android.graphics.Color
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.style.ForegroundColorSpan

object AiLogColorizer {
    fun format(rawLog: String): SpannableStringBuilder {
        val ssb = SpannableStringBuilder(rawLog)
        val lines = rawLog.split('\n')
        var offset = 0
        var activeBlockColor: Int? = null

        for (line in lines) {
            val lineLen = line.length
            val trimmed = line.trim()

            when {
                trimmed.startsWith("=== [SYSTEM PROMPT]") -> activeBlockColor = Color.parseColor("#B388FF")
                trimmed.startsWith("=== [USER PROMPT / CONTENT SENT]") -> activeBlockColor = Color.parseColor("#4FC3F7")
                trimmed.startsWith("=== [CONTENT RECEIVED / LLM RESULT]") -> activeBlockColor = Color.parseColor("#81C784")
                trimmed.startsWith("=== [CODE PATCH / FILE WRITE]") -> activeBlockColor = Color.parseColor("#FFD54F")
                trimmed.startsWith("=== [END ") -> {
                    if (activeBlockColor != null && lineLen > 0) {
                        ssb.setSpan(ForegroundColorSpan(activeBlockColor), offset, offset + lineLen, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                    activeBlockColor = null
                }
                trimmed.startsWith("❌") || trimmed.startsWith("⚠️") -> {
                    ssb.setSpan(ForegroundColorSpan(Color.parseColor("#FF8A80")), offset, offset + lineLen, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                trimmed.startsWith("✅") || trimmed.startsWith("🤖") || trimmed.startsWith("🔧") -> {
                    ssb.setSpan(ForegroundColorSpan(Color.parseColor("#69F0AE")), offset, offset + lineLen, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                activeBlockColor != null && lineLen > 0 -> {
                    ssb.setSpan(ForegroundColorSpan(activeBlockColor), offset, offset + lineLen, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
            offset += lineLen + 1
        }
        return ssb
    }
}