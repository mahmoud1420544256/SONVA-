package com.example

import android.app.Application
import android.content.Context
import android.content.pm.ActivityInfo
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration as WorkConfiguration
import androidx.work.WorkManager
import com.example.data.model.AudioTrack
import com.example.data.model.PlaybackSnapshot
import com.example.data.model.QueueSource
import com.example.data.model.VideoItem
import com.example.data.preferences.UserPreferencesRepository
import com.example.playback.MediaEngineHolder
import com.example.playback.VideoPlaybackEngine
import com.example.playback.VideoPlaybackSnapshot
import com.example.ui.components.MiniPlayerMorphState
import com.example.ui.components.SonvaMorphPlayerOverlay
import com.example.ui.components.rememberMiniPlayerMorphState
import com.example.ui.navigation.HomeRoute
import com.example.ui.navigation.VideoPlayerRoute
import com.example.ui.navigation.VideoRouteNavigationDecision
import com.example.ui.navigation.evaluateVideoRouteNavigation
import com.example.ui.navigation.resolveAppRequestedOrientation
import com.example.ui.navigation.resolveVideoForPlayerRoute
import com.example.ui.screens.VideoPlayerScreen
import com.example.ui.theme.SonvaTheme
import com.example.ui.viewmodel.LyricsUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PlayerTransitionAndInterruptionTest {

  @get:Rule
  val tempFolder = TemporaryFolder()

  @get:Rule
  val composeRule = createAndroidComposeRule<ComponentActivity>()

  private lateinit var app: Application
  private var storeJob: Job? = null

  private val sampleTrack = AudioTrack(
    id = "audio-1",
    uri = "content://media/external/audio/media/1001",
    title = "Night Drive",
    artist = "Sonva",
    album = "Signals",
    durationMs = 180_000L,
  )

  private val sampleVideo1 = VideoItem(
    id = "video:1",
    uri = "content://media/external/video/media/2001",
    title = "First Clip",
    displayName = "first.mp4",
    durationMs = 90_000L,
    width = 1920,
    height = 1080,
  )

  private val sampleVideo2 = VideoItem(
    id = "video:2",
    uri = "content://media/external/video/media/2002",
    title = "Second Clip",
    displayName = "second.mp4",
    durationMs = 120_000L,
    width = 1920,
    height = 1080,
  )

  @Before
  fun setUp() {
    app = ApplicationProvider.getApplicationContext()
    if (!WorkManager.isInitialized()) {
      WorkManager.initialize(app, WorkConfiguration.Builder().build())
    }
    MediaEngineHolder.resetForTesting()
    VideoPlaybackEngine.simulateProcessDeathResetForTesting()
    UserPreferencesRepository.setInstanceForTesting(null)
    app.getSharedPreferences("media_prefs", Context.MODE_PRIVATE).edit().clear().commit()
  }

  @After
  fun tearDown() {
    runBlocking {
      withTimeoutOrNull(3_000L) {
        VideoPlaybackEngine.flushAndAwaitForTesting(app)
      }
    }
    MediaEngineHolder.resetForTesting()
    VideoPlaybackEngine.simulateProcessDeathResetForTesting()
    UserPreferencesRepository.setInstanceForTesting(null)
    Shadows.shadowOf(app.mainLooper).idle()
    val job = storeJob
    storeJob = null
    if (job != null) {
      job.cancel()
      runBlocking {
        withTimeoutOrNull(3_000L) {
          job.cancelAndJoin()
        }
      }
    }
  }

  private fun installTestRepo(name: String): UserPreferencesRepository {
    val job = SupervisorJob()
    storeJob = job
    val repo = UserPreferencesRepository.createForTesting(
      appContext = app,
      dataStore = PreferenceDataStoreFactory.create(
        scope = CoroutineScope(job + Dispatchers.IO),
      ) { File(tempFolder.root, "$name.preferences_pb") },
      autoMigrate = false,
    )
    UserPreferencesRepository.setInstanceForTesting(repo)
    return repo
  }

  @Test
  fun `orientation resolver enforces portrait defaults, unlocks music player, and respects video override`() {
    assertEquals(
      ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,
      resolveAppRequestedOrientation(
        isVideoPlayerRoute = false,
        videoAutoRotateFullscreen = true,
        videoLandscapeOverride = null,
        isMusicPlayerRoute = false,
        isExpandedMusicPlayer = false,
      ),
    )
    assertEquals(
      ActivityInfo.SCREEN_ORIENTATION_USER,
      resolveAppRequestedOrientation(
        isVideoPlayerRoute = false,
        videoAutoRotateFullscreen = false,
        videoLandscapeOverride = null,
        isMusicPlayerRoute = true,
        isExpandedMusicPlayer = false,
      ),
    )
    assertEquals(
      ActivityInfo.SCREEN_ORIENTATION_USER,
      resolveAppRequestedOrientation(
        isVideoPlayerRoute = false,
        videoAutoRotateFullscreen = false,
        videoLandscapeOverride = null,
        isMusicPlayerRoute = false,
        isExpandedMusicPlayer = true,
      ),
    )
    assertEquals(
      ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,
      resolveAppRequestedOrientation(
        isVideoPlayerRoute = true,
        videoAutoRotateFullscreen = true,
        videoLandscapeOverride = null,
        isMusicPlayerRoute = false,
        isExpandedMusicPlayer = false,
      ),
    )
    assertEquals(
      ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,
      resolveAppRequestedOrientation(
        isVideoPlayerRoute = true,
        videoAutoRotateFullscreen = true,
        videoLandscapeOverride = false,
        isMusicPlayerRoute = false,
        isExpandedMusicPlayer = false,
      ),
    )
    assertEquals(
      ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,
      resolveAppRequestedOrientation(
        isVideoPlayerRoute = true,
        videoAutoRotateFullscreen = false,
        videoLandscapeOverride = true,
        isMusicPlayerRoute = false,
        isExpandedMusicPlayer = false,
      ),
    )
  }

  @Test
  fun `resolveVideoForPlayerRoute rejects stale mismatched snapshot and engine videos`() {
    assertNull(
      resolveVideoForPlayerRoute(
        routeVideoId = sampleVideo2.id,
        libraryVideo = null,
        stateVideo = sampleVideo1,
        engineVideo = sampleVideo1,
      ),
    )
    assertEquals(
      sampleVideo2,
      resolveVideoForPlayerRoute(
        routeVideoId = sampleVideo2.id,
        libraryVideo = null,
        stateVideo = sampleVideo1,
        engineVideo = sampleVideo2,
      ),
    )
    assertEquals(
      sampleVideo1,
      resolveVideoForPlayerRoute(
        routeVideoId = sampleVideo1.id,
        libraryVideo = sampleVideo1,
        stateVideo = sampleVideo2,
        engineVideo = sampleVideo2,
      ),
    )
  }

  @Test
  fun `evaluateVideoRouteNavigation deduplicates active video and replaces different video`() {
    lateinit var navController: NavHostController
    composeRule.setContent {
      navController = rememberNavController()
      NavHost(navController = navController, startDestination = HomeRoute) {
        composable<HomeRoute> {}
        composable<VideoPlayerRoute> {}
      }
    }
    composeRule.waitForIdle()

    assertEquals(
      VideoRouteNavigationDecision.Push,
      evaluateVideoRouteNavigation(navController.currentBackStackEntry, sampleVideo1.id, fromHiddenVault = false),
    )

    composeRule.runOnUiThread {
      navController.navigate(VideoPlayerRoute(sampleVideo1.id, fromHiddenVault = false))
    }
    composeRule.waitForIdle()

    assertEquals(
      VideoRouteNavigationDecision.IgnoreDuplicate,
      evaluateVideoRouteNavigation(navController.currentBackStackEntry, sampleVideo1.id, fromHiddenVault = false),
    )
    assertEquals(
      VideoRouteNavigationDecision.ReplaceExisting,
      evaluateVideoRouteNavigation(navController.currentBackStackEntry, sampleVideo2.id, fromHiddenVault = false),
    )
    assertEquals(
      VideoRouteNavigationDecision.ReplaceExisting,
      evaluateVideoRouteNavigation(navController.currentBackStackEntry, sampleVideo1.id, fromHiddenVault = true),
    )
  }

  @Test
  fun `MiniPlayerMorphState snapCollapsed synchronously zeroes progress and collapses null track overlay`() {
    lateinit var morphState: MiniPlayerMorphState
    var trackState by mutableStateOf<AudioTrack?>(sampleTrack)

    composeRule.mainClock.autoAdvance = false
    composeRule.setContent {
      SonvaTheme {
        morphState = rememberMiniPlayerMorphState()
        Box(modifier = Modifier.fillMaxSize()) {
          SonvaMorphPlayerOverlay(
            morphState = morphState,
            playbackState = PlaybackSnapshot(currentTrack = trackState),
            lyricsState = LyricsUiState(),
            customPlaylistNames = emptyList(),
            customPlaylists = emptyList(),
            favoriteCount = 0,
            onPlayPause = {},
            onNext = {},
            onPrevious = {},
            onSeekTo = {},
            onToggleFavorite = {},
            onToggleShuffle = {},
            onCycleRepeat = {},
            onJumpToQueueIndex = {},
            onAddTrackToPlaylist = { _, _ -> },
            onCreatePlaylist = {},
            onCreatePlaylistWithTrack = { _, _ -> },
            onOpenLyrics = {},
            onOpenEqualizer = {},
            onOpenCutter = {},
            onSetPlaybackSpeed = {},
            onStartSleepTimerMinutes = {},
            onSetSleepTimerEndOfTrack = {},
            onCancelSleepTimer = {},
          )
        }
      }
    }

    composeRule.mainClock.advanceTimeByFrame()
    composeRule.runOnUiThread {
      morphState.expand()
    }
    composeRule.mainClock.advanceTimeBy(180L, ignoreFrameDuration = true)
    composeRule.mainClock.advanceTimeByFrame()
    assertTrue("Morph must become active while expanding", morphState.isActive)
    assertTrue("Morph progress must advance above zero", morphState.progress > 0.05f)

    composeRule.runOnUiThread {
      morphState.snapCollapsed()
      assertEquals(0f, morphState.progress, 0.0001f)
      assertFalse(morphState.isActive)
    }

    // Re-expand then clear track to verify SonvaMorphPlayerOverlay collapses on null track
    composeRule.runOnUiThread {
      morphState.expand()
    }
    composeRule.mainClock.advanceTimeBy(400L, ignoreFrameDuration = true)
    composeRule.mainClock.advanceTimeByFrame()
    assertTrue(morphState.isActive)

    composeRule.mainClock.autoAdvance = true
    composeRule.waitForIdle()
    composeRule.runOnUiThread {
      trackState = null
    }
    composeRule.waitForIdle()
    Shadows.shadowOf(app.mainLooper).idle()
    assertFalse("Overlay must collapse when active track becomes null", morphState.isActive)
    assertEquals(
      0,
      composeRule.onAllNodesWithTag("mini_player_morph_overlay").fetchSemanticsNodes().size,
    )
  }

  @Test
  fun `VideoPlaybackEngine openAndPlay deduplicates duplicate open and preserves session state unless forceRestart`() {
    installTestRepo("video_dedup_test")
    runBlocking {
      VideoPlaybackEngine.hydrateAndAwaitForTesting(app)
    }

    composeRule.runOnUiThread {
      VideoPlaybackEngine.openAndPlay(app, sampleVideo1, listOf(sampleVideo1, sampleVideo2))
    }
    Shadows.shadowOf(app.mainLooper).idle()

    val firstPlayer = VideoPlaybackEngine.player
    assertTrue(firstPlayer != null)
    composeRule.runOnUiThread {
      VideoPlaybackEngine.setAbLoopPointA(1_000L)
      VideoPlaybackEngine.setAbLoopPointB(5_000L)
    }
    Shadows.shadowOf(app.mainLooper).idle()
    assertEquals(1_000L, VideoPlaybackEngine.state.value.abLoopStartMs)
    assertEquals(5_000L, VideoPlaybackEngine.state.value.abLoopEndMs)

    // Duplicate openAndPlay for the same active video should not tear down player or clear A-B loop
    composeRule.runOnUiThread {
      VideoPlaybackEngine.openAndPlay(app, sampleVideo1, listOf(sampleVideo1, sampleVideo2))
    }
    Shadows.shadowOf(app.mainLooper).idle()

    assertSame(firstPlayer, VideoPlaybackEngine.player)
    assertEquals(1_000L, VideoPlaybackEngine.state.value.abLoopStartMs)
    assertEquals(5_000L, VideoPlaybackEngine.state.value.abLoopEndMs)
    assertTrue(firstPlayer!!.playWhenReady)

    // Explicit forceRestart = true resets per-session state as expected
    composeRule.runOnUiThread {
      VideoPlaybackEngine.openAndPlay(
        context = app,
        video = sampleVideo1,
        queue = listOf(sampleVideo1, sampleVideo2),
        isHiddenVault = false,
        forceRestart = true,
      )
    }
    Shadows.shadowOf(app.mainLooper).idle()
    assertNull(VideoPlaybackEngine.state.value.abLoopStartMs)
  }

  @Test
  fun `MediaEngineHolder loadQueue autoPlay=false leaves active video playing while autoPlay=true pauses video`() {
    installTestRepo("music_video_handoff_test")
    runBlocking {
      VideoPlaybackEngine.hydrateAndAwaitForTesting(app)
    }
    MediaEngineHolder.getOrCreatePlayer(app)

    composeRule.runOnUiThread {
      VideoPlaybackEngine.openAndPlay(app, sampleVideo1, listOf(sampleVideo1))
    }
    Shadows.shadowOf(app.mainLooper).idle()
    assertTrue(VideoPlaybackEngine.player?.playWhenReady == true)

    // Preloading audio queue with autoPlay = false must NOT interrupt active video playback
    composeRule.runOnUiThread {
      MediaEngineHolder.loadQueue(listOf(sampleTrack), QueueSource.ALL_SONGS, 0, autoPlay = false)
    }
    Shadows.shadowOf(app.mainLooper).idle()
    assertTrue(VideoPlaybackEngine.player?.playWhenReady == true)

    // Starting audio queue with autoPlay = true pauses active video playback
    composeRule.runOnUiThread {
      MediaEngineHolder.loadQueue(listOf(sampleTrack), QueueSource.ALL_SONGS, 0, autoPlay = true)
    }
    Shadows.shadowOf(app.mainLooper).idle()
    assertFalse(VideoPlaybackEngine.player?.playWhenReady == true)
    assertTrue(MediaEngineHolder.player?.playWhenReady == true)
  }

  @Test
  fun `VideoPlaybackEngine pauseIfPlaying cancels pending hydration prepare job`() {
    installTestRepo("pending_prepare_cancel_test")
    // Intentionally do NOT pre-hydrate so openAndPlay schedules pendingPlaybackPrepareJob
    composeRule.runOnUiThread {
      VideoPlaybackEngine.openAndPlay(app, sampleVideo1, listOf(sampleVideo1))
      VideoPlaybackEngine.pauseIfPlaying()
    }
    val deadline = System.currentTimeMillis() + 1_500L
    while (System.currentTimeMillis() < deadline) {
      Shadows.shadowOf(app.mainLooper).idle()
      Thread.sleep(10L)
    }

    assertFalse(
      "Pending video preparation must remain paused once cancelled by pauseIfPlaying()",
      VideoPlaybackEngine.player?.playWhenReady == true,
    )
  }

  @Test
  fun `VideoPlayerScreen with manageOrientationLocally false preserves host orientation on dispose`() {
    installTestRepo("host_orientation_test")
    runBlocking {
      VideoPlaybackEngine.hydrateAndAwaitForTesting(app)
    }

    var showVideoScreen by mutableStateOf(true)
    var landscapeOverride by mutableStateOf<Boolean?>(true)

    composeRule.setContent {
      SonvaTheme {
        if (showVideoScreen) {
          VideoPlayerScreen(
            video = sampleVideo1,
            videoState = VideoPlaybackSnapshot(currentVideo = sampleVideo1),
            onStartVideo = {},
            onTogglePlayPause = {},
            onSeekTo = {},
            onSeekBy = {},
            onSetSpeed = {},
            onToggleRepeat = {},
            onBack = { showVideoScreen = false },
            manageOrientationLocally = false,
            isLandscapeOverride = landscapeOverride,
            onLandscapeChanged = { landscapeOverride = it },
          )
        }
      }
    }
    composeRule.waitForIdle()

    // Simulate SonvaApp transitioning straight to MusicPlayerRoute (USER orientation) while VideoPlayerScreen disposes
    composeRule.runOnUiThread {
      composeRule.activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_USER
      showVideoScreen = false
    }
    composeRule.waitForIdle()

    assertEquals(
      ActivityInfo.SCREEN_ORIENTATION_USER,
      composeRule.activity.requestedOrientation,
    )
  }

  @Test
  fun `VideoPlaybackEngine openAndPlay pauses active music playback`() {
    installTestRepo("video_pauses_music_test")
    runBlocking {
      VideoPlaybackEngine.hydrateAndAwaitForTesting(app)
    }
    MediaEngineHolder.getOrCreatePlayer(app)

    composeRule.runOnUiThread {
      MediaEngineHolder.loadQueue(listOf(sampleTrack), QueueSource.ALL_SONGS, 0, autoPlay = true)
    }
    Shadows.shadowOf(app.mainLooper).idle()
    assertTrue(MediaEngineHolder.player?.playWhenReady == true)

    composeRule.runOnUiThread {
      VideoPlaybackEngine.openAndPlay(app, sampleVideo1, listOf(sampleVideo1))
    }
    Shadows.shadowOf(app.mainLooper).idle()

    assertFalse(
      "Music playWhenReady must be paused when video playback starts",
      MediaEngineHolder.player?.playWhenReady == true,
    )
    assertTrue(VideoPlaybackEngine.player?.playWhenReady == true)
  }

  @Test
  fun `MiniPlayerMorphState rapid expand-collapse-expand settles cleanly expanded`() {
    lateinit var morphState: MiniPlayerMorphState

    composeRule.setContent {
      SonvaTheme {
        morphState = rememberMiniPlayerMorphState()
      }
    }
    composeRule.waitForIdle()

    composeRule.runOnUiThread {
      morphState.expand()
      morphState.collapse()
      morphState.expand()
    }
    composeRule.waitForIdle()

    assertTrue(morphState.targetExpanded)
    assertTrue(morphState.isActive)
    assertEquals(1f, morphState.progress, 0.01f)
  }
}
