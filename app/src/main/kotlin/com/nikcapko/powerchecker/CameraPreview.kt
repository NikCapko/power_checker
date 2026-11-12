package com.nikcapko.powerchecker

import android.util.Log
import android.util.Size
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner

// CameraPreview.kt (замена целиком)
class CameraHolder {
    var previewView: PreviewView? = null
    var camera: Camera? = null
    private var provider: ProcessCameraProvider? = null
    private var preview: Preview? = null

    fun focusNormalized(nx: Float, ny: Float) {
        val pv = previewView ?: return
        val point = pv.meteringPointFactory.createPoint(nx * pv.width, ny * pv.height)
        camera?.cameraControl?.startFocusAndMetering(
            FocusMeteringAction
                .Builder(point, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE)
                .disableAutoCancel().build()
        )
    }

    fun release() {
        // точечный unbind: ImageAnalysis сервиса остаётся жить
        preview?.let { p -> provider?.unbind(p) }
        preview = null; camera = null; previewView = null
    }

    fun bind(p: ProcessCameraProvider, preview: Preview, camera: Camera) {
        provider = p; this.preview = preview; this.camera = camera
    }
}

@Composable
fun CameraPreview(holder: CameraHolder, modifier: Modifier = Modifier) {
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(Unit) { onDispose { holder.release() } }

    AndroidView(modifier = modifier, factory = { ctx ->
        val pv = PreviewView(ctx).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
        holder.previewView = pv
        val future = ProcessCameraProvider.getInstance(ctx)
        future.addListener({
            val p = future.get()
            val selector = ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
                .setResolutionStrategy(
                    ResolutionStrategy(
                        Size(1280, 720),
                        ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                    )
                ).build()
            val preview = Preview.Builder().setResolutionSelector(selector).build()
                .also { it.surfaceProvider = pv.surfaceProvider }
            try {
                // камера уже может быть открыта сервисом — CameraX домержит use case
                val cam = p.bindToLifecycle(
                    lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview
                )
                holder.bind(p, preview, cam)
            } catch (e: Exception) {
                Log.e("CameraPreview", "bind failed", e)
            }
        }, ContextCompat.getMainExecutor(ctx))
        pv
    })
}