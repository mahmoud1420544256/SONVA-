package com.example.playback

import android.content.Context
import android.content.Intent
import android.media.audiofx.BassBoost
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer
import android.media.audiofx.Virtualizer
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.annotation.RequiresApi
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.session.MediaSession
import com.example.data.model.AudioTrack
import com.example.data.model.BassBoostMode
import com.example.data.model.EqualizerState
import com.example.data.model.PlaybackBehaviorSettings
import com.example.data.model.PlaybackSnapshot
import com.example.data.model.QueueEntry
import com.example.data.model.QueueEntryOrigin
import com.example.data.model.QueueSource
import com.example.data.preferences.MediaPreferences
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.pegel.PegelSettings
import com.example.data.pegel.PegelSettingsStore
import com.example.data.pegel.SonvaPegelDatabase
import com.example.data.pegel.SonvaPegelRepository
import com.example.playback.device.AutoApplyState
import com.example.playback.device.OutputDevice
import com.example.playback.device.SonvaAutoApply
import com.example.playback.device.SonvaDeviceWatcher
import com.example.playback.device.SonvaHeadphoneCatalog
import com.example.playback.events.PauseOrigin
import com.example.playback.events.SonvaDomainEvent
import com.example.playback.events.SonvaEventBus
import com.example.playback.events.TransitionReason
import com.example.playback.pegel.ReverbRoom
import com.example.playback.pegel.SoundState
import com.example.playback.pegel.Tuning
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Central audio engine coordinator holding the Media3 ExoPlayer, MediaSession, Equalizer,
 * BassBoost, Virtualizer, Visualizer FFT engine, and reactive playback state.
 */
object MediaEngineHolder {

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val mainHandler = Handler(Looper.getMainLooper())

  @Volatile var appContext: Context? = null
    private set
  @Volatile var player: ExoPlayer? = null
    private set
  @Volatile var mediaSession: MediaSession? = null
    private set

  private var dynamicsProcessing: Any? = null
  private var equalizer: Equalizer? = null
  private var bassBoost: BassBoost? = null
  private var virtualizer: Virtualizer? = null
  val visualizerEngine = AndroidVisualizerEngine()

  val pegelCoordinator = PegelAudioCoordinator(externalReverbManaged = true)
  val pegelStatus: StateFlow<PegelRuntimeStatus> = pegelCoordinator.status

  @OptIn(UnstableApi::class)
  val dspAudioProcessor = SonvaDspAudioProcessor()

  @OptIn(UnstableApi::class)
  val pcmTapProcessor = SonvaPcmTapProcessor { samples, sampleRateHz ->
    visualizerEngine.onPcmSamples(samples, sampleRateHz)
  }

  @OptIn(UnstableApi::class)
  val reverbProcessor = SonvaReverbAudioProcessor()

  @OptIn(UnstableApi::class)
  val masterVolumeProcessor = SonvaMasterVolumeAudioProcessor()

  private val preEqCutoffsHz = floatArrayOf(
    45f, 90f, 180f, 355f, 710f, 1415f, 2830f, 5650f, 11300f, 20000f,
  )

  private var currentEqState = EqualizerState()
  @Volatile private var currentSoundState = SoundState()
  @Volatile private var currentPegelSettings = PegelSettings()
  @Volatile private var currentActiveProfileId: Long? = null

  private var pegelSettingsStore: PegelSettingsStore? = null
  private var pegelRepository: SonvaPegelRepository? = null
  private var deviceWatcher: SonvaDeviceWatcher? = null
  private var autoApply: SonvaAutoApply? = null
  @Volatile private var headphoneCatalog: SonvaHeadphoneCatalog? = null
  private var deviceWatcherJob: Job? = null
  private var playerListener: Player.Listener? = null

  private val _activeOutputDevice = MutableStateFlow<OutputDevice?>(null)
  val activeOutputDevice: StateFlow<OutputDevice?> = _activeOutputDevice.asStateFlow()

  private val _autoApplyState = MutableStateFlow(AutoApplyState())
  val autoApplyState: StateFlow<AutoApplyState> = _autoApplyState.asStateFlow()

  private val _masterVolumePercent = MutableStateFlow(PegelSettings.MASTER_VOLUME_DEFAULT_PERCENT)
  val masterVolumePercent: StateFlow<Int> = _masterVolumePercent.asStateFlow()

  @Volatile private var hasDirectDspPipeline = false
  @Volatile private var usePegelOnlyMode = false
  @Volatile private var visualizerRequested = false
  private var queueEntries: List<QueueEntry> = emptyList()
  @Volatile var currentQueueSource: QueueSource = QueueSource.UNKNOWN
    private set
  val currentQueueEntries: List<QueueEntry>
    get() = queueEntries
  private var sessionGeneration: Long = 0L
  private var favoriteIds: MutableSet<String> = mutableSetOf()
  private var repeatMode: Int = 0
  private var shuffleMode: Boolean = false
  private var playbackSpeed: Float = 1.0f
  private var sleepTimerDeadlineMs: Long = 0L
  private var sleepTimerEndOfTrack: Boolean = false
  private var lastRecordedPlayTrackId: String? = null
  private val fallbackAttemptedEntryIds = mutableSetOf<String>()
  private var preservedQueueIndex: Int = 0
  private var preservedQueuePositionMs: Long = 0L
  @Volatile private var pauseOnHeadsetDisconnect: Boolean = true
  @Volatile private var rememberPlaybackPosition: Boolean = true

  @Volatile private var activeListenTrack: AudioTrack? = null
  @Volatile private var activeListenStartWallMs: Long = 0L
  @Volatile private var activeListenAccumulatedMs: Long = 0L
  @Volatile private var pendingTransitionReason: TransitionReason? = null
  @Volatile private var pendingPauseOrigin: PauseOrigin = PauseOrigin.USER
  @Volatile private var lastObservedDeviceKey: String? = null
  @Volatile private var lastEmittedProfileId: Long? = null

  private var onNotificationUpdate: (() -> Unit)? = null

  private val _playbackState = MutableStateFlow(PlaybackSnapshot())
  val playbackState: StateFlow<PlaybackSnapshot> = _playbackState.asStateFlow()

  private val playbackTicker = object : Runnable {
    override fun run() {
      emitPlaybackState()
      if (player?.isPlaying == true) {
        mainHandler.postDelayed(this, 500L)
      }
    }
  }

  private val sleepTicker = object : Runnable {
    override fun run() {
      val deadline = sleepTimerDeadlineMs
      if (deadline <= 0L) return
      val remaining = deadline - android.os.SystemClock.elapsedRealtime()
      if (remaining <= 0L) {
        sleepTimerDeadlineMs = 0L
        pause(isForcedExternal = true)
        emitPlaybackState()
      } else {
        emitPlaybackState()
        mainHandler.postDelayed(this, 1000L)
      }
    }
  }

  fun prepareForAppLaunch(context: Context) {
    val ctx = context.applicationContext
    appContext = ctx
    restoreLastSession(ctx)
  }

  internal fun resetForTesting() {
    mainHandler.removeCallbacks(playbackTicker)
    mainHandler.removeCallbacks(sleepTicker)
    detachFromService(player)
    EchoNotificationLocalizer.resetForTesting(appContext)
    queueEntries = emptyList()
    currentQueueSource = QueueSource.UNKNOWN
    preservedQueueIndex = 0
    preservedQueuePositionMs = 0L
    favoriteIds.clear()
    repeatMode = 0
    shuffleMode = false
    playbackSpeed = 1.0f
    sleepTimerDeadlineMs = 0L
    sleepTimerEndOfTrack = false
    resetListeningTracker()
    lastObservedDeviceKey = null
    lastEmittedProfileId = null
    sessionGeneration++
    emitPlaybackState()
  }

  private fun resetListeningTracker() {
    activeListenTrack = null
    activeListenStartWallMs = 0L
    activeListenAccumulatedMs = 0L
    pendingTransitionReason = null
    pendingPauseOrigin = PauseOrigin.USER
  }

  private fun beginTrackSessionIfNeeded(track: AudioTrack?) {
    if (track == null) return
    val now = System.currentTimeMillis()
    if (activeListenTrack?.id != track.id) {
      activeListenTrack = track
      activeListenAccumulatedMs = 0L
      activeListenStartWallMs = now
      SonvaEventBus.emit(
        SonvaDomainEvent.TrackStarted(
          trackId = track.id,
          artist = track.artist,
          title = track.title,
          durationMs = track.durationMs,
          source = currentQueueSource,
          timestampMs = now,
        )
      )
    } else if (activeListenStartWallMs == 0L) {
      activeListenStartWallMs = now
    }
  }

  private fun flushActiveTrackSession(reason: TransitionReason, pauseOrigin: PauseOrigin = PauseOrigin.USER) {
    val track = activeListenTrack ?: return
    val now = System.currentTimeMillis()
    val runningSlice = if (activeListenStartWallMs > 0L) {
      (now - activeListenStartWallMs).coerceAtLeast(0L)
    } else 0L
    val totalListened = (activeListenAccumulatedMs + runningSlice).coerceAtLeast(0L)
    val durationMs = track.durationMs.coerceAtLeast(0L)
    val ratio = when {
      reason == TransitionReason.COMPLETED -> 1f
      durationMs > 0L -> (totalListened.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
      else -> 0f
    }
    if (totalListened > 0L || reason == TransitionReason.COMPLETED || reason == TransitionReason.MANUAL_SKIP) {
      SonvaEventBus.emit(
        SonvaDomainEvent.TrackEndedOrTransitioned(
          trackId = track.id,
          artist = track.artist,
          title = track.title,
          listenedMs = totalListened,
          durationMs = durationMs,
          completionRatio = ratio,
          reason = reason,
          pauseOrigin = pauseOrigin,
          timestampMs = now,
        )
      )
    }
    activeListenTrack = null
    activeListenStartWallMs = 0L
    activeListenAccumulatedMs = 0L
    pendingPauseOrigin = PauseOrigin.USER
  }

  fun ensureServiceStarted(context: Context) {
    val ctx = context.applicationContext
    appContext = ctx
    if (mediaSession != null) return
    val intent = Intent(ctx, PlaybackService::class.java)
    runCatching {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        ctx.startForegroundService(intent)
      } else {
        ctx.startService(intent)
      }
    }
  }

  @OptIn(UnstableApi::class)
  private fun createConfiguredExoPlayer(context: Context): ExoPlayer {
    val audioAttrs = AudioAttributes.Builder()
      .setUsage(C.USAGE_MEDIA)
      .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
      .build()

    val renderersFactory = object : DefaultRenderersFactory(context) {
      override fun buildAudioSink(
        ctx: Context,
        enableFloatOutput: Boolean,
        enableAudioTrackPlaybackParams: Boolean,
      ): AudioSink {
        return DefaultAudioSink.Builder(ctx)
          .setEnableFloatOutput(enableFloatOutput)
          .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
          .setAudioProcessors(
            arrayOf(
              pcmTapProcessor,
              reverbProcessor,
              masterVolumeProcessor,
            )
          )
          .build()
      }
    }

    return ExoPlayer.Builder(context, renderersFactory)
      .setAudioAttributes(audioAttrs, true)
      .setHandleAudioBecomingNoisy(pauseOnHeadsetDisconnect)
      .build()
  }

  fun applyPlaybackBehavior(settings: PlaybackBehaviorSettings) {
    pauseOnHeadsetDisconnect = settings.pauseOnHeadsetDisconnect
    rememberPlaybackPosition = settings.rememberPlaybackPosition
    mainHandler.post {
      player?.setHandleAudioBecomingNoisy(settings.pauseOnHeadsetDisconnect)
    }
  }

  /**
   * Returns the active [ExoPlayer] or creates and configures it synchronously on the calling
   * thread so user-initiated playback commands never drop while waiting for `PlaybackService`.
   */
  fun getOrCreatePlayer(context: Context): ExoPlayer {
    val ctx = context.applicationContext
    appContext = ctx
    player?.let { return it }

    val created = createConfiguredExoPlayer(ctx)
    configureAttachedPlayer(
      ctx = ctx,
      exoPlayer = created,
      session = mediaSession,
      notificationUpdater = onNotificationUpdate,
      hasPcmTap = true,
      hasDirectDsp = false,
      usePegelOnly = true,
    )
    if (queueEntries.isNotEmpty() && created.mediaItemCount == 0) {
      val safeIdx = preservedQueueIndex.coerceIn(0, queueEntries.lastIndex)
      val safePos = preservedQueuePositionMs.coerceAtLeast(0L)
      created.setMediaItems(queueEntries.map(::buildMediaItem), safeIdx, safePos)
      created.prepare()
      created.playWhenReady = false
      emitPlaybackState()
    }
    return created
  }

  fun attachServiceSession(
    context: Context,
    exoPlayer: ExoPlayer,
    session: MediaSession,
    notificationUpdater: () -> Unit,
  ) {
    val ctx = context.applicationContext
    appContext = ctx
    if (player === exoPlayer) {
      mediaSession = session
      onNotificationUpdate = notificationUpdater
      emitPlaybackState()
      notificationUpdater()
      return
    }
    attach(
      context = ctx,
      exoPlayer = exoPlayer,
      session = session,
      notificationUpdater = notificationUpdater,
      hasPcmTap = true,
      hasDirectDsp = false,
      usePegelOnly = true,
    )
  }

  @OptIn(UnstableApi::class)
  fun attach(
    context: Context,
    exoPlayer: ExoPlayer,
    session: MediaSession,
    notificationUpdater: () -> Unit,
    hasPcmTap: Boolean = false,
    hasDirectDsp: Boolean = false,
    usePegelOnly: Boolean = false,
  ) {
    val ctx = context.applicationContext
    configureAttachedPlayer(
      ctx = ctx,
      exoPlayer = exoPlayer,
      session = session,
      notificationUpdater = notificationUpdater,
      hasPcmTap = hasPcmTap,
      hasDirectDsp = hasDirectDsp,
      usePegelOnly = usePegelOnly,
    )
  }

  @OptIn(UnstableApi::class)
  private fun configureAttachedPlayer(
    ctx: Context,
    exoPlayer: ExoPlayer,
    session: MediaSession?,
    notificationUpdater: (() -> Unit)?,
    hasPcmTap: Boolean,
    hasDirectDsp: Boolean,
    usePegelOnly: Boolean,
  ) {
    playerListener?.let { prev -> runCatching { player?.removeListener(prev) } }
    deviceWatcherJob?.cancel()
    deviceWatcher?.stop()

    appContext = ctx
    player = exoPlayer
    mediaSession = session
    onNotificationUpdate = notificationUpdater
    visualizerEngine.hasPcmPipeline = hasPcmTap
    hasDirectDspPipeline = hasDirectDsp && !usePegelOnly
    usePegelOnlyMode = usePegelOnly

    if (usePegelOnly) {
      val initialVolPercent = currentPegelSettings.masterVolumePercent
      exoPlayer.volume = SonvaMasterVolumeControl.playerVolumeForPercent(initialVolPercent)
      val store = PegelSettingsStore(ctx)
      val pegelRepo = SonvaPegelRepository(
        db = SonvaPegelDatabase.getInstance(ctx),
        store = store,
      )
      pegelSettingsStore = store
      pegelRepository = pegelRepo

      masterVolumeProcessor.setMasterVolumePercent(initialVolPercent)
      _masterVolumePercent.value = initialVolPercent
      syncReverbProcessor()

      pegelCoordinator.initialize(
        packageName = ctx.packageName,
        audioSessionId = exoPlayer.audioSessionId,
        soundState = currentSoundState,
        tuning = currentPegelSettings.tuning,
        sessionPolicy = currentPegelSettings.sessionPolicy,
        frameDurationMs = currentPegelSettings.frameDurationMs,
        masterEnabled = currentPegelSettings.enabled,
        playing = exoPlayer.isPlaying,
      )
    } else {
      syncReverbProcessor()
      dspAudioProcessor.updateState(currentEqState)
    }

    favoriteIds = MediaPreferences.loadFavorites(ctx)
    repeatMode = MediaPreferences.loadRepeatMode(ctx)
    shuffleMode = MediaPreferences.loadShuffleMode(ctx)
    applyModesToPlayer(exoPlayer)

    scope.launch {
      val repo = UserPreferencesRepository.getInstance(ctx)
      repo.ensureMigrated()
      val eq = repo.equalizerStateFlow.first()
      val behavior = runCatching { repo.playbackBehaviorFlow.first() }
        .getOrDefault(PlaybackBehaviorSettings())
      applyPlaybackBehavior(behavior)
      val dsFavs = repo.favoriteIdsFlow.first()
      if (dsFavs.isNotEmpty()) {
        favoriteIds = dsFavs.toMutableSet()
        MediaPreferences.saveFavorites(ctx, favoriteIds)
      } else if (favoriteIds.isNotEmpty()) {
        repo.syncFavorites(favoriteIds)
      }

      if (usePegelOnlyMode) {
        val pegelRepo = pegelRepository ?: SonvaPegelRepository(
          db = SonvaPegelDatabase.getInstance(ctx),
          store = pegelSettingsStore ?: PegelSettingsStore(ctx),
        ).also { pegelRepository = it }
        val store = pegelRepo.store
        pegelSettingsStore = store

        runCatching { pegelRepo.migrateLegacyEqIfNeeded() }
        val snap = store.readSnapshot()
        val volPercent = snap.settings.masterVolumePercent

        val watcher = SonvaDeviceWatcher(ctx, mainHandler)
        val applyEngine = SonvaAutoApply(
          repository = pegelRepo,
          catalogProvider = { getHeadphoneCatalog(ctx) },
          onApplySoundState = { nextSound, profileId ->
            mainHandler.post {
              currentSoundState = nextSound.normalized()
              currentActiveProfileId = profileId
              syncReverbProcessor()
              pegelCoordinator.updateSoundState(currentSoundState)
            }
          },
        )
        deviceWatcher = watcher
        autoApply = applyEngine

        mainHandler.post {
          if (player !== exoPlayer) return@post
          currentEqState = eq
          currentPegelSettings = snap.settings
          currentSoundState = snap.working
          currentActiveProfileId = snap.activeProfileId
          masterVolumeProcessor.setMasterVolumePercent(volPercent)
          _masterVolumePercent.value = volPercent
          syncReverbProcessor()
          exoPlayer.volume = SonvaMasterVolumeControl.playerVolumeForPercent(volPercent)

          pegelCoordinator.initialize(
            packageName = ctx.packageName,
            audioSessionId = exoPlayer.audioSessionId,
            soundState = snap.working,
            tuning = snap.settings.tuning,
            sessionPolicy = snap.settings.sessionPolicy,
            frameDurationMs = snap.settings.frameDurationMs,
            masterEnabled = snap.settings.enabled,
            playing = exoPlayer.isPlaying,
          )
          syncVisualizerPipeline()
          emitPlaybackState()
        }

        watcher.start()
        deviceWatcherJob = scope.launch {
          watcher.activeDevice.collect { device ->
            _activeOutputDevice.value = device
            if (device != null && device.key != lastObservedDeviceKey) {
              lastObservedDeviceKey = device.key
              SonvaEventBus.emit(
                SonvaDomainEvent.OutputDeviceChanged(
                  deviceKey = device.key,
                  deviceType = device.kind.name,
                  label = device.label,
                )
              )
            }
            val nextAutoState = applyEngine.onActiveDeviceChanged(device)
            _autoApplyState.value = nextAutoState
          }
        }
      } else {
        mainHandler.post {
          if (player !== exoPlayer) return@post
          currentEqState = eq
          exoPlayer.volume = resolvedPlayerVolume(usePegelOnlyMode, eq)
          dspAudioProcessor.updateState(eq)
          attachAudioEffects(exoPlayer.audioSessionId)
          emitPlaybackState()
        }
      }
    }

    val listener = object : Player.Listener {
      override fun onAudioSessionIdChanged(audioSessionId: Int) {
        if (usePegelOnlyMode) {
          pegelCoordinator.onAudioSessionIdChanged(audioSessionId)
          syncVisualizerPipeline()
        } else {
          attachAudioEffects(audioSessionId)
        }
      }

      override fun onIsPlayingChanged(isPlaying: Boolean) {
        if (usePegelOnlyMode) {
          pegelCoordinator.onPlayingChanged(isPlaying)
        }
        mainHandler.removeCallbacks(playbackTicker)
        if (isPlaying) {
          VideoPlaybackEngine.pauseIfPlaying()
          mainHandler.post(playbackTicker)
          val current = currentTrackOrNull()
          pendingPauseOrigin = PauseOrigin.USER
          beginTrackSessionIfNeeded(current)
          if (current != null && current.id != lastRecordedPlayTrackId) {
            lastRecordedPlayTrackId = current.id
            scope.launch {
              UserPreferencesRepository.getInstance(ctx).recordTrackPlayed(current.id)
            }
          }
        } else {
          persistPlaybackProgress()
          visualizerEngine.resetToZero()
          if (exoPlayer.playbackState != Player.STATE_ENDED && activeListenTrack != null) {
            flushActiveTrackSession(
              reason = TransitionReason.PAUSED,
              pauseOrigin = pendingPauseOrigin,
            )
          }
        }
        syncVisualizerPipeline()
        emitPlaybackState()
        onNotificationUpdate?.invoke()
      }

      override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        persistPlaybackProgress()
        val outgoing = activeListenTrack
        val nextTrack = currentTrackOrNull()
        if (outgoing != null && outgoing.id != nextTrack?.id) {
          val resolvedReason = when (reason) {
            Player.MEDIA_ITEM_TRANSITION_REASON_AUTO -> TransitionReason.COMPLETED
            else -> pendingTransitionReason ?: TransitionReason.MANUAL_SWITCH
          }
          flushActiveTrackSession(resolvedReason, PauseOrigin.USER)
          pendingTransitionReason = null
        }
        if (sleepTimerEndOfTrack && reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
          sleepTimerEndOfTrack = false
          pendingPauseOrigin = PauseOrigin.FORCED_EXTERNAL
          exoPlayer.pause()
        }
        if (nextTrack != null && exoPlayer.isPlaying) {
          beginTrackSessionIfNeeded(nextTrack)
          if (nextTrack.id != lastRecordedPlayTrackId) {
            lastRecordedPlayTrackId = nextTrack.id
            scope.launch {
              UserPreferencesRepository.getInstance(ctx).recordTrackPlayed(nextTrack.id)
            }
          }
        }
        emitPlaybackState()
        onNotificationUpdate?.invoke()
      }

      override fun onPlaybackStateChanged(playbackState: Int) {
        if (playbackState == Player.STATE_ENDED) {
          sleepTimerEndOfTrack = false
          flushActiveTrackSession(TransitionReason.COMPLETED, PauseOrigin.USER)
        }
        if (usePegelOnlyMode) {
          when (playbackState) {
            Player.STATE_ENDED -> pegelCoordinator.onPlaybackEnded()
            Player.STATE_IDLE -> pegelCoordinator.onPlaybackStopped()
            else -> pegelCoordinator.checkControlHealth()
          }
        }
        emitPlaybackState()
        onNotificationUpdate?.invoke()
      }

      override fun onPlayerError(error: PlaybackException) {
        val idx = exoPlayer.currentMediaItemIndex
        if (idx in queueEntries.indices) {
          val entry = queueEntries[idx]
          if (!fallbackAttemptedEntryIds.contains(entry.entryId)) {
            val currentUri = exoPlayer.getMediaItemAt(idx).localConfiguration?.uri
              ?: resolvePrimaryTrackUri(entry.track)
            val fallbackUri = resolveFallbackTrackUri(entry.track, currentUri)
            if (fallbackUri != null && fallbackUri != Uri.EMPTY) {
              fallbackAttemptedEntryIds.add(entry.entryId)
              val shouldPlay = exoPlayer.playWhenReady
              exoPlayer.replaceMediaItem(idx, buildMediaItem(entry, fallbackUri))
              exoPlayer.seekTo(idx, 0L)
              exoPlayer.prepare()
              exoPlayer.playWhenReady = shouldPlay
              emitPlaybackState()
              onNotificationUpdate?.invoke()
              return
            }
          }
        }
        emitPlaybackState()
        onNotificationUpdate?.invoke()
      }
    }
    playerListener = listener
    exoPlayer.addListener(listener)

    restoreLastSession(ctx)
    emitPlaybackState()
  }

  /**
   * Releases service-owned references cleanly when [PlaybackService.onDestroy] executes so
   * [MediaEngineHolder.player] never retains a released [ExoPlayer] instance.
   */
  fun detachFromService(releasedPlayer: ExoPlayer? = null) {
    mainHandler.removeCallbacks(playbackTicker)
    val active = player
    if (active != null && (releasedPlayer == null || active === releasedPlayer)) {
      preservedQueueIndex = active.currentMediaItemIndex.coerceAtLeast(0)
      preservedQueuePositionMs = active.currentPosition.coerceAtLeast(0L)
    }
    persistPlaybackProgress()
    releaseAudioEffects()
    onNotificationUpdate = null
    mediaSession = null
    if (releasedPlayer == null || player === releasedPlayer) {
      player = null
      emitPlaybackState()
    }
  }

  @OptIn(UnstableApi::class)
  fun releaseAudioEffects() {
    mainHandler.removeCallbacks(playbackTicker)
    deviceWatcherJob?.cancel()
    deviceWatcherJob = null
    deviceWatcher?.stop()
    deviceWatcher = null
    autoApply = null
    playerListener?.let { prev -> runCatching { player?.removeListener(prev) } }
    playerListener = null

    pcmTapProcessor.tapEnabled = false
    reverbProcessor.reset()
    masterVolumeProcessor.reset()
    visualizerEngine.release()
    pegelCoordinator.shutdown()
    releaseDynamicsProcessing()
    runCatching { equalizer?.release() }
    runCatching { bassBoost?.release() }
    runCatching { virtualizer?.release() }
    equalizer = null
    bassBoost = null
    virtualizer = null
  }

  @OptIn(UnstableApi::class)
  private fun syncReverbProcessor() {
    val targetRoom = if (usePegelOnlyMode && currentPegelSettings.enabled) {
      currentSoundState.reverb
    } else {
      ReverbRoom.NONE
    }
    reverbProcessor.setRoom(targetRoom)
  }

  fun setVisualizerActive(active: Boolean) {
    visualizerRequested = active
    syncVisualizerPipeline()
  }

  @OptIn(UnstableApi::class)
  private fun syncVisualizerPipeline() {
    val playing = player?.isPlaying == true
    val eqEnabled = if (usePegelOnlyMode) currentPegelSettings.enabled else currentEqState.enabled
    val effective = visualizerRequested && eqEnabled
    visualizerEngine.setActive(effective)
    pcmTapProcessor.tapEnabled = effective && playing
    if (effective && playing) {
      val sid = player?.audioSessionId ?: 0
      if (sid != 0) visualizerEngine.attach(sid)
    }
  }

  fun getHeadphoneCatalog(context: Context): SonvaHeadphoneCatalog {
    headphoneCatalog?.let { return it }
    return synchronized(this) {
      headphoneCatalog ?: SonvaHeadphoneCatalog.loadFromAssets(context).also { headphoneCatalog = it }
    }
  }

  fun ensurePegelRepository(context: Context): SonvaPegelRepository {
    pegelRepository?.let { return it }
    return synchronized(this) {
      pegelRepository ?: run {
        val ctx = context.applicationContext
        appContext = ctx
        val store = pegelSettingsStore ?: PegelSettingsStore(ctx).also { pegelSettingsStore = it }
        SonvaPegelRepository(
          db = SonvaPegelDatabase.getInstance(ctx),
          store = store,
        ).also { pegelRepository = it }
      }
    }
  }

  fun ensureDeviceWatcher(context: Context): SonvaDeviceWatcher {
    deviceWatcher?.let { return it }
    return synchronized(this) {
      deviceWatcher ?: SonvaDeviceWatcher(context.applicationContext, mainHandler).also {
        it.start()
        deviceWatcher = it
      }
    }
  }

  /**
   * Updates SONVA's independent Master Volume (`0..180%`) live during playback without recreating
   * ExoPlayer, rejecting values outside `0..180%` with [IllegalArgumentException].
   */
  @OptIn(UnstableApi::class)
  fun setMasterVolumePercent(percent: Int, persist: Boolean = true) {
    masterVolumeProcessor.setMasterVolumePercent(percent)
    _masterVolumePercent.value = percent
    currentPegelSettings = currentPegelSettings.copy(masterVolumePercent = percent)
    if (usePegelOnlyMode) {
      player?.volume = SonvaMasterVolumeControl.playerVolumeForPercent(percent)
    }
    if (persist) {
      val store = pegelSettingsStore ?: appContext?.let(::PegelSettingsStore)?.also { pegelSettingsStore = it }
      if (store != null) {
        scope.launch {
          store.writeMasterVolumePercent(percent)
        }
      }
    }
  }

  /**
   * Applies Pegel's full [SoundState] directly without SONVA scaling or truncation.
   */
  fun applySoundState(
    state: SoundState,
    activeProfileId: Long? = currentActiveProfileId,
    persist: Boolean = true,
  ) {
    val clean = state.normalized()
    currentSoundState = clean
    currentActiveProfileId = activeProfileId
    if (activeProfileId != null && activeProfileId != lastEmittedProfileId) {
      lastEmittedProfileId = activeProfileId
      SonvaEventBus.emit(
        SonvaDomainEvent.AudioProfileApplied(
          profileId = activeProfileId,
          outputDeviceKey = _activeOutputDevice.value?.key,
        )
      )
    }
    if (usePegelOnlyMode) {
      player?.volume = SonvaMasterVolumeControl.playerVolumeForPercent(currentPegelSettings.masterVolumePercent)
      syncReverbProcessor()
      pegelCoordinator.updateSoundState(clean)
    }
    if (persist) {
      val store = pegelSettingsStore ?: appContext?.let(::PegelSettingsStore)?.also { pegelSettingsStore = it }
      if (store != null) {
        scope.launch {
          store.writeWorking(clean, activeProfileId)
        }
      }
    }
  }

  /**
   * Applies full [PegelSettings] (master enable, session policy, tuning, frameDurationMs, and
   * masterVolumePercent), recreating DynamicsProcessing chains whenever `frameDurationMs` changes.
   */
  @OptIn(UnstableApi::class)
  fun applyPegelSettings(settings: PegelSettings, persist: Boolean = true) {
    val clean = settings.normalized()
    val previous = currentPegelSettings
    currentPegelSettings = clean

    masterVolumeProcessor.setMasterVolumePercent(clean.masterVolumePercent)
    _masterVolumePercent.value = clean.masterVolumePercent

    if (usePegelOnlyMode) {
      player?.volume = SonvaMasterVolumeControl.playerVolumeForPercent(clean.masterVolumePercent)
      if (clean.frameDurationMs != previous.frameDurationMs) {
        pegelCoordinator.updateFrameDurationMs(clean.frameDurationMs)
      }
      if (clean.sessionPolicy != previous.sessionPolicy) {
        pegelCoordinator.updateSessionPolicy(clean.sessionPolicy)
      }
      if (clean.tuning != previous.tuning) {
        pegelCoordinator.updateTuning(clean.tuning)
      }
      if (clean.enabled != previous.enabled) {
        pegelCoordinator.setMasterEnabled(clean.enabled)
      }
    }
    syncReverbProcessor()
    syncVisualizerPipeline()

    if (persist) {
      val store = pegelSettingsStore ?: appContext?.let(::PegelSettingsStore)?.also { pegelSettingsStore = it }
      if (store != null) {
        scope.launch {
          store.writeSettings(clean)
        }
      }
    }
  }

  fun retryPrivateSession() {
    if (usePegelOnlyMode) {
      pegelCoordinator.retryPrivateSession()
    }
  }

  fun detachPlayers() {
    if (usePegelOnlyMode) {
      pegelCoordinator.detachPlayers()
    }
  }

  /**
   * Synchronizes in-memory DSP, coordinator, and Master Volume state directly from a persisted
   * [com.example.data.pegel.PegelStoredSnapshot] (for example after Discard, Profile Load, or Backup Restore).
   */
  @OptIn(UnstableApi::class)
  fun syncFromRepositorySnapshot(snapshot: com.example.data.pegel.PegelStoredSnapshot) {
    val cleanSettings = snapshot.settings.normalized()
    val cleanSound = snapshot.working.normalized()
    val previousSettings = currentPegelSettings

    currentPegelSettings = cleanSettings
    currentSoundState = cleanSound
    currentActiveProfileId = snapshot.activeProfileId
    if (snapshot.activeProfileId != null && snapshot.activeProfileId != lastEmittedProfileId) {
      lastEmittedProfileId = snapshot.activeProfileId
      SonvaEventBus.emit(
        SonvaDomainEvent.AudioProfileApplied(
          profileId = snapshot.activeProfileId,
          outputDeviceKey = _activeOutputDevice.value?.key,
        )
      )
    }

    masterVolumeProcessor.setMasterVolumePercent(cleanSettings.masterVolumePercent)
    _masterVolumePercent.value = cleanSettings.masterVolumePercent

    if (usePegelOnlyMode) {
      player?.volume = SonvaMasterVolumeControl.playerVolumeForPercent(cleanSettings.masterVolumePercent)
      if (cleanSettings.frameDurationMs != previousSettings.frameDurationMs) {
        pegelCoordinator.updateFrameDurationMs(cleanSettings.frameDurationMs)
      }
      if (cleanSettings.sessionPolicy != previousSettings.sessionPolicy) {
        pegelCoordinator.updateSessionPolicy(cleanSettings.sessionPolicy)
      }
      pegelCoordinator.updateSoundAndTuning(
        soundState = cleanSound,
        tuning = cleanSettings.tuning,
        masterEnabled = cleanSettings.enabled,
      )
    }
    syncReverbProcessor()
    syncVisualizerPipeline()
  }

  internal fun resolvedPlayerVolume(usePegelOnly: Boolean, state: EqualizerState): Float =
    resolveSonvaPlayerVolume(usePegelOnly, state)

  /**
   * Legacy UI bridge invoked by the pre-Phase-3 `EqualizerScreen` / `SonvaPlayerViewModel`.
   */
  @OptIn(UnstableApi::class)
  fun applyEqualizerState(state: EqualizerState, persist: Boolean = true) {
    currentEqState = state
    player?.volume = if (usePegelOnlyMode) {
      SonvaMasterVolumeControl.playerVolumeForPercent(currentPegelSettings.masterVolumePercent)
    } else {
      resolveSonvaPlayerVolume(usePegelOnly = false, state = state)
    }
    if (usePegelOnlyMode) {
      val (mappedSound, mappedTuning) = SonvaLegacyEqAdapter.toPegelInputs(
        state = state,
        loudnessOn = currentSoundState.loudnessOn,
        loudnessStrength = currentSoundState.loudnessStrength,
        reverb = currentSoundState.reverb,
        tuningOverride = currentPegelSettings.tuning,
      )
      val preservedSound = mappedSound.copy(balance = currentSoundState.balance).normalized()
      currentSoundState = preservedSound
      currentPegelSettings = currentPegelSettings.copy(
        enabled = state.enabled,
        tuning = mappedTuning,
      )
      pegelCoordinator.updateSoundAndTuning(
        soundState = preservedSound,
        tuning = mappedTuning,
        masterEnabled = state.enabled,
      )
      if (persist) {
        val store = pegelSettingsStore ?: appContext?.let(::PegelSettingsStore)?.also { pegelSettingsStore = it }
        if (store != null) {
          val settingsSnapshot = currentPegelSettings
          val profileIdSnapshot = currentActiveProfileId
          scope.launch {
            store.writeSettings(settingsSnapshot)
            store.writeWorking(preservedSound, profileIdSnapshot)
          }
        }
      }
    } else {
      dspAudioProcessor.updateState(state)
      if (!hasDirectDspPipeline) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
          (dynamicsProcessing as? DynamicsProcessing)?.let { dp ->
            applyDynamicsProcessingBands(dp, state)
          }
        }
        equalizer?.let { applyEqualizerBands(it, state) }
        applyBassBoost(state)
        applyVirtualizer(state)
      }
    }

    syncReverbProcessor()
    syncVisualizerPipeline()

    if (persist) {
      appContext?.let { ctx ->
        scope.launch {
          UserPreferencesRepository.getInstance(ctx).saveEqualizerState(state)
        }
      }
    }
  }

  private fun attachAudioEffects(audioSessionId: Int) {
    if (usePegelOnlyMode) return
    if (audioSessionId == 0) return
    releaseDynamicsProcessing()
    runCatching { equalizer?.release() }
    runCatching { bassBoost?.release() }
    runCatching { virtualizer?.release() }
    equalizer = null
    bassBoost = null
    virtualizer = null

    if (hasDirectDspPipeline) {
      player?.volume = if (currentEqState.enabled) currentEqState.masterVolume.coerceIn(0f, 1f) else 1f
      syncVisualizerPipeline()
      return
    }

    val usingDynamicsProcessing = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
      attachDynamicsProcessing(audioSessionId, currentEqState)
    } else {
      false
    }

    if (!usingDynamicsProcessing) {
      runCatching {
        equalizer = Equalizer(0, audioSessionId).apply {
          enabled = currentEqState.enabled
          applyEqualizerBands(this, currentEqState)
        }
      }
      runCatching {
        bassBoost = BassBoost(0, audioSessionId).apply {
          enabled = currentEqState.enabled
        }
        applyBassBoost(currentEqState)
      }
    }

    runCatching {
      virtualizer = Virtualizer(0, audioSessionId).apply {
        enabled = currentEqState.enabled && currentEqState.virtualizerEnabled
      }
      applyVirtualizer(currentEqState)
    }

    player?.volume = if (currentEqState.enabled) currentEqState.masterVolume.coerceIn(0f, 1f) else 1f
    syncVisualizerPipeline()
  }

  private fun releaseDynamicsProcessing() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
      runCatching { (dynamicsProcessing as? DynamicsProcessing)?.release() }
    }
    dynamicsProcessing = null
  }

  @RequiresApi(Build.VERSION_CODES.P)
  private fun attachDynamicsProcessing(audioSessionId: Int, state: EqualizerState): Boolean {
    return runCatching {
      val config = DynamicsProcessing.Config.Builder(
        DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
        2,
        true,   // PreEQ: 10-band EQ + directional Bass/Treble curve
        10,
        true,   // MBC: 3-band compressor isolating bass punch without pumping mids/highs
        3,
        true,   // PostEQ: 2-band anti-mud low-mid clarity trim
        2,
        true,   // Limiter: peak ceiling protection
      ).build()
      val dp = DynamicsProcessing(0, audioSessionId, config).apply {
        enabled = state.enabled
      }
      applyDynamicsProcessingBands(dp, state)
      dynamicsProcessing = dp
      true
    }.getOrDefault(false)
  }

  @RequiresApi(Build.VERSION_CODES.P)
  private fun applyDynamicsProcessingBands(dp: DynamicsProcessing, state: EqualizerState) {
    runCatching {
      dp.enabled = state.enabled

      // 0. Headroom InputGain compensation so boosted bass stays crisp and undistorted
      val bassDrive = state.bassDb.coerceIn(0f, 10f)
      val trebleDrive = state.trebleDb.coerceAtLeast(0f)
      val inputGainDb = if (state.enabled && (bassDrive > 0.5f || trebleDrive > 2f)) {
        -(bassDrive * 0.28f + trebleDrive * 0.12f).coerceIn(0f, 3.0f)
      } else {
        0f
      }
      dp.setInputGainAllChannelsTo(inputGainDb)

      // 1. PreEQ: 10 bands combining user faders + BassBoostMode curve + treble tilt
      val bands = EqualizerState.effectiveBandsDb(state)
      val preEq = DynamicsProcessing.Eq(true, state.enabled, 10)
      for (i in 0 until 10) {
        preEq.setBand(i, DynamicsProcessing.EqBand(state.enabled, preEqCutoffsHz[i], bands[i]))
      }
      dp.setPreEqAllChannelsTo(preEq)

      // 2. MBC: compress & tighten low frequencies only, keeping mids/vocals and highs untouched
      val bassActive = state.enabled && bassDrive > 0.1f
      val bassCutoffHz = when (state.bassMode) {
        BassBoostMode.DEEP -> 120f
        BassBoostMode.WARM -> 150f
        BassBoostMode.PUNCHY -> 185f
      }
      val mbc = DynamicsProcessing.Mbc(true, bassActive, 3)
      mbc.setBand(
        0,
        DynamicsProcessing.MbcBand(
          bassActive,
          bassCutoffHz,
          4f,     // fast attack preserves transient snap
          95f,    // smooth release
          if (bassActive) 2.5f else 1f,
          -15f,   // threshold dBFS
          6f,     // soft knee
          -90f,   // noise gate
          1f,     // expander ratio
          if (bassActive) (bassDrive * 0.22f).coerceIn(0f, 2.2f) else 0f,
          0f,
        ),
      )
      mbc.setBand(
        1,
        DynamicsProcessing.MbcBand(false, 3200f, 10f, 100f, 1f, 0f, 0f, -90f, 1f, 0f, 0f),
      )
      mbc.setBand(
        2,
        DynamicsProcessing.MbcBand(false, 20000f, 10f, 100f, 1f, 0f, 0f, -90f, 1f, 0f, 0f),
      )
      dp.setMbcAllChannelsTo(mbc)

      // 3. PostEQ: subtle anti-mud trim below 240Hz when Bass Booster is elevated
      val mudTrimDb = if (state.enabled && bassDrive > 1.5f) {
        -((bassDrive - 1.5f) * 0.24f).coerceIn(0f, 2.0f)
      } else {
        0f
      }
      val postEq = DynamicsProcessing.Eq(true, state.enabled && mudTrimDb < -0.05f, 2)
      postEq.setBand(0, DynamicsProcessing.EqBand(mudTrimDb < -0.05f, 240f, mudTrimDb))
      postEq.setBand(1, DynamicsProcessing.EqBand(false, 20000f, 0f))
      dp.setPostEqAllChannelsTo(postEq)

      // 4. Master anti-clipping Limiter
      val limiter = DynamicsProcessing.Limiter(
        true,
        state.enabled,
        0,
        2f,
        60f,
        10f,
        -1.2f,
        0f,
      )
      dp.setLimiterAllChannelsTo(limiter)
    }
  }

  private fun applyBassBoost(state: EqualizerState) {
    val boost = bassBoost ?: return
    runCatching {
      boost.enabled = state.enabled && state.bassDb > 0.1f
      val strength = ((state.bassDb.coerceIn(0f, 10f) / 10f) * 1000f)
        .roundToInt()
        .coerceIn(0, 1000)
        .toShort()
      if (boost.strengthSupported) boost.setStrength(strength)
    }
  }

  private fun applyVirtualizer(state: EqualizerState) {
    val virt = virtualizer ?: return
    runCatching {
      virt.enabled = state.enabled && state.virtualizerEnabled
      val strength = ((state.virtualBass.coerceIn(0f, 10f) / 10f) * 1000f)
        .roundToInt()
        .coerceIn(0, 1000)
        .toShort()
      if (virt.strengthSupported) virt.setStrength(strength)
    }
  }

  private fun applyEqualizerBands(eq: Equalizer, state: EqualizerState) {
    runCatching {
      eq.enabled = state.enabled
      val minMb = eq.bandLevelRange[0].toFloat()
      val maxMb = eq.bandLevelRange[1].toFloat()
      val nativeCount = eq.numberOfBands.toInt()
      if (nativeCount <= 0) return@runCatching

      val nativeCenterFreqs = IntArray(nativeCount) { idx -> eq.getCenterFreq(idx.toShort()) / 1000 }
      val mappedBands = mapUiBandsToNativeBands(
        uiBandsDb = state.bandsDb,
        bassDb = state.bassDb,
        trebleDb = state.trebleDb,
        nativeCenterFreqsHz = nativeCenterFreqs,
        bassMode = state.bassMode,
      )
      mappedBands.forEachIndexed { nativeIdx, db ->
        val levelMb = (db * 100f).coerceIn(minMb, maxMb).roundToInt().toShort()
        eq.setBandLevel(nativeIdx.toShort(), levelMb)
      }
    }
  }

  /**
   * Pure mapping function converting SONVA's 10 UI bands (32Hz–16kHz) + bass/treble tilt into
   * the device's N hardware Equalizer bands using nearest logarithmic center frequency aggregation.
   */
  fun mapUiBandsToNativeBands(
    uiBandsDb: List<Float>,
    bassDb: Float,
    trebleDb: Float,
    nativeCenterFreqsHz: IntArray,
    bassMode: BassBoostMode = BassBoostMode.WARM,
  ): List<Float> = EqualizerState.mapUiBandsToNativeBands(
    uiBandsDb = uiBandsDb,
    bassDb = bassDb,
    trebleDb = trebleDb,
    nativeCenterFreqsHz = nativeCenterFreqsHz,
    bassMode = bassMode,
  )

  private fun runOnPlayerLooper(p: ExoPlayer, action: () -> Unit) {
    val looper = p.applicationLooper
    if (Looper.myLooper() == looper) {
      action()
    } else {
      Handler(looper).post(action)
    }
  }

  private fun withEnsuredPlayer(action: (ExoPlayer, Context) -> Unit) {
    val ctx = appContext ?: return
    val existing = player
    if (existing != null) {
      runOnPlayerLooper(existing) {
        if (player === existing) {
          action(existing, ctx)
        } else {
          withEnsuredPlayer(action)
        }
      }
      return
    }
    if (Looper.myLooper() == Looper.getMainLooper()) {
      val created = getOrCreatePlayer(ctx)
      action(created, ctx)
    } else {
      mainHandler.post {
        val created = getOrCreatePlayer(ctx)
        action(created, ctx)
      }
    }
  }

  @OptIn(UnstableApi::class)
  private fun buildMediaItem(
    entry: QueueEntry,
    overrideUri: Uri? = null,
  ): MediaItem {
    val track = entry.track
    val uri = overrideUri ?: buildTrackUri(track)
    val artworkUri = SonvaMediaBitmapLoader.trackArtworkUri(
      context = appContext,
      trackId = track.id,
      albumArtUri = track.albumArtUri,
    )
    return MediaItem.Builder()
      .setMediaId(entry.entryId)
      .setUri(uri)
      .setMediaMetadata(
        MediaMetadata.Builder()
          .setTitle(track.displayTitle)
          .setDisplayTitle(track.displayTitle)
          .setArtist(track.displayArtist)
          .setSubtitle(track.displayArtist)
          .setAlbumTitle(track.album.takeIf { it.isNotBlank() })
          .setArtworkUri(artworkUri)
          .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
          .build()
      )
      .build()
  }

  fun loadQueue(
    tracks: List<AudioTrack>,
    startIndex: Int,
    startPositionMs: Long = 0L,
    autoPlay: Boolean = true,
  ) {
    loadQueue(
      tracks = tracks,
      source = QueueSource.UNKNOWN,
      startIndex = startIndex,
      startPositionMs = startPositionMs,
      autoPlay = autoPlay,
    )
  }

  fun loadQueue(
    tracks: List<AudioTrack>,
    source: QueueSource,
    startIndex: Int,
    startPositionMs: Long = 0L,
    autoPlay: Boolean = true,
  ) {
    if (appContext == null) return
    val gen = ++sessionGeneration
    withEnsuredPlayer { p, ctx ->
      if (player !== p || sessionGeneration != gen) return@withEnsuredPlayer
      if (activeListenTrack != null) {
        flushActiveTrackSession(TransitionReason.MANUAL_SWITCH, PauseOrigin.USER)
      }
      pendingTransitionReason = null
      fallbackAttemptedEntryIds.clear()
      val entries = tracks.map { QueueEntry.fromTrack(it, origin = QueueEntryOrigin.SOURCE_TRACK) }
      queueEntries = entries
      currentQueueSource = source
      val safeIndex = if (entries.isEmpty()) 0 else startIndex.coerceIn(0, entries.lastIndex)
      val safePos = startPositionMs.coerceAtLeast(0L)

      p.setMediaItems(entries.map { buildMediaItem(it) }, safeIndex, safePos)
      p.prepare()
      if (autoPlay) {
        VideoPlaybackEngine.pauseIfPlaying()
      }
      p.playWhenReady = autoPlay

      MediaPreferences.saveQueueSession(ctx, queueEntries, currentQueueSource, safeIndex, safePos)
      if (autoPlay && entries.isNotEmpty()) {
        ensureServiceStarted(ctx)
      }
      emitPlaybackState()
      onNotificationUpdate?.invoke()
    }
  }

  fun playAllFromLibrary(tracks: List<AudioTrack>, source: QueueSource) {
    if (tracks.isEmpty()) return
    if (appContext == null) return
    val gen = ++sessionGeneration
    withEnsuredPlayer { p, ctx ->
      if (player !== p || sessionGeneration != gen) return@withEnsuredPlayer
      if (activeListenTrack != null) {
        flushActiveTrackSession(TransitionReason.MANUAL_SWITCH, PauseOrigin.USER)
      }
      pendingTransitionReason = null
      fallbackAttemptedEntryIds.clear()
      val plan = QueueReorderResolver.resolvePlayAllPlan(source = source, currentRepeatMode = repeatMode)
      shuffleMode = plan.modes.shuffleMode
      repeatMode = plan.modes.repeatMode
      MediaPreferences.saveShuffleMode(ctx, shuffleMode)
      MediaPreferences.saveRepeatMode(ctx, repeatMode)
      applyModesToPlayer(p)

      val entries = tracks.map { QueueEntry.fromTrack(it, origin = QueueEntryOrigin.SOURCE_TRACK) }
      queueEntries = entries
      currentQueueSource = plan.source

      p.setMediaItems(entries.map { buildMediaItem(it) }, plan.modes.startIndex, 0L)
      p.prepare()
      VideoPlaybackEngine.pauseIfPlaying()
      p.playWhenReady = true

      MediaPreferences.saveQueueSession(ctx, queueEntries, plan.source, plan.modes.startIndex, 0L)
      ensureServiceStarted(ctx)
      emitPlaybackState()
      onNotificationUpdate?.invoke()
    }
  }

  fun restoreLastSession(context: Context) {
    val ctx = context.applicationContext
    appContext = ctx
    if (queueEntries.isNotEmpty() || (player?.mediaItemCount ?: 0) > 0) return
    val restoreGen = sessionGeneration
    scope.launch {
      val loadedFavorites = MediaPreferences.loadFavorites(ctx)
      val loadedRepeat = MediaPreferences.loadRepeatMode(ctx)
      val loadedShuffle = MediaPreferences.loadShuffleMode(ctx)
      val outcome = MediaPreferences.loadQueueEntriesReady(ctx)
      val repo = UserPreferencesRepository.getInstance(ctx)
      val behavior = runCatching { repo.playbackBehaviorFlow.first() }
        .getOrDefault(PlaybackBehaviorSettings())
      applyPlaybackBehavior(behavior)
      if (outcome !is MediaPreferences.QueueLoadOutcome.Ready || outcome.entries.isEmpty()) {
        mainHandler.post {
          if (sessionGeneration != restoreGen || queueEntries.isNotEmpty()) return@post
          if (favoriteIds.isEmpty() && loadedFavorites.isNotEmpty()) favoriteIds = loadedFavorites
          repeatMode = loadedRepeat
          shuffleMode = loadedShuffle
          emitPlaybackState()
        }
        return@launch
      }
      val entries = outcome.entries
      val savedSource = MediaPreferences.loadQueueSource(ctx)
      val savedIndex = MediaPreferences.loadIndex(ctx).coerceIn(0, entries.lastIndex)
      val savedPos = if (behavior.rememberPlaybackPosition) {
        MediaPreferences.loadPosition(ctx).coerceAtLeast(0L)
      } else {
        0L
      }

      val libraryOrder = if (savedSource == QueueSource.ALL_SONGS) {
        runCatching {
          repo.ensureMigrated()
          repo.allTracksCustomOrderFlow.first()
        }.getOrDefault(emptyList())
      } else {
        emptyList()
      }

      val (finalEntries, finalIndex) = if (savedSource == QueueSource.ALL_SONGS && libraryOrder.isNotEmpty()) {
        val currentEntryId = entries[savedIndex].entryId
        when (
          val reconciled = QueueReorderResolver.reconcileRestoredQueueWithLibraryOrder(
            entries = entries,
            source = savedSource,
            currentEntryId = currentEntryId,
            libraryOrderIds = libraryOrder,
          )
        ) {
          is QueueReorderResolver.ReconcileResult.Reconciled -> {
            MediaPreferences.saveQueueSessionCommitted(
              context = ctx,
              entries = reconciled.entries,
              source = savedSource,
              index = reconciled.newCurrentIndex,
              positionMs = savedPos,
            )
            reconciled.entries to reconciled.newCurrentIndex
          }
          QueueReorderResolver.ReconcileResult.Unchanged -> entries to savedIndex
        }
      } else {
        entries to savedIndex
      }

      val applyRestored = Runnable {
        if (sessionGeneration != restoreGen || queueEntries.isNotEmpty()) return@Runnable
        if (favoriteIds.isEmpty() && loadedFavorites.isNotEmpty()) favoriteIds = loadedFavorites
        repeatMode = loadedRepeat
        shuffleMode = loadedShuffle
        fallbackAttemptedEntryIds.clear()
        queueEntries = finalEntries
        currentQueueSource = savedSource
        preservedQueueIndex = finalIndex
        preservedQueuePositionMs = savedPos

        val activePlayer = player
        if (activePlayer != null && activePlayer.mediaItemCount == 0) {
          applyModesToPlayer(activePlayer)
          activePlayer.setMediaItems(finalEntries.map { buildMediaItem(it) }, finalIndex, savedPos)
          activePlayer.prepare()
          activePlayer.playWhenReady = false
        }

        emitPlaybackState()
        onNotificationUpdate?.invoke()
      }
      val activePlayer = player
      if (activePlayer != null) {
        runOnPlayerLooper(activePlayer) { applyRestored.run() }
      } else {
        mainHandler.post(applyRestored)
      }
    }
  }

  fun playNext(track: AudioTrack) {
    if (appContext == null) return
    withEnsuredPlayer { p, ctx ->
      if (queueEntries.isEmpty() || p.mediaItemCount == 0) {
        loadQueue(listOf(track), QueueSource.UNKNOWN, 0, 0L, autoPlay = true)
        return@withEnsuredPlayer
      }
      sessionGeneration++
      val insertIndex = (p.currentMediaItemIndex + 1).coerceIn(0, queueEntries.size)
      val injected = QueueEntry.fromTrack(track, origin = QueueEntryOrigin.PLAY_NEXT_INJECTED)
      queueEntries = queueEntries.toMutableList().also { it.add(insertIndex, injected) }

      p.addMediaItem(insertIndex, buildMediaItem(injected))
      MediaPreferences.saveQueueSession(
        context = ctx,
        entries = queueEntries,
        source = currentQueueSource,
        index = p.currentMediaItemIndex.coerceAtLeast(0),
        positionMs = p.currentPosition.coerceAtLeast(0L),
      )
      emitPlaybackState()
      onNotificationUpdate?.invoke()
    }
  }

  fun jumpToQueueIndex(index: Int) {
    if (appContext == null) return
    withEnsuredPlayer { p, ctx ->
      if (index !in queueEntries.indices) return@withEnsuredPlayer
      pendingTransitionReason = TransitionReason.MANUAL_SWITCH
      fallbackAttemptedEntryIds.remove(queueEntries[index].entryId)
      if (p.mediaItemCount != queueEntries.size) {
        if (activeListenTrack != null) {
          flushActiveTrackSession(TransitionReason.MANUAL_SWITCH, PauseOrigin.USER)
        }
        val preservedSource = currentQueueSource
        val preservedEntries = queueEntries
        sessionGeneration++
        p.setMediaItems(preservedEntries.map { buildMediaItem(it) }, index, 0L)
        p.prepare()
        VideoPlaybackEngine.pauseIfPlaying()
        p.playWhenReady = true
        MediaPreferences.saveQueueSession(ctx, preservedEntries, preservedSource, index, 0L)
      } else {
        VideoPlaybackEngine.pauseIfPlaying()
        p.seekTo(index, 0L)
        if (p.playbackState == Player.STATE_IDLE) {
          p.prepare()
        }
        p.play()
        MediaPreferences.saveQueueSession(ctx, queueEntries, currentQueueSource, index, 0L)
      }
      ensureServiceStarted(ctx)
      emitPlaybackState()
      onNotificationUpdate?.invoke()
    }
  }

  fun syncLibraryTrackMove(
    movedTrackId: String,
    newLibraryOrderIds: List<String>,
    onResult: ((Boolean) -> Unit)? = null,
  ) {
    val p = player ?: run {
      onResult?.invoke(false)
      return
    }
    val ctx = appContext ?: run {
      onResult?.invoke(false)
      return
    }
    runOnPlayerLooper(p) {
      if (player !== p) {
        onResult?.invoke(false)
        return@runOnPlayerLooper
      }
      if (!p.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS)) {
        onResult?.invoke(false)
        return@runOnPlayerLooper
      }
      if (p.mediaItemCount != queueEntries.size) {
        onResult?.invoke(false)
        return@runOnPlayerLooper
      }
      val liveCurrentIndex = p.currentMediaItemIndex
      val decision = QueueReorderResolver.resolveLibraryTrackMove(
        queueEntries = queueEntries,
        queueSource = currentQueueSource,
        currentQueueIndex = liveCurrentIndex,
        movedTrackId = movedTrackId,
        newLibraryOrderIds = newLibraryOrderIds,
      )
      when (decision) {
        is QueueReorderResolver.MoveDecision.Ignored -> {
          onResult?.invoke(false)
        }
        is QueueReorderResolver.MoveDecision.Move -> {
          val expectedFromEntry = queueEntries[decision.fromIndex]
          val playerFromId = p.getMediaItemAt(decision.fromIndex).mediaId
          if (playerFromId != expectedFromEntry.entryId) {
            onResult?.invoke(false)
            return@runOnPlayerLooper
          }
          val moved = runCatching {
            p.moveMediaItem(decision.fromIndex, decision.toIndex)
            true
          }.getOrDefault(false)
          if (!moved) {
            onResult?.invoke(false)
            return@runOnPlayerLooper
          }
          val afterIndex = p.currentMediaItemIndex
          if (liveCurrentIndex in queueEntries.indices) {
            val expectedEntryId = queueEntries[liveCurrentIndex].entryId
            if (afterIndex !in decision.updatedEntries.indices ||
              decision.updatedEntries[afterIndex].entryId != expectedEntryId
            ) {
              onResult?.invoke(false)
              return@runOnPlayerLooper
            }
          }
          queueEntries = decision.updatedEntries
          MediaPreferences.saveQueueSession(
            context = ctx,
            entries = queueEntries,
            source = currentQueueSource,
            index = afterIndex.coerceAtLeast(0),
            positionMs = p.currentPosition.coerceAtLeast(0L),
          )
          emitPlaybackState()
          onNotificationUpdate?.invoke()
          onResult?.invoke(true)
        }
      }
    }
  }

  fun togglePlayPause() {
    withEnsuredPlayer { p, ctx ->
      if (p.isPlaying) {
        pendingPauseOrigin = PauseOrigin.USER
        p.pause()
      } else {
        if (p.playbackState == Player.STATE_ENDED && p.mediaItemCount > 0) {
          p.seekTo(0L)
        }
        if (p.playbackState == Player.STATE_IDLE && p.mediaItemCount > 0) {
          p.prepare()
        }
        if (p.mediaItemCount > 0 || queueEntries.isNotEmpty()) {
          ensureServiceStarted(ctx)
        }
        VideoPlaybackEngine.pauseIfPlaying()
        p.play()
      }
      emitPlaybackState()
      onNotificationUpdate?.invoke()
    }
  }

  fun play() {
    withEnsuredPlayer { p, ctx ->
      if (p.playbackState == Player.STATE_ENDED && p.mediaItemCount > 0) {
        p.seekTo(0L)
      }
      if (p.playbackState == Player.STATE_IDLE && p.mediaItemCount > 0) {
        p.prepare()
      }
      if (p.mediaItemCount > 0 || queueEntries.isNotEmpty()) {
        ensureServiceStarted(ctx)
      }
      VideoPlaybackEngine.pauseIfPlaying()
      p.play()
      emitPlaybackState()
      onNotificationUpdate?.invoke()
    }
  }

  @JvmOverloads
  fun pause(isForcedExternal: Boolean = false) {
    pendingPauseOrigin = if (isForcedExternal) PauseOrigin.FORCED_EXTERNAL else PauseOrigin.USER
    player?.pause()
    emitPlaybackState()
    onNotificationUpdate?.invoke()
  }

  fun next() {
    withEnsuredPlayer { p, ctx ->
      pendingTransitionReason = TransitionReason.MANUAL_SKIP
      if (p.hasNextMediaItem()) p.seekToNextMediaItem()
      else if (p.mediaItemCount > 0) p.seekTo(0, 0L)
      if (p.playbackState == Player.STATE_IDLE && p.mediaItemCount > 0) {
        p.prepare()
      }
      if (p.mediaItemCount > 0 || queueEntries.isNotEmpty()) {
        ensureServiceStarted(ctx)
      }
      VideoPlaybackEngine.pauseIfPlaying()
      p.play()
      emitPlaybackState()
      onNotificationUpdate?.invoke()
    }
  }

  fun previous() {
    withEnsuredPlayer { p, ctx ->
      if (p.currentPosition > 3000L) {
        p.seekTo(0L)
      } else {
        pendingTransitionReason = TransitionReason.MANUAL_SKIP
        if (p.hasPreviousMediaItem()) {
          p.seekToPreviousMediaItem()
        } else if (p.mediaItemCount > 0) {
          p.seekTo(p.mediaItemCount - 1, 0L)
        }
      }
      if (p.playbackState == Player.STATE_IDLE && p.mediaItemCount > 0) {
        p.prepare()
      }
      if (p.mediaItemCount > 0 || queueEntries.isNotEmpty()) {
        ensureServiceStarted(ctx)
      }
      VideoPlaybackEngine.pauseIfPlaying()
      p.play()
      emitPlaybackState()
      onNotificationUpdate?.invoke()
    }
  }

  fun seekTo(positionMs: Long) {
    val p = player ?: return
    p.seekTo(positionMs.coerceAtLeast(0L))
    persistPlaybackProgress()
    emitPlaybackState()
  }

  fun cycleRepeatMode(): Int {
    val next = (repeatMode + 1) % 3
    setRepeatMode(next)
    return next
  }

  fun setRepeatMode(mode: Int) {
    repeatMode = mode.coerceIn(0, 2)
    player?.let(::applyModesToPlayer)
    appContext?.let { MediaPreferences.saveRepeatMode(it, repeatMode) }
    emitPlaybackState()
    onNotificationUpdate?.invoke()
  }

  fun toggleShuffleMode(): Boolean {
    setShuffleMode(!shuffleMode)
    return shuffleMode
  }

  fun setShuffleMode(on: Boolean) {
    shuffleMode = on
    player?.let(::applyModesToPlayer)
    appContext?.let { MediaPreferences.saveShuffleMode(it, shuffleMode) }
    emitPlaybackState()
    onNotificationUpdate?.invoke()
  }

  private fun applyModesToPlayer(p: ExoPlayer) {
    p.repeatMode = when (repeatMode) {
      1 -> Player.REPEAT_MODE_ONE
      2 -> Player.REPEAT_MODE_ALL
      else -> Player.REPEAT_MODE_OFF
    }
    p.shuffleModeEnabled = shuffleMode
    p.setPlaybackSpeed(playbackSpeed)
  }

  fun setPlaybackSpeed(speed: Float) {
    playbackSpeed = speed.coerceIn(0.5f, 2.0f)
    val p = player
    if (p != null) {
      runOnPlayerLooper(p) {
        p.setPlaybackSpeed(playbackSpeed)
        emitPlaybackState()
      }
    } else {
      emitPlaybackState()
    }
  }

  fun startSleepTimerMinutes(minutes: Int) {
    mainHandler.removeCallbacks(sleepTicker)
    if (minutes <= 0) {
      sleepTimerDeadlineMs = 0L
      sleepTimerEndOfTrack = false
      emitPlaybackState()
      return
    }
    sleepTimerEndOfTrack = false
    sleepTimerDeadlineMs = android.os.SystemClock.elapsedRealtime() + minutes * 60_000L
    mainHandler.postDelayed(sleepTicker, 1000L)
    emitPlaybackState()
  }

  fun setSleepTimerEndOfTrack(enabled: Boolean) {
    mainHandler.removeCallbacks(sleepTicker)
    sleepTimerDeadlineMs = 0L
    sleepTimerEndOfTrack = enabled
    emitPlaybackState()
  }

  fun cancelSleepTimer() {
    mainHandler.removeCallbacks(sleepTicker)
    sleepTimerDeadlineMs = 0L
    sleepTimerEndOfTrack = false
    emitPlaybackState()
  }

  fun toggleFavoriteForCurrent(): Boolean {
    val id = currentTrackOrNull()?.id ?: return false
    return toggleFavoriteById(id)
  }

  fun toggleFavoriteById(id: String): Boolean {
    if (id.isBlank()) return false
    val nowFav = if (favoriteIds.contains(id)) {
      favoriteIds.remove(id)
      false
    } else {
      favoriteIds.add(id)
      true
    }
    appContext?.let { ctx ->
      val snapshotFavs = favoriteIds.toSet()
      MediaPreferences.saveFavorites(ctx, snapshotFavs)
      scope.launch {
        UserPreferencesRepository.getInstance(ctx).syncFavorites(snapshotFavs)
      }
    }
    SonvaEventBus.emit(SonvaDomainEvent.FavoriteToggled(trackId = id, isFavorite = nowFav))
    emitPlaybackState()
    onNotificationUpdate?.invoke()
    return nowFav
  }

  fun persistPlaybackProgress() {
    val ctx = appContext ?: return
    val p = player ?: return
    if (queueEntries.isEmpty() || p.mediaItemCount == 0) return
    MediaPreferences.saveIndex(ctx, p.currentMediaItemIndex.coerceAtLeast(0))
    MediaPreferences.savePosition(ctx, p.currentPosition.coerceAtLeast(0L))
  }

  fun currentTrackOrNull(): AudioTrack? {
    val idx = player?.currentMediaItemIndex
      ?: if (queueEntries.isNotEmpty()) preservedQueueIndex.coerceIn(0, queueEntries.lastIndex) else -1
    return if (idx in queueEntries.indices) queueEntries[idx].track else null
  }

  fun findTrackById(trackId: String): AudioTrack? {
    if (trackId.isBlank()) return null
    val current = currentTrackOrNull()
    if (current?.id == trackId) return current
    return queueEntries.firstOrNull { it.track.id == trackId }?.track
  }

  fun emitPlaybackState() {
    val p = player
    val idx = p?.currentMediaItemIndex
      ?: if (queueEntries.isNotEmpty()) preservedQueueIndex.coerceIn(0, queueEntries.lastIndex) else -1
    val current = if (idx in queueEntries.indices) queueEntries[idx].track else null
    val duration = (p?.duration ?: -1L).let { if (it < 0L) (current?.durationMs ?: 0L) else it }
    val posMs = (p?.currentPosition ?: if (idx >= 0) preservedQueuePositionMs else 0L).coerceAtLeast(0L)
    val sleepRem = if (sleepTimerDeadlineMs > 0L) {
      (sleepTimerDeadlineMs - android.os.SystemClock.elapsedRealtime()).coerceAtLeast(0L)
    } else {
      0L
    }
    _playbackState.value = PlaybackSnapshot(
      playing = p?.isPlaying ?: false,
      positionMs = posMs,
      durationMs = duration.coerceAtLeast(0L),
      bufferedPositionMs = (p?.bufferedPosition ?: 0L).coerceAtLeast(0L),
      currentIndex = idx,
      currentTrack = current,
      repeatMode = repeatMode,
      shuffleMode = shuffleMode,
      isFavorite = current != null && favoriteIds.contains(current.id),
      favoriteIds = favoriteIds.toSet(),
      queue = queueEntries.map { it.track },
      playbackSpeed = playbackSpeed,
      sleepTimerRemainingMs = sleepRem,
      sleepTimerEndOfTrack = sleepTimerEndOfTrack,
    )
  }

  private fun buildTrackUri(track: AudioTrack): Uri = resolvePrimaryTrackUri(track)

  /**
   * Prefers MediaStore `content://` URIs first (required on Android 10+ Scoped Storage devices such
   * as Huawei EMUI 10 / ART-L29 where `File(path).exists()` may succeed while direct file opens
   * fail with `EACCES`), falling back to `file://` only when `track.uri` is blank.
   */
  internal fun resolvePrimaryTrackUri(track: AudioTrack): Uri {
    if (track.uri.isNotBlank()) {
      return Uri.parse(track.uri)
    }
    val path = track.path
    if (!path.isNullOrBlank() && File(path).exists()) {
      return Uri.fromFile(File(path))
    }
    return Uri.EMPTY
  }

  internal fun resolveFallbackTrackUri(track: AudioTrack, currentUri: Uri?): Uri? {
    val scheme = currentUri?.scheme?.lowercase()
    return when {
      scheme == "content" || currentUri?.toString() == track.uri -> {
        val path = track.path
        if (!path.isNullOrBlank() && File(path).exists()) Uri.fromFile(File(path)) else null
      }
      scheme == "file" -> {
        if (track.uri.isNotBlank() && track.uri != currentUri.toString()) Uri.parse(track.uri) else null
      }
      else -> null
    }
  }
}

/**
 * Resolves the linear `ExoPlayer.volume`.
 *
 * In Pegel-only mode (`usePegelOnly = true`), `ExoPlayer.volume` is pinned to `1f` regardless of
 * `EqualizerState.enabled` or legacy `masterVolume` (which defaults to `0.7f`), preventing an
 * unintended -3.1 dB pre-attenuation and level jump when toggling the equalizer. Legacy
 * `masterVolume` temporarily has no effect in Pegel mode until `EqualizerScreen` is rebuilt.
 */
internal fun resolveSonvaPlayerVolume(usePegelOnly: Boolean, state: EqualizerState): Float =
  if (usePegelOnly) 1f else if (state.enabled) state.masterVolume.coerceIn(0f, 1f) else 1f

