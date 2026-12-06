@file:Suppress("DEPRECATION")

package com.adriano.lumemusic.ui.screens

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.hardware.Camera
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Surface
import android.view.TextureView
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

private fun Context.findActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

/**
 * Leitor de QR Code nativo com `TextureView` (funciona perfeitamente dentro de AlertDialog / RoundedCornerShape
 * em Samsung One UI, Xiaomi, Motorola e Pixel — elimina 100% a tela preta causada por SurfaceView em diálogos!).
 */
@Composable
fun QrCameraScannerView(
    modifier: Modifier = Modifier,
    onError: ((String) -> Unit)? = null,
    onCode: (String) -> Unit,
) {
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            val tv = TextureView(ctx)
            val main = Handler(Looper.getMainLooper())
            val executor = Executors.newSingleThreadExecutor()
            val busy = AtomicBoolean(false)
            val closed = AtomicBoolean(false)
            val reader = MultiFormatReader().apply {
                setHints(
                    mapOf(
                        DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
                        DecodeHintType.TRY_HARDER to java.lang.Boolean.TRUE,
                    ),
                )
            }
            var camera: Camera? = null
            var previewW = 0
            var previewH = 0
            var displayDeg = 90
            var lastDecodeMs = 0L

            fun stopCamera() {
                runCatching {
                    camera?.setPreviewCallback(null)
                    camera?.stopPreview()
                    camera?.release()
                }
                camera = null
            }

            fun applyCenterCrop(viewW: Int, viewH: Int) {
                if (viewW <= 0 || viewH <= 0 || previewW <= 0 || previewH <= 0) return
                val rotated = displayDeg == 90 || displayDeg == 270
                val bufW = (if (rotated) previewH else previewW).toFloat()
                val bufH = (if (rotated) previewW else previewH).toFloat()
                val viewRatio = viewW.toFloat() / viewH.toFloat()
                val bufRatio = bufW / bufH
                var scaleX = 1f
                var scaleY = 1f
                if (bufRatio > viewRatio) {
                    scaleX = bufRatio / viewRatio
                } else {
                    scaleY = viewRatio / bufRatio
                }
                val m = Matrix()
                m.setScale(scaleX, scaleY, viewW / 2f, viewH / 2f)
                tv.setTransform(m)
            }

            fun openCamera(surface: SurfaceTexture, viewW: Int, viewH: Int) {
                if (closed.get()) return
                if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                    main.post { onError?.invoke("Permissão de câmera necessária.") }
                    return
                }
                try {
                    stopCamera()
                    var camId = 0
                    val info = Camera.CameraInfo()
                    val count = Camera.getNumberOfCameras()
                    for (i in 0 until count) {
                        Camera.getCameraInfo(i, info)
                        if (info.facing == Camera.CameraInfo.CAMERA_FACING_BACK) {
                            camId = i
                            break
                        }
                    }
                    val cam = Camera.open(camId) ?: Camera.open()
                        ?: throw IllegalStateException("Nenhuma câmera disponível neste aparelho.")
                    camera = cam

                    Camera.getCameraInfo(camId, info)
                    val rot = ctx.findActivity()?.windowManager?.defaultDisplay?.rotation ?: Surface.ROTATION_0
                    val deg = when (rot) {
                        Surface.ROTATION_90 -> 90
                        Surface.ROTATION_180 -> 180
                        Surface.ROTATION_270 -> 270
                        else -> 0
                    }
                    displayDeg = if (info.facing == Camera.CameraInfo.CAMERA_FACING_FRONT) {
                        (360 - ((info.orientation + deg) % 360)) % 360
                    } else {
                        (info.orientation - deg + 360) % 360
                    }
                    cam.setDisplayOrientation(displayDeg)

                    runCatching {
                        val p = cam.parameters
                        val modes = p.supportedFocusModes
                        when {
                            modes?.contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE) == true ->
                                p.focusMode = Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE
                            modes?.contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_VIDEO) == true ->
                                p.focusMode = Camera.Parameters.FOCUS_MODE_CONTINUOUS_VIDEO
                            modes?.contains(Camera.Parameters.FOCUS_MODE_AUTO) == true ->
                                p.focusMode = Camera.Parameters.FOCUS_MODE_AUTO
                        }
                        // Escolhe resolução ótima (<= 1280x720) para leitura rápida de QR sem pesar na memória
                        val best = p.supportedPreviewSizes
                            ?.filter { it.width in 480..1280 && it.height in 360..960 }
                            ?.minByOrNull { abs(it.width * it.height - 960 * 720) }
                        if (best != null) {
                            p.setPreviewSize(best.width, best.height)
                        }
                        cam.parameters = p
                    }

                    val ps = runCatching { cam.parameters.previewSize }.getOrNull()
                    previewW = ps?.width ?: 640
                    previewH = ps?.height ?: 480
                    applyCenterCrop(viewW, viewH)

                    cam.setPreviewTexture(surface)
                    cam.setPreviewCallback { data, _ ->
                        if (closed.get() || data == null || !busy.compareAndSet(false, true)) return@setPreviewCallback
                        val now = System.currentTimeMillis()
                        if (now - lastDecodeMs < 160L) {
                            busy.set(false)
                            return@setPreviewCallback
                        }
                        lastDecodeMs = now
                        val w = previewW
                        val h = previewH
                        if (w <= 0 || h <= 0 || data.size < w * h) {
                            busy.set(false)
                            return@setPreviewCallback
                        }
                        val copy = data.clone()
                        executor.execute {
                            try {
                                val src = PlanarYUVLuminanceSource(copy, w, h, 0, 0, w, h, false)
                                val text = runCatching {
                                    reader.decodeWithState(BinaryBitmap(HybridBinarizer(src)))?.text
                                }.getOrNull() ?: runCatching {
                                    reader.reset()
                                    // Fallback invertido (QR claro sobre fundo escuro)
                                    reader.decodeWithState(BinaryBitmap(HybridBinarizer(src.invert())))?.text
                                }.getOrNull()
                                if (!text.isNullOrBlank() && !closed.get()) {
                                    main.post { onCode(text) }
                                }
                            } catch (_: Throwable) {
                            } finally {
                                reader.reset()
                                busy.set(false)
                            }
                        }
                    }
                    cam.startPreview()
                } catch (e: Throwable) {
                    Log.e("QrCameraScanner", "Falha ao abrir câmera: ${e.message}", e)
                    stopCamera()
                    main.post { onError?.invoke(e.message ?: "Não foi possível abrir a câmera.") }
                }
            }

            tv.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                    openCamera(surface, width, height)
                }
                override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
                    applyCenterCrop(width, height)
                }
                override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                    closed.set(true)
                    stopCamera()
                    executor.shutdownNow()
                    return true
                }
                override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {}
            }
            tv.tag = Runnable {
                closed.set(true)
                stopCamera()
                executor.shutdownNow()
            }
            tv
        },
        onRelease = { tv ->
            (tv.tag as? Runnable)?.run()
        },
    )
}
