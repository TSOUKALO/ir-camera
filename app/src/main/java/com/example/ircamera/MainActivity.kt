package com.example.ircamera

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.hardware.usb.UsbDevice
import android.os.Bundle
import android.view.Gravity
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import com.herohan.uvcapp.CameraHelper
import com.herohan.uvcapp.ICameraHelper
import com.serenegiant.usb.IFrameCallback
import com.serenegiant.usb.UVCCamera
import java.nio.ByteBuffer

class MainActivity : AppCompatActivity() {

    private var helper: ICameraHelper? = null
    private lateinit var surfaceView: SurfaceView
    private lateinit var imageView: ImageView

    @Volatile private var blackLevel = 0.10f
    @Volatile private var gain = 2.0f
    @Volatile private var contrast = 1.5f
    @Volatile private var accum = 0.30f
    @Volatile private var green = true

    private var acc: FloatArray? = null
    private var pixels: IntArray? = null
    private var bmp: Bitmap? = null
    private var buf: ByteArray? = null
    @Volatile private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(buildUi())
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), 1)
        } else {
            initCamera()
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        initCamera()
    }

    private fun initCamera() {
        if (helper != null) return
        val h = CameraHelper()
        h.setStateCallback(stateCallback)
        helper = h
    }

    override fun onDestroy() {
        super.onDestroy()
        helper?.release()
        helper = null
    }

    private val stateCallback = object : ICameraHelper.StateCallback {
        override fun onAttach(device: UsbDevice?) {
            helper?.selectDevice(device)
        }

        override fun onDeviceOpen(device: UsbDevice?, isFirstOpen: Boolean) {
            helper?.openCamera()
        }

        override fun onCameraOpen(device: UsbDevice?) {
            val h = helper ?: return
            h.startPreview()
            h.addSurface(surfaceView.holder.surface, false)
            h.setFrameCallback(IFrameCallback { frame -> onFrame(frame) },
                UVCCamera.PIXEL_FORMAT_NV21)
        }

        override fun onCameraClose(device: UsbDevice?) {}
        override fun onDeviceClose(device: UsbDevice?) {}
        override fun onDetach(device: UsbDevice?) {}
        override fun onCancel(device: UsbDevice?) {}
    }

    private fun onFrame(frame: ByteBuffer) {
        if (busy) return
        val size = helper?.previewSize ?: return
        val w = size.width
        val h = size.height
        val n = w * h
        if (frame.remaining() < n) return
        busy = true

        if (buf == null || buf!!.size != n) {
            buf = ByteArray(n)
            acc = FloatArray(n)
            pixels = IntArray(n)
            bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        }
        val data = buf!!
        frame.get(data, 0, n)

        val a = acc!!
        val px = pixels!!
        val bl = blackLevel
        val g = gain
        val c = contrast
        val k = accum
        val gr = green
        val scale = 1f / (1f - bl)

        for (i in 0 until n) {
            var v = (data[i].toInt() and 0xFF) / 255f
            v = (v - bl).coerceAtLeast(0f) * scale
            a[i] = a[i] * (1f - k) + v * k
            var o = a[i] * g
            o = (o - 0.5f) * c + 0.5f
            val q = (o.coerceIn(0f, 1f) * 255f).toInt()
            px[i] = if (gr) Color.rgb(0, q, 0) else Color.rgb(q, q, q)
        }
        bmp!!.setPixels(px, 0, w, 0, 0, w, h)
        runOnUiThread {
            imageView.setImageBitmap(bmp)
            busy = false
        }
    }

    private fun buildUi(): View {
        val root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)

        surfaceView = SurfaceView(this)
        root.addView(surfaceView, FrameLayout.LayoutParams(2, 2))

        imageView = ImageView(this)
        imageView.setBackgroundColor(Color.BLACK)
        imageView.scaleType = ImageView.ScaleType.FIT_CENTER
        root.addView(imageView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        val panel = LinearLayout(this)
        panel.orientation = LinearLayout.VERTICAL
        panel.setBackgroundColor(Color.parseColor("#99000000"))
        panel.setPadding(24, 8, 24, 8)

        panel.addView(slider("Black level", 10) { blackLevel = it / 100f * 0.5f })
        panel.addView(slider("Gain", 20) { gain = 0.5f + it / 100f * 7.5f })
        panel.addView(slider("Contrast", 25) { contrast = 0.5f + it / 100f * 4.5f })
        panel.addView(slider("Accumulation", 30) { accum = 0.02f + it / 100f * 0.98f })

        val btn = Button(this)
        btn.text = "Green / B&W"
        btn.setOnClickListener { green = !green }
        panel.addView(btn)

        val lp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.gravity = Gravity.BOTTOM
        root.addView(panel, lp)
        return root
    }

    private fun slider(name: String, start: Int, onChange: (Int) -> Unit): View {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        val label = TextView(this)
        label.text = name
        label.setTextColor(Color.WHITE)
        label.width = 260
        val sb = SeekBar(this)
        sb.max = 100
        sb.progress = start
        onChange(start)
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) = onChange(p)
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
        row.addView(label)
        row.addView(sb, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        return row
    }
}
