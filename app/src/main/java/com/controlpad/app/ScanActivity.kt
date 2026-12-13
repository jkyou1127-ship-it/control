package com.controlpad.app

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.media.ImageReader
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader

/** 수신 프로그램 창의 QR 에 든 연결 정보: "CPAD1;포트;주소,주소;PC 이름". */
class QrTarget(val port: Int, val addresses: List<String>, val name: String)

object QrLink {
    fun parse(text: String): QrTarget? {
        val p = text.trim().split(';')
        if (p.size < 3 || p[0] != "CPAD1") return null
        val port = p[1].toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
        val addrs = p[2].split(',').map { it.trim() }.filter { it.isNotEmpty() }
        if (addrs.isEmpty()) return null
        return QrTarget(port, addrs, p.getOrElse(3) { "" })
    }

    /** 주소 중 수신 프로그램이 실제로 답하는 것을 고른다(답이 없으면 첫 주소). 백그라운드 스레드에서 부른다. */
    fun reachable(t: QrTarget): String {
        for (a in t.addresses) {
            val ok = runCatching {
                java.net.DatagramSocket().use { s ->
                    s.soTimeout = 400
                    val q = Discovery.QUERY
                    repeat(2) { s.send(java.net.DatagramPacket(q, q.size, java.net.InetAddress.getByName(a), t.port)) }
                    val buf = ByteArray(256)
                    val r = java.net.DatagramPacket(buf, buf.size)
                    s.receive(r)
                    Discovery.parseReply(buf, r.length) != null
                }
            }.getOrDefault(false)
            if (ok) return a
        }
        return t.addresses[0]
    }
}

/** 카메라로 수신 프로그램의 QR 을 읽어 PC 주소와 포트를 알려 준다(결과: host, port). */
class ScanActivity : Activity() {
    private lateinit var view: TextureView
    private lateinit var hint: TextView
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var camera: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reader: ImageReader? = null
    private var previewW = 1280
    private var previewH = 720
    private var sensor = 90
    @Volatile private var busy = false
    @Volatile private var done = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        view = TextureView(this)
        hint = TextView(this).apply {
            text = "PC 수신 프로그램 창의 QR 코드를 비추세요"
            setTextColor(0xFFFFFFFF.toInt()); textSize = 18f
            setBackgroundColor(0x99000000.toInt()); setPadding(24, 16, 24, 16)
        }
        setContentView(FrameLayout(this).apply {
            setBackgroundColor(0xFF000000.toInt())
            addView(view, FrameLayout.LayoutParams(-1, -1))
            addView(hint, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = 40 })
        })
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), 7)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            if (view.isAvailable) open()
        } else {
            Toast.makeText(this, "카메라 권한이 필요합니다", Toast.LENGTH_LONG).show()
            finish()
        }
    }

    override fun onResume() {
        super.onResume()
        thread = HandlerThread("qr").also { it.start(); handler = Handler(it.looper) }
        view.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) { open() }
            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) { transform() }
            override fun onSurfaceTextureDestroyed(st: SurfaceTexture) = true
            override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
        }
        if (view.isAvailable) open()
    }

    override fun onPause() {
        close()
        thread?.quitSafely(); thread = null; handler = null
        super.onPause()
    }

    private fun close() {
        runCatching { session?.close() }; session = null
        runCatching { camera?.close() }; camera = null
        runCatching { reader?.close() }; reader = null
    }

    private fun transform() {
        val vw = view.width.toFloat(); val vh = view.height.toFloat()
        if (vw == 0f || vh == 0f) return
        val rotation = windowManager.defaultDisplay.rotation
        val m = Matrix()
        val viewRect = RectF(0f, 0f, vw, vh)
        val bufRect = RectF(0f, 0f, previewH.toFloat(), previewW.toFloat())
        if (rotation == Surface.ROTATION_90 || rotation == Surface.ROTATION_270) {
            bufRect.offset(viewRect.centerX() - bufRect.centerX(), viewRect.centerY() - bufRect.centerY())
            m.setRectToRect(viewRect, bufRect, Matrix.ScaleToFit.FILL)
            val scale = maxOf(vh / previewH, vw / previewW)
            m.postScale(scale, scale, viewRect.centerX(), viewRect.centerY())
            m.postRotate(90f * (rotation - 2), viewRect.centerX(), viewRect.centerY())
        } else if (rotation == Surface.ROTATION_180) {
            m.postRotate(180f, viewRect.centerX(), viewRect.centerY())
        }
        view.setTransform(m)
    }

    @Suppress("MissingPermission")
    private fun open() {
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED || camera != null) return
        val mgr = getSystemService(Context.CAMERA_SERVICE) as CameraManager
        runCatching {
            val id = mgr.cameraIdList.firstOrNull {
                mgr.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
            } ?: mgr.cameraIdList.first()
            val ch = mgr.getCameraCharacteristics(id)
            sensor = ch.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
            val sizes = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)!!.getOutputSizes(SurfaceTexture::class.java)
            val pick = sizes.filter { it.width <= 1280 && it.width * 3 == it.height * 4 || it.width <= 1280 && it.width * 9 == it.height * 16 }
                .maxByOrNull { it.width * it.height } ?: sizes.minByOrNull { Math.abs(it.width - 1280) }!!
            previewW = pick.width; previewH = pick.height
            reader = ImageReader.newInstance(previewW, previewH, ImageFormat.YUV_420_888, 2).also { r ->
                r.setOnImageAvailableListener({ rd -> scan(rd) }, handler)
            }
            mgr.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(device: CameraDevice) { camera = device; startPreview(device) }
                override fun onDisconnected(device: CameraDevice) { device.close(); camera = null }
                override fun onError(device: CameraDevice, error: Int) { device.close(); camera = null }
            }, handler)
        }.onFailure { Toast.makeText(this, "카메라를 열 수 없습니다", Toast.LENGTH_LONG).show(); finish() }
    }

    private fun startPreview(device: CameraDevice) {
        runCatching {
            val st = view.surfaceTexture ?: return
            st.setDefaultBufferSize(previewW, previewH)
            runOnUiThread { transform() }
            val surface = Surface(st)
            val rs = reader?.surface ?: return
            val req = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(surface); addTarget(rs)
                set(android.hardware.camera2.CaptureRequest.CONTROL_AF_MODE, android.hardware.camera2.CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
            }
            @Suppress("DEPRECATION")
            device.createCaptureSession(listOf(surface, rs), object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(s: CameraCaptureSession) {
                    session = s
                    runCatching { s.setRepeatingRequest(req.build(), null, handler) }
                }
                override fun onConfigureFailed(s: CameraCaptureSession) {}
            }, handler)
        }
    }

    private fun scan(rd: ImageReader) {
        val image = runCatching { rd.acquireLatestImage() }.getOrNull() ?: return
        if (busy || done) { image.close(); return }
        busy = true
        val text = try {
            val plane = image.planes[0]
            val w = image.width; val h = image.height; val stride = plane.rowStride
            val bytes = ByteArray(stride * h)
            plane.buffer.get(bytes, 0, minOf(bytes.size, plane.buffer.remaining()))
            val source = PlanarYUVLuminanceSource(bytes, stride, h, 0, 0, w, h, false)
            QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source)), mapOf(DecodeHintType.TRY_HARDER to true, DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE))).text
        } catch (e: Exception) { null } finally { image.close(); busy = false }
        val target = text?.let { QrLink.parse(it) } ?: return
        done = true
        val host = QrLink.reachable(target)
        runOnUiThread {
            setResult(RESULT_OK, Intent().putExtra("host", host).putExtra("port", target.port).putExtra("name", target.name))
            finish()
        }
    }
}
