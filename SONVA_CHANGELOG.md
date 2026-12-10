# SONVA — سجل التغييرات (Changelog)

**المرجع:** القسم 12 من `SONVA_DEVELOPMENT_MASTER_PLAN.md`  
**الصيغة:** توثيق كل تغيير فعلي في الملفات أو التوثيق مع الأدلة ونتائج التحقق.

---

## [2026-12-09] — تأسيس مرجعية التطوير والوثائق الحاكمة (Baseline Governance Setup)

### التغييرات المنفذة
- إنشاء الملفات المرجعية الخمسة في المجلد الجذري للمشروع دون أي تعديل على ملفات الكود المصدري أو البناء:
  - `SONVA_DEVELOPMENT_MASTER_PLAN.md` (الوثيقة الرئيسية + مصفوفة حالة M01–M13 المحدّثة)
  - `SONVA_DECISIONS.md` (سجل القرارات المعتمدة والمفتوحة)
  - `SONVA_TECHNICAL_DEBT.md` (سجل الديون التقنية المصنفة P1–P3)
  - `SONVA_TEST_REPORT.md` (تقرير نتائج الفحص والبناء والاختبار الفعلي)
  - `SONVA_CHANGELOG.md` (هذا الملف)

### الأساس المرجعي
- فحص شامل لملفات المصدر تحت `app/src/main/java/com/example/`، وملفات الموارد والأصول، وإعدادات `gradle/libs.versions.toml` و`app/build.gradle.kts` و`AndroidManifest.xml` و`metadata.json`.
- **حالة البناء المسجلة:** `compile_applet` نجح سابقاً (دون أي تعديل لاحق على الكود المصدري).
- **حالة الاختبارات المسجلة:** حزمة `:app:testDebugUnitTest` لم تكتمل (تجاوزت المهلة الزمنية `DEADLINE_EXCEEDED`) وتبقى `UNVERIFIED`.

---

## [2026-12-09] — إعداد خارطة التطوير القادمة (Planning Phase — No Code Edits)

### التغييرات المنفذة
- إنشاء الوثيقة التخطيطية `SONVA_NEXT_DEVELOPMENT_ROADMAP.md` في المجلد الجذري للمشروع بناءً على الوثائق المرجعية الخمس وفحص أحدث ملفات الكود (`MediaEngineHolder.kt`, `NewAudioMonitorWorker.kt`, `PegelBackup.kt`, `UserPreferencesRepository.kt`, `SonvaApp.kt`, `LyricsScreens.kt`).
- تصنيف جميع المهام القادمة إلى (إصلاح خلل، استكمال وظيفة ناقصة، تحسين وظيفة موجودة، إضافة وظيفة جديدة، إنشاء نظام جديد) وتنظيمها في 5 مراحل متسلسلة مع الاعتماديات ومعايير القبول والمخاطر.
- **نطاق التعديل:** وثائق التخطيط والسجل فقط؛ **لم يُعدَّل أي ملف كود مصدري أو إعداد بناء**.

---

## [2026-12-09] — تنفيذ وإغلاق `RM-01`: إصلاح واستقرار حزمة اختبارات `:app:testDebugUnitTest` (`TD-004`)

### التغييرات المنفذة (ضمن النطاق المعتمد فقط)
- `app/build.gradle.kts`:
  - ضبط `maxHeapSize = "2048m"` ضمن `testOptions.unitTests.all`.
  - إضافة حل متوافق مع البيئات لـ `maven.repo.local` (التحقق من `-Dmaven.repo.local` ثم `${user.home}/.m2/repository` ثم `MAVEN_REPO_LOCAL` ثم `/home/appuser/.m2/repository` عند احتوائه على حزم Robolectric) لتلافي طلبات الشبكة الفاشلة (`HTTP 429`).
- `app/src/test/java/com/example/SplashScreenRobolectricTest.kt`:
  - استبدال `performScrollTo()` داخل `assertShortOrLandscapeLayoutClean()` (التي كانت تدخل في حلقة لا نهائية عند `mainClock.autoAdvance = false` بسبب رسوميات التمرير المتحركة في `ScrollableKt.semanticsScrollBy`) بالتحقق من `VerticalScrollAxisRange` والترتيب غير المتداخل، ثم التمرير عبر `SemanticsActions.ScrollBy` مع تقدم ساعة الإطارات (`advanceTimeByFrame()` و`advanceTimeBy(1000L, ignoreFrameDuration = true)`).
- `app/src/test/java/com/example/OrientationLockRobolectricTest.kt` و`app/src/test/java/com/example/StartupActivityRecreationRobolectricTest.kt` و`app/src/test/java/com/example/StartupFlowRobolectricTest.kt`:
  - توحيد آلية إنهاء `DataStore` في `closeStoreJob()` عبر: إعادة ضبط `UserPreferencesRepository` و`MediaEngineHolder`، تفريغ `Shadows.shadowOf(app.mainLooper).idle()`، إلغاء `storeJob` مع تفريغ متدرج للـ `MainLooper`، ثم انتظار `withTimeoutOrNull(3_000L) { job.cancelAndJoin() }` مع رمي `AssertionError` صريح وتسجيل خطأ إذا بقيت أي Coroutine معلقة.

### التحقق والنتائج
- `compile_applet`: نجح (`Build succeeded`).
- `./gradlew :app:testDebugUnitTest --console=plain` (دون متغيرات بيئة إضافية):
  - **4 تشغيلات كاملة متتالية:** نجحت جميعها بالكامل خلال **`49s`، `45s`، `46s`، `43s`**.
  - **الإجمالي المؤكد من تقارير XML:** `36` ملف اختبار، `205` اختبارات ناجحة، `0` فشل، `0` أخطاء، `0` تجاوز.
- تم الحفاظ على جميع ملفات التطبيق الإنتاجية ومحرك Pegel دون أي تعديل، وعلى جميع الاختبارات الـ 205 دون تعطيل أو تقليص تغطية.

---

## [2026-12-09] — تنفيذ وإغلاق `RM-02`: الحفظ الدائم لمواضع تشغيل الفيديو عبر DataStore (`TD-001`)

### التغييرات المنفذة (ضمن النطاق المعتمد فقط)
- `app/src/main/java/com/example/data/preferences/LegacyFlutterPrefsMigrator.kt`:
  - إضافة مفتاح DataStore `UserPrefKeys.VIDEO_PLAYBACK_POSITIONS_JSON` (`video_playback_positions_v1`).
- `app/src/main/java/com/example/data/model/MediaModels.kt`:
  - إضافة نموذج `VideoPlaybackPositionEntry(positionMs, durationMs, updatedAtMs)`.
- `app/src/main/java/com/example/data/preferences/UserPreferencesRepository.kt`:
  - إضافة `VideoResumeBootstrapSnapshot` و`videoPlaybackPositionsFlow` ودوال القراءة والحفظ والمسح والتهذيب بحد أقصى `MAX_VIDEO_PLAYBACK_POSITIONS = 250` (LRU حسب `updatedAtMs`).
  - تطبيق المسح الذري لمواضع الفيديو عند تعطيل `rememberPlaybackPosition` في `savePlaybackBehavior(...)`، واستبعاد معرفات الفيديوهات المخفية من `VIDEO_IDENTITY_RECORDS_JSON`.
  - الإبقاء على `exportFullAppBackupJson()` و`importFullAppBackupJson()` دون تضمين مواضع الفيديو.
- `app/src/main/java/com/example/playback/VideoPlaybackEngine.kt`:
  - الإبقاء على `lastPositionsMs` كذاكرة سريعة مسندة بكتابة متسلسلة غير متصادمة (`persistenceScope` + `persistenceMutex` + `NonCancellable`).
  - منع الكتابة كل `250ms` واستبدالها بنقاط تحقق كل `5000ms` وإرجاء `350ms` لـ `seekTo`/`seekBy` وحفظ فوري عند الإيقاف المؤقت و`STATE_ENDED` وتبديل القائمة و`stopAndReleaseSession` و`flushPlaybackPosition`.
  - إضافة تحميل أولي غير حاجب للخيط الرئيسي (`ensureHydrated` دون `runBlocking`) مع معالجة التشغيل البارد قبل استئناف الموضع القديم والحفاظ على توافق `MediaSession`.
  - تطبيق عزل الخزنة (Option A: مواضع `Hidden Vault` في الذاكرة فقط ولا تُحفظ في DataStore ولا تدخل النسخ الاحتياطي) والتطبيع عند النهاية/المقاطع القصيرة وإلغاء الكتابات المعلقة عند إيقاف `rememberPlaybackPosition`.
- `app/src/main/java/com/example/playback/VideoPlaybackService.kt`:
  - استدعاء `VideoPlaybackEngine.flushPlaybackPosition(this)` في `onTaskRemoved` و`onDestroy`.
- `app/src/main/java/com/example/ui/SonvaApp.kt`:
  - استدعاء `flushPlaybackPosition(appContext)` في `ON_STOP`، ومزامنة `rememberPlaybackPosition` و`markKnownHiddenVideos` وتمرير `isHiddenVault`.
- `app/src/test/java/com/example/VideoPositionPersistenceRobolectricTest.kt` *(جديد)*:
  - إضافة `8` اختبارات Robolectric تغطي الاستمرارية عبر إعادة التشغيل البارد غير الحاجب، حفظ الفيديو الصادر عند التنقل في القائمة مع بدء التالي من `0L`، تفريغ `VideoPlaybackService`، تعطيل التذكّر، التطبيع، عزل `Hidden Vault`، حد `250` سجلاً واستبعاده من النسخ الاحتياطي، والحفظ المؤجل وإلغاؤه.

### حدود النطاق الموثّقة
- **مواضع `Hidden Vault`:** مستثناة من التخزين الدائم في DataStore ومن النسخ الاحتياطي وتبقى بالذاكرة فقط أثناء الجلسة.
- **هوية الملفات بعد النقل أو إعادة التسمية:** لم تُعدّل `VideoIdentityEngine`، وبقيت معالجة تغيّر `MediaStore ID` بعد النقل أو إعادة التسمية خارج نطاق `RM-02` وغير محلولة ضمنها.

### التحقق والنتائج
- `compile_applet`: نجح (`Build succeeded`).
- `./gradlew :app:testDebugUnitTest --console=plain`: نجحت **`37/37` حزمة — `213/213` اختباراً (`0` فشل، `0` أخطاء، `0` تجاوز)** خلال **`57s`** (منها `8/8` اختبارات في `VideoPositionPersistenceRobolectricTest` خلال `1.37s`).
- اختبارات الأجهزة الفعلية: تبقى **`UNVERIFIED`** (الاختبارات المنفذة كلها اختبارات JVM / Robolectric).

---

## [2026-12-10] — تنفيذ وإغلاق `RM-03`: التفعيل التلقائي لمحرك الصوت عند اختيار غرفة Reverb (الجزء 1 من `TD-003`)

### التغييرات المنفذة
- `app/src/main/java/com/example/ui/sonva/SonvaAudioScreen.kt`:
  - استدعاء `ensurePegelEnabled()` داخل `onSelectReverb` في `SonvaAudioScreenContent` عندما يكون `room != ReverbRoom.NONE`.
  - تمرير `soundVm::mutate` مباشرة إلى `onMutateSound` في `SonvaAudioScreen` بحيث يفعّل اختيار أي غرفة Reverb (أو تشغيل المفتاح) محرك الصوت ومعالج `SonvaReverbAudioProcessor` تلقائياً، بينما لا يعيد إطفاء مفتاح Reverb (`ReverbRoom.NONE`) تشغيل المحرك إذا كان معطّلاً مسبقاً.
- `app/src/test/java/com/example/SonvaAudioIntegrationTest.kt`:
  - إضافة الاختبار 7 (`7 - Selecting a Reverb room or enabling Reverb switch while engine is disabled auto-activates engine and reverbProcessor`) للتحقق من تفعيل المحرك و`MediaEngineHolder.reverbProcessor` عند اختيار غرفة والمحرك مطفأ، وعدم إعادة التفعيل عند إطفاء المفتاح، ثم استعادة الغرفة وتفعيل المعالج عند إعادة تشغيل المفتاح.

### التحقق والنتائج
- `./gradlew :app:testDebugUnitTest --tests "com.example.SonvaAudioIntegrationTest" --tests "com.example.SonvaReverbAudioProcessorTest" --console=plain`:
  - **`SonvaAudioIntegrationTest`:** `7/7` ناجحة (`21.295s`).
  - **`SonvaReverbAudioProcessorTest`:** `3/3` ناجحة (`0.269s`).
- تم الحفاظ على `SonvaReverbAudioProcessor` وسلسلة معالجة PCM الحالية دون أي تغيير.

---

## [2026-12-10] — تنفيذ وإغلاق `RM-04` و`RM-06`: توحيد `visualizerStyle` وظل `MiniPlayer` الخارجي (إغلاق المرحلة 1)

### التغييرات المنفذة (`RM-04` — يغلق الجزء 2 من `TD-003`)
- `app/src/main/java/com/example/data/preferences/LegacyFlutterPrefsMigrator.kt`:
  - إضافة مفتاح DataStore المخصص `UserPrefKeys.CANVAS_VISUALIZER_STYLE` (`canvas_visualizer_style_v1`).
- `app/src/main/java/com/example/data/preferences/UserPreferencesRepository.kt`:
  - ترحيل `EQ_VISUALIZER_STYLE` غير تدميرياً إلى `CANVAS_VISUALIZER_STYLE` داخل `ensureMigrated()`.
  - إضافة `visualizerStyleFlow` بقراءة `CANVAS_VISUALIZER_STYLE` مع سقوط احتياطي إلى `EQ_VISUALIZER_STYLE`، وتحديث `equalizerStateFlow` لقراءة نفس الأولوية، وتحديث `saveVisualizerStyle(...)` للكتابة في `CANVAS_VISUALIZER_STYLE` فقط بعيداً عن مفاتيح `eq_*` القديمة.
- `app/src/main/java/com/example/ui/viewmodel/SonvaPlayerViewModel.kt` و`app/src/main/java/com/example/ui/sonva/SonvaAudioScreen.kt`:
  - إضافة `SonvaPlayerViewModel.visualizerStyle` وربط `SonvaAudioScreen` به مباشرة بدلاً من `playerVm.equalizerState`.
- `app/src/test/java/com/example/Phase1PreferencesPersistenceTest.kt` و`app/src/test/java/com/example/SonvaAudioIntegrationTest.kt`:
  - إضافة اختبار ترحيل `EQ_VISUALIZER_STYLE` -> `CANVAS_VISUALIZER_STYLE` والتحقق من تحديث `playerVm.visualizerStyle`.

### التغييرات المنفذة (`RM-06` — يغلق `TD-010`)
- `app/src/main/java/com/example/ui/components/MiniPlayer.kt`:
  - رفع `shadowElevation` إلى `8.dp * morphAlpha` لمطابقة البطاقات البارزة في SONVA مع تلاشي سلس أثناء التحول للمشغل الكامل.

### التحقق والنتائج
- `./gradlew :app:testDebugUnitTest --tests "com.example.Phase1PreferencesPersistenceTest" --tests "com.example.PegelPhase1StorageAndAssetsTest" --tests "com.example.SonvaAudioIntegrationTest" --tests "com.example.MiniPlayerMorphRobolectricTest" --tests "com.example.SonvaUiRobolectricTest" --console=plain`:
  - **نجاح `33/33` اختباراً عبر 5 حزم** (`Phase1PreferencesPersistenceTest` `8/8`، `PegelPhase1StorageAndAssetsTest` `7/7`، `SonvaAudioIntegrationTest` `7/7`، `MiniPlayerMorphRobolectricTest` `3/3`، `SonvaUiRobolectricTest` `8/8`).

---

## [2026-12-10] — تنفيذ وإغلاق دورة الأنظمة الذكية: `RM-16` (`Canvas`) + `RM-14` (`SonvaEventBus`) + `RM-17` (`Aura Foundation`) + `RM-18` (`Aura Intelligence`)

### التغييرات المنفذة (`RM-16` — تطوير `Canvas`)
- `MediaModels.kt`: إضافة `CanvasSmoothingPreset` (`SNAPPY`, `BALANCED`, `SILKY`), `CanvasFrequencyTilt` (`NEUTRAL`, `BASS_FOCUS`, `VOCAL_CLEAR`, `AIRY_TREBLE`), `CanvasRefreshRateMode` (`STANDARD_60HZ`, `ECO_30HZ`), `CanvasSettings`, و`CanvasPerformanceSnapshot`.
- `LegacyFlutterPrefsMigrator.kt` و`UserPreferencesRepository.kt`: تخزين `CANVAS_SETTINGS_JSON` الدائم في DataStore وتدفق `canvasSettingsFlow` ودالة `resetCanvasSettings()`.
- `AndroidVisualizerEngine.kt` و`SonvaPlayerViewModel.kt`: تطبيق إعدادات السلاسة وميل التردد والحساسية وتقييد معدل التحديث (`60Hz/30Hz`) عبر `updateConfig(CanvasSettings)` وتصدير قياس الأداء الحي `telemetry: StateFlow<CanvasPerformanceSnapshot>`.
- `SonvaAudioComponents.kt`, `ProAudioVisualizer.kt`, `SonvaMetallicSheets.kt`, `SonvaAudioScreen.kt`, `SonvaAudioStrings.kt`: تعليق حلقات الرسم عبر `snapshotFlow` + `Channel.CONFLATED` عند السكون أو الخلفية أو تبديل التبويبات دون استهلاك إطار مستمر، وإضافة `SonvaCanvasTuningSheet` المعدنية مع زر ضبط مباشر في بطاقة الطيف.

### التغييرات المنفذة (`RM-14` — `SonvaEventBus`)
- `playback/events/SonvaEventBus.kt` *(جديد)*: ناقل `MutableSharedFlow(replay = 0, extraBufferCapacity = 64, onBufferOverflow = DROP_OLDEST)` مع `SonvaDomainEvent`, `TransitionReason`, و`PauseOrigin`.
- `MediaEngineHolder.kt`: بث أحداث بدء/إكمال/تخطي المقاطع الصوتية مع تتبع نافذة الاستماع والتفريق بين التخطي اليدوي والتوقف القسري الخارجي (`pause(isForcedExternal = true)` مع `@JvmOverloads`)، وبث `FavoriteToggled` و`AudioProfileApplied` و`OutputDeviceChanged`.
- `VideoPlaybackEngine.kt`, `SonvaLibraryViewModel.kt`, `SonvaApp.kt`: إيقاف الصوت عند بدء الفيديو بـ `isForcedExternal = true`، وبث `VideoSessionRecorded` و`ScreenVisited` (مع **استثناء صريح وكامل** لمحتوى وجلسات `Hidden Vault`)، و`MediaLibrarySynced`.

### التغييرات المنفذة (`RM-17` & `RM-18` — `SONVA Aura` المحلي 100%)
- `data/aura/AuraModels.kt`, `AuraDatabase.kt`, `AuraTimeAnalyzer.kt`, `AuraRepository.kt` *(جديد)*: قاعدة بيانات `sonva_aura.db` (`Room`: `AuraEventEntity` بحد 500 و`AuraSessionEntity` بحد 150)، التحليل الزمني (فترات اليوم + أيام الأسبوع/نهاية الأسبوع)، تجميع الجلسات خلال نافذة 15 دقيقة، حجب الخزنة المخفية، واحترام `AURA_LEARNING_ENABLED`.
- `data/aura/AuraPreferenceEngine.kt` *(جديد)*: تسجيل التفضيلات المضاد للتلويث (تجاهل `FORCED_EXTERNAL` والتوقفات `< 10s`، عدم رفع أو خفض المسار من حدث واحد، تراجع أولوية غير المفضلات عند `>= 2` تخطٍ متعمد، حماية المفضلات الصريحة، واحترام بروفايلات السماعة المربوطة صراحةً) مع توليد حتى 3 اقتراحات مفسرة (`Apply` / `Dismiss`).
- `ui/viewmodel/SonvaAuraViewModel.kt`, `ui/screens/AuraProfileScreen.kt` *(جديد)*, `SonvaRoutes.kt` (`AuraRoute`), `SonvaStrings.kt` (AR/EN/FR), `SettingsScreens.kt` (`settings_aura_tile`), `MusicLibraryScreen.kt` / `HomeScreen.kt` (`AuraPlaylistSuggestionStrip`): واجهة Aura كاملة وضوابط Pause Learning وReset All Aura Data وتطبيق الاقتراحات بموافقة المستخدم الصريحة فقط.

### التحقق والنتائج
- `compile_applet`: **نجح (`Build succeeded - the applet is compiled`)**.
- `./gradlew :app:testDebugUnitTest --tests "com.example.CanvasVisualizerEnhancementsTest" --tests "com.example.AuraFoundationAndIntelligenceTest" --tests "com.example.SonvaAudioIntegrationTest" --tests "com.example.SonvaUiRobolectricTest" --tests "com.example.Phase1PreferencesPersistenceTest" --tests "com.example.SonvaReverbAudioProcessorTest" --tests "com.example.VideoPositionPersistenceRobolectricTest" --tests "com.example.MiniPlayerMorphRobolectricTest" --console=plain`:
  - **نجاح `47/47` اختباراً عبر 8 حزم (`0` فشل، `0` أخطاء، `0` تجاوز)** (`CanvasVisualizerEnhancementsTest` `5/5`، `AuraFoundationAndIntelligenceTest` `5/5`، `SonvaAudioIntegrationTest` `7/7`، `SonvaUiRobolectricTest` `8/8`، `Phase1PreferencesPersistenceTest` `8/8`، `SonvaReverbAudioProcessorTest` `3/3`، `VideoPositionPersistenceRobolectricTest` `8/8`، `MiniPlayerMorphRobolectricTest` `3/3`).
- اختبارات الأجهزة الفعلية: تبقى **`UNVERIFIED`** (لم يتوفر Emulator/ADB في بيئة الخادم).

---

## [2026-12-10] — تنفيذ وإغلاق `RM-05`: توطين إشعارات الصوت و`Echo` بالكامل (AR / EN / FR)

### التغييرات المنفذة
- `app/src/main/java/com/example/ui/i18n/SonvaStrings.kt`:
  - إضافة مفاتيح توطين إشعارات الصوت و`Echo` في `SonvaProStrings` وتمريرها عبر `SonvaStrings` لجميع اللغات (`ArabicSonvaStrings`، `EnglishSonvaStrings`، `FrenchSonvaStrings`): أسماء وأوصاف قنوات التشغيل (`media_playback_channel_v2`) وقنوات `Echo` الصوتية والصامتة، حالة الاستعداد (`notifAudioStandbyStatus`)، حالات التشغيل (`Paused` / `Buffering` / `Now Playing`)، أسماء أزرار التحكم (`Play` / `Pause` / `Next` / `Previous`)، نصوص تنبيه المسار المفرد والمتعدد (مع الصيغ الجمعية العربية لـ 2 و3–10 و11+)، وبدائل المقطع/الفنان غير المعروف.
- `app/src/main/java/com/example/playback/EchoNotificationLocalizer.kt` *(جديد)*:
  - مركز توطين قنوات ونصوص إشعارات الصوت المتوافق مع `UserPreferencesRepository.languageFlow`، مع ذاكرة سريعة مخبّأة (`sonva_notif_lang_cache_v1`) لحالات البدء المتزامن في الخدمات.
  - تحديث أسماء وأوصاف القنوات القائمة موضعياً عبر `NotificationManager.createNotificationChannel(...)` دون حذف أي قناة أو إعادة ضبط تفضيلات المستخدم (الأهمية، الصوت، الشارة، الاهتزاز، الإضاءة، القفل)، ومنع إنشاء قنوات مكررة أو غير مستخدمة.
- `app/src/main/java/com/example/playback/NewAudioMonitorWorker.kt`:
  - ربط `NewAudioNotificationHelper` بلغة التطبيق المختارة عبر `EchoNotificationLocalizer` وتوطين عنوان الإشعار ومحتواه والـ `subText` وقنوات `sonva_new_audio_aura_0/1/2` و`sonva_new_audio_silent` مع الحفاظ على معرف الإشعار `4100` و`PendingIntent` وسلوك الخط الأساسي.
- `app/src/main/java/com/example/playback/PlaybackService.kt`:
  - مراقبة `UserPreferencesRepository.languageFlow` داخل `serviceScope` (تُلغى بأمان في `onDestroy()`) لتحديث القناة وتفضيلات `MediaSession` (`addToFavorites`/`removeFromFavorites`، `repeatOff`/`repeatOne`/`repeatAll`) وإشعار التشغيل النشط أو إشعار الاستعداد فقط عند وجود إشعار معروض دون إرسال إشعارات زائدة في وضع الخمول.
  - إضافة `SonvaAudioMediaNotificationProvider` المشتق من `DefaultMediaNotificationProvider` لتوطين أزرار النقل القياسية (`Previous`/`Play`/`Pause`/`Next`) وحالة التشغيل (`subText`) والبدائل المجهولة مع الحفاظ على `CHANNEL_ID` و`NOTIFICATION_ID = 1001`.
- `app/src/main/java/com/example/data/preferences/UserPreferencesRepository.kt` و`app/src/main/java/com/example/playback/MediaEngineHolder.kt`:
  - مزامنة `EchoNotificationLocalizer` والقنوات الموجودة عند القراءة والتغيير والاستيراد (`setLanguage`، `setWelcomeCompleted`، `importFullAppBackupJson`)، وتصفير الذاكرة المخبّأة في `resetForTesting` / `setInstanceForTesting(null)`.
- `app/src/test/java/com/example/EchoNotificationLocalizationTest.kt` *(جديد)*:
  - إضافة 5 اختبارات Robolectric مركّزة تغطي نصوص `Echo` المفردة والمتعددة والمجهولة في AR/EN/FR، حفظ تفضيلات القنوات دون تكرار أو حذف، توطين قناة وإشعار وأزرار `PlaybackService`، التبديل الحي للغة دون إشعارات خاملة زائدة، وحالات `Favorite`/`Repeat`/`Pause` وتعطيل إشعارات `Echo`.

### التحقق والنتائج
- `compile_applet`: **نجح (`Build succeeded - the applet is compiled`)**.
- `./gradlew :app:testDebugUnitTest --tests "com.example.EchoNotificationLocalizationTest" --tests "com.example.PlaybackMediaSessionNotificationTest" --console=plain`:
  - **نجح `9/9` اختبارات عبر الحزمتين (`0` فشل، `0` أخطاء، `0` تجاوز)** (`EchoNotificationLocalizationTest` `5/5` في `10.746s`، `PlaybackMediaSessionNotificationTest` `4/4` في `0.312s`).
- اختبارات الأجهزة الفعلية: تبقى **`UNVERIFIED`** (لم يتوفر Emulator/ADB في بيئة الخادم).

---

## [2026-12-10] — تنفيذ وإغلاق `RM-07`: حفظ تفضيلات `Verse` الدائم وتوضيح الروابط الخارجية (`TD-012`)

### التغييرات المنفذة
- `app/src/main/java/com/example/data/model/MediaModels.kt`:
  - إضافة نموذج `VerseTrackPreferences(syncOffsetMs, fontScaleLevel, updatedAtMs)` مع الحدود المعتمدة (`[-15_000L, +15_000L]` و`0..2` الافتراضي `1`)، ودالة `resolveTrackKey(track: AudioTrack?)` لاشتقاق معرّف مستقر للمقطع (`AudioTrack.id` أولاً ثم احتياطات `__uri__:` / `__path__:` / `__meta__:` الآمنة، أو `null` عند غياب أي هوية موثوقة).
- `app/src/main/java/com/example/data/preferences/LegacyFlutterPrefsMigrator.kt` و`UserPreferencesRepository.kt`:
  - إضافة مفتاح DataStore `UserPrefKeys.VERSE_TRACK_PREFERENCES_JSON` (`verse_track_preferences_v1`) وتدفق `verseTrackPreferencesFlow` ودوال القراءة والحفظ والتحديث (`getVerseTrackPreferences`, `updateVerseSyncOffset`, `updateVerseFontScaleLevel`, `saveVerseTrackPreferences`).
  - تطبيق كتابة ذرية تتجنب الكتابات غير الضرورية عند ثبات القيم، وتزيل السجل عند عودته إلى الافتراضي (`isDefault`)، وتقلّم المخزون عند تجاوز `MAX_VERSE_TRACK_PREFERENCES = 500` بالأحدث استخداماً دون مساس بصيغة النسخ الاحتياطي `v1`.
- `app/src/main/java/com/example/ui/viewmodel/SonvaPlayerViewModel.kt`:
  - توسيع `LyricsUiState` بـ `syncOffsetMs` و`fontScaleLevel` مع قيم افتراضية متوافقة رجعياً، وإضافة `verseTrackPreferences: StateFlow<Map<String, VerseTrackPreferences>>` بدمج متفائل (`PendingVerseOverride` بأرقام تسلسل أحادية الاتجاه و`withContext(NonCancellable)`) وقراءة متزامنة في `versePreferencesForTrack` وإلغاء مهام `lyricsLoadJob` السابقة عند التبديل السريع بين المقاطع.
- `app/src/main/java/com/example/ui/SonvaApp.kt` و`app/src/main/java/com/example/ui/screens/MusicPlayerScreen.kt`:
  - ربط `LyricsRoute` بتفضيلات المقطع من `playerVm.verseTrackPreferences` وردود الفعل الفورية للحفظ؛ وتطبيق `lyricsState.syncOffsetMs` على معاينة الكلمات الحية داخل `MusicPlayerScreen` في الوضعين العمودي والأفقي.
- `app/src/main/java/com/example/ui/i18n/SonvaStrings.kt` و`app/src/main/java/com/example/ui/screens/LyricsScreens.kt`:
  - ربط حالة الإزاحة وحجم الخط في `LyricsScreen` بتفضيلات المقطع المستمرة مع استرجاع كل مقطع بشكل مستقل عند تبديل المقاطع أو إغلاق الشاشة/التطبيق.
  - توضيح تسميات البحث والترجمة الخارجية عبر العربية والإنجليزية والفرنسية (`Search Google (External)` / `بحث Google (رابط خارجي)` / `Google (lien externe)`، و`Genius` و`Translate via Google (External)`) مع أيقونة `OpenInNew` وإدراج خيار الترجمة في قائمة الثلاث نقاط دون تغيير الروابط الخارجية أو إعادة تصميم الشاشة.
- `app/src/test/java/com/example/VersePreferencesPersistenceTest.kt` *(جديد)*:
  - إضافة `5` اختبارات Robolectric تغطي: الحفظ والاستعادة عبر إعادة إنشاء `UserPreferencesRepository` ومنع الكتابات المكررة؛ سلامة هوية المقطع والبيانات الناقصة/الخالية؛ صمود `SonvaPlayerViewModel` عبر محاكاة قتل العملية والتبديل السريع؛ سلوك واجهة `LyricsScreen` وحساب `onSeekTo` مع الإزاحة؛ ووضوح تسميات الروابط الخارجية عبر AR/EN/FR وبقاء عناوين URL نفسها.

### التحقق والنتائج
- `compile_applet`: **نجح (`Build succeeded - the applet is compiled`)**.
- `./gradlew :app:testDebugUnitTest --tests "com.example.VersePreferencesPersistenceTest" --tests "com.example.FourScreensThemeAndProFeaturesRobolectricTest" --tests "com.example.MusicPlayerRobolectricTest" --tests "com.example.SonvaUiRobolectricTest" --tests "com.example.Phase1PreferencesPersistenceTest" --console=plain`:
  - **نجح `33/33` اختباراً عبر 5 حزم (`0` فشل، `0` أخطاء، `0` تجاوز)** (`VersePreferencesPersistenceTest` `5/5` في `18.902s`، `FourScreensThemeAndProFeaturesRobolectricTest` `6/6` في `3.680s`، `MusicPlayerRobolectricTest` `6/6` في `3.227s`، `SonvaUiRobolectricTest` `8/8` في `2.555s`، `Phase1PreferencesPersistenceTest` `8/8` في `0.429s`).
- اختبارات الأجهزة الفعلية: تبقى **`UNVERIFIED`** (لا يتوفر Emulator/ADB في بيئة الخادم).

---

## [2026-12-10] — تنفيذ وإغلاق `RM-09`: تحسينات انتقال المشغّل وتنسيق المقاطعات (`TD-008`)

### التغييرات المنفذة
- `app/src/main/java/com/example/ui/navigation/PlayerTransitionCoordinator.kt` *(جديد)*:
  - توحيد حسم الاتجاه في `resolveAppRequestedOrientation(...)` عبر حالات `VideoPlayerRoute` (مع أولوية `videoLandscapeOverride` على `videoAutoRotateFullscreen`) و`MusicPlayerRoute` / `isExpandedMusicPlayer` وباقي الشاشات المقفلة عمودياً.
  - إضافة `resolveVideoForPlayerRoute(...)` لمنع تمرير `VideoItem` قديم لا يطابق `routeVideoId` أثناء إعادة الإنشاء أو التحديث غير المتزامن.
  - إضافة `evaluateVideoRouteNavigation(...)` و`navigateSingleTopRoute(...)` لمنع الدفع المكرر لمسار الفيديو والانتقال المتكرر للشاشات الفرعية عند النقر المزدوج.
- `app/src/main/java/com/example/MainActivity.kt`:
  - قصر فرض `ActivityInfo.SCREEN_ORIENTATION_PORTRAIT` في `onCreate` على البداية الباردة (`savedInstanceState == null`) مع الحفاظ على استعادة توجيه المسار النشط عند إعادة إنشاء الـ Activity.
- `app/src/main/java/com/example/ui/components/MiniPlayerMorph.kt`:
  - معالجة سباقات التحول ووميض الإطار الفارغ في `MiniPlayerMorphState` عبر متتبّع المهام التسلسلي (`animationJob` / `animationSeq`) و`snappedCollapsedSync` بحيث يصبح `progress = 0f` و`isActive = false` لحظياً فور استدعاء `snapCollapsed()`، وإضافة انهيار تلقائي في `SonvaMorphPlayerOverlay` عندما يصبح `currentTrack == null`.
- `app/src/main/java/com/example/playback/VideoPlaybackEngine.kt` و`MediaEngineHolder.kt` و`SonvaPlayerViewModel.kt`:
  - جعل `VideoPlaybackEngine.openAndPlay(..., forceRestart = false)` متكرراً آمناً دون إعادة تهيئة أو مسح حالة الجلسة للفيديو النشط نفسه، مع إلغاء `pendingPlaybackPrepareJob` وإيقاف `playWhenReady` في `pauseIfPlaying()` ومنع بدء خدمة الخلفية لمقاطع الخزنة.
  - تعديل `MediaEngineHolder.loadQueue` لإيقاف الفيديو فقط عند `autoPlay == true`، وتأكيد `PauseOrigin.USER` عند الإيقاف في `togglePlayPause()`، وتمرير `isHiddenVault` و`forceRestart` في `SonvaPlayerViewModel.openVideo(...)`.
- `app/src/main/java/com/example/ui/screens/VideoPlayerScreen.kt` و`ui/SonvaApp.kt`:
  - إسناد إدارة الاتجاه مركزياً لـ `SonvaApp` عبر `manageOrientationLocally = false` ومنع `DisposableEffect.onDispose` المؤخرة في `VideoPlayerScreen` من طمس اتجاه المسار التالي.
  - تطبيق `EnterTransition.None` لمسار `VideoPlayerRoute` في `NavHost` للقضاء على وميض الخلفية، واستبعاد `MusicPlayerRoute` عن تراكب `SonvaMorphPlayerOverlay` دون حذف أي مسار، وانهيار `morphState` لحظياً قبل أي تنقل، وقراءة أحدث حالة فيديو في `onBack`.
- `app/src/test/java/com/example/PlayerTransitionAndInterruptionTest.kt` *(جديد)*:
  - إضافة `10` اختبارات تغطي الاتجاه، منع البيانات القديمة، منع دفع المسارات المكرر، تصفير `snapCollapsed()` الفوري وانهيار غياب المقطع، عدم إعادة تهيئة الفيديو النشط، عدم مقاطعة الفيديو في `loadQueue(autoPlay = false)`، إلغاء التحضير المعلّق، صون اتجاه المضيف عند `onDispose`، وإيقاف الموسيقى عند بدء الفيديو.

### التحقق والنتائج
- `compile_applet`: **نجح (`Build succeeded - the applet is compiled`)**.
- `./gradlew :app:testDebugUnitTest --tests "com.example.PlayerTransitionAndInterruptionTest" --tests "com.example.OrientationLockRobolectricTest" --tests "com.example.MiniPlayerMorphRobolectricTest" --tests "com.example.PlayitVideoPlayerRobolectricTest" --tests "com.example.StartupActivityRecreationRobolectricTest" --tests "com.example.VideoPositionPersistenceRobolectricTest" --console=plain`:
  - **نجح `29/29` اختباراً عبر 6 حزم (`0` فشل، `0` أخطاء، `0` تجاوز)** خلال `35s`.
- اختبارات الأجهزة الفعلية: تبقى **`UNVERIFIED`** (لا يتوفر Emulator/ADB في بيئة الخادم).

