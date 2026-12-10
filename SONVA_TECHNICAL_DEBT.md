# SONVA — سجل الديون التقنية والمشكلات المفتوحة (Technical Debt & Issues)

**المرجع:** القسم 12 من `SONVA_DEVELOPMENT_MASTER_PLAN.md`  
**آخر تحديث:** 2026-12-10  
**ملاحظة:** مستند بالكامل على فحص الشيفرة الفعلية قبل أي تعديلات برمجية.

---

## أولوية حرجة / عالية (`P0` – `P1`)

### `TD-001` [`P1` — Resolved / Closed (`RM-02`)] فقدان مواضع استئناف الفيديو بعد إغلاق التطبيق
- **الموقع:** `LegacyFlutterPrefsMigrator.kt`, `MediaModels.kt`, `UserPreferencesRepository.kt`, `VideoPlaybackEngine.kt`, `VideoPlaybackService.kt`, `SonvaApp.kt`, `VideoPositionPersistenceRobolectricTest.kt`
- **الوصف والحل المطبّق:**
  1. إضافة مفتاح `VIDEO_PLAYBACK_POSITIONS_JSON` (`video_playback_positions_v1`) ونموذج `VideoPlaybackPositionEntry` مع دوال القراءة والحفظ والتقليم في `UserPreferencesRepository` (حد أقصى `250` سجلاً بالأحدث عبر `updatedAtMs`، ومسح ذري عند تعطيل `rememberPlaybackPosition`).
  2. إبقاء `lastPositionsMs` كذاكرة سريعة محمية بـ `stateLock` مع تحميل أولي غير حاجب للخيط الرئيسي (`ensureHydrated`) وحفظ متسلسل ومجمّع (`5000ms` أثناء التشغيل، `350ms` لـ `seekTo`/`seekBy`، وحفظ فوري عند الإيقاف المؤقت و`STATE_ENDED` وتبديل القائمة و`stopAndReleaseSession` و`ON_STOP` و`onTaskRemoved`/`onDestroy`).
  3. تصفير المواضع المنتهية أو ضمن آخر `2.5s` واستبعاد المقاطع القصيرة جداً (`< 2501ms`).
  4. **الخصوصية وحدود النطاق:** مواضع فيديوهات `Hidden Vault` تبقى بالذاكرة فقط أثناء الجلسة ومستثناة تماماً من التخزين الدائم والنسخ الاحتياطي؛ كما أن استمرار الموضع عند تغيّر `MediaStore ID` بعد نقل أو إعادة تسمية الملف يظل خارج نطاق `RM-02` وغير محلول ضمنها.
- **التحقق:** نجحت حزمة الاختبارات الكاملة `./gradlew :app:testDebugUnitTest --console=plain` (`37/37` حزمة، `213/213` اختباراً، `0` فشل، `0` أخطاء، `0` تجاوز خلال `57s` — متضمنةً `8/8` اختبارات جديدة في `VideoPositionPersistenceRobolectricTest`)؛ وتبقى اختبارات الأجهزة الفعلية `UNVERIFIED`.
- **المرحلة المرتبطة:** M03 (Video Core)

### `TD-002` [`P1` — Open] تجزؤ نظام النسخ الاحتياطي وفقدان بيانات مستخدم مهمة
- **الموقع:** `UserPreferencesRepository.kt` (`exportFullAppBackupJson`/`importFullAppBackupJson`) و`data/pegel/PegelBackup.kt`
- **الوصف:** يوجد مساران منفصلان لا يغطيان: الترتيب اليدوي للأغاني والفيديوهات، عدادات التشغيل (`playCounts`/`lastPlayedAt`)، صور الخلفية/الأفاتار، موضع/طابور التشغيل، مع عدم وجود بيان واضح للمستخدم حول ما هو مشمول ومستثنى.
- **المرحلة المرتبطة:** M12 (Integration & Data)

### `TD-003` [`P1` — Resolved / Closed (`RM-03` + `RM-04`)] عدم تفعيل محرك الصوت تلقائياً عند اختيار غرفة Reverb وازدواجية `eq_*`
- **الموقع:** `ui/sonva/SonvaAudioScreen.kt`, `ui/viewmodel/SonvaPlayerViewModel.kt`, `data/preferences/UserPreferencesRepository.kt`, `data/preferences/LegacyFlutterPrefsMigrator.kt`
- **الوصف والحل المطبّق:**
  1. **مُغلق (`RM-03`):** استدعاء `ensurePegelEnabled()` داخل `onSelectReverb` عند `room != ReverbRoom.NONE` وتمرير `soundVm::mutate` لـ `onMutateSound` حتى يتفعّل المحرك ومعالج `reverbProcessor` تلقائياً عند اختيار أي غرفة دون إعادة تشغيله عند تحويل المفتاح إلى `NONE` (`SonvaAudioIntegrationTest` `7/7` و`SonvaReverbAudioProcessorTest` `3/3`).
  2. **مُغلق (`RM-04`):** فصل مصدر `visualizerStyle` إلى `UserPrefKeys.CANVAS_VISUALIZER_STYLE` (`canvas_visualizer_style_v1`) و`visualizerStyleFlow` مع ترحيل `EQ_VISUALIZER_STYLE` في `ensureMigrated()` وقراءة احتياطية متوافقة، وإضافة `SonvaPlayerViewModel.visualizerStyle` وربط `SonvaAudioScreen` به مباشرة (`Phase1PreferencesPersistenceTest` `8/8` و`SonvaAudioIntegrationTest` `7/7`).
- **المرحلة المرتبطة:** M04 / M05 / M06

### `TD-004` [`P1` — Resolved / Closed (`RM-01`)] عدم القدرة على إتمام تشغيل حزمة اختبارات الوحدة `:app:testDebugUnitTest` ضمن المهلة
- **الموقع:** `app/build.gradle.kts` واختبارات `SplashScreenRobolectricTest.kt`, `OrientationLockRobolectricTest.kt`, `StartupActivityRecreationRobolectricTest.kt`, `StartupFlowRobolectricTest.kt`
- **الوصف والحل المطبّق:**
  1. ضبط `maxHeapSize = "2048m"` وحل مسار `maven.repo.local` في `testOptions.unitTests.all` داخل `app/build.gradle.kts`.
  2. استبدال `performScrollTo()` العالقة مع `autoAdvance = false` في `SplashScreenRobolectricTest` بتمرير دلالي صريح مع تحريك ساعة الإطارات.
  3. توحيد تنظيف دورة حياة `DataStore` في `OrientationLockRobolectricTest`, `StartupActivityRecreationRobolectricTest`, `StartupFlowRobolectricTest` (تفريغ `MainLooper` وإعادة ضبط `MediaEngineHolder` وإلغاء `storeJob` مع مهلة صريحة تفشل بصراحة عند التسرب).
- **التحقق:** نجحت 4 تشغيلات متتالية لـ `./gradlew :app:testDebugUnitTest --console=plain` (`36/36` ملفاً، `205/205` اختباراً، `0` فشل، `0` تجاوز) خلال `43s`–`49s`.
- **المرحلة المرتبطة:** M01 / M13

---

## أولوية متوسطة (`P2`)

### `TD-005` [`P2` — Open] شيفرة معزولة أو يتيمة غير متصلة بمسار التنفيذ الفعلي
- **المواقع:**
  - `MediaEngineHolder.kt` (`dspAudioProcessor = SonvaDspAudioProcessor()`, `attachAudioEffects()` المعطّلة عند `usePegelOnly = true`)
  - `SonvaAudioScreen.kt` (منطق وطلب صلاحية `RECORD_AUDIO` و`visualizerNeedsMic` رغم اعتماد `SonvaPcmTapProcessor`)
  - `ui/pegel/` (`PegelSuggestionBanner`, `PegelEqCard`, `PegelCurveView`, `PegelEffectCard` غير مربوطة بأي شاشة نشطة)
  - `AndroidManifest.xml` / `playback/MediaActionReceiver.kt` (أوامر مخصصة لا يستخدمها `PlaybackService` الحالي)
- **المخاطر:** تضليل قراءة البنية وصعوبة الصيانة إذا لم تُحدَّد حالتها (تفعيل أو إزالة بموافقة).
- **المرحلة المرتبطة:** M01 / M04 / M05 / M06 / M09

### `TD-006` [`P2` — Partially Resolved (`RM-05` Verified) / Echo Unification Open (`RM-15`)] توطين إشعارات `Echo` وتوحيد تنسيقها
- **المواقع:** `playback/EchoNotificationLocalizer.kt`, `playback/NewAudioMonitorWorker.kt`, `playback/PlaybackService.kt`, `ui/i18n/SonvaStrings.kt`
- **الوصف والوضع الحالي:** تم إغلاق شق التوطين بالكامل في `RM-05` (`SonvaStrings` + `EchoNotificationLocalizer` عبر AR/EN/FR للقنوات والحالات وأزرار التحكم وإشعارات المسارات الجديدة مع التحديث الموضعي للقنوات والتحقق عبر `EchoNotificationLocalizationTest` `5/5` و`PlaybackMediaSessionNotificationTest` `4/4`). ويبقى شق توحيد طبقة تنسيق الإشعارات ومنع التكرار الأوسع مخصصاً لـ `RM-15`.
- **المرحلة المرتبطة:** M09 (Echo)

### `TD-007` [`P2` — Open] تداخل تخزين الحالة بين `MediaPreferences` و`UserPreferencesRepository`
- **المواقع:** `data/preferences/MediaPreferences.kt`, `data/preferences/UserPreferencesRepository.kt`
- **الوصف:** استخدام `SharedPreferences` (`media_prefs`) و`DataStore` (`sonva_prefs`) معاً مع تزامن متقاطع لـ `favorites_ids`، إضافة إلى تخزين خط أساس الإشعارات في ملف `SharedPreferences` ثالث (`sonva_audio_baseline_v1`).
- **المرحلة المرتبطة:** M01 / M12

### `TD-008` [`P2` — Resolved / Closed (`RM-09`)] تعارض مسارات التوجيه والمشغّل الكامل ومقاطعات الانتقال
- **المواقع:** `MainActivity.kt`, `ui/navigation/PlayerTransitionCoordinator.kt`, `ui/components/MiniPlayerMorph.kt`, `ui/screens/VideoPlayerScreen.kt`, `ui/SonvaApp.kt`, `ui/viewmodel/SonvaPlayerViewModel.kt`, `playback/VideoPlaybackEngine.kt`, `playback/MediaEngineHolder.kt`, `PlayerTransitionAndInterruptionTest.kt`
- **الوصف والحل المطبّق:**
  1. توحيد مرجعية الاتجاه عبر `resolveAppRequestedOrientation(...)` مع إبقاء `SCREEN_ORIENTATION_PORTRAIT` في `MainActivity` عند التشغيل البارد (`savedInstanceState == null`) وإلغاء كتابة `onDispose` المتنافسة في `VideoPlayerScreen` عند استضافته داخل `SonvaApp` (`manageOrientationLocally = false`).
  2. إزالة وميض فتح الفيديو عبر `EnterTransition.None` لمسار `VideoPlayerRoute`، وتفادي التشغيل المكرر في `VideoPlaybackEngine.openAndPlay` لنفس الفيديو النشط، وحجب العناصر القديمة غير المطابقة للمعرّف عبر `resolveVideoForPlayerRoute`، ومنع الدفع المكرر في `NavController` عبر `evaluateVideoRouteNavigation` و`navigateSingleTopRoute`.
  3. الحفاظ على `MusicPlayerRoute` و`SonvaMorphPlayerOverlay` معاً مع منع تداخلهما (`supportsMiniPlayerMorph` يستبعد `MusicPlayerRoute`، و`MiniPlayerMorphState.snapCollapsed()` يصفر التقدم وحالة النشاط فورياً في الإطار نفسه دون وميض إخفاء، وينهار التراكب تلقائياً عند `currentTrack == null`).
  4. إصلاح مقاطعات الصوت/الفيديو: إلغاء `pendingPlaybackPrepareJob` وإيقاف الحالة المخزنة مؤقتاً (`playWhenReady`) في `VideoPlaybackEngine.pauseIfPlaying()`، وقصر إيقاف الفيديو داخل `MediaEngineHolder.loadQueue` على `autoPlay == true`، وحفظ `PauseOrigin.USER` في `MediaEngineHolder.togglePlayPause()`.
- **التحقق:** نجح `compile_applet`، ونجحت الحزم الست المركّزة (`29/29` اختباراً — منها `PlayerTransitionAndInterruptionTest` `10/10`)؛ وتبقى اختبارات الجهاز الفعلي/العتاد `UNVERIFIED`.
- **المرحلة المرتبطة:** M01 / M02 / M03

### `TD-009` [`P2` — Open] تضخم بعض الملفات المحورية وغياب فصل طبقة Domain الصريح
- **المواقع:** `MediaEngineHolder.kt`, `SonvaLibraryViewModel.kt`, `SonvaAudioComponents.kt` (1712 سطراً)
- **الوصف:** تجمع ملفات مفردة مسؤوليات كثيرة وحالة متغيرة مشتركة بين الواجهة والخدمة دون عزل واضح، مما يزيد كلفة التعديل والاختبار.
- **المرحلة المرتبطة:** M01

---

## أولوية منخفضة (`P3`)

### `TD-010` [`P3` — Resolved / Closed (`RM-06`)] ظل `MiniPlayer` المسطّح مقارنة بتوجيه التصميم البارز
- **الموقع:** `ui/components/MiniPlayer.kt`
- **الوصف والحل المطبّق:** رفع `shadowElevation` في `Surface` الخاصة بـ `MiniPlayer` إلى `8.dp * morphAlpha` ليتطابق مع ارتفاع البطاقات البارزة في SONVA ويتلاشى بسلاسة أثناء التحول إلى المشغل الكامل (`MiniPlayerMorphRobolectricTest` `3/3` و`SonvaUiRobolectricTest` `8/8`).
- **المرحلة المرتبطة:** M05 / التلميع البصري

### `TD-011` [`P3` — Open] بقايا إعدادات القالب في `build.gradle.kts` و`metadata.json`
- **المواقع:** `app/build.gradle.kts`, `metadata.json`
- **الوصف:** `applicationId` لا يزال `"com.example.native_media_app"`، وإضافة `com.google.gms.google-services` مفعّلة مع تحذير، و`metadata.json` يذكر `MAJOR_CAPABILITY_SERVER_SIDE_GEMINI_API` دون أي ميزة سحابية أو AI في التطبيق.
- **المرحلة المرتبطة:** M01 / M13

### `TD-012` [`P3` — Resolved / Closed (`RM-07`)] وضوح تسمية رابط الترجمة الخارجي وحفظ تفضيلات `Verse` الدائم
- **الموقع:** `MediaModels.kt`, `LegacyFlutterPrefsMigrator.kt`, `UserPreferencesRepository.kt`, `SonvaPlayerViewModel.kt`, `SonvaApp.kt`, `MusicPlayerScreen.kt`, `SonvaStrings.kt`, `LyricsScreens.kt`, `VersePreferencesPersistenceTest.kt`
- **الوصف والحل المطبّق:**
  1. حفظ `syncOffsetMs` و`fontScaleLevel` لكل مقطع عبر مفتاح `VERSE_TRACK_PREFERENCES_JSON` في DataStore باستخدام معرّف مستقر (`AudioTrack.id` ثم احتياطات آمنة، سقف 500 مقطع، وإزالة الافتراضيات وتفادي الكتابات الزائدة) مع تزامن متفائل في `SonvaPlayerViewModel` وتطبيق الإزاحة في معاينة كلمات `MusicPlayerScreen`.
  2. توضيح تسميات البحث في Google وGenius والترجمة عبر Google كروابط خارجية صريحة في العربية والإنجليزية والفرنسية (`SonvaStrings.kt` و`LyricsScreens.kt` مع أيقونة `OpenInNew` وخيار في قائمة الثلاث نقاط) مع الحفاظ على الوجهات الخارجية وتصميم الشاشة نفسه.
- **التحقق:** نجح `compile_applet`، ونجحت الحزم الخمس المركّزة (`33/33` اختباراً — منها `VersePreferencesPersistenceTest` `5/5`)؛ وتبقى اختبارات الجهاز الفعلي `UNVERIFIED`.
- **المرحلة المرتبطة:** M07 (Lyrics / Verse)
