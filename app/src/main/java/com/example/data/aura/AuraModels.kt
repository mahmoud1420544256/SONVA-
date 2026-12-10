package com.example.data.aura

import androidx.compose.runtime.Immutable

enum class AuraTimeBucket {
  MORNING,
  AFTERNOON,
  EVENING,
  NIGHT,
}

@Immutable
data class AuraArtistStat(
  val artist: String,
  val completedPlays: Int,
  val totalMinutes: Int,
  val skipCount: Int,
)

@Immutable
data class AuraTrackStat(
  val trackId: String,
  val title: String,
  val artist: String,
  val completedPlays: Int,
  val totalMinutes: Int,
  val affinityScore: Float,
)

@Immutable
data class AuraSessionSummary(
  val id: Long,
  val startedAtMs: Long,
  val endedAtMs: Long,
  val totalMinutes: Int,
  val tracksPlayed: Int,
  val tracksCompleted: Int,
  val tracksSkipped: Int,
  val timeBucket: AuraTimeBucket,
  val isWeekend: Boolean,
)

@Immutable
data class AuraStatsSnapshot(
  val totalListeningMinutes: Int = 0,
  val totalVideoMinutes: Int = 0,
  val totalSessions: Int = 0,
  val completedTracksCount: Int = 0,
  val skippedTracksCount: Int = 0,
  val bucketMinutes: Map<AuraTimeBucket, Int> = AuraTimeBucket.entries.associateWith { 0 },
  val peakTimeBucket: AuraTimeBucket? = null,
  val weekdayMinutes: Int = 0,
  val weekendMinutes: Int = 0,
  val topArtists: List<AuraArtistStat> = emptyList(),
  val topTracks: List<AuraTrackStat> = emptyList(),
  val recentSessions: List<AuraSessionSummary> = emptyList(),
)

enum class AuraSuggestionKind {
  CONTEXTUAL_TIME_MIX,
  SOUND_PROFILE_MATCH,
  ARTIST_FOCUS,
}

@Immutable
data class AuraSuggestion(
  val key: String,
  val kind: AuraSuggestionKind,
  val timeBucket: AuraTimeBucket? = null,
  val targetTrackIds: List<String> = emptyList(),
  val targetArtist: String? = null,
  val targetProfileId: Long? = null,
  val targetProfileName: String? = null,
  val targetDeviceLabel: String? = null,
  val evidenceCount: Int = 0,
  val confidencePercent: Int = 0,
)
