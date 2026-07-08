package com.saliokenya.salioxpress

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

/**
 * Delivers one SMS to the Salio Kenya webhook. Retries with exponential
 * backoff on network/server errors (the server dedups by receipt code, so
 * re-sending is always safe); gives up permanently on auth errors and
 * notifies the user.
 */
class ForwardWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    companion object {
        private const val KEY_SENDER = "sender"
        private const val KEY_BODY = "body"
        private const val CHANNEL = "salioxpress_status"

        fun enqueue(context: Context, sender: String, body: String) {
            val req = OneTimeWorkRequestBuilder<ForwardWorker>()
                .setInputData(Data.Builder().putString(KEY_SENDER, sender).putString(KEY_BODY, body).build())
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueue(req)
        }

        /** Shared by the worker and the in-app "Send test" button. */
        fun post(url: String, apiKey: String, message: String): Pair<Int, String> {
            val conn = URL(url).openConnection() as HttpURLConnection
            return try {
                conn.requestMethod = "POST"
                conn.connectTimeout = 20000
                conn.readTimeout = 20000
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                conn.setRequestProperty("X-Api-Key", apiKey)
                conn.outputStream.use {
                    it.write(JSONObject().put("message", message).toString().toByteArray(Charsets.UTF_8))
                }
                val code = conn.responseCode
                val body = (if (code < 400) conn.inputStream else conn.errorStream)
                    ?.bufferedReader()?.use { it.readText() } ?: ""
                code to body
            } finally {
                conn.disconnect()
            }
        }
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val prefs = Prefs(applicationContext)
        val sender = inputData.getString(KEY_SENDER) ?: return@withContext Result.failure()
        val body = inputData.getString(KEY_BODY) ?: return@withContext Result.failure()

        val (code, response) = try {
            post(prefs.url, prefs.apiKey, body)
        } catch (e: Exception) {
            return@withContext Result.retry()
        }

        when {
            code in 200..299 -> {
                prefs.authFailed = false
                val saved = runCatching { JSONObject(response).optInt("saved", 0) }.getOrDefault(0)
                val dups = runCatching { JSONObject(response).optInt("duplicates", 0) }.getOrDefault(0)
                val result = when {
                    saved > 0 -> "saved"
                    dups > 0 -> "duplicate"
                    else -> "ignored" // not a received-money SMS; still success
                }
                prefs.recordForward(sender, body, result, counted = saved > 0)
                Result.success()
            }
            code == 401 || code == 402 || code == 403 -> {
                prefs.authFailed = true
                prefs.recordForward(sender, body, "auth error $code", counted = false)
                notifyAuthProblem(code)
                Result.failure() // do not retry — needs the user's attention
            }
            else -> Result.retry()
        }
    }

    private fun notifyAuthProblem(code: Int) {
        val ctx = applicationContext
        if (Build.VERSION.SDK_INT >= 33 &&
            ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Forwarding status", NotificationManager.IMPORTANCE_DEFAULT)
            )
        }
        val open = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val text = if (code == 401) "Your API key was not accepted — open Salio Kenya and copy a fresh key."
                   else "Your Salio Kenya account needs attention (HTTP $code)."
        nm.notify(1, NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle("SalioXpress paused")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build())
    }
}
