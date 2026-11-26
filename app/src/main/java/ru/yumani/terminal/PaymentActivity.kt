package ru.yumani.terminal

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.View
import android.view.animation.OvershootInterpolator
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import java.util.Locale

class PaymentActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_AMOUNT = "extra_amount"
        const val EXTRA_ORDER_ID = "extra_order_id"
        const val EXTRA_ITEM_NAME = "extra_item_name"
        const val EXTRA_DEMO_RESULT = "extra_demo_result"
        private const val PREFS = "terminal_preferences"
    }

    private val handler = Handler(Looper.getMainLooper())
    private var resultShown = false
    private var orderId: String = "demo-order"
    private var amount: Double = 0.0

    private lateinit var amountText: TextView
    private lateinit var orderIdText: TextView
    private lateinit var qrImage: ImageView
    private lateinit var remoteStatusText: TextView
    private lateinit var resultOverlay: FrameLayout
    private lateinit var resultCircle: TextView
    private lateinit var resultText: TextView
    private lateinit var closeResultButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_payment)

        amountText = findViewById(R.id.amountText)
        orderIdText = findViewById(R.id.orderIdText)
        qrImage = findViewById(R.id.qrImage)
        remoteStatusText = findViewById(R.id.remoteStatusText)
        resultOverlay = findViewById(R.id.resultOverlay)
        resultCircle = findViewById(R.id.resultCircle)
        resultText = findViewById(R.id.resultText)
        closeResultButton = findViewById(R.id.closeResultButton)

        closeResultButton.setOnClickListener { finish() }
        findViewById<Button>(R.id.smileButton).setOnClickListener {
            showResult("paid")
        }
        findViewById<Button>(R.id.cardButton).setOnClickListener {
            showResult("rejected")
        }

        readIntent(intent)
        renderOrder()
        applyScreenSetting()
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        readIntent(intent)
        renderOrder()
        val result = intent.getStringExtra(EXTRA_DEMO_RESULT).orEmpty()
        if (result.isNotBlank()) showResult(result)
    }

    private fun readIntent(source: android.content.Intent) {
        amount = source.getDoubleExtra(EXTRA_AMOUNT, amount)
        orderId = source.getStringExtra(EXTRA_ORDER_ID) ?: orderId
    }

    private fun renderOrder() {
        amountText.text = String.format(Locale("ru", "RU"), "%.2f ₽", amount)
        orderIdText.text = "Заказ: $orderId"
        val demoPayload = "DEMO-ONLY|$orderId|${String.format(Locale.US, "%.2f", amount)}"
        try {
            val matrix = QRCodeWriter().encode(demoPayload, BarcodeFormat.QR_CODE, 420, 420)
            val pixels = IntArray(matrix.width * matrix.height)
            for (y in 0 until matrix.height) {
                for (x in 0 until matrix.width) {
                    pixels[y * matrix.width + x] = if (matrix[x, y]) Color.BLACK else Color.WHITE
                }
            }
            val bitmap = Bitmap.createBitmap(matrix.width, matrix.height, Bitmap.Config.ARGB_8888)
            bitmap.setPixels(pixels, 0, matrix.width, 0, 0, matrix.width, matrix.height)
            qrImage.setImageBitmap(bitmap)
        } catch (_: Exception) {
            remoteStatusText.text = "Не удалось создать демо QR-код"
        }
    }

    private fun showResult(outcome: String) {
        if (resultShown) return
        if (outcome != "paid" && outcome != "rejected") return
        resultShown = true

        val success = outcome == "paid"
        resultCircle.setBackgroundResource(
            if (success) R.drawable.bg_circle_green else R.drawable.bg_circle_red
        )
        resultCircle.text = if (success) "✓" else "×"
        resultText.text = if (success) "ДЕМО: УСПЕХ" else "ДЕМО: ОТКЛОНЕНО"
        resultOverlay.visibility = View.VISIBLE
        resultOverlay.alpha = 0f
        resultCircle.scaleX = 0.25f
        resultCircle.scaleY = 0.25f
        resultOverlay.animate().alpha(1f).setDuration(180L).start()
        resultCircle.animate()
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(550L)
            .setInterpolator(OvershootInterpolator(2.2f))
            .start()

        remoteStatusText.text = "Демонстрационный результат. Реальной оплаты нет."
        playFeedback(success)
        handler.postDelayed({ finish() }, 2600L)
    }

    private fun playFeedback(success: Boolean) {
        val prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean("sound", true)) {
            try {
                val tone = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 80)
                tone.startTone(
                    if (success) ToneGenerator.TONE_PROP_ACK else ToneGenerator.TONE_PROP_NACK,
                    220
                )
                handler.postDelayed({ tone.release() }, 350L)
            } catch (_: Exception) {
            }
        }

        if (prefs.getBoolean("vibration", true)) {
            try {
                val vibrator = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
                if (vibrator.hasVibrator()) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        vibrator.vibrate(VibrationEffect.createOneShot(180L, VibrationEffect.DEFAULT_AMPLITUDE))
                    } else {
                        @Suppress("DEPRECATION")
                        vibrator.vibrate(180L)
                    }
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun applyScreenSetting() {
        val keepOn = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean("keep_screen", true)
        if (keepOn) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    @Deprecated("Deprecated in Android API; back is intentionally blocked while a demo order is active")
    override fun onBackPressed() {
        if (resultShown) {
            super.onBackPressed()
        } else {
            Toast.makeText(this, "Завершите демонстрацию кнопкой на экране", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}
