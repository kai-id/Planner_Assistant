package com.example.morningagent

import android.Manifest
import android.app.TimePickerDialog
import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.work.*
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.TimeUnit

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // Fängt unerwartete Abstürze ab und zeigt sie lesbar auf dem Bildschirm an
        val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runOnUiThread {
                val tv = TextView(this).apply {
                    text = "Fehler beim Start:\n\n${throwable.stackTraceToString()}"
                    setPadding(32, 64, 32, 32)
                    setTextIsSelectable(true)
                }
                setContentView(ScrollView(this).apply { addView(tv) })
            }
        }

        super.onCreate(savedInstanceState)

        try {
            WorkManager.initialize(
                applicationContext,
                Configuration.Builder().build()
            )
        } catch (_: IllegalStateException) {
            // Bereits initialisiert
        }

        try {
            setContent {
                MaterialTheme {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.background
                    ) {
                        MorningAgentScreen()
                    }
                }
            }
        } catch (e: Exception) {
            val tv = TextView(this).apply {
                text = "UI-Fehler:\n\n${e.stackTraceToString()}"
                setPadding(32, 64, 32, 32)
                setTextIsSelectable(true)
            }
            setContentView(ScrollView(this).apply { addView(tv) })
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MorningAgentScreen() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("agent_prefs", Context.MODE_PRIVATE) }

    var telegramToken by remember { mutableStateOf(prefs.getString("telegram_token", "") ?: "") }
    var chatId by remember { mutableStateOf(prefs.getString("chat_id", "") ?: "") }
    var geminiApiKey by remember { mutableStateOf(prefs.getString("gemini_api_key", "") ?: "") }
    var selectedHour by remember { mutableIntStateOf(prefs.getInt("hour", 7)) }
    var selectedMinute by remember { mutableIntStateOf(prefs.getInt("minute", 30)) }

    var hasCalendarPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_CALENDAR
            ) == PackageManager.PERMISSION_GRANTED
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        hasCalendarPermission = isGranted
        if (!isGranted) {
            Toast.makeText(
                context,
                "Kalender-Berechtigung wird benötigt, um Termine auszulesen.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    LaunchedEffect(Unit) {
        if (!hasCalendarPermission) {
            permissionLauncher.launch(Manifest.permission.READ_CALENDAR)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(title = { Text("Morning Agent Einstellungen") })
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (!hasCalendarPermission) {
                Button(
                    onClick = { permissionLauncher.launch(Manifest.permission.READ_CALENDAR) },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Kalender-Zugriff erlauben")
                }
            }

            OutlinedTextField(
                value = telegramToken,
                onValueChange = { telegramToken = it.trim() },
                label = { Text("Telegram Bot Token") },
                placeholder = { Text("123456789:ABCdef...") },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = chatId,
                onValueChange = { chatId = it.trim() },
                label = { Text("Telegram Chat-ID") },
                placeholder = { Text("987654321") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = geminiApiKey,
                onValueChange = { geminiApiKey = it.trim() },
                label = { Text("Gemini API Key") },
                placeholder = { Text("AIzaSy...") },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedButton(
                onClick = {
                    TimePickerDialog(
                        context,
                        { _, hour, minute ->
                            selectedHour = hour
                            selectedMinute = minute
                        },
                        selectedHour,
                        selectedMinute,
                        true
                    ).show()
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                val formattedTime = String.format(Locale.GERMANY, "%02d:%02d Uhr", selectedHour, selectedMinute)
                Text("Morgen-Check Uhrzeit: $formattedTime")
            }

            Button(
                onClick = {
                    if (telegramToken.isBlank() || chatId.isBlank() || geminiApiKey.isBlank()) {
                        Toast.makeText(context, "Bitte alle drei Zugangsdaten ausfüllen!", Toast.LENGTH_SHORT).show()
                        return@Button
                    }

                    prefs.edit()
                        .putString("telegram_token", telegramToken)
                        .putString("chat_id", chatId)
                        .putString("gemini_api_key", geminiApiKey)
                        .putInt("hour", selectedHour)
                        .putInt("minute", selectedMinute)
                        .apply()

                    scheduleDailyBriefing(context, selectedHour, selectedMinute)
                    Toast.makeText(context, "Gespeichert & Zeitplan aktiviert!", Toast.LENGTH_SHORT).show()
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Speichern & Täglich planen")
            }

            FilledTonalButton(
                onClick = {
                    if (telegramToken.isBlank() || chatId.isBlank() || geminiApiKey.isBlank()) {
                        Toast.makeText(context, "Bitte erst die Zugangsdaten eintragen!", Toast.LENGTH_SHORT).show()
                        return@FilledTonalButton
                    }

                    prefs.edit()
                        .putString("telegram_token", telegramToken)
                        .putString("chat_id", chatId)
                        .putString("gemini_api_key", geminiApiKey)
                        .apply()

                    val testWorkRequest = OneTimeWorkRequestBuilder<MorningBriefingWorker>()
                        .setConstraints(
                            Constraints.Builder()
                                .setRequiredNetworkType(NetworkType.CONNECTED)
                                .build()
                        )
                        .build()

                    WorkManager.getInstance(context).enqueue(testWorkRequest)
                    Toast.makeText(context, "Test-Nachricht wird gesendet...", Toast.LENGTH_SHORT).show()
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Jetzt sofort testen")
            }
        }
    }
}

private fun scheduleDailyBriefing(context: Context, hour: Int, minute: Int) {
    val now = Calendar.getInstance()
    val target = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, hour)
        set(Calendar.MINUTE, minute)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
        if (before(now)) {
            add(Calendar.DAY_OF_YEAR, 1)
        }
    }

    val initialDelayMillis = target.timeInMillis - now.timeInMillis

    val constraints = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED)
        .build()

    val dailyWorkRequest = PeriodicWorkRequestBuilder<MorningBriefingWorker>(24, TimeUnit.HOURS)
        .setInitialDelay(initialDelayMillis, TimeUnit.MILLISECONDS)
        .setConstraints(constraints)
        .build()

    WorkManager.getInstance(context).enqueueUniquePeriodicWork(
        "DailyMorningBriefing",
        ExistingPeriodicWorkPolicy.UPDATE,
        dailyWorkRequest
    )
}
