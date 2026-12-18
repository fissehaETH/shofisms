package com.shoppay.verifier

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets

class SmsForwardWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val sender = inputData.getString(KEY_SENDER)?.trim().orEmpty()
        val message = inputData.getString(KEY_MESSAGE).orEmpty()
        val timestamp = inputData.getString(KEY_TIMESTAMP).orEmpty()

        if (sender.isEmpty() || message.isEmpty()) {
            return@withContext Result.failure()
        }

        val webhookUrl = BridgeConfig.getWebhookUrl(applicationContext)
        val apiKey = BridgeConfig.getApiKey(applicationContext)
        if (!webhookUrl.startsWith("https://") || apiKey.isEmpty()) {
            BridgeConfig.recordForwardResult(
                applicationContext,
                "Skipped: Webhook URL or API key not configured.",
                timestamp
            )
            return@withContext Result.failure()
        }

        var conn: HttpURLConnection? = null
        try {
            val payload = JSONObject()
                .put("sender", sender)
                .put("message", message)
                .put("timestamp", timestamp)
                .toString()

            conn = (URL(webhookUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15_000
                readTimeout = 20_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("x-api-key", apiKey)
            }

            OutputStreamWriter(conn.outputStream, StandardCharsets.UTF_8).use { writer ->
                writer.write(payload)
                writer.flush()
            }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val bodyText = stream?.let {
                BufferedReader(InputStreamReader(it, StandardCharsets.UTF_8)).use { reader ->
                    reader.readText()
                }
            }.orEmpty()

            if (code in 200..299) {
                val summary = "Forwarded SMS from $sender (HTTP $code)"
                BridgeConfig.recordForwardResult(applicationContext, summary, timestamp)
                postStatusNotification(sender, "SMS forwarded to ShopPay Verifier")
                Result.success()
            } else if (code in 400..499) {
                val summary = "Rejected by server (HTTP $code): ${bodyText.take(120)}"
                BridgeConfig.recordForwardResult(applicationContext, summary, timestamp)
                Result.failure()
            } else {
                val summary = "Server error HTTP $code; will retry."
                BridgeConfig.recordForwardResult(applicationContext, summary, timestamp)
                Result.retry()
            }
        } catch (ex: Exception) {
            BridgeConfig.recordForwardResult(
                applicationContext,
                "Network error (${ex.javaClass.simpleName}); retrying.",
                timestamp
            )
            Result.retry()
        } finally {
            conn?.disconnect()
        }
    }

    private fun postStatusNotification(sender: String, body: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                applicationContext,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }

        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "SMS Forwarding Activity",
            NotificationManager.IMPORTANCE_LOW
        )
        manager.createNotificationChannel(channel)

        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_shoppay_launcher)
            .setContentTitle("From $sender")
            .setContentText(body)
            .setAutoCancel(true)
            .build()

        NotificationManagerCompat.from(applicationContext).notify(sender.hashCode(), notification)
    }

    companion object {
        const val KEY_SENDER = "sender"
        const val KEY_MESSAGE = "message"
        const val KEY_TIMESTAMP = "timestamp"
        private const val CHANNEL_ID = "shoppay_sms_forward"
    }
}
