package com.example.playback.events

import com.example.data.model.QueueSource
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

enum class TransitionReason {
  COMPLETED,
  MANUAL_SKIP,
  MANUAL_SWITCH,
  PAUSED,
  STOPPED,
}

enum class PauseOrigin {
  USER,
  FORCED_EXTERNAL,
}

sealed interface SonvaDomainEvent {
  val timestampMs: Long

  data class TrackStarted(
    val trackId: String,
    val artist: String,
    val title: String,
    val durationMs: Long,
    val source: QueueSource,
    override val timestampMs: Long = System.currentTimeMillis(),
  ) : SonvaDomainEvent

  data class TrackEndedOrTransitioned(
    val trackId: String,
    val artist: String,
    val title: String,
    val listenedMs: Long,
    val durationMs: Long,
    val completionRatio: Float,
    val reason: TransitionReason,
    val pauseOrigin: PauseOrigin = PauseOrigin.USER,
    override val timestampMs: Long = System.currentTimeMillis(),
  ) : SonvaDomainEvent

  data class FavoriteToggled(
    val trackId: String,
    val isFavorite: Boolean,
    override val timestampMs: Long = System.currentTimeMillis(),
  ) : SonvaDomainEvent

  data class AudioProfileApplied(
    val profileId: Long?,
    val profileName: String? = null,
    val outputDeviceKey: String? = null,
    override val timestampMs: Long = System.currentTimeMillis(),
  ) : SonvaDomainEvent

  data class OutputDeviceChanged(
    val deviceKey: String,
    val deviceType: String,
    val label: String,
    override val timestampMs: Long = System.currentTimeMillis(),
  ) : SonvaDomainEvent

  data class VideoSessionRecorded(
    val videoId: String,
    val title: String,
    val watchedMs: Long,
    val durationMs: Long,
    val completed: Boolean,
    override val timestampMs: Long = System.currentTimeMillis(),
  ) : SonvaDomainEvent

  data class ScreenVisited(
    val routeName: String,
    override val timestampMs: Long = System.currentTimeMillis(),
  ) : SonvaDomainEvent

  data class MediaLibrarySynced(
    val audioCount: Int,
    val videoCount: Int,
    override val timestampMs: Long = System.currentTimeMillis(),
  ) : SonvaDomainEvent
}

/**
 * Central non-blocking playback and interaction domain event bus.
 * Uses a buffered [MutableSharedFlow] so media pipelines never block on storage/analytics consumers.
 */
object SonvaEventBus {
  private val _events = MutableSharedFlow<SonvaDomainEvent>(
    replay = 0,
    extraBufferCapacity = 64,
    onBufferOverflow = BufferOverflow.DROP_OLDEST,
  )

  val events: SharedFlow<SonvaDomainEvent> = _events.asSharedFlow()

  fun emit(event: SonvaDomainEvent): Boolean = _events.tryEmit(event)
}
