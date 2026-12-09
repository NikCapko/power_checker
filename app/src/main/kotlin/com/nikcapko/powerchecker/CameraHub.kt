package com.nikcapko.powerchecker

import androidx.camera.core.Camera
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.Preview
import androidx.camera.view.PreviewView

/** Все вызовы — из main-потока. */
object CameraHub {
    private var preview: Preview? = null
    private var camera: Camera? = null
    private var previewView: PreviewView? = null

    fun onBound(preview: Preview, camera: Camera) {
        this.preview = preview
        this.camera = camera
        // если Activity уже ждёт с surface — сразу подключаем
        previewView?.let { preview.surfaceProvider = it.surfaceProvider }
    }

    fun onUnbound() {
        preview = null
        camera = null
    }

    /** Activity видна: отдаём surface. Use case остаётся привязанным! */
    fun attach(pv: PreviewView) {
        previewView = pv
        preview?.surfaceProvider = pv.surfaceProvider
    }

    /** Экран погас / Activity ушла: снимаем surface, анализ продолжается. */
    fun detach() {
        previewView = null
        preview?.surfaceProvider = null
    }

    fun focusNormalized(nx: Float, ny: Float) {
        val pv = previewView ?: return
        val point = pv.meteringPointFactory.createPoint(nx * pv.width, ny * pv.height)
        camera?.cameraControl?.startFocusAndMetering(
            FocusMeteringAction
                .Builder(point, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE)
                .disableAutoCancel().build()
        )
    }
}
