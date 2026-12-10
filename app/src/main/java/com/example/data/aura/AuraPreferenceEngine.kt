package com.example.data.aura

import com.example.data.model.AudioTrack
import com.example.data.pegel.PegelProfile
import com.example.data.pegel.PegelSavedDevice
import com.example.playback.device.OutputDevice
import com.example.playback.events.PauseOrigin
import com.example.playback.events.TransitionReason
import kotlin.math.min

data class TrackAffinityResult(
  val trackId: String,
  val score: Float,
  val completedCount: Int,
  val bucketCompletedCount: Int,
  val deliberateSkipCount: Int,
  val suppressed: Boolean,
)

/**
 * Pure, explainable local adaptive intelligence engine.
 *
 * Guarantees:
 * - Zero cloud/remote calls; operates deterministically on local Room events + user state.
 * - Ignores forced/external interruptions (sleep timer, video handoff) and brief (<10s) pauses.
 * - Requires repeated evidence (>=2 completions or >=2 deliberate skips) before shifting affinity.
 * - Respects explicit user favorites and explicit Pegel device-profile bindings.
 * - Produces user-approvable suggestions only; never mutates playback or DSP automatically.
 */
object AuraPreferenceEngine {

  const val MIN_COMPLETION_RATIO = 0.85f
  const val MAX_SKIP_RATIO = 0.25f
  const val MIN_POSITIVE_EVIDENCE = 2
  const val MIN_SKIP_EVIDENCE = 2
  const val MIN_ARTIST_FOCUS_COMPLETIONS = 3
  const val MIN_PROFILE_MATCH_EVIDENCE = 2

  fun scoreTracks(
    events: List<AuraEventEntity>,
    favoriteIds: Set<String>,
    currentBucket: AuraTimeBucket,
  ): Map<String, TrackAffinityResult> {
    data class MutableAccum(
      var completes: Int = 0,
      var bucketCompletes: Int = 0,
      var deliberateSkips: Int = 0,
    )

    val byTrack = linkedMapOf<String, MutableAccum>()
    events.asSequence()
      .filter { it.eventType == AuraEventTypes.TRACK_SESSION && it.mediaId.isNotBlank() }
      .forEach { ev ->
        // Ignore forced external interruptions and brief pauses
        if (ev.pauseOrigin == PauseOrigin.FORCED_EXTERNAL.name) return@forEach
        if (ev.reasonOrDetail == TransitionReason.PAUSED.name &&
          ev.listenedMs < AuraRepository.MIN_PAUSE_RECORD_MS
        ) {
          return@forEach
        }

        val acc = byTrack.getOrPut(ev.mediaId) { MutableAccum() }
        val isComplete = ev.reasonOrDetail == TransitionReason.COMPLETED.name ||
          ev.completionRatio >= MIN_COMPLETION_RATIO
        val isDeliberateSkip = ev.reasonOrDetail == TransitionReason.MANUAL_SKIP.name &&
          ev.completionRatio < MAX_SKIP_RATIO

        if (isComplete) {
          acc.completes++
          if (AuraTimeAnalyzer.bucketForHour(ev.hourOfDay) == currentBucket) {
            acc.bucketCompletes++
          }
        } else if (isDeliberateSkip) {
          acc.deliberateSkips++
        }
      }

    val allIds = (byTrack.keys + favoriteIds).toSet()
    val results = linkedMapOf<String, TrackAffinityResult>()
    allIds.forEach { id ->
      val acc = byTrack[id] ?: MutableAccum()
      val isFav = id in favoriteIds

      val positiveScore = when {
        acc.completes >= MIN_POSITIVE_EVIDENCE ->
          (acc.completes * 2.0f) + (acc.bucketCompletes * 1.25f)
        else -> 0f
      }
      val favBaseline = if (isFav) 3.0f else 0f

      // Single deliberate skip does nothing; >=2 deliberate skips with no favorite protection suppresses
      val suppress = !isFav &&
        acc.deliberateSkips >= MIN_SKIP_EVIDENCE &&
        acc.completes == 0

      val negativePenalty = when {
        isFav -> 0f
        acc.deliberateSkips >= MIN_SKIP_EVIDENCE -> acc.deliberateSkips * 1.75f
        else -> 0f
      }

      val rawScore = positiveScore + favBaseline - negativePenalty
      val finalScore = if (isFav) rawScore.coerceAtLeast(1.5f) else rawScore

      results[id] = TrackAffinityResult(
        trackId = id,
        score = finalScore,
        completedCount = acc.completes,
        bucketCompletedCount = acc.bucketCompletes,
        deliberateSkipCount = acc.deliberateSkips,
        suppressed = suppress,
      )
    }
    return results
  }

  fun generateSuggestions(
    events: List<AuraEventEntity>,
    favoriteIds: Set<String>,
    allTracks: List<AudioTrack>,
    profiles: List<PegelProfile> = emptyList(),
    savedDevices: List<PegelSavedDevice> = emptyList(),
    activeDevice: OutputDevice? = null,
    activeProfileId: Long? = null,
    currentBucket: AuraTimeBucket = AuraTimeAnalyzer.currentBucket(),
    dismissedKeys: Set<String> = emptySet(),
    learningEnabled: Boolean = true,
  ): List<AuraSuggestion> {
    if (!learningEnabled || allTracks.isEmpty() || events.isEmpty()) {
      return emptyList()
    }

    val trackById = allTracks.associateBy { it.id }
    val affinities = scoreTracks(events, favoriteIds, currentBucket)
    val suggestions = mutableListOf<AuraSuggestion>()

    // 1. Contextual Time-of-Day Mix suggestion
    val timeMixKey = "time_mix_${currentBucket.name}"
    if (timeMixKey !in dismissedKeys) {
      val rankedTracks = affinities.values
        .asSequence()
        .filter { !it.suppressed && it.trackId in trackById }
        .filter { it.completedCount >= MIN_POSITIVE_EVIDENCE || (it.trackId in favoriteIds && it.bucketCompletedCount >= 1) }
        .sortedWith(
          compareByDescending<TrackAffinityResult> { it.bucketCompletedCount }
            .thenByDescending { it.score }
            .thenByDescending { it.completedCount }
        )
        .toList()

      val totalEvidence = rankedTracks.sumOf { it.completedCount }.coerceAtLeast(rankedTracks.size)
      if (rankedTracks.isNotEmpty() && totalEvidence >= MIN_POSITIVE_EVIDENCE) {
        val bucketFocusedCount = rankedTracks.count { it.bucketCompletedCount > 0 }
        val mixIds = rankedTracks.take(15).map { it.trackId }
        suggestions += AuraSuggestion(
          key = timeMixKey,
          kind = AuraSuggestionKind.CONTEXTUAL_TIME_MIX,
          timeBucket = currentBucket,
          targetTrackIds = mixIds,
          evidenceCount = if (bucketFocusedCount > 0) rankedTracks.sumOf { it.bucketCompletedCount }.coerceAtLeast(totalEvidence) else totalEvidence,
          confidencePercent = (58 + min(totalEvidence * 5, 36)).coerceIn(58, 94),
        )
      }
    }

    // 2. Contextual Sound Profile Match (respects explicit Pegel device bindings)
    val explicitBoundProfileId = activeDevice?.key?.let { key ->
      savedDevices.firstOrNull { it.key == key }?.profileId
    }
    if (explicitBoundProfileId == null && profiles.isNotEmpty()) {
      val profilesById = profiles.associateBy { it.id }
      val contextProfileEvents = events.filter { ev ->
        ev.eventType == AuraEventTypes.PROFILE_APPLIED &&
          ev.profileId != null &&
          ev.profileId != activeProfileId &&
          ev.profileId in profilesById &&
          (AuraTimeAnalyzer.bucketForHour(ev.hourOfDay) == currentBucket ||
            (activeDevice != null && ev.deviceKey == activeDevice.key))
      }
      val topProfileMatch = contextProfileEvents
        .groupingBy { it.profileId!! }
        .eachCount()
        .entries
        .maxByOrNull { it.value }

      if (topProfileMatch != null && topProfileMatch.value >= MIN_PROFILE_MATCH_EVIDENCE) {
        val targetProfile = profilesById[topProfileMatch.key]
        if (targetProfile != null) {
          val profileKey = "sound_profile_${targetProfile.id}_${currentBucket.name}"
          if (profileKey !in dismissedKeys) {
            suggestions += AuraSuggestion(
              key = profileKey,
              kind = AuraSuggestionKind.SOUND_PROFILE_MATCH,
              timeBucket = currentBucket,
              targetProfileId = targetProfile.id,
              targetProfileName = targetProfile.name,
              targetDeviceLabel = activeDevice?.label,
              evidenceCount = topProfileMatch.value,
              confidencePercent = (62 + min(topProfileMatch.value * 8, 33)).coerceIn(62, 95),
            )
          }
        }
      }
    }

    // 3. Artist Focus suggestion
    val artistCompletions = linkedMapOf<String, Int>()
    val artistSkips = linkedMapOf<String, Int>()
    events.asSequence()
      .filter {
        it.eventType == AuraEventTypes.TRACK_SESSION &&
          it.pauseOrigin != PauseOrigin.FORCED_EXTERNAL.name
      }
      .forEach { ev ->
        val rawArtist = trackById[ev.mediaId]?.artist ?: ev.artist
        val artist = rawArtist.trim()
        if (artist.isBlank() || artist.equals("Unknown", ignoreCase = true) ||
          artist.equals("<unknown>", ignoreCase = true)
        ) {
          return@forEach
        }
        val isComplete = ev.reasonOrDetail == TransitionReason.COMPLETED.name ||
          ev.completionRatio >= MIN_COMPLETION_RATIO
        val isSkip = ev.reasonOrDetail == TransitionReason.MANUAL_SKIP.name &&
          ev.completionRatio < MAX_SKIP_RATIO
        if (isComplete) {
          artistCompletions[artist] = (artistCompletions[artist] ?: 0) + 1
        } else if (isSkip) {
          artistSkips[artist] = (artistSkips[artist] ?: 0) + 1
        }
      }

    val bestArtistEntry = artistCompletions.entries
      .filter { (artist, count) ->
        val skips = artistSkips[artist] ?: 0
        count >= MIN_ARTIST_FOCUS_COMPLETIONS && count > skips * 2
      }
      .maxByOrNull { it.value }

    if (bestArtistEntry != null) {
      val artistName = bestArtistEntry.key
      val artistKey = "artist_focus_${artistName.lowercase()}"
      if (artistKey !in dismissedKeys) {
        val artistTrackIds = allTracks
          .filter { it.artist.equals(artistName, ignoreCase = true) }
          .map { it.id }
        if (artistTrackIds.isNotEmpty()) {
          suggestions += AuraSuggestion(
            key = artistKey,
            kind = AuraSuggestionKind.ARTIST_FOCUS,
            targetTrackIds = artistTrackIds,
            targetArtist = artistName,
            evidenceCount = bestArtistEntry.value,
            confidencePercent = (60 + min(bestArtistEntry.value * 6, 35)).coerceIn(60, 95),
          )
        }
      }
    }

    return suggestions.take(3)
  }
}
