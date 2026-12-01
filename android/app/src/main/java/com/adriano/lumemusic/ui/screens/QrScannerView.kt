@file:Suppress("DEPRECATION")

package com.adriano.lumemusic.ui.screens

import android.hardware.Camera
import android.os.Handler
import android.os.Looper
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Leitor de QR Code nativo com câmera (zero dependências extras — usa zxing já incluído no app).
 */
@Composable
fun QrCameraScannerView(modifier: Modifier = Modifier, onCode: (String) -> Unit) {
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            val sv = SurfaceView(ctx)
            val main = Handler(Looper.getMainLooper())
            val executor = Executors.newSingleThreadExecutor()
            val busy = AtomicBoolean(false)
            val reader = MultiFormatReader().apply {
                setHints(mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE)))
            }
            var camera: Camera? = null
            var lastDecodeMs = 0L

            sv.holder.addCallback(object : SurfaceHolder.Callback {
                override fun surfaceCreated(holder: SurfaceHolder) {
                    runCatching {
                        val cam = Camera.open(Camera.CameraInfo.CAMERA_FACING_BACK) ?: Camera.open()
                        camera = cam
                        cam.setDisplayOrientation(90)
                        runCatching {
                            val p = cam.parameters
                            if (p.supportedFocusModes?.contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE) == true) {
                                p.focusMode = Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE
                            }
                            cam.parameters = p
                        }
                        cam.setPreviewDisplay(holder)
                        cam.setPreviewCallback { data, c ->
                            if (data == null || !busy.compareAndSet(false, true)) return@setPreviewCallback
                            val now = System.currentTimeMillis()
                            if (now - lastDecodeMs < 180L) {
                                busy.set(false)
                                return@setPreviewCallback
                            }
                            lastDecodeMs = now
                            val size = runCatching { c.parameters.previewSize }.getOrNull()
                            if (size == null) {
                                busy.set(false)
                                return@setPreviewCallback
                            }
                            val copy = data.clone()
                            executor.execute {
                                try {
                                    val src = PlanarYUVLuminanceSource(
                                        copy, size.width, size.height, 0, 0, size.width, size.height, false,
                                    )
                                    val res = reader.decodeWithState(BinaryBitmap(HybridBinarizer(src)))
                                    val text = res?.text
                                    if (!text.isNullOrBlank()) {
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
                    }
                }

                override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {}

                override fun surfaceDestroyed(holder: SurfaceHolder) {
                    runCatching {
                        camera?.setPreviewCallback(null)
                        camera?.stopPreview()
                        camera?.release()
                    }
                    camera = null
                    executor.shutdownNow()
                }
            })
            sv
        },
    )
}
