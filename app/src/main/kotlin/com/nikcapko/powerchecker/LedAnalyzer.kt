package com.nikcapko.powerchecker

import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Зона интереса в нормализованных координатах ВЬЮ (0..1), r — от min(w,h). */
data class Roi(val cx: Float, val cy: Float, val r: Float)

data class Settings(
    val roi: Roi? = null,
    val viewWidth: Int = 0,
    val viewHeight: Int = 0,
    val threshold: Float = 0.12f,   // score >= threshold -> ВКЛ
    val hysteresis: Float = 0.35f,  // score <= threshold*(1-h) -> ВЫКЛ
    val confirmFrames: Int = 3,     // сколько кадров подряд подтверждать смену
    val rednessMin: Float = 0.18f,  // насколько R должен превышать max(G,B)
    val minLuma: Float = 55f,       // минимальная яркость «горящего» пикселя
    val sound: Boolean = true,
    val vibrate: Boolean = true,
    val monitoring: Boolean = true,
    val calibOff: Float? = null,
    val calibOn: Float? = null,
    val keepScreenOn: Boolean = false,
    val onDurationMs: Int = 5000,
)

data class Frame(val score: Float, val meanLuma: Float, val samples: Int, val roiValid: Boolean)

class LedAnalyzer(
    private val settings: () -> Settings,
    private val minIntervalMs: () -> Long = { 0L },
    private val onFrame: (Frame) -> Unit
) : ImageAnalysis.Analyzer {

    private var lastTs = 0L

    override fun analyze(image: ImageProxy) {
        try {
            Diagnostics.frame()                       // отметка ДО всех return
            val now = android.os.SystemClock.elapsedRealtime()
            if (now - lastTs < minIntervalMs()) {
                Diagnostics.skip()
                return
            }
            lastTs = now
            val s = settings()
            val roi = s.roi
            val plane = image.planes.firstOrNull()
            if (roi == null || plane == null || plane.pixelStride != 4 ||
                s.viewWidth == 0 || s.viewHeight == 0
            ) {
                onFrame(Frame(0f, 0f, 0, false))
                return
            }

            val buf = plane.buffer
            val rowStride = plane.rowStride
            val ps = plane.pixelStride
            val bw = image.width
            val bh = image.height
            val rot = image.imageInfo.rotationDegrees
            val swap = rot == 90 || rot == 270
            val uw = if (swap) bh else bw   // размеры «прямого» (upright) кадра
            val uh = if (swap) bw else bh

            // PreviewView.FILL_CENTER: кадр масштабируется с обрезкой -> учитываем это
            val scale = max(s.viewWidth / uw.toFloat(), s.viewHeight / uh.toFloat())
            val offX = (s.viewWidth - uw * scale) / 2f
            val offY = (s.viewHeight - uh * scale) / 2f

            val cx = (roi.cx * s.viewWidth - offX) / scale
            val cy = (roi.cy * s.viewHeight - offY) / scale
            val rad = roi.r * min(s.viewWidth, s.viewHeight) / scale
            if (rad < 2f) {
                onFrame(Frame(0f, 0f, 0, false))
                return
            }

            val x0 = max(0, (cx - rad).roundToInt())
            val x1 = min(uw - 1, (cx + rad).roundToInt())
            val y0 = max(0, (cy - rad).roundToInt())
            val y1 = min(uh - 1, (cy + rad).roundToInt())
            if (x1 < x0 || y1 < y0) {
                onFrame(Frame(0f, 0f, 0, false))
                return
            }

            val step = max(1, (x1 - x0) / 40)  // не более ~1600 сэмплов на кадр
            val r2 = rad * rad
            var total = 0
            var red = 0
            var hot = 0
            var lumaSum = 0f

            var yu = y0
            while (yu <= y1) {
                var xu = x0
                while (xu <= x1) {
                    val dx = xu - cx
                    val dy = yu - cy
                    if (dx * dx + dy * dy <= r2) {
                        // upright -> координаты буфера (обратный поворот)
                        val bx: Int
                        val by: Int
                        when (rot) {
                            90 -> {
                                bx = yu
                                by = uw - 1 - xu
                            }

                            180 -> {
                                bx = bw - 1 - xu
                                by = bh - 1 - yu
                            }

                            270 -> {
                                bx = uh - 1 - yu
                                by = xu
                            }

                            else -> {
                                bx = xu
                                by = yu
                            }
                        }
                        val i = by * rowStride + bx * ps
                        val r = buf.get(i).toInt() and 0xFF
                        val g = buf.get(i + 1).toInt() and 0xFF
                        val b = buf.get(i + 2).toInt() and 0xFF

                        val luma = 0.299f * r + 0.587f * g + 0.114f * b
                        val redness = (r - max(g, b)) / 255f
                        lumaSum += luma
                        total++
                        when {
                            redness >= s.rednessMin && luma >= s.minLuma -> red++
                            // пересвеченное ядро светодиода (белое, но R доминирует)
                            luma >= 235f && r >= g && r >= b -> hot++
                        }
                    }
                    xu += step
                }
                yu += step
            }
            if (total == 0) {
                onFrame(Frame(0f, 0f, 0, false))
                return
            }
            val score = (red + 0.5f * hot) / total
            onFrame(Frame(score, lumaSum / total, total, true))
        } catch (t: Throwable) {
            // без этого одно исключение = конец доставки кадров
            Diagnostics.error("LedAnalyzer", t)
        } finally {
            image.close()   // обязательно, иначе поток встанет
        }
    }
}
