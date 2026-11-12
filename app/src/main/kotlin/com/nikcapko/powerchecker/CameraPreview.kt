package com.nikcapko.powerchecker

import android.util.Log
import android.util.Size
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class CameraHolder {
    var previewView: PreviewView? = null
    var camera: Camera? = null
    private var provider: ProcessCameraProvider? = null
    val executor: ExecutorService = Executors.newSingleThreadExecutor()

    fun bind(p: ProcessCameraProvider) {
        provider = p
    }

    /** Фокус + замер экспозиции по зоне индикатора, без автосброса. */
    fun focusNormalized(nx: Float, ny: Float) {
        val pv = previewView ?: return
        val point = pv.meteringPointFactory.createPoint(nx * pv.width, ny * pv.height)
        val action = FocusMeteringAction
            .Builder(point, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE)
            .disableAutoCancel()
            .build()
        camera?.cameraControl?.startFocusAndMetering(action)
    }

    fun release() {
        provider?.unbindAll()
        executor.shutdown()
        camera = null; previewView = null
    }
}

@Composable
fun CameraPreview(
    analyzer: ImageAnalysis.Analyzer,
    holder: CameraHolder,
    modifier: Modifier = Modifier
) {
    val lifecycleOwner = LocalLifecycleOwner.current

    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose { holder.release() }
    }

    AndroidView(modifier = modifier, factory = { ctx ->
        val pv = PreviewView(ctx).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            // COMPATIBLE = TextureView -> поверх можно рисовать Compose-оверлей
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
        holder.previewView = pv

        val future = ProcessCameraProvider.getInstance(ctx)
        future.addListener({
            val provider = future.get()
            holder.bind(provider)

            val selector = ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
                .setResolutionStrategy(
                    ResolutionStrategy(
                        Size(1280, 720),
                        ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                    )
                )
                .build()

            val preview = Preview.Builder()
                .setResolutionSelector(selector)
                .build()
                .also { it.surfaceProvider = pv.surfaceProvider }

            val analysis = ImageAnalysis.Builder()
                .setResolutionSelector(selector)   // тот же aspect ratio, что у превью!
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
                .also { it.setAnalyzer(holder.executor, analyzer) }

            try {
                provider.unbindAll()
                holder.camera = provider.bindToLifecycle(
                    lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis
                )
            } catch (e: Exception) {
                Log.e("CameraPreview", "bind failed", e)
            }
        }, ContextCompat.getMainExecutor(ctx))
        pv
    })
}