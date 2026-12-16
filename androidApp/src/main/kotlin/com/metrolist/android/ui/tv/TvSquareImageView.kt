package com.metrolist.android.ui.tv

import android.content.Context
import android.util.AttributeSet
import androidx.appcompat.widget.AppCompatImageView

/** An [AppCompatImageView] as wide as it is tall, so artwork fills the height its parent gives it. */
class TvSquareImageView
    @JvmOverloads
    constructor(
        context: Context,
        attrs: AttributeSet? = null,
    ) : AppCompatImageView(context, attrs) {
        override fun onMeasure(
            widthMeasureSpec: Int,
            heightMeasureSpec: Int,
        ) {
            super.onMeasure(heightMeasureSpec, heightMeasureSpec)
            setMeasuredDimension(measuredHeight, measuredHeight)
        }
    }
