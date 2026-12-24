package com.kameralive.translator

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.AttributeSet
import android.view.View
import kotlin.math.max

data class TranslatedBlock(
    val rect: Rect,
    val translatedText: String
)

class TranslationOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var blocks: List<TranslatedBlock> = emptyList()
    private var imageWidth: Int = 1
    private var imageHeight: Int = 1

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(242, 255, 253, 247) // Latar putih gading seperti kertas buku
        style = Paint.Style.FILL
    }

    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(90, 0, 0, 0)
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }

    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(20, 20, 20)
        textSize = 36f
    }

    fun updateBlocks(newBlocks: List<TranslatedBlock>, imgWidth: Int, imgHeight: Int) {
        blocks = newBlocks
        imageWidth = max(1, imgWidth)
        imageHeight = max(1, imgHeight)
        invalidate()
    }

    fun clear() {
        blocks = emptyList()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (blocks.isEmpty() || width == 0 || height == 0) return

        // Samakan pemetaan koordinat dengan PreviewView (scaleType = fillCenter)
        val scale = max(
            width.toFloat() / imageWidth.toFloat(),
            height.toFloat() / imageHeight.toFloat()
        )
        val offsetX = (width - imageWidth * scale) / 2f
        val offsetY = (height - imageHeight * scale) / 2f

        val pad = 8f

        for (block in blocks) {
            val left = block.rect.left * scale + offsetX - pad
            val top = block.rect.top * scale + offsetY - pad
            val right = block.rect.right * scale + offsetX + pad
            val bottom = block.rect.bottom * scale + offsetY + pad

            val boxRect = RectF(left, top, right, bottom)
            val boxWidth = (boxRect.width() - pad * 2).toInt().coerceAtLeast(24)
            val boxHeight = (boxRect.height() - pad * 2).coerceAtLeast(24f)

            // Gambar kotak penutup teks asli
            canvas.drawRoundRect(boxRect, 10f, 10f, bgPaint)
            canvas.drawRoundRect(boxRect, 10f, 10f, borderPaint)

            // Sesuaikan ukuran huruf otomatis agar muat di dalam kotak
            var currentSize = 44f
            var staticLayout = buildLayout(block.translatedText, boxWidth, currentSize)
            while (staticLayout.height > boxHeight && currentSize > 18f) {
                currentSize -= 2f
                staticLayout = buildLayout(block.translatedText, boxWidth, currentSize)
            }

            // Gambar teks terjemahan di dalam kotak
            canvas.save()
            canvas.clipRect(boxRect)
            canvas.translate(boxRect.left + pad, boxRect.top + pad)
            staticLayout.draw(canvas)
            canvas.restore()
        }
    }

    private fun buildLayout(text: String, widthPx: Int, sizePx: Float): StaticLayout {
        textPaint.textSize = sizePx
        return StaticLayout.Builder
            .obtain(text, 0, text.length, textPaint, widthPx)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setIncludePad(false)
            .build()
    }
}
