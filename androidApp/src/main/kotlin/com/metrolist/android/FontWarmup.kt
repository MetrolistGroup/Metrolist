/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.android

import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import android.text.TextPaint

// Android loads a fallback font the first time text needs it. On Home that happens mid-scroll
// for Korean, Hebrew, CJK or symbol titles and blocks a frame for up to 13 ms, so load them early
// on a background thread.
internal object FontWarmup {
    private const val SAMPLE =
        "가나다 日本語かな 中文繁體 עברית العربية ไทย हिन्दी বাংলা தமிழ் Ελληνικά Кириллица ★♪✓←→ 😀🎵"

    fun start() {
        Thread(
            {
                runCatching {
                    val paint = TextPaint(Paint.ANTI_ALIAS_FLAG)
                    val weights = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) intArrayOf(400, 500) else intArrayOf(400)
                    for (weight in weights) {
                        paint.typeface =
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                                Typeface.create(Typeface.DEFAULT, weight, false)
                            } else {
                                Typeface.DEFAULT
                            }
                        paint.measureText(SAMPLE)
                    }
                }
            },
            "font-warmup",
        ).apply {
            priority = Thread.MIN_PRIORITY
            isDaemon = true
        }.start()
    }
}
