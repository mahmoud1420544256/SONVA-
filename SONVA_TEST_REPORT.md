# SONVA — تقرير الاختبارات والتحقق (Test & Verification Report)

**المرجع:** القسم 10 و11 و12 من `SONVA_DEVELOPMENT_MASTER_PLAN.md`  
**القاعدة:** لا يُسجّل أي اختبار لم يكتمل على أنه ناجح. التمييز الصارم بين `IMPLEMENTED` و`VERIFIED` و`UNVERIFIED`.

---

## ملخص آخر جلسة تحقق (`2026-12-10` — تنفيذ `RM-09`: تحسينات انتقال المشغّل وتنسيق المقاطعات)

| نوع الفحص | الأمر / الأداة | النتيجة الفعلية | الحالة | ملاحظات دقيقة |
|---|---|---|---|---|
| **البناء والتصريف الكامل (Build Verification)** | `compile_applet` | **نجح** (`Build succeeded - the applet is compiled`) | `VERIFIED` | لا توجد أخطاء تصريف بعد إضافة `PlayerTransitionCoordinator.kt` وتعديل `MainActivity.kt`, `MiniPlayerMorph.kt`, `VideoPlaybackEngine.kt`, `MediaEngineHolder.kt`, `SonvaPlayerViewModel.kt`, `VideoPlayerScreen.kt`, `SonvaApp.kt` |
| **اختبارات الانتقال والمقاطعات والتراجعات (`RM-09`)** | `./gradlew :app:testDebugUnitTest --tests "com.example.PlayerTransitionAndInterruptionTest" --tests "com.example.OrientationLockRobolectricTest" --tests "com.example.MiniPlayerMorphRobolectricTest" --tests "com.example.PlayitVideoPlayerRobolectricTest" --tests "com.example.StartupActivityRecreationRobolectricTest" --tests "com.example.VideoPositionPersistenceRobolectricTest" --console=plain` | **نجح `29/29` عبر 6 حزم (`0` فشل، `0` أخطاء، `0` تجاوز)** خلال `35s` | `VERIFIED` | `PlayerTransitionAndInterruptionTest` (`10/10`, `4.234s`), `OrientationLockRobolectricTest` (`3/3`, `3.780s`), `MiniPlayerMorphRobolectricTest` (`3/3`, `16.076s`), `PlayitVideoPlayerRobolectricTest` (`3/3`, `1.920s`), `StartupActivityRecreationRobolectricTest` (`2/2`, `1.271s`), `VideoPositionPersistenceRobolectricTest` (`8/8`, `1.952s`) |
| **اختبارات الأجهزة الفعلية والمحاكي (Runtime)** | غير متاح في بيئة الخادم (لا يوجد Emulator/ADB) | **لم يُنفّذ** | `UNVERIFIED` | السلاسة البصرية الفعلية لسطح `TextureView` والدوران على الأجهزة الحقيقية واختبار `Surface` والتمرير بالعتاد تتطلب جهاز Android فعلياً |

### الاختبارات العشرة الجديدة في `RM-09` (`PlayerTransitionAndInterruptionTest.kt` — `10/10` ناجحة خلال `4.234s`)
1. `orientation resolver enforces portrait defaults, unlocks music player, and respects video override`: التحقق من مرجعية الاتجاه الموحدة لجميع الحالات.
2. `resolveVideoForPlayerRoute rejects stale mismatched snapshot and engine videos`: التحقق من عدم استخدام فيديو قديم لا يطابق معرّف المسار.
3. `evaluateVideoRouteNavigation deduplicates active video and replaces different video`: منع الدفع المكرر لمسار الفيديو نفسه واستبداله النظيف عند اختلاف الفيديو أو حالة الخزنة.
4. `MiniPlayerMorphState snapCollapsed synchronously zeroes progress and collapses null track overlay`: تصفير `progress`/`isActive` فورياً في الإطار نفسه وانهيار التراكب عند غياب المقطع.
5. `VideoPlaybackEngine openAndPlay deduplicates duplicate open and preserves session state unless forceRestart`: عدم إعادة إنشاء/تهيئة الفيديو النشط وحفظ حالة `A-B` إلا عند `forceRestart = true`.
6. `MediaEngineHolder loadQueue autoPlay=false leaves active video playing while autoPlay=true pauses video`: عدم مقاطعة الفيديو عند تحميل طابور موسيقى صامت وإيقافه عند التشغيل الفعلي.
7. `VideoPlaybackEngine pauseIfPlaying cancels pending hydration prepare job`: إلغاء تحضير الفيديو المعلّق قبل التهيئة حتى لا يسرق الصوت بعد بدء الموسيقى.
8. `VideoPlayerScreen with manageOrientationLocally false preserves host orientation on dispose`: عدم طمس توجيه المضيف أثناء تلاشي خروج `VideoPlayerScreen`.
9. `VideoPlaybackEngine openAndPlay pauses active music playback`: التحقق من إيقاف `playWhenReady` للموسيقى فوراً عند فتح وتشغيل الفيديو.
10. `MiniPlayerMorphState rapid expand-collapse-expand settles cleanly expanded`: ثبات السباقات السريعة لحالة التمدد والانكماش.

---

## ملخص جلسة التحقق السابقة (`2026-12-10` — تنفيذ `RM-07`: حفظ تفضيلات `Verse` الدائم وتوضيح الروابط الخارجية)

| نوع الفحص | الأمر / الأداة | النتيجة الفعلية | الحالة | ملاحظات دقيقة |
|---|---|---|---|---|
| **البناء والتصريف الكامل (Build Verification)** | `compile_applet` | **نجح** (`Build succeeded - the applet is compiled`) | `VERIFIED` | لا توجد أخطاء تصريف بعد تعديل `MediaModels.kt`, `LegacyFlutterPrefsMigrator.kt`, `UserPreferencesRepository.kt`, `SonvaPlayerViewModel.kt`, `SonvaApp.kt`, `MusicPlayerScreen.kt`, `SonvaStrings.kt`, `LyricsScreens.kt` |
| **اختبارات حفظ تفضيلات `Verse` والتراجعات المرتبطة (`RM-07`)** | `./gradlew :app:testDebugUnitTest --tests "com.example.VersePreferencesPersistenceTest" --tests "com.example.FourScreensThemeAndProFeaturesRobolectricTest" --tests "com.example.MusicPlayerRobolectricTest" --tests "com.example.SonvaUiRobolectricTest" --tests "com.example.Phase1PreferencesPersistenceTest" --console=plain` | **نجح `33/33` عبر 5 حزم (`0` فشل، `0` أخطاء، `0` تجاوز)** خلال `48s` | `VERIFIED` | `VersePreferencesPersistenceTest` (`5/5`, `18.902s`): حفظ واستعادة `syncOffsetMs` و`fontScaleLevel` لكل مقطع في DataStore، منع الكتابة الزائدة، هوية المقطع الآمنة، صمود `SonvaPlayerViewModel` عبر إعادة التشغيل والتبديل السريع، واجهة `LyricsScreen` وحساب الـ `Seek` مع الإزاحة، وتسميات الروابط الخارجية AR/EN/FR؛ إضافةً لنجاح `FourScreensThemeAndProFeaturesRobolectricTest` (`6/6`, `3.680s`) و`MusicPlayerRobolectricTest` (`6/6`, `3.227s`) و`SonvaUiRobolectricTest` (`8/8`, `2.555s`) و`Phase1PreferencesPersistenceTest` (`8/8`, `0.429s`) |
| **اختبارات الأجهزة الفعلية والمحاكي (Runtime)** | غير متاح في بيئة الخادم (لا يوجد Emulator/ADB) | **لم يُنفّذ** | `UNVERIFIED` | سلوك المتصفح الخارجي وإعادة تشغيل الجهاز الفعلي يتطلبان جهاز Android حقيقياً |

### الاختبارات الخمسة الجديدة في `RM-07` (`VersePreferencesPersistenceTest.kt` — `5/5` ناجحة خلال `18.902s`)
1. `saves and restores per-track syncOffsetMs and fontScaleLevel across repository recreation`: استمرارية القيم المستقلة لكل مقطع عبر إعادة إنشاء `UserPreferencesRepository` على نفس ملف DataStore، ومنع الكتابات المكررة، وإزالة السجل عند إعادته إلى الافتراضي.
2. `track identity handles incomplete metadata safely without cross-track collisions`: التحقق من `resolveTrackKey` عبر `id` ثم `__uri__` ثم `__path__`، وتجاهل المقاطع عديمة البيانات الوصفية/الفارغة دون تداخل أو كتابات زائدة.
3. `SonvaPlayerViewModel persists across simulated process restart and rapid track switches`: التحقق من التحديث الفوري دون وميض، وإلغاء القراءة القديمة عند التبديل السريع، وبقاء التفضيلات بعد تدمير `ViewModelStore` وإعادة إنشاء `DataStore` و`ViewModel`.
4. `LyricsScreen restores per-track preferences and preserves seek and offset sync behavior`: التحقق من واجهة `LyricsScreen` عند ضبط `+1.0s`/`L` و`-0.5s`/`S` لمقطعين مختلفين، وحساب `onSeekTo(line.timeMs - syncOffsetMs)`، واستعادة تفضيلات كل مقطع بعد التخلص من الشاشة والعودة إليها.
5. `external search and translation labels are explicit across AR EN FR and preserve URLs`: التحقق من وضوح التسميات الخارجية (`Google` / `Genius` / `Translate via Google`) عبر اللغات الثلاث وأيقونة/أزرار الترجمة في الشريط السفلي وقائمة الثلاث نقاط وحالة الفراغ مع إرسال نوايا `ACTION_VIEW` إلى نفس الروابط المعتمدة.

---

## ملخص جلسة التحقق السابقة (`2026-12-10` — تنفيذ `RM-05`: توطين إشعارات الصوت و`Echo`)

| نوع الفحص | الأمر / الأداة | النتيجة الفعلية | الحالة | ملاحظات دقيقة |
|---|---|---|---|---|
| **البناء والتصريف الكامل (Build Verification)** | `compile_applet` | **نجح** (`Build succeeded - the applet is compiled`) | `VERIFIED` | لا توجد أخطاء تصريف بعد تعديل `SonvaStrings.kt`, `EchoNotificationLocalizer.kt`, `NewAudioMonitorWorker.kt`, `PlaybackService.kt`, `UserPreferencesRepository.kt`, `MediaEngineHolder.kt` |
| **اختبارات توطين إشعارات `Echo` و`PlaybackService` والتوافق (`RM-05`)** | `./gradlew :app:testDebugUnitTest --tests "com.example.EchoNotificationLocalizationTest" --tests "com.example.PlaybackMediaSessionNotificationTest" --console=plain` | **نجح `9/9` عبر حزمتين (`0` فشل، `0` أخطاء، `0` تجاوز)** خلال `16s` | `VERIFIED` | `EchoNotificationLocalizationTest` (`5/5`, `10.746s`): توطين `Echo` و`PlaybackService` عبر AR/EN/FR، تحديث القنوات موضعياً دون حذف تفضيلات المستخدم أو تكرار، ومنع الإشعارات الزائدة في الخمول؛ `PlaybackMediaSessionNotificationTest` (`4/4`, `0.312s`): لا يوجد أي تراجع في `MediaSession` أو `VideoPlaybackService` |
| **اختبارات الأجهزة الفعلية والمحاكي (Runtime)** | غير متاح في بيئة الخادم (لا يوجد Emulator/ADB) | **لم يُنفّذ** | `UNVERIFIED` | سلوك ظل الإشعارات وتحديث اسم القناة على أجهزة OEM الفعلية يتطلب جهاز Android حقيقياً |

---

## ملخص جلسة التحقق السابقة (`2026-12-10` — دورة الأنظمة الذكية: `RM-16` + `RM-14` + `RM-17` + `RM-18`)

| نوع الفحص | الأمر / الأداة | النتيجة الفعلية | الحالة | ملاحظات دقيقة |
|---|---|---|---|---|
| **البناء والتصريف الكامل (Build Verification)** | `compile_applet` | **نجح** (`Build succeeded - the applet is compiled`) | `VERIFIED` | لا توجد أخطاء تصريف في `app` أو معالجات `KSP`/`Room` (`AuraDatabase` و`SonvaPegelDatabase`) |
| **اختبارات Canvas وAura والاستوديو وتراجعات المرحلة 1** | `./gradlew :app:testDebugUnitTest --tests "com.example.CanvasVisualizerEnhancementsTest" --tests "com.example.AuraFoundationAndIntelligenceTest" --tests "com.example.SonvaAudioIntegrationTest" --tests "com.example.SonvaUiRobolectricTest" --tests "com.example.Phase1PreferencesPersistenceTest" --tests "com.example.SonvaReverbAudioProcessorTest" --tests "com.example.VideoPositionPersistenceRobolectricTest" --tests "com.example.MiniPlayerMorphRobolectricTest" --console=plain` | **نجح `47/47` عبر 8 حزم (`0` فشل، `0` أخطاء، `0` تجاوز)** خلال `41s` | `VERIFIED` | `CanvasVisualizerEnhancementsTest` (`5/5`, `15.327s`), `AuraFoundationAndIntelligenceTest` (`5/5`, `1.184s`), `SonvaAudioIntegrationTest` (`7/7`, `6.275s`), `SonvaUiRobolectricTest` (`8/8`, `3.529s`), `Phase1PreferencesPersistenceTest` (`8/8`, `0.613s`), `SonvaReverbAudioProcessorTest` (`3/3`, `0.208s`), `VideoPositionPersistenceRobolectricTest` (`8/8`, `2.235s`), `MiniPlayerMorphRobolectricTest` (`3/3`, `1.615s`) |
| **اختبارات الأجهزة الفعلية والمحاكي (Runtime)** | غير متاح في بيئة الخادم | **لم يُنفّذ** | `UNVERIFIED` | الفحص السماعي على عتاد حقيقي وأداء الرسم على الشاشة الحقيقية يتطلب جهازاً فعلياً |

---

## ملخص جلسة التحقق السابقة (`2026-12-10` — بعد تنفيذ `RM-03` و`RM-04` و`RM-06`)

| نوع الفحص | الأمر / الأداة | النتيجة الفعلية | الحالة | ملاحظات دقيقة |
|---|---|---|---|---|
| **اختبارات Reverb وتكامل الاستوديو (`RM-03`)** | `./gradlew :app:testDebugUnitTest --tests "com.example.SonvaAudioIntegrationTest" --tests "com.example.SonvaReverbAudioProcessorTest" --console=plain` | **نجح `10/10` (`SonvaAudioIntegrationTest` `7/7` في `21.295s` + `SonvaReverbAudioProcessorTest` `3/3` في `0.269s`)** | `VERIFIED` | يتحقق من تفعيل محرك الصوت و`MediaEngineHolder.reverbProcessor` تلقائياً عند اختيار غرفة Reverb أو تشغيل المفتاح والمحرك مطفأ، ومنع التفعيل العرضي عند التحويل إلى `NONE` |
| **اختبارات `visualizerStyle` و`MiniPlayer` (`RM-04` + `RM-06`)** | `./gradlew :app:testDebugUnitTest --tests "com.example.Phase1PreferencesPersistenceTest" --tests "com.example.PegelPhase1StorageAndAssetsTest" --tests "com.example.SonvaAudioIntegrationTest" --tests "com.example.MiniPlayerMorphRobolectricTest" --tests "com.example.SonvaUiRobolectricTest" --console=plain` | **نجح `33/33` (`8/8` + `7/7` + `7/7` + `3/3` + `8/8`)** | `VERIFIED` | يتحقق من ترحيل `EQ_VISUALIZER_STYLE` إلى `CANVAS_VISUALIZER_STYLE` دون المساس بمفاتيح `eq_*`، وتوافق `MiniPlayer` بعد رفع `shadowElevation` إلى `8.dp * morphAlpha` |

---

## ملخص جلسة التحقق السابقة (`2026-12-09` — بعد تنفيذ `RM-02`)

| نوع الفحص | الأمر / الأداة | النتيجة الفعلية | الحالة | ملاحظات دقيقة |
|---|---|---|---|---|
| **الفحص الثابت للكود والبناء** | مراجعة مباشرة للمصدر والإعدادات | مكتمل | `VERIFIED` | فحص حزم `com.example.*` والـ 37 ملف اختبار تحت `app/src/test/java/com/example` |
| **البناء والتصريف (Build Verification)** | `compile_applet` | **نجح** (`Build succeeded`) | `VERIFIED` | لا توجد أخطاء تصريف في الكود أو الموارد أو معالجة KSP/Room |
| **اختبارات الوحدة وRobolectric** | `./gradlew :app:testDebugUnitTest --console=plain` (دون متغيرات بيئة إضافية) | **نجح `37/37` حزمة — `213/213` اختباراً (`0` فشل، `0` خطأ، `0` تجاوز)** | `VERIFIED` | الزمن الفعلي للتشغيل الكامل: `57s` (إجمالي أزمنة ملفات XML: `42.21s`). الاختبارات من نوع JVM/Robolectric وليست اختبارات أجهزة فعلية |
| **اختبارات الأجهزة الفعلية والمحاكي (Runtime)** | غير متاح في بيئة الخادم (لا يوجد Emulator/ADB) | **لم يُنفّذ** | `UNVERIFIED` | مطلوب للتحقق الفعلي من العتاد الصوتي وخدمات الخلفية واستئناف الفيديو على جهاز فعلي |

### الاختبارات الثمانية الجديدة في `RM-02` (`VideoPositionPersistenceRobolectricTest.kt` — `8/8` ناجحة خلال `1.37s`)
1. `persists playback position across simulated process death and cold-restores without blocking`: الحفظ في DataStore وإعادة الاستعادة عند التشغيل البارد بعد محاكاة قتل العملية دون حجب الخيط الرئيسي.
2. `queue switching saves outgoing position while starting next previous and picked item from zero`: حفظ موضع الفيديو المغادر عند التنقل (`Next`/`Previous`/`Queue Index`) مع بدء العنصر الجديد من `0L`.
3. `VideoPlaybackService onTaskRemoved and onDestroy flush active position to DataStore`: التحقق من تفريغ الموضع النشط عند `onTaskRemoved` و`onDestroy`.
4. `disabling rememberPlaybackPosition clears memory and DataStore and prevents restoring stale entries`: مسح الذاكرة وDataStore ومنع حفظ أو استعادة مواضع قديمة عند تعطيل التذكّر.
5. `near-end short duration and past-duration positions normalize and reset cleanly`: تصفير المواضع عند النهاية وآخر `2.5s` وتجاهل المقاطع `< 2501ms` وتقييد القيم المتجاوزة للمدة.
6. `hidden vault videos keep position in memory during session but never leak to DataStore`: بقاء مواضع `Hidden Vault` بالذاكرة فقط أثناء الجلسة وعدم تسرب معرفاتها أو مواضعها إلى DataStore. *(تنبيه نطاق: تغيّر هوية الملفات بعد النقل/إعادة التسمية غير مشمول ولم يُختبر كحل في `RM-02`.)*
7. `repository bounds saved video positions to 250 entries by recency and excludes them from backup`: التحقق من سقف `250` سجلاً بإزالة الأقدم واستبعاد المواضع من `exportFullAppBackupJson()`.
8. `debounced seek persists without immediate pause and cancelling remember prevents stale write`: الحفظ المؤجل للـ `Seek` (`350ms`) وإلغاء الكتابة المعلقة عند تعطيل التذكّر مباشرة.

---

## سجل جلسة التحقق السابقة (`2026-12-09` — بعد تنفيذ `RM-01`)

| نوع الفحص | الأمر / الأداة | النتيجة الفعلية | الحالة | ملاحظات دقيقة |
|---|---|---|---|---|
| **الفحص الثابت للكود والبناء** | مراجعة مباشرة للمصدر والإعدادات + `grep` | مكتمل | `VERIFIED` | فحص حزم `com.example.*` و`gradle/libs.versions.toml` و`app/build.gradle.kts` و`AndroidManifest.xml` والـ 36 ملف اختبار تحت `app/src/test/java/com/example` |
| **البناء والتصريف (Build Verification)** | `compile_applet` | **نجح** (`Build succeeded`) | `VERIFIED` | لا توجد أخطاء تصريف في الكود أو الموارد أو معالجة KSP/Room |
| **اختبارات الوحدة وRobolectric** | `./gradlew :app:testDebugUnitTest --console=plain` (دون متغيرات بيئة إضافية) | **نجح `36/36` حزمة — `205/205` اختباراً (`0` فشل، `0` خطأ، `0` تجاوز) عبر 4 تشغيلات متتالية** | `VERIFIED` | الأزمنة الفعلية للتشغيل الكامل: `49s`، `45s`، `46s`، `43s` (مع إعادة تشغيل `--rerun` في التشغيلات الثلاث الأخيرة للتحقق من الاستقرار) |
| **اختبارات الأجهزة الفعلية والمحاكي (Runtime)** | غير متاح في بيئة الخادم (لا يوجد Emulator/ADB) | **لم يُنفّذ** | `UNVERIFIED` | مطلوب للتحقق الفعلي من العتاد الصوتي وخدمات الخلفية |

---

## جرد ملفات الاختبار المتحققة في المشروع (`37` ملفاً — `213` اختباراً تحت `app/src/test/java/com/example/`)

تم التحقق الفعلي من جميع الحزم الـ 37 بنجاح (`0` فشل، `0` أخطاء، `0` تجاوز):

- `AudioTrimmerAndApkShareTest.kt` (`7` اختبارات — `6.92s`)
- `ExampleRobolectricTest.kt` (`1` اختبار — `0.05s`)، `ExampleUnitTest.kt` (`1` اختبار — `0.00s`)
- `FourScreensThemeAndProFeaturesRobolectricTest.kt` (`6` اختبارات — `6.50s`)
- `HiddenVaultCryptoTest.kt` (`3` اختبارات — `3.00s`)
- `LegacyFlutterPrefsMigratorTest.kt` (`2` اختبارات — `0.12s`)
- `LyricsAndEqualizerTest.kt` (`9` اختبارات — `0.10s`)
- `MediaEnginePlaybackRecoveryTest.kt` (`5` اختبارات — `1.05s`)
- `MiniPlayerMorphRobolectricTest.kt` (`3` اختبارات — `0.84s`)
- `MusicPlayerRobolectricTest.kt` (`6` اختبارات — `2.55s`)
- `OrientationLockRobolectricTest.kt` (`3` اختبارات — `1.19s`)
- `PegelEngineIntegrationTest.kt` (`5` اختبارات — `0.02s`)، `PegelFullIntegrationTest.kt` (`6` اختبارات — `0.89s`)، `PegelPhase1StorageAndAssetsTest.kt` (`7` اختبارات — `0.38s`)، `PegelPhase2IntegrationTest.kt` (`7` اختبارات — `0.01s`)
- `Phase1PreferencesPersistenceTest.kt` (`7` اختبارات — `0.23s`)، `Phase1QueuePersistenceJvmTest.kt` (`7` اختبارات — `0.03s`)، `Phase2QueueReorderResolverTest.kt` (`13` اختباراً — `0.01s`)، `Phase3LibraryOrderCoordinatorTest.kt` (`10` اختبارات — `0.10s`)، `Phase3LibraryOrderDataStoreTest.kt` (`1` اختبار — `0.05s`)، `Phase4DragDropAndPlaybackWiringTest.kt` (`19` اختباراً — `3.39s`)
- `PlaybackMediaSessionNotificationTest.kt` (`4` اختبارات — `0.44s`)
- `PlayitVideoPlayerRobolectricTest.kt` (`3` اختبارات — `0.74s`)
- `SettingsProAndBackupRobolectricTest.kt` (`4` اختبارات — `1.07s`)
- `SonvaAudioIntegrationTest.kt` (`6` اختبارات — `2.73s`)، `SonvaDeviceLayerPhase2Test.kt` (`4` اختبارات — `0.31s`)، `SonvaMasterVolumePhase2Test.kt` (`8` اختبارات — `0.08s`)، `SonvaReverbAudioProcessorTest.kt` (`3` اختبارات — `0.15s`)، `SonvaUiRobolectricTest.kt` (`8` اختبارات — `1.45s`)
- `SplashScreenRobolectricTest.kt` (`6` اختبارات — `0.92s`)، `StartupActivityRecreationRobolectricTest.kt` (`2` اختبارات — `0.61s`)، `StartupFlowRobolectricTest.kt` (`12` اختباراً — `1.44s`)
- `VideoIdentityEngineAndSyncTest.kt` (`5` اختبارات — `0.11s`)، `VideoOrderAndControllerTest.kt` (`3` اختبارات — `1.75s`)، `VideoPositionPersistenceRobolectricTest.kt` (`8` اختبارات — `1.37s`)، `VideosAndHiddenVaultRobolectricTest.kt` (`6` اختبارات — `1.39s`)
- `WelcomeAndSettingsColorSwatchRobolectricTest.kt` (`3` اختبارات — `0.32s`)

---

## ما يتطلب تحققاً ميدانياً على جهاز فعلي (`Android Physical Device Checklist`)

1. اختبار المؤثرات الصوتية الفعلية لـ Pegel (`DynamicsProcessing`, `BassBoost`, `Virtualizer`) عبر جلسة خاصة (`PRIVATE_FIRST`) والسقوط الآمن (`Session 0`) على أجهزة مصنّعين مختلفين.
2. اختبار تضخيم الصوت فوق `100%` وحتى `180%` ومعالج الصدى `SonvaReverbAudioProcessor` للـ 6 غرف سماعياً ضد التشويه أو القطع.
3. اختبار `NewAudioMonitorWorker` في الخلفية الحقيقية وقنوات الإشعار في Android O+.
4. اختبار تعديل وسوم ID3 عبر `MediaStore.createWriteRequest` على Android 11+، والمصادقة البيومترية (`BiometricPrompt`)، ووضع `Picture-in-Picture` أثناء الفيديو.
