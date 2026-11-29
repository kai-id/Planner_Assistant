package com.example.morningagent

import android.content.Context
import android.provider.CalendarContract
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class MorningBriefingWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    private val client = OkHttpClient()

    override suspend fun doWork(): Result {
        // 1. Gespeicherte Einstellungen laden
        val prefs = applicationContext.getSharedPreferences("agent_prefs", Context.MODE_PRIVATE)
        val telegramToken = prefs.getString("telegram_token", "") ?: ""
        val chatId = prefs.getString("chat_id", "") ?: ""
        val geminiApiKey = prefs.getString("gemini_api_key", "") ?: ""

        if (telegramToken.isBlank() || chatId.isBlank() || geminiApiKey.isBlank()) {
            return Result.failure()
        }

        return try {
            // 2. Heutige Kalender-Termine auslesen
            val events = fetchTodaysCalendarEvents()

            // 3. Gemini um Zusammenfassung bitten
            val briefing = generateGeminiBriefing(geminiApiKey, events)

            // 4. An Telegram senden
            sendTelegramMessage(telegramToken, chatId, briefing)

            Result.success()
        } catch (e: Exception) {
            e.printStackTrace()
            Result.retry()
        }
    }

    private fun fetchTodaysCalendarEvents(): String {
        val startOfDay = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
        }.timeInMillis

        val endOfDay = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 23)
            set(Calendar.MINUTE, 59)
            set(Calendar.SECOND, 59)
        }.timeInMillis

        val projection = arrayOf(
            CalendarContract.Events.TITLE,
            CalendarContract.Events.DTSTART,
            CalendarContract.Events.EVENT_LOCATION
        )

        val selection = "${CalendarContract.Events.DTSTART} >= ? AND ${CalendarContract.Events.DTSTART} <= ?"
        val selectionArgs = arrayOf(startOfDay.toString(), endOfDay.toString())

        val cursor = applicationContext.contentResolver.query(
            CalendarContract.Events.CONTENT_URI,
            projection,
            selection,
            selectionArgs,
            "${CalendarContract.Events.DTSTART} ASC"
        )

        val eventList = mutableListOf<String>()
        val timeFormat = SimpleDateFormat("HH:mm", Locale.GERMANY)

        cursor?.use {
            while (it.moveToNext()) {
                val title = it.getString(0) ?: "Unbenannter Termin"
                val startMillis = it.getLong(1)
                val location = it.getString(2) ?: ""
                val timeStr = timeFormat.format(Date(startMillis))
                
                val locInfo = if (location.isNotBlank()) " (Ort: $location)" else ""
                eventList.add("- $timeStr Uhr: $title$locInfo")
            }
        }

        return if (eventList.isEmpty()) {
            "Heute stehen keine Termine im Kalender."
        } else {
            eventList.joinToString("\n")
        }
    }

    private fun generateGeminiBriefing(apiKey: String, calendarData: String): String {
        val url = "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=$apiKey"
        
        val prompt = """
            Du bist mein persönlicher Morgen-Assistent. Schau dir meine heutigen Termine an 
            und schreibe mir eine kurze, freundliche und motivierende Telegram-Nachricht, 
            woran ich heute denken muss. Falls keine Termine anstehen, wünsche mir einen 
            entspannten Tag.
            
            Daten für heute:
            $calendarData
        """.trimIndent()

        val jsonBody = JSONObject().apply {
            put("contents", JSONArray().apply {
                put(JSONObject().apply {
                    put("parts", JSONArray().apply {
                        put(JSONObject().put("text", prompt))
                    })
                })
            })
        }

        val request = Request.Builder()
            .url(url)
            .post(jsonBody.toString().toRequestBody("application/json".toMediaType()))
            .build()

        client.newCall(request).execute().use { response ->
            val bodyString = response.body?.string() ?: throw Exception("Leere Antwort von Gemini")
            if (!response.isSuccessful) throw Exception("Gemini Fehler: $bodyString")

            val jsonResponse = JSONObject(bodyString)
            return jsonResponse
                .getJSONArray("candidates")
                .getJSONObject(0)
                .getJSONObject("content")
                .getJSONArray("parts")
                .getJSONObject(0)
                .getString("text")
        }
    }

    private fun sendTelegramMessage(token: String, chatId: String, text: String) {
        val url = "https://api.telegram.org/bot$token/sendMessage"
        val jsonBody = JSONObject().apply {
            put("chat_id", chatId)
            put("text", text)
        }

        val request = Request.Builder()
            .url(url)
            .post(jsonBody.toString().toRequestBody("application/json".toMediaType()))
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw Exception("Telegram Fehler: ${response.body?.string()}")
            }
        }
    }
}
