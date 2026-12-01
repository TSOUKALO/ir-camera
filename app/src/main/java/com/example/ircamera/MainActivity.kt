package com.example.ircamera

import android.graphics.Bitmap
import android.graphics.Color
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.*
import com.jiangdongguo.ausbc.MultiCameraClient
import com.jiangdongguo.ausbc.base.CameraActivity
import com.jiangdongguo.ausbc.callback.ICameraStateCallBack
import com.jiangdongguo.ausbc.callback.IPreviewDataCallBack
import com.jiangdongguo.ausbc.widget.AspectRatioTextureView
import com.jiangdongguo.ausbc.widget.IAspectRatio

class MainActivity : CameraActivity() {

    private lateinit var textureView: AspectRatioTextureView
    private lateinit var imageView: ImageView

    @Volatile private var blackLevel = 0.10f
    @Volatile private var gain = 2.0f
    @Volatile private var contrast = 1.5f
    @Volatile private var accum = 0.30f
    @Volatile private var green = true

    private var acc: FloatArray? = null
    private var pixels: IntArray? = null
    private var bmp: Bitmap? = null
    @Volatile private var busy = false

    override fun getCameraView(): IAspectRatio? = textureView

    override fun getCameraViewContainer(): ViewGroup? = null

    override fun getRootView(layoutInflater: LayoutInflater): View? {
        val root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)

        textureView = AspectRatioTextureView(this)
        root.addView(textureView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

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

    override fun onCameraState(
        self: MultiCameraClient.ICamera,
        code: ICameraStateCallBack.State,
        msg: String?
    ) {
        super.onCameraState(self, code, msg)
        if (code == ICameraStateCallBack.State.OPENED) {
            self.addPreviewDataCallBack(object : IPreviewDataCallBack {
                override fun onPreviewData(
                    data: ByteArray?, width: Int, height: Int,
                    format: IPreviewDataCallBack.DataFormat
                ) {
                    if (data != null) process(data, width, height)
                }
            })
        }
    }

    private fun process(data: ByteArray, w: Int, h: Int) {
        if (busy) return
        busy = true
        val n = w * h
        if (data.size < n) { busy = false; return }

        if (acc == null || acc!!.size != n) {
            acc = FloatArray(n)
            pixels = IntArray(n)
            bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        }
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
}
