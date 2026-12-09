package com.nikcapko.powerchecker

import android.content.Context
import android.graphics.Canvas
import android.widget.FrameLayout
import androidx.camera.view.PreviewView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

@Composable
fun CameraPreview(active: Boolean, modifier: Modifier = Modifier) {
    var pv by remember { mutableStateOf<PreviewView?>(null) }
    val owner = LocalLifecycleOwner.current

    AndroidView(modifier = modifier, factory = { ctx ->
        // PreviewView (TextureView, FILL_CENTER) может рисовать текстуру за пределами
        // своих границ. Оборачиваем в контейнер, который жёстко обрезает отрисовку,
        // чтобы превью не заезжало под нижнюю панель.
        ClippedFrameLayout(ctx).apply {
            val preview = PreviewView(ctx).apply {
                scaleType = PreviewView.ScaleType.FILL_CENTER
                implementationMode =
                    PreviewView.ImplementationMode.COMPATIBLE // TextureView → оверлей сверху
            }
            addView(
                preview,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            )
            pv = preview
        }
    })

    DisposableEffect(pv, owner, active) {
        val view = pv
        if (view == null || !active) return@DisposableEffect onDispose { }

        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_START -> CameraHub.attach(view)
                Lifecycle.Event.ON_STOP -> CameraHub.detach()   // блокировка экрана
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(obs)
        if (owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) CameraHub.attach(view)

        onDispose {
            owner.lifecycle.removeObserver(obs)
            CameraHub.detach()
        }
    }
}

/** Контейнер, который не даёт дочернему PreviewView рисовать за свои границы. */
private class ClippedFrameLayout(context: Context) : FrameLayout(context) {
    init {
        clipChildren = true
        clipToPadding = true
    }

    override fun dispatchDraw(canvas: Canvas) {
        canvas.save()
        canvas.clipRect(0f, 0f, width.toFloat(), height.toFloat())
        super.dispatchDraw(canvas)
        canvas.restore()
    }
}
