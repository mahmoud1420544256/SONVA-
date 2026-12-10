package com.example.data.aura

import com.example.data.model.AudioTrack
import com.example.playback.events.TransitionReason
import java.util.Calendar
import kotlin.math.roundToInt

/**
 * Pure time-of-day, day-type, and usage statistics synthesizer operating strictly over local
 * Room telemetry rows.
 */
object AuraTimeAnalyzer {

  fun bucketForHour(hourOfDay: Int): AuraTimeBucket {
    val h = ((hourOfDay % 24) + 24) % 24
    return when (h) {
      in 5..11 -> AuraTimeBucket.MORNING
      in 12..16 -> AuraTimeBucket.AFTERNOON
      in 17..22 -> AuraTimeBucket.EVENING
      else -> AuraTimeBucket.NIGHT
    }
  }

  fun currentBucket(nowMs: Long = System.currentTimeMillis()): AuraTimeBucket {
    val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
    return bucketForHour(cal.get(Calendar.HOUR_OF_DAY))
  }

  fun timeFieldsFor(timestampMs: Long): Triple<Int, Int, Boolean> {
    val cal = Calendar.getInstance().apply { timeInMillis = timestampMs }
    val hour = cal.get(Calendar.HOUR_OF_DAY)
    val day = cal.get(Calendar.DAY_OF_WEEK)
    val stdWeekend = day == Calendar.SATURDAY || day == Calendar.SUNDAY
    return Triple(hour, day, stdWeekend)
  }

  fun analyzeStats(
    events: List<AuraEventEntity>,
    sessions: List<AuraSessionEntity>,
    favoriteIds: Set<String> = emptySet(),
    allTracks: List<AudioTrack> = emptyList(),
  ): AuraStatsSnapshot {
    if (events.isEmpty() && sessions.isEmpty()) {
      return AuraStatsSnapshot()
    }

    val trackEvents = events.filter { it.eventType == AuraEventTypes.TRACK_SESSION }
    val videoEvents = events.filter { it.eventType == AuraEventTypes.VIDEO_SESSION }

    val bucketMs = mutableMapOf(
      AuraTimeBucket.MORNING to 0L,
      AuraTimeBucket.AFTERNOON to 0L,
      AuraTimeBucket.EVENING to 0L,
      AuraTimeBucket.NIGHT to 0L,
    )

    var totalAudioMs = 0L
    var weekdayMs = 0L
    var weekendMs = 0L
    var completedTracks = 0
    var skippedTracks = 0

    data class ArtistAccum(
      var completes: Int = 0,
      var listenedMs: Long = 0L,
      var skips: Int = 0,
    )

    data class TrackAccum(
      var title: String = "",
      var artist: String = "",
      var completes: Int = 0,
      var skips: Int = 0,
      var listenedMs: Long = 0L,
    )

    val artistMap = linkedMapOf<String, ArtistAccum>()
    val trackMap = linkedMapOf<String, TrackAccum>()
    val tracksById = allTracks.associateBy { it.id }

    trackEvents.forEach { ev ->
      val listened = ev.listenedMs.coerceAtLeast(0L)
      totalAudioMs += listened
      val bucket = bucketForHour(ev.hourOfDay)
      bucketMs[bucket] = (bucketMs[bucket] ?: 0L) + listened
      if (ev.isWeekend) weekendMs += listened else weekdayMs += listened

      val isComplete = ev.reasonOrDetail == TransitionReason.COMPLETED.name || ev.completionRatio >= 0.85f
      val isManualSkip = ev.reasonOrDetail == TransitionReason.MANUAL_SKIP.name && ev.completionRatio < 0.25f

      if (isComplete) completedTracks++
      if (isManualSkip) skippedTracks++

      val artistKey = ev.artist.trim().ifBlank { "Unknown" }
      val aAcc = artistMap.getOrPut(artistKey) { ArtistAccum() }
      aAcc.listenedMs += listened
      if (isComplete) aAcc.completes++
      if (isManualSkip) aAcc.skips++

      if (ev.mediaId.isNotBlank()) {
        val metaTrack = tracksById[ev.mediaId]
        val tAcc = trackMap.getOrPut(ev.mediaId) {
          TrackAccum(
            title = metaTrack?.title ?: ev.title,
            artist = metaTrack?.artist ?: artistKey,
          )
        }
        tAcc.listenedMs += listened
        if (isComplete) tAcc.completes++
        if (isManualSkip) tAcc.skips++
      }
    }

    val totalVideoMs = videoEvents.sumOf { it.listenedMs.coerceAtLeast(0L) }

    val bucketMinutes = bucketMs.mapValues { (_, ms) -> (ms / 60_000.0).roundToInt() }
    val peakEntry = bucketMs.maxByOrNull { it.value }
    val peakBucket = peakEntry?.takeIf { it.value > 0L }?.key

    val topArtists = artistMap.entries
      .filter { it.value.completes > 0 || it.value.listenedMs >= 30_000L }
      .map { (artist, acc) ->
        AuraArtistStat(
          artist = artist,
          completedPlays = acc.completes,
          totalMinutes = (acc.listenedMs / 60_000.0).roundToInt(),
          skipCount = acc.skips,
        )
      }
      .sortedWith(
        compareByDescending<AuraArtistStat> { it.completedPlays }
          .thenByDescending { it.totalMinutes }
          .thenBy { it.skipCount }
      )
      .take(5)

    val topTracks = trackMap.entries
      .mapNotNull { (id, acc) ->
        val favBoost = if (id in favoriteIds) 2.5f else 0f
        val score = acc.completes * 2f + favBoost - acc.skips * 1.25f
        if (acc.completes == 0 && id !in favoriteIds && acc.listenedMs < 30_000L) {
          null
        } else {
          AuraTrackStat(
            trackId = id,
            title = acc.title.ifBlank { id },
            artist = acc.artist.ifBlank { "Unknown" },
            completedPlays = acc.completes,
            totalMinutes = (acc.listenedMs / 60_000.0).roundToInt(),
            affinityScore = score,
          )
        }
      }
      .sortedWith(
        compareByDescending<AuraTrackStat> { it.affinityScore }
          .thenByDescending { it.completedPlays }
          .thenByDescending { it.totalMinutes }
      )
      .take(8)

    val recentSessions = sessions
      .sortedByDescending { it.endedAtMs }
      .take(10)
      .map { s ->
        AuraSessionSummary(
          id = s.id,
          startedAtMs = s.startedAtMs,
          endedAtMs = s.endedAtMs,
          totalMinutes = (s.totalListenedMs / 60_000.0).roundToInt(),
          tracksPlayed = s.tracksPlayed,
          tracksCompleted = s.tracksCompleted,
          tracksSkipped = s.tracksSkipped,
          timeBucket = bucketForHour(s.hourOfDay),
          isWeekend = s.isWeekend,
        )
      }

    return AuraStatsSnapshot(
      totalListeningMinutes = (totalAudioMs / 60_000.0).roundToInt(),
      totalVideoMinutes = (totalVideoMs / 60_000.0).roundToInt(),
      totalSessions = sessions.size,
      completedTracksCount = completedTracks,
      skippedTracksCount = skippedTracks,
      bucketMinutes = bucketMinutes,
      peakTimeBucket = peakBucket,
      weekdayMinutes = (weekdayMs / 60_000.0).roundToInt(),
      weekendMinutes = (weekendMs / 60_000.0).roundToInt(),
      topArtists = topArtists,
      topTracks = topTracks,
      recentSessions = recentSessions,
    )
  }
}
