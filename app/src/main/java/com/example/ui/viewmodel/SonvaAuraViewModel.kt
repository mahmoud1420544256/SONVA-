package com.example.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.aura.AuraRepository
import com.example.data.aura.AuraStatsSnapshot
import com.example.data.aura.AuraSuggestion
import com.example.data.aura.AuraSuggestionKind
import com.example.data.aura.AuraPreferenceEngine
import com.example.data.model.AudioTrack
import com.example.data.model.QueueSource
import com.example.data.preferences.UserPreferencesRepository
import com.example.playback.MediaEngineHolder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Exposes Aura Foundation telemetry statistics, privacy controls, and user-approved
 * Aura Intelligence suggestions. Never applies adaptive changes automatically.
 */
class SonvaAuraViewModel(application: Application) : AndroidViewModel(application) {

  private val ctx = application.applicationContext
  private val auraRepo = AuraRepository.getInstance(ctx)
  private val prefs = UserPreferencesRepository.getInstance(ctx)
  private val pegelRepo = MediaEngineHolder.ensurePegelRepository(ctx)

  private val _libraryTracks = MutableStateFlow<List<AudioTrack>>(emptyList())

  val learningEnabled: StateFlow<Boolean> = auraRepo.learningEnabledFlow
    .stateIn(viewModelScope, SharingStarted.Eagerly, true)

  val dismissedSuggestionKeys: StateFlow<Set<String>> = auraRepo.dismissedSuggestionKeysFlow
    .stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

  val statsSnapshot: StateFlow<AuraStatsSnapshot> = combine(
    auraRepo.recentEventsFlow,
    auraRepo.recentSessionsFlow,
    prefs.favoriteIdsFlow,
    _libraryTracks,
  ) { events, sessions, favs, tracks ->
    auraRepo.computeStats(
      events = events,
      sessions = sessions,
      favoriteIds = favs,
      allTracks = tracks,
    )
  }.stateIn(viewModelScope, SharingStarted.Eagerly, AuraStatsSnapshot())

  val suggestions: StateFlow<List<AuraSuggestion>> = combine(
    auraRepo.recentEventsFlow,
    prefs.favoriteIdsFlow,
    _libraryTracks,
    pegelRepo.profilesFlow,
    pegelRepo.devicesFlow,
    MediaEngineHolder.activeOutputDevice,
    pegelRepo.snapshotFlow,
    dismissedSuggestionKeys,
    learningEnabled,
  ) { values ->
    @Suppress("UNCHECKED_CAST")
    val events = values[0] as List<com.example.data.aura.AuraEventEntity>
    @Suppress("UNCHECKED_CAST")
    val favs = values[1] as Set<String>
    @Suppress("UNCHECKED_CAST")
    val tracks = values[2] as List<AudioTrack>
    @Suppress("UNCHECKED_CAST")
    val profiles = values[3] as List<com.example.data.pegel.PegelProfile>
    @Suppress("UNCHECKED_CAST")
    val devices = values[4] as List<com.example.data.pegel.PegelSavedDevice>
    val activeDevice = values[5] as com.example.playback.device.OutputDevice?
    val snap = values[6] as com.example.data.pegel.PegelStoredSnapshot
    @Suppress("UNCHECKED_CAST")
    val dismissed = values[7] as Set<String>
    val enabled = values[8] as Boolean

    AuraPreferenceEngine.generateSuggestions(
      events = events,
      favoriteIds = favs,
      allTracks = tracks,
      profiles = profiles,
      savedDevices = devices,
      activeDevice = activeDevice,
      activeProfileId = snap.activeProfileId,
      dismissedKeys = dismissed,
      learningEnabled = enabled,
    )
  }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

  private val _lastFeedbackKey = MutableStateFlow<String?>(null)
  val lastFeedbackKey: StateFlow<String?> = _lastFeedbackKey.asStateFlow()

  fun ensureCollectorStarted() {
    auraRepo.startCollectorIfNeeded()
  }

  fun updateLibraryTracks(tracks: List<AudioTrack>) {
    if (_libraryTracks.value !== tracks) {
      _libraryTracks.value = tracks
    }
  }

  fun setLearningEnabled(enabled: Boolean) {
    viewModelScope.launch {
      auraRepo.setLearningEnabled(enabled)
    }
  }

  fun dismissSuggestion(key: String) {
    viewModelScope.launch {
      auraRepo.dismissSuggestion(key)
    }
  }

  fun clearAllAuraData() {
    viewModelScope.launch {
      auraRepo.clearAllAuraData()
      _lastFeedbackKey.value = "cleared"
    }
  }

  fun consumeFeedbackKey() {
    _lastFeedbackKey.value = null
  }

  /**
   * Explicitly applies an Aura suggestion ONLY when directly triggered by the user.
   */
  fun acceptSuggestion(
    suggestion: AuraSuggestion,
    onOpenArtist: ((String) -> Unit)? = null,
  ) {
    when (suggestion.kind) {
      AuraSuggestionKind.CONTEXTUAL_TIME_MIX -> {
        val byId = _libraryTracks.value.associateBy { it.id }
        val queueTracks = suggestion.targetTrackIds.mapNotNull { byId[it] }
        if (queueTracks.isNotEmpty()) {
          MediaEngineHolder.ensureServiceStarted(ctx)
          MediaEngineHolder.loadQueue(queueTracks, QueueSource.SMART_PLAYLIST, 0, 0L, autoPlay = true)
          _lastFeedbackKey.value = "applied_mix"
        }
      }

      AuraSuggestionKind.SOUND_PROFILE_MATCH -> {
        val profileId = suggestion.targetProfileId ?: return
        viewModelScope.launch {
          val loaded = pegelRepo.loadProfile(profileId)
          if (loaded != null) {
            val snap = pegelRepo.store.readSnapshot()
            MediaEngineHolder.syncFromRepositorySnapshot(snap)
            _lastFeedbackKey.value = "applied_profile"
          }
        }
      }

      AuraSuggestionKind.ARTIST_FOCUS -> {
        val artist = suggestion.targetArtist
        if (!artist.isNullOrBlank() && onOpenArtist != null) {
          onOpenArtist(artist)
        } else {
          val byId = _libraryTracks.value.associateBy { it.id }
          val queueTracks = suggestion.targetTrackIds.mapNotNull { byId[it] }
          if (queueTracks.isNotEmpty()) {
            MediaEngineHolder.ensureServiceStarted(ctx)
            MediaEngineHolder.loadQueue(queueTracks, QueueSource.ARTIST, 0, 0L, autoPlay = true)
            _lastFeedbackKey.value = "applied_mix"
          }
        }
      }
    }
  }
}
