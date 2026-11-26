package ru.yumani.terminal

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONArray
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    companion object {
        private const val BEACON_PORT = 45555
        private const val COMMAND_PORT = 45557
        private const val PREFS = "terminal_preferences"
        private const val DEFAULT_PAIRING_TOKEN = "CHANGE_ME_IN_BOTH_DEVICES"
    }

    private val handler = Handler(Looper.getMainLooper())
    private val networkExecutor = Executors.newFixedThreadPool(2)

    @Volatile
    private var running = false

    @Volatile
    private var commandSocket: DatagramSocket? = null

    private lateinit var statusText: TextView
    private lateinit var currentOrderText: TextView
    private lateinit var searchProgress: ProgressBar
    private lateinit var settingsButton: Button
    private lateinit var ordersButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        statusText = findViewById(R.id.statusText)
        currentOrderText = findViewById(R.id.currentOrderText)
        searchProgress = findViewById(R.id.searchProgress)
        settingsButton = findViewById(R.id.settingsButton)
        ordersButton = findViewById(R.id.ordersButton)

        settingsButton.setOnClickListener { showSettings() }
        ordersButton.setOnClickListener { showOrders() }
        applyScreenSetting()
        startNetwork()

        handler.postDelayed({
            if (running) {
                searchProgress.visibility = View.GONE
                statusText.text = "Ожидание команд ПК-пульта по Wi-Fi"
            }
        }, 1800L)
    }

    private fun startNetwork() {
        if (running) return
        running = true
        networkExecutor.execute { beaconLoop() }
        networkExecutor.execute { commandLoop() }
    }

    private fun beaconLoop() {
        try {
            DatagramSocket().use { socket ->
                socket.broadcast = true
                while (running) {
                    try {
                        val beacon = JSONObject()
                            .put("type", "beacon")
                            .put("name", getTerminalName())
                            .put("app", "TerminalYumani")
                            .put("demo", true)
                        val bytes = beacon.toString().toByteArray(StandardCharsets.UTF_8)
                        val packet = DatagramPacket(
                            bytes,
                            bytes.size,
                            InetAddress.getByName("255.255.255.255"),
                            BEACON_PORT
                        )
                        socket.send(packet)
                    } catch (_: Exception) {
                        // A failed beacon is harmless; the next 3-second beacon retries.
                    }
                    try {
                        Thread.sleep(3000L)
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        break
                    }
                }
            }
        } catch (_: Exception) {
            handler.post { statusText.text = "Не удалось запустить сетевой маячок" }
        }
    }

    private fun commandLoop() {
        try {
            DatagramSocket(null).use { socket ->
                commandSocket = socket
                socket.reuseAddress = true
                socket.bind(InetSocketAddress(COMMAND_PORT))
                socket.soTimeout = 1000
                val buffer = ByteArray(4096)

                while (running) {
                    try {
                        val packet = DatagramPacket(buffer, buffer.size)
                        socket.receive(packet)
                        val raw = String(packet.data, 0, packet.length, StandardCharsets.UTF_8)
                        val message = JSONObject(raw)
                        handler.post { handleCommand(message) }
                    } catch (_: SocketTimeoutException) {
                        // Re-check the running flag once per second.
                    } catch (_: org.json.JSONException) {
                        handler.post { statusText.text = "Получен некорректный пакет — пропущен" }
                    } catch (_: Exception) {
                        if (running) {
                            handler.post { statusText.text = "Ошибка приёма команды" }
                        }
                    }
                }
            }
        } catch (_: Exception) {
            if (running) {
                handler.post { statusText.text = "Не удалось открыть UDP-порт $COMMAND_PORT" }
            }
        } finally {
            commandSocket = null
        }
    }

    private fun handleCommand(message: JSONObject) {
        if (!message.optBoolean("demo", false)) {
            statusText.text = "Отклонено: разрешены только демо-команды"
            return
        }

        when (message.optString("type")) {
            "order" -> {
                val amount = message.optDouble("amount", -1.0)
                val orderId = message.optString("order_id")
                val canonical = "order|$orderId|${String.format(Locale.US, "%.2f", amount)}"
                if (!verifySignature(canonical, message.optString("signature"))) {
                    statusText.text = "Команда заказа не прошла проверку кода"
                    return
                }
                if (!amount.isFinite() || amount <= 0.0 || amount > 100000.0 || orderId.isBlank()) {
                    statusText.text = "Отклонён некорректный заказ"
                    return
                }

                val itemName = message.optString("item_name", "Демонстрационный товар")
                val quantity = message.optInt("quantity", 1).coerceIn(1, 999)
                saveOrder(orderId, amount, itemName, quantity)
                currentOrderText.text = "Заказ $orderId\n$itemName × $quantity\n${formatAmount(amount)}"
                statusText.text = "Получен демонстрационный заказ от ПК-пульта"

                val intent = Intent(this, PaymentActivity::class.java).apply {
                    putExtra(PaymentActivity.EXTRA_AMOUNT, amount)
                    putExtra(PaymentActivity.EXTRA_ORDER_ID, orderId)
                    putExtra(PaymentActivity.EXTRA_ITEM_NAME, itemName)
                    putExtra(PaymentActivity.EXTRA_DEMO_RESULT, "")
                    addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
                startActivity(intent)
            }

            "demo_result" -> {
                val orderId = message.optString("order_id")
                val outcome = message.optString("outcome")
                val canonical = "demo_result|$orderId|$outcome"
                if (!verifySignature(canonical, message.optString("signature"))) {
                    statusText.text = "Результат не прошёл проверку кода"
                    return
                }
                if (orderId.isBlank() || (outcome != "paid" && outcome != "rejected")) {
                    statusText.text = "Некорректный демо-результат"
                    return
                }

                val intent = Intent(this, PaymentActivity::class.java).apply {
                    putExtra(PaymentActivity.EXTRA_ORDER_ID, orderId)
                    putExtra(PaymentActivity.EXTRA_DEMO_RESULT, outcome)
                    addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
                startActivity(intent)
                statusText.text = "Получен демо-результат для заказа $orderId"
            }

            else -> statusText.text = "Неизвестная команда пульта"
        }
    }

    private fun verifySignature(canonical: String, provided: String): Boolean {
        val token = getSharedPreferences(PREFS, MODE_PRIVATE)
            .getString("pairing_token", DEFAULT_PAIRING_TOKEN).orEmpty()
        if (token.isBlank() || provided.isBlank()) return false
        return try {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(token.toByteArray(StandardCharsets.UTF_8), "HmacSHA256"))
            val expected = mac.doFinal(canonical.toByteArray(StandardCharsets.UTF_8))
                .joinToString("") { byte -> "%02x".format(byte) }
            MessageDigest.isEqual(
                expected.toByteArray(StandardCharsets.US_ASCII),
                provided.lowercase(Locale.US).toByteArray(StandardCharsets.US_ASCII)
            )
        } catch (_: Exception) {
            false
        }
    }

    private fun saveOrder(orderId: String, amount: Double, itemName: String, quantity: Int) {
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        val orders = try {
            JSONArray(prefs.getString("orders", "[]") ?: "[]")
        } catch (_: Exception) {
            JSONArray()
        }
        orders.put(
            JSONObject()
                .put("order_id", orderId)
                .put("amount", amount)
                .put("item_name", itemName)
                .put("quantity", quantity)
                .put("demo", true)
        )
        val trimmed = JSONArray()
        val start = (orders.length() - 30).coerceAtLeast(0)
        for (index in start until orders.length()) trimmed.put(orders.getJSONObject(index))
        prefs.edit().putString("orders", trimmed.toString()).apply()
    }

    private fun showOrders() {
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        val orders = try {
            JSONArray(prefs.getString("orders", "[]") ?: "[]")
        } catch (_: Exception) {
            JSONArray()
        }
        val lines = mutableListOf<String>()
        for (index in 0 until orders.length()) {
            val order = orders.optJSONObject(index) ?: continue
            lines.add(
                "${order.optString("item_name")} × ${order.optInt("quantity", 1)} — " +
                    "${formatAmount(order.optDouble("amount", 0.0))} · ДЕМО"
            )
        }
        val content = if (lines.isEmpty()) "Заказов пока нет" else lines.reversed().joinToString("\n\n")
        AlertDialog.Builder(this)
            .setTitle("История заказов")
            .setMessage(content)
            .setPositiveButton("Закрыть", null)
            .show()
    }

    private fun showSettings() {
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 12, 48, 0)
        }

        val nameInput = EditText(this).apply {
            hint = "Имя терминала"
            setText(prefs.getString("terminal_name", "Терминал Юмани"))
        }
        val tokenInput = EditText(this).apply {
            hint = "Общий код подключения (тот же на ПК)"
            setText(prefs.getString("pairing_token", DEFAULT_PAIRING_TOKEN))
        }
        val soundCheck = CheckBox(this).apply {
            text = "Звуки результата"
            isChecked = prefs.getBoolean("sound", true)
        }
        val vibrationCheck = CheckBox(this).apply {
            text = "Вибрация"
            isChecked = prefs.getBoolean("vibration", true)
        }
        val keepScreenCheck = CheckBox(this).apply {
            text = "Не выключать экран"
            isChecked = prefs.getBoolean("keep_screen", true)
        }

        container.addView(nameInput)
        container.addView(tokenInput)
        container.addView(soundCheck)
        container.addView(vibrationCheck)
        container.addView(keepScreenCheck)

        AlertDialog.Builder(this)
            .setTitle("Настройки терминала")
            .setView(container)
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Сохранить") { _, _ ->
                val token = tokenInput.text.toString().trim()
                if (token.length < 8) {
                    Toast.makeText(this, "Код должен содержать минимум 8 символов", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                prefs.edit()
                    .putString("terminal_name", nameInput.text.toString().trim().ifBlank { "Терминал Юмани" })
                    .putString("pairing_token", token)
                    .putBoolean("sound", soundCheck.isChecked)
                    .putBoolean("vibration", vibrationCheck.isChecked)
                    .putBoolean("keep_screen", keepScreenCheck.isChecked)
                    .apply()
                applyScreenSetting()
                statusText.text = "Настройки сохранены. Код должен совпадать с кодом на ПК."
            }
            .show()
    }

    private fun getTerminalName(): String {
        return getSharedPreferences(PREFS, MODE_PRIVATE)
            .getString("terminal_name", "Терминал Юмани") ?: "Терминал Юмани"
    }

    private fun applyScreenSetting() {
        val keepOn = getSharedPreferences(PREFS, MODE_PRIVATE)
            .getBoolean("keep_screen", true)
        if (keepOn) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun formatAmount(value: Double): String = String.format(Locale("ru", "RU"), "%.2f ₽", value)

    override fun onDestroy() {
        running = false
        try {
            commandSocket?.close()
        } catch (_: Exception) {
        }
        networkExecutor.shutdownNow()
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}
