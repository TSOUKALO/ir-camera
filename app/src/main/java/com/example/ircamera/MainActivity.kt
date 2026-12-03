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
    private lateinit var info: TextView

    @Volatile private var blackLevel = 0.10f
    @Volatile private var gain = 2.0f
    @Volatile private var contrast = 1.5f
    @Volatile private var accum = 0.30f
    @Volatile private var green = true

    private var manualExp = false
    private var expValue = 100
    private var expStatus = "exp: auto"

    private var acc: IntArray? = null
    private var pixels: IntArray? = null
    private var bmp: Bitmap? = null
    private var buf: ByteArray? = null
    private val inLut = IntArray(256)
    private val outLut = IntArray(256)
    @Volatile private var busy = false

    private var frames = 0
    private var lastStamp = System.nanoTime()
    private var fps = 0
    private var cb = 0
    private var cbFps = 0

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

    private fun applyExposure() {
        val h = helper ?: return
        try {
            val ctl = h.getUVCControl()
            if (manualExp) {
                ctl.setAutoExposureMode(1)
                ctl.setExposureTimeAbsolute(expValue)
                expStatus = "exp: manual $expValue"
            } else {
                ctl.resetAutoExposureMode()
                expStatus = "exp: auto"
            }
        } catch (e: Exception) {
            expStatus = "exp error: ${e.javaClass.simpleName}"
        }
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
            val sizes = h.supportedSizeList
            val pick = sizes?.filter { it.width <= 640 }?.maxByOrNull { it.width * it.height }
            if (pick != null) h.previewSize = pick
            h.startPreview()
            h.addSurface(surfaceView.holder.surface, false)
            h.setFrameCallback(IFrameCallback { frame -> onFrame(frame) },
                UVCCamera.PIXEL_FORMAT_NV21)
            applyExposure()
        }

        override fun onCameraClose(device: UsbDevice?) {}
        override fun onDeviceClose(device: UsbDevice?) {}
        override fun onDetach(device: UsbDevice?) {}
        override fun onCancel(device: UsbDevice?) {}
    }

    private fun onFrame(frame: ByteBuffer) {
        cb++
        if (busy) return
        val size = helper?.previewSize ?: return
        val w = size.width
        val h = size.height
        val n = w * h
        if (frame.remaining() < n) return
        busy = true
        val t0 = System.nanoTime()

        if (buf == null || buf!!.size != n) {
            buf = ByteArray(n)
            acc = IntArray(n)
            pixels = IntArray(n)
            bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        }
        val data = buf!!
        frame.get(data, 0, n)

        val bl = blackLevel
        val g = gain
        val c = contrast
        val gr = green
        val scale = 1f / (1f - bl)
        for (j in 0..255) {
            val f = j / 255f
            val v = (f - bl).coerceAtLeast(0f) * scale
            inLut[j] = (v * 255f).toInt().coerceIn(0, 255)
            var o = f * g
            o = (o - 0.5f) * c + 0.5f
            val q = (o.coerceIn(0f, 1f) * 255f).toInt()
            outLut[j] = if (gr) Color.rgb(0, q, 0) else Color.rgb(q, q, q)
        }
        val k = (accum * 256f).toInt().coerceIn(1, 256)

        val a = acc!!
        val px = pixels!!
        for (i in 0 until n) {
            val v = inLut[data[i].toInt() and 0xFF] shl 8
            var x = a[i]
            x += ((v - x) * k) shr 8
            a[i] = x
            px[i] = outLut[x shr 8]
        }
        bmp!!.setPixels(px, 0, w, 0, 0, w, h)

        val ms = (System.nanoTime() - t0) / 1_000_000
        frames++
        val now = System.nanoTime()
        if (now - lastStamp > 1_000_000_000L) {
            fps = frames
            frames = 0
            cbFps = cb
            cb = 0
            lastStamp = now
        }
        runOnUiThread {
            imageView.setImageBitmap(bmp)
            info.text = "${w}x${h}  show ${fps}/s  recv ${cbFps}/s  ${ms} ms\n$expStatus"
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

        info = TextView(this)
        info.setTextColor(Color.WHITE)
        info.textSize = 11f
        info.setBackgroundColor(Color.parseColor("#99000000"))
        info.setPadding(16, 4, 16, 4)
        root.addView(info, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val panel = LinearLayout(this)
        panel.orientation = LinearLayout.VERTICAL
        panel.setBackgroundColor(Color.parseColor("#99000000"))
        panel.setPadding(24, 8, 24, 8)

        panel.addView(slider("Black level", 10) { blackLevel = it / 100f * 0.5f })
        panel.addView(slider("Gain", 20) { gain = 0.5f + it / 100f * 7.5f })
        panel.addView(slider("Contrast", 25) { contrast = 0.5f + it / 100f * 4.5f })
        panel.addView(slider("Accumulation", 30) { accum = 0.02f + it / 100f * 0.98f })
        panel.addView(slider("Exposure", 30, true) {
            expValue = 10 + it * 3
            if (manualExp) applyExposure()
        })

        val buttons = LinearLayout(this)
        buttons.orientation = LinearLayout.HORIZONTAL

        val btn = Button(this)
        btn.text = "Green / B&W"
        btn.setOnClickListener { green = !green }
        buttons.addView(btn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val btnExp = Button(this)
        btnExp.text = "Exp: Auto / Manual"
        btnExp.setOnClickListener {
            manualExp = !manualExp
            applyExposure()
        }
        buttons.addView(btnExp, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        panel.addView(buttons)

        val lp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.gravity = Gravity.BOTTOM
        root.addView(panel, lp)
        return root
    }

    private fun slider(
        name: String, start: Int, final: Boolean = false, onChange: (Int) -> Unit
    ): View {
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
            override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) {
                if (!final) onChange(p)
            }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {
                if (final) onChange(s?.progress ?: start)
            }
        })
        row.addView(label)
        row.addView(sb, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        return row
    }
}
