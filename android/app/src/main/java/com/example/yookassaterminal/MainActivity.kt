package com.example.yookassaterminal

import android.app.Activity
import android.os.Bundle
import android.content.Intent
import android.net.Uri
import android.view.Gravity
import android.widget.*
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private val prefs by lazy { getSharedPreferences("terminal", MODE_PRIVATE) }
    private lateinit var server: EditText
    private lateinit var appToken: EditText
    private lateinit var amount: EditText
    private lateinit var status: TextView
    private var currentPaymentId: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; gravity=Gravity.CENTER_HORIZONTAL; setPadding(20,24,20,20) }
        root.addView(TextView(this).apply { text="YooKassa Terminal"; textSize=24f; gravity=Gravity.CENTER })
        root.addView(TextView(this).apply { text="Оплата проходит на официальной странице YooKassa"; textSize=13f; gravity=Gravity.CENTER })
        server=EditText(this).apply { hint="Адрес ПК: http://192.168.1.10:8765"; setText(prefs.getString("server","")) }
        appToken=EditText(this).apply { hint="APP_TOKEN из pc/.env"; setText(prefs.getString("token","")) }
        amount=EditText(this).apply { hint="Сумма в RUB"; inputType=android.text.InputType.TYPE_CLASS_NUMBER; setText("100") }
        root.addView(server); root.addView(appToken); root.addView(amount)
        status=TextView(this).apply { text="Готово"; textSize=16f; gravity=Gravity.CENTER }; root.addView(status)
        fun button(label:String, action:()->Unit) { root.addView(Button(this).apply { text=label; setOnClickListener { action() } }) }
        button("Сохранить настройки") {
            prefs.edit().putString("server",server.text.toString().trim().trimEnd('/'))
                .putString("token",appToken.text.toString().trim()).apply()
            status.text="Настройки сохранены"
        }
        button("Создать платёж и открыть YooKassa") { createPayment() }
        button("Проверить статус платежа") { checkStatus() }
        setContentView(root)
    }

    private fun request(method:String,path:String,body:JSONObject?,done:(JSONObject)->Unit) {
        val base=server.text.toString().trim().trimEnd('/')
        val token=appToken.text.toString().trim()
        if (!base.startsWith("http://") && !base.startsWith("https://")) { status.text="Укажите адрес ПК"; return }
        status.text="Запрос…"
        thread {
            try {
                val c=URL(base+path).openConnection() as HttpURLConnection
                c.requestMethod=method; c.connectTimeout=10000; c.readTimeout=25000
                c.setRequestProperty("Authorization","Bearer $token")
                if(body!=null) {
                    c.doOutput=true; c.setRequestProperty("Content-Type","application/json")
                    c.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                }
                val stream=if(c.responseCode in 200..299)c.inputStream else c.errorStream
                val result=JSONObject(stream.bufferedReader().use { it.readText() }); c.disconnect()
                runOnUiThread { done(result) }
            } catch(e:Exception) {
                runOnUiThread { status.text="Нет связи: проверьте IP, Wi‑Fi и сервер на ПК" }
            }
        }
    }

    private fun createPayment() {
        val sum=amount.text.toString().toIntOrNull()
        if(sum==null || sum !in 1..1_000_000) { status.text="Введите сумму от 1 до 1 000 000 RUB"; return }
        request("POST","/payment",JSONObject().put("amount",sum).put("description","Оплата через терминал")) { result ->
            if(result.has("error")) { status.text="Ошибка: "+result.optString("error"); return@request }
            currentPaymentId=result.optString("payment_id")
            val checkout=result.optString("confirmation_url")
            if(!checkout.startsWith("https://")) { status.text="Не получена безопасная ссылка"; return@request }
            status.text="Открывается защищённая страница YooKassa"
            startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(checkout)))
        }
    }

    private fun checkStatus() {
        val id=currentPaymentId
        if(id.isNullOrBlank()) { status.text="Сначала создайте платёж"; return }
        request("GET","/payment/$id",null) { result ->
            if(result.has("error")) status.text="Не удалось проверить статус"
            else if(result.optBoolean("paid")) status.text="YooKassa подтвердила успешную оплату"
            else status.text="Статус: ${result.optString("status")} — оплата не подтверждена"
        }
    }
}
