package com.example.data.aura

import android.content.Context
import com.example.data.model.AudioTrack
import com.example.data.preferences.UserPreferencesRepository
import com.example.playback.events.PauseOrigin
import com.example.playback.events.SonvaDomainEvent
import com.example.playback.events.SonvaEventBus
import com.example.playback.events.TransitionReason
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Local-only Aura Foundation repository responsible for:
 * 1. Observing [SonvaEventBus] when user privacy learning toggle is active.
 * 2. Filtering transient noise (<10s accidental pauses) while preserving genuine sessions & skips.
 * 3. Persisting bounded events (`MAX_EVENTS = 500`) and listening sessions (`MAX_SESSIONS = 150`).
 * 4. Providing atomic full reset / pause controls.
 */
class AuraRepository internal constructor(
  private val db: AuraDatabase,
  private val prefs: UserPreferencesRepository,
  dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
  private val scope = CoroutineScope(SupervisorJob() + dispatcher)
  private val writeLock = Mutex()

  private var collectorJob: Job? = null
  private var activeSession: AuraSessionEntity? = null

  private val _isCollecting = MutableStateFlow(false)
  val isCollecting: StateFlow<Boolean> = _isCollecting.asStateFlow()

  val learningEnabledFlow: Flow<Boolean> = prefs.auraLearningEnabledFlow.distinctUntilChanged()
  val dismissedSuggestionKeysFlow: Flow<Set<String>> = prefs.dismissedAuraSuggestionKeysFlow

  val recentEventsFlow: Flow<List<AuraEventEntity>> = db.eventDao().observeRecent(AuraDatabase.MAX_EVENTS)
  val recentSessionsFlow: Flow<List<AuraSessionEntity>> = db.sessionDao().observeRecent(AuraDatabase.MAX_SESSIONS)

  val statsSnapshotFlow: StateFlow<AuraStatsSnapshot> = combine(
    recentEventsFlow,
    recentSessionsFlow,
    prefs.favoriteIdsFlow,
  ) { events, sessions, favs ->
    AuraTimeAnalyzer.analyzeStats(
      events = events,
      sessions = sessions,
      favoriteIds = favs,
      allTracks = emptyList(),
    )
  }.stateIn(scope, SharingStarted.WhileSubscribed(5_000L), AuraStatsSnapshot())

  fun startCollectorIfNeeded() {
    synchronized(this) {
      if (collectorJob?.isActive == true) return
      _isCollecting.value = true
      collectorJob = scope.launch {
        SonvaEventBus.events.collect { event ->
          handleIncomingEvent(event)
        }
      }
    }
  }

  suspend fun handleIncomingEvent(event: SonvaDomainEvent) {
    val enabled = runCatching { prefs.auraLearningEnabledFlow.first() }.getOrDefault(true)
    if (!enabled) return

    writeLock.withLock {
      val stillEnabled = runCatching { prefs.auraLearningEnabledFlow.first() }.getOrDefault(true)
      if (!stillEnabled) return@withLock

      val (hour, dayOfWeek, isWeekend) = AuraTimeAnalyzer.timeFieldsFor(event.timestampMs)

      when (event) {
        is SonvaDomainEvent.TrackEndedOrTransitioned -> {
          // Drop transient accidental pauses under 10 seconds so they never pollute history
          val isBriefPause = event.reason == TransitionReason.PAUSED &&
            event.listenedMs < MIN_PAUSE_RECORD_MS
          if (isBriefPause || event.trackId.isBlank()) {
            return@withLock
          }
          val entity = AuraEventEntity(
            eventType = AuraEventTypes.TRACK_SESSION,
            mediaId = event.trackId,
            artist = event.artist,
            title = event.title,
            reasonOrDetail = event.reason.name,
            pauseOrigin = event.pauseOrigin.name,
            listenedMs = event.listenedMs.coerceAtLeast(0L),
            durationMs = event.durationMs.coerceAtLeast(0L),
            completionRatio = event.completionRatio.coerceIn(0f, 1f),
            timestampMs = event.timestampMs,
            hourOfDay = hour,
            dayOfWeek = dayOfWeek,
            isWeekend = isWeekend,
          )
          db.eventDao().insert(entity)
          db.eventDao().pruneOldest(AuraDatabase.MAX_EVENTS)
          updateListeningSessionLocked(entity)
        }

        is SonvaDomainEvent.FavoriteToggled -> {
          if (event.trackId.isBlank()) return@withLock
          db.eventDao().insert(
            AuraEventEntity(
              eventType = AuraEventTypes.FAVORITE_TOGGLE,
              mediaId = event.trackId,
              reasonOrDetail = if (event.isFavorite) "FAV_ON" else "FAV_OFF",
              timestampMs = event.timestampMs,
              hourOfDay = hour,
              dayOfWeek = dayOfWeek,
              isWeekend = isWeekend,
            )
          )
          db.eventDao().pruneOldest(AuraDatabase.MAX_EVENTS)
        }

        is SonvaDomainEvent.AudioProfileApplied -> {
          if (event.profileId == null) return@withLock
          db.eventDao().insert(
            AuraEventEntity(
              eventType = AuraEventTypes.PROFILE_APPLIED,
              reasonOrDetail = event.profileName.orEmpty(),
              deviceKey = event.outputDeviceKey.orEmpty(),
              profileId = event.profileId,
              timestampMs = event.timestampMs,
              hourOfDay = hour,
              dayOfWeek = dayOfWeek,
              isWeekend = isWeekend,
            )
          )
          db.eventDao().pruneOldest(AuraDatabase.MAX_EVENTS)
        }

        is SonvaDomainEvent.OutputDeviceChanged -> {
          if (event.deviceKey.isBlank()) return@withLock
          db.eventDao().insert(
            AuraEventEntity(
              eventType = AuraEventTypes.DEVICE_CHANGED,
              title = event.label,
              reasonOrDetail = event.deviceType,
              deviceKey = event.deviceKey,
              timestampMs = event.timestampMs,
              hourOfDay = hour,
              dayOfWeek = dayOfWeek,
              isWeekend = isWeekend,
            )
          )
          db.eventDao().pruneOldest(AuraDatabase.MAX_EVENTS)
        }

        is SonvaDomainEvent.VideoSessionRecorded -> {
          if (event.videoId.isBlank() || (event.watchedMs < MIN_VIDEO_RECORD_MS && !event.completed)) {
            return@withLock
          }
          db.eventDao().insert(
            AuraEventEntity(
              eventType = AuraEventTypes.VIDEO_SESSION,
              mediaId = event.videoId,
              title = event.title,
              reasonOrDetail = if (event.completed) "COMPLETED" else "PARTIAL",
              listenedMs = event.watchedMs.coerceAtLeast(0L),
              durationMs = event.durationMs.coerceAtLeast(0L),
              completionRatio = if (event.durationMs > 0L) {
                (event.watchedMs.toFloat() / event.durationMs.toFloat()).coerceIn(0f, 1f)
              } else 0f,
              timestampMs = event.timestampMs,
              hourOfDay = hour,
              dayOfWeek = dayOfWeek,
              isWeekend = isWeekend,
            )
          )
          db.eventDao().pruneOldest(AuraDatabase.MAX_EVENTS)
        }

        is SonvaDomainEvent.ScreenVisited -> {
          if (event.routeName.isBlank() || event.routeName == "private") return@withLock
          db.eventDao().insert(
            AuraEventEntity(
              eventType = AuraEventTypes.SCREEN_VISIT,
              reasonOrDetail = event.routeName,
              timestampMs = event.timestampMs,
              hourOfDay = hour,
              dayOfWeek = dayOfWeek,
              isWeekend = isWeekend,
            )
          )
          db.eventDao().pruneOldest(AuraDatabase.MAX_EVENTS)
        }

        is SonvaDomainEvent.MediaLibrarySynced -> {
          db.eventDao().insert(
            AuraEventEntity(
              eventType = AuraEventTypes.LIBRARY_SYNC,
              reasonOrDetail = "${event.audioCount}:${event.videoCount}",
              timestampMs = event.timestampMs,
              hourOfDay = hour,
              dayOfWeek = dayOfWeek,
              isWeekend = isWeekend,
            )
          )
          db.eventDao().pruneOldest(AuraDatabase.MAX_EVENTS)
        }

        is SonvaDomainEvent.TrackStarted -> {
          // TrackStarted marks active playback intent without creating duplicate Room rows;
          // TrackEndedOrTransitioned captures verified play duration & outcome cleanly.
        }
      }
    }
  }

  private suspend fun updateListeningSessionLocked(ev: AuraEventEntity) {
    val isComplete = ev.reasonOrDetail == TransitionReason.COMPLETED.name || ev.completionRatio >= 0.85f
    val isSkip = ev.reasonOrDetail == TransitionReason.MANUAL_SKIP.name && ev.completionRatio < 0.25f

    val latest = activeSession ?: db.sessionDao().latest()
    val withinGap = latest != null && (ev.timestampMs - latest.endedAtMs) in 0L..SESSION_GAP_MS

    if (withinGap) {
      val updated = latest.copy(
        endedAtMs = ev.timestampMs.coerceAtLeast(latest.endedAtMs),
        totalListenedMs = latest.totalListenedMs + ev.listenedMs.coerceAtLeast(0L),
        tracksPlayed = latest.tracksPlayed + 1,
        tracksCompleted = latest.tracksCompleted + if (isComplete) 1 else 0,
        tracksSkipped = latest.tracksSkipped + if (isSkip) 1 else 0,
      )
      db.sessionDao().update(updated)
      activeSession = updated
    } else {
      val created = AuraSessionEntity(
        startedAtMs = (ev.timestampMs - ev.listenedMs).coerceAtLeast(0L),
        endedAtMs = ev.timestampMs,
        totalListenedMs = ev.listenedMs.coerceAtLeast(0L),
        tracksPlayed = 1,
        tracksCompleted = if (isComplete) 1 else 0,
        tracksSkipped = if (isSkip) 1 else 0,
        hourOfDay = ev.hourOfDay,
        isWeekend = ev.isWeekend,
      )
      val id = db.sessionDao().insert(created)
      activeSession = created.copy(id = id)
      db.sessionDao().pruneOldest(AuraDatabase.MAX_SESSIONS)
    }
  }

  suspend fun setLearningEnabled(enabled: Boolean) {
    prefs.setAuraLearningEnabled(enabled)
  }

  suspend fun dismissSuggestion(key: String) {
    prefs.dismissAuraSuggestion(key)
  }

  suspend fun clearAllAuraData() {
    writeLock.withLock {
      activeSession = null
      db.eventDao().clearAll()
      db.sessionDao().clearAll()
      prefs.clearAuraPreferences()
    }
  }

  fun computeStats(
    events: List<AuraEventEntity>,
    sessions: List<AuraSessionEntity>,
    favoriteIds: Set<String>,
    allTracks: List<AudioTrack>,
  ): AuraStatsSnapshot = AuraTimeAnalyzer.analyzeStats(events, sessions, favoriteIds, allTracks)

  companion object {
    const val MIN_PAUSE_RECORD_MS = 10_000L
    const val MIN_VIDEO_RECORD_MS = 3_000L
    const val SESSION_GAP_MS = 15 * 60_000L

    @Volatile
    private var INSTANCE: AuraRepository? = null

    fun getInstance(context: Context): AuraRepository {
      return INSTANCE ?: synchronized(this) {
        INSTANCE ?: AuraRepository(
          db = AuraDatabase.getInstance(context.applicationContext),
          prefs = UserPreferencesRepository.getInstance(context.applicationContext),
        ).also { INSTANCE = it }
      }
    }
  }
}
