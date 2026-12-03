package com.example.ircamera

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.SurfaceTexture
import android.hardware.usb.UsbDevice
import android.os.Bundle
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import com.herohan.uvcapp.CameraHelper
import com.herohan.uvcapp.ICameraHelper

class MainActivity : AppCompatActivity() {

    private var helper: ICameraHelper? = null
    private lateinit var textureView: TextureView
    private lateinit var imageView: ImageView
    private lateinit var info: TextView

    @Volatile private var blackLevel = 0.10f
    @Volatile private var gain = 2.0f
    @Volatile private var contrast = 1.5f
    @Volatile private var accum = 0.30f
    @Volatile private var green = true

    private var previewSurface: Surface? = null
    private var cameraOpen = false
    private var attached = false
    private var sizeText = ""

    private var srcBmp: Bitmap? = null
    private var outBmp: Bitmap? = null
    private var px: IntArray? = null
    private var acc: IntArray? = null
    private val inLut = IntArray(256)
    private val outLut = IntArray(256)

    private var newFrame = false
    private var camCount = 0
    private var shownCount = 0
    private var camFps = 0
    private var shownFps = 0
    private var lastMs = 0L
    private var lastStamp = System.nanoTime()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(buildUi())
        textureView.postOnAnimation(loop)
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

    private fun tryAttach() {
        val h = helper ?: return
        val s = previewSurface ?: return
        if (!cameraOpen || attached) return
        h.addSurface(s, false)
        attached = true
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
            sizeText = "picked: " + (pick?.toString() ?: "none")
            h.startPreview()
            cameraOpen = true
            attached = false
            tryAttach()
        }

        override fun onCameraClose(device: UsbDevice?) {
            cameraOpen = false
            attached = false
        }

        override fun onDeviceClose(device: UsbDevice?) {}
        override fun onDetach(device: UsbDevice?) {}
        override fun onCancel(device: UsbDevice?) {}
    }

    private val textureListener = object : TextureView.SurfaceTextureListener {
        override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
            previewSurface = Surface(st)
            tryAttach()
        }

        override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {}

        override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
            previewSurface?.release()
            previewSurface = null
            attached = false
            return true
        }

        override fun onSurfaceTextureUpdated(st: SurfaceTexture) {
            camCount++
            newFrame = true
        }
    }

    private val loop = object : Runnable {
        override fun run() {
            if (newFrame && textureView.isAvailable) {
                newFrame = false
                processFrame()
            }
            val now = System.nanoTime()
            if (now - lastStamp > 1_000_000_000L) {
                camFps = camCount
                shownFps = shownCount
                camCount = 0
                shownCount = 0
                lastStamp = now
                val size = helper?.previewSize
                val res = if (size != null) "${size.width}x${size.height}" else "-"
                info.text = "$res  cam ${camFps}/s  show ${shownFps}/s  ${lastMs} ms\n$sizeText"
            }
            textureView.postOnAnimation(this)
        }
    }

    private fun ensure(w: Int, h: Int) {
        val b = srcBmp
        if (b == null || b.width != w || b.height != h) {
            srcBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            outBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            px = IntArray(w * h)
            acc = IntArray(w * h)
            imageView.setImageBitmap(outBmp)
        }
    }

    private fun processFrame() {
        val t0 = System.nanoTime()
        val size = helper?.previewSize
        val w = size?.width ?: 640
        val h = size?.height ?: 480
        ensure(w, h)
        val src = srcBmp!!
        textureView.getBitmap(src)
        val p = px!!
        src.getPixels(p, 0, w, 0, 0, w, h)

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
        val n = w * h
        for (i in 0 until n) {
            val c0 = p[i]
            val y = (((c0 shr 16) and 0xFF) * 77 + ((c0 shr 8) and 0xFF) * 150 +
                    (c0 and 0xFF) * 29) shr 8
            val v = inLut[y] shl 8
            var x = a[i]
            x += ((v - x) * k) shr 8
            a[i] = x
            p[i] = outLut[x shr 8]
        }
        outBmp!!.setPixels(p, 0, w, 0, 0, w, h)
        imageView.invalidate()
        shownCount++
        lastMs = (System.nanoTime() - t0) / 1_000_000
    }

    private fun buildUi(): View {
        val root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)

        textureView = TextureView(this)
        textureView.surfaceTextureListener = textureListener
        root.addView(textureView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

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
