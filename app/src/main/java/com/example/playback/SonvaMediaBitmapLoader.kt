package com.example.playback

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.Size
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceBitmapLoader
import com.example.data.media.MediaStoreRepository
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.ListeningExecutorService
import com.google.common.util.concurrent.MoreExecutors
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.concurrent.Executors

/**
 * Unified Media3 [BitmapLoader] for Sonva audio and video sessions.
 *
 * Ensures crisp album art and video thumbnails populate [MediaSession] metadata and notifications
 * across Samsung One UI, Android 13+ System Media Controls, and older Android notification shades:
 * - Resolves `sonva-art://track/<id>` via [MediaStoreRepository.resolveTrackArtworkFile]
 * - Falls back to embedded ID3 artwork if MediaStore `albumart` URI lookup fails
 * - Resolves `sonva-video://video/<id>` via ContentResolver thumbnail or video frame extraction
 * - Scales bitmaps safely to <= 512px to prevent Binder TransactionTooLargeException
 */
@UnstableApi
class SonvaMediaBitmapLoader(
  context: Context,
) : BitmapLoader {

  private val appContext = context.applicationContext
  private val delegate = DataSourceBitmapLoader(
    sharedExecutor,
    androidx.media3.datasource.DefaultDataSource.Factory(appContext),
  )

  override fun supportsMimeType(mimeType: String): Boolean =
    delegate.supportsMimeType(mimeType)

  override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> =
    sharedExecutor.submit<Bitmap> {
      val raw = delegate.decodeBitmap(data).get()
      scaleDownIfNeeded(raw)
    }

  override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> =
    sharedExecutor.submit<Bitmap> {
      when (uri.scheme) {
        SCHEME_TRACK_ART -> {
          val trackId = uri.lastPathSegment.orEmpty()
          loadTrackArtworkBitmap(trackId)
            ?: throw IllegalStateException("No artwork available for track $trackId")
        }
        SCHEME_VIDEO_THUMB -> {
          val videoId = uri.lastPathSegment.orEmpty()
          loadVideoThumbnailBitmap(videoId)
            ?: throw IllegalStateException("No thumbnail available for video $videoId")
        }
        else -> {
          val primary = runCatching { delegate.loadBitmap(uri).get() }.getOrNull()
          if (primary != null) {
            scaleDownIfNeeded(primary)
          } else {
            val currentTrack = MediaEngineHolder.currentTrackOrNull()
            val fallback = currentTrack?.let { loadTrackArtworkBitmap(it.id) }
            fallback ?: throw IllegalStateException("Failed to load artwork from $uri")
          }
        }
      }
    }

  private fun loadTrackArtworkBitmap(trackId: String): Bitmap? {
    if (trackId.isBlank()) return null
    val track = MediaEngineHolder.findTrackById(trackId) ?: return null
    val artFile = runBlocking {
      MediaStoreRepository.resolveTrackArtworkFile(appContext, track)
    } ?: return null
    val decoded = decodeBoundedBitmap(artFile) ?: return null
    return scaleDownIfNeeded(decoded)
  }

  private fun loadVideoThumbnailBitmap(videoId: String): Bitmap? {
    if (videoId.isBlank()) return null
    val video = VideoPlaybackEngine.findVideoById(videoId) ?: return null
    val thumbUri = video.thumbnailUri.takeIf { it.isNotBlank() }?.let(Uri::parse)
    if (thumbUri != null) {
      runCatching { delegate.loadBitmap(thumbUri).get() }.getOrNull()?.let {
        return scaleDownIfNeeded(it)
      }
    }
    val contentUri = video.uri.takeIf { it.isNotBlank() }?.let(Uri::parse)
    if (contentUri != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      runCatching {
        appContext.contentResolver.loadThumbnail(contentUri, Size(MAX_ART_DIMENSION_PX, MAX_ART_DIMENSION_PX), null)
      }.getOrNull()?.let {
        return scaleDownIfNeeded(it)
      }
    }
    val mmr = MediaMetadataRetriever()
    val frame = runCatching {
      val path = video.path?.takeIf { it.isNotBlank() && File(it).exists() }
      if (path != null) mmr.setDataSource(path)
      else if (contentUri != null) mmr.setDataSource(appContext, contentUri)
      mmr.getFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        ?: mmr.frameAtTime
    }.getOrNull()
    runCatching { mmr.release() }
    return frame?.let(::scaleDownIfNeeded)
  }

  private fun decodeBoundedBitmap(file: File): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    var sampleSize = 1
    while (
      bounds.outWidth / sampleSize > MAX_ART_DIMENSION_PX * 2 ||
      bounds.outHeight / sampleSize > MAX_ART_DIMENSION_PX * 2
    ) {
      sampleSize *= 2
    }
    val opts = BitmapFactory.Options().apply {
      inSampleSize = sampleSize.coerceAtLeast(1)
    }
    return BitmapFactory.decodeFile(file.absolutePath, opts)
  }

  private fun scaleDownIfNeeded(bitmap: Bitmap): Bitmap {
    val maxDim = maxOf(bitmap.width, bitmap.height)
    if (maxDim <= MAX_ART_DIMENSION_PX) return bitmap
    val scale = MAX_ART_DIMENSION_PX.toFloat() / maxDim.toFloat()
    val targetW = (bitmap.width * scale).toInt().coerceAtLeast(1)
    val targetH = (bitmap.height * scale).toInt().coerceAtLeast(1)
    return Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
  }

  companion object {
    const val SCHEME_TRACK_ART = "sonva-art"
    const val SCHEME_VIDEO_THUMB = "sonva-video"
    private const val MAX_ART_DIMENSION_PX = 512

    private val sharedExecutor: ListeningExecutorService =
      MoreExecutors.listeningDecorator(Executors.newFixedThreadPool(2))

    fun trackArtworkUri(context: Context?, trackId: String, albumArtUri: String): Uri {
      if (context != null) {
        val cached = File(File(context.cacheDir, "album_art"), "audio_art_$trackId.jpg")
        if (cached.exists() && cached.length() > 0L) {
          return Uri.fromFile(cached)
        }
      }
      if (albumArtUri.isNotBlank()) {
        return Uri.parse(albumArtUri)
      }
      return Uri.Builder()
        .scheme(SCHEME_TRACK_ART)
        .authority("track")
        .appendPath(trackId)
        .build()
    }

    fun videoArtworkUri(videoId: String, thumbnailUri: String): Uri {
      if (thumbnailUri.isNotBlank()) {
        return Uri.parse(thumbnailUri)
      }
      return Uri.Builder()
        .scheme(SCHEME_VIDEO_THUMB)
        .authority("video")
        .appendPath(videoId)
        .build()
    }
  }
}
