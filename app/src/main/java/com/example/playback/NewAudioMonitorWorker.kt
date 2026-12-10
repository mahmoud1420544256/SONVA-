package com.example.playback

import android.Manifest
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.MainActivity
import com.example.R
import com.example.data.media.MediaStoreRepository
import com.example.data.model.AppLanguage
import com.example.data.model.AudioTrack
import com.example.data.preferences.UserPreferencesRepository
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

object NewAudioNotificationHelper {

  private const val PREFS_NAME = "sonva_audio_baseline_v1"
  private const val KEY_KNOWN_TRACKS = "known_audio_tracks_v1"
  private const val KEY_BASELINE_READY = "audio_library_baseline_ready_v1"
  internal const val SUMMARY_NOTIFICATION_ID = 4100

  suspend fun syncAndNotifyIfNeeded(context: Context, tracks: List<AudioTrack>) {
    val prefsRepo = UserPreferencesRepository.getInstance(context)
    val settings = prefsRepo.notificationSettingsFlow.first()
    val language = EchoNotificationLocalizer.resolveLanguage(context)
    val sp = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    val currentKeys = tracks.map { trackKey(it) }.toSet()
    val baselineReady = sp.getBoolean(KEY_BASELINE_READY, false)
    val knownKeys = sp.getStringSet(KEY_KNOWN_TRACKS, emptySet()) ?: emptySet()

    if (!baselineReady) {
      sp.edit()
        .putBoolean(KEY_BASELINE_READY, true)
        .putStringSet(KEY_KNOWN_TRACKS, currentKeys)
        .apply()
      return
    }

    EchoNotificationLocalizer.syncExistingAudioChannels(context, language)

    val newTracks = tracks.filter { !knownKeys.contains(trackKey(it)) }
    sp.edit().putStringSet(KEY_KNOWN_TRACKS, currentKeys).apply()

    if (newTracks.isEmpty() || !settings.enabled || !hasPostNotificationPermission(context)) {
      return
    }

    showNotification(
      context = context,
      newTracks = newTracks,
      soundEnabled = settings.soundEnabled,
      toneKey = settings.toneKey,
      language = language,
    )
  }

  fun previewTone(context: Context, toneKey: String): MediaPlayer? {
    return runCatching {
      MediaPlayer.create(context, EchoNotificationLocalizer.rawResForTone(toneKey))?.apply {
        setOnCompletionListener { runCatching { release() } }
        start()
      }
    }.getOrNull()
  }

  internal fun showNotification(
    context: Context,
    newTracks: List<AudioTrack>,
    soundEnabled: Boolean,
    toneKey: String,
    language: AppLanguage = EchoNotificationLocalizer.resolveLanguageImmediate(context),
  ) {
    val mgr = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    val channelId = EchoNotificationLocalizer.ensureEchoAlertChannel(
      context = context,
      soundEnabled = soundEnabled,
      toneKey = toneKey,
      language = language,
    )

    val openIntent = PendingIntent.getActivity(
      context,
      4100,
      Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
      },
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    val content = EchoNotificationLocalizer.buildNewAudioContent(newTracks, language)

    val builder = NotificationCompat.Builder(context, channelId)
      .setSmallIcon(R.drawable.ic_notification)
      .setContentTitle(content.title)
      .setContentText(content.text)
      .setAutoCancel(true)
      .setContentIntent(openIntent)
    if (!content.subText.isNullOrBlank()) {
      builder.setSubText(content.subText)
    }

    mgr.notify(SUMMARY_NOTIFICATION_ID, builder.build())
  }

  private fun trackKey(track: AudioTrack): String = "${track.id}:${track.sizeBytes}"

  private fun hasPostNotificationPermission(context: Context): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
        PackageManager.PERMISSION_GRANTED
    } else true
  }
}

class NewAudioMonitorWorker(
  appContext: Context,
  params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

  override suspend fun doWork(): Result {
    val repo = UserPreferencesRepository.getInstance(applicationContext)
    val settings = repo.notificationSettingsFlow.first()
    if (!settings.enabled || !MediaStoreRepository.hasAudioPermission(applicationContext)) {
      return Result.success()
    }
    val tracks = MediaStoreRepository.scanAudio(applicationContext)
    NewAudioNotificationHelper.syncAndNotifyIfNeeded(applicationContext, tracks)
    return Result.success()
  }
}

object NewAudioMonitorScheduler {

  private const val WORK_NAME = "sonva_new_audio_monitor_work"

  fun syncSchedule(context: Context, enabled: Boolean) {
    val wm = WorkManager.getInstance(context.applicationContext)
    if (!enabled) {
      wm.cancelUniqueWork(WORK_NAME)
      return
    }
    val request = PeriodicWorkRequestBuilder<NewAudioMonitorWorker>(15, TimeUnit.MINUTES)
      .build()
    wm.enqueueUniquePeriodicWork(
      WORK_NAME,
      ExistingPeriodicWorkPolicy.UPDATE,
      request,
    )
  }
}
