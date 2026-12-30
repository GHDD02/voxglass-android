# История изменений VoxGlass

## [1.2.2] — 2026-12-30

### Критическое исправление запуска клавиатуры на реальных устройствах
- **Причина сбоя в `v1.2.0–v1.2.1`**: `ImeLifecycleOwner` привязывался только к внутреннему `root` (`FrameLayout`), тогда как в реальном окне Android `SoftInputWindow` Compose `WindowRecomposer` ищет `ViewTreeLifecycleOwner` выше по дереву (`DecorView` / `android.R.id.content`). На реальных телефонах это вызывало `IllegalStateException: ViewTreeLifecycleOwner not found` до открытия клавиатуры (в тестах проблему скрывал `AndroidComposeTestRule`).
- **`VoxGlassImeService` и `ImeLifecycleOwner`**:
  - добавлен метод `attachLifecycleOwners()` — привязка `ViewTreeLifecycleOwner`, `SavedStateRegistryOwner` и `ViewModelStoreOwner` одновременно к `window.decorView`, `android.R.id.content` и `root` в `onCreate()`, `onCreateInputView()`, `onStartInputView()` и `onWindowShown()`;
  - добавлены защиты от состояния `DESTROYED` и корректный переход `INITIALIZED → CREATED → RESUMED` в `onShow()`;
  - добавлен `onWindowShown()` для возобновления Compose Recomposer при повторном тапе по тому же полю без `onStartInputView()`;
  - переопределён `onEvaluateInputViewShown() = true` (клавиатура не подавляется при подключённых Bluetooth/HID-аксессуарах);
  - настройка цвета навигационной панели обёрнута в `runCatching` для безопасности на прошивках MIUI / HyperOS / OneUI и Android 8–10.
- **`method.xml`**: установлен `android:isAsciiCapable="true"` для обоих подтипов (`ru_RU` и `en_US`), чтобы Android не скрывал клавиатуру в полях паролей, email и URL.

### Верификация на эмуляторе без `AndroidComposeTestRule`
- **`.github/scripts/run-emulator-verify.sh`**: добавлен **реальный production smoke-тест** ДО запуска `am instrument` — запуск `KeyboardSettingsActivity`, тап по полю проверки, проверка `mInputShown=true`, отсутствие `FATAL EXCEPTION` / `ViewTreeLifecycleOwner`, реальные нажатия клавиш, снимок `00_real_prod_ime_no_test_rule.png`, закрытие (`BACK`) и повторное открытие (`onWindowShown()`). Всего **27 скриншотов**.

## [1.2.1] — 2026-12-30

### Исправления глубокого аудита клавиатуры и голосового ввода
- **`ImeVoiceController`**:
  - добавлен токен сессии `AtomicLong` (`sessionSeq`): защита от гонки при быстром перезапуске `cancel()` → `start()`, блок `finally` освобождает `VoiceInputArbiter` и сбрасывает состояние только для активной сессии;
  - ранняя проверка `stopRequested` сразу после `awaitModelsReady()` — если пользователь отпустил пробел во время загрузки модели, микрофон не открывается;
  - добавлен fallback `AudioSource.VOICE_RECOGNITION → AudioSource.MIC` с освобождением неудачного `AudioRecord`;
  - цикл захвата переведён на `coroutineContext.isActive` с чистым выходом при `read < 0` (устранён риск бесконечного CPU-спина при потере фокуса микрофона);
  - ошибки `UnsupportedLanguage` и `Error` сохраняют красный баннер на экране голосового ввода и не перезаписываются состоянием `Listening` и не вызывают `onFinalCallback`.
- **`VoxGlassImeService`**:
  - синхронизация `currentLanguage` из `KeyboardSettingsStore.lastActiveLanguage` при обновлении настроек;
  - замена гонки `delay(180); onEnterTap()` в кнопке «Отправить» на детерминированный флаг `pendingSendAfterVoice`, который выполняет отправку строго после `commitText`;
  - корректный вызов `syncBodyVisibility()` при закреплении диктовки свайпом вверх с пробела (`locked = true`);
  - сброс плашки `Undo` (`undoDeletedWord`) при одиночном нажатии Backspace.
- **`KeyboardSettingsScreen`**: добавлено обновление статуса `readImeSystemStatus()` по `LocalWindowInfo.current.isWindowFocused`, чтобы бейдж `✓ Активна` обновлялся сразу после закрытия системного диалога выбора клавиатуры.

### Тестирование и CI
- **`VoxGlassEmulatorVerificationTest`**: идемпотентный `enableInteractiveWindows()`, сброс кэша `UiAutomation.clearCache()` (API 33+) и `composeRule.waitForIdle()` перед проверками IME-окна, проверка реального переключения `RU → EN` и подсказки `ghbdtn → привет` перед снимком `22_ime_en_suggestions.png`.
- Пройдено **53/53 unit-теста** и полный прогон **26/26 скриншотов** на KVM-ускоренном Android 14 эмуляторе.

## [1.2.0] — 2026-12-30

### Добавлено
- **Автономная офлайн-клавиатура VoxGlass (`VoxGlassImeService`)**:
  - стиль **Arctic Frosted Glass** (Тёмная / Светлая / Авто), строго русский (`ru`) и английский (`en`), 100% офлайн (без `INTERNET`);
  - эталонная портретная геометрия `321 dp` (верхняя панель `45 dp`, цифровой ряд `36 dp`, 4 ряда `45 dp`, зазоры `11 dp`, скругление `9 dp`), пресеты высоты `90% / 100% / 110%`, режим одной руки и ландшафтный режим;
  - **голосовой ввод по удержанию пробела (`380 мс`) и кнопке микрофона**: анимированная волна Arctic Aurora, свайп вверх для закрепления (`🔒`), быстрая пунктуация, отложенная загрузка TinyASR с автовыгрузкой через 3 мин простоя и координацией через `VoiceInputArbiter`;
  - **нативный Jetpack Compose каталог эмодзи Unicode 16.0 (`emoji2-bundled:1.7.0`)**: 1 749 базовых эмодзи в 9 категориях на русском (`emoji_unicode16.tsv`), оттенки кожи и гендерные варианты по удержанию, автофильтрация неподдерживаемых глифов (проверены `🫩`, `🐦‍🔥`, `🙂‍↔️`, `🫨` без «тофу»), офлайн-поиск по RU/EN тегам, Каомодзи и Символы;
  - **буфер обмена (`📋`) и Правка текста (D-pad)**: до 30 записей с закреплением, автоматический пропуск паролей и `EXTRA_IS_SENSITIVE`;
  - **умный офлайн-ввод RU/EN**: подсказки, автоисправление, исправление неверной раскладки (`ghbdtn → привет`, `руддщ → hello`), трекпад курсора по пробелу, свайп влево по Backspace для удаления слова с отменой (`Undo`), двойной пробел → точка.
- **Настройки клавиатуры (`KeyboardSettingsScreen`)**: доступ по круглой кнопке `⚙️` справа в шапке «Истории», прямо из тулбара клавиатуры и из системных настроек Android IME.
- **`EmojiCatalogTest`**: добавлены 4 модульных теста каталога эмодзи (всего 53 unit-теста).

## [1.1.1] — 2026-12-29

### Аудио, DSP, декодер и распознавание
- **`audio_dsp.c`**: частотонезависимый шаг сглаживания Mid-Side (`gain_alpha = 1 - exp(-1 / (0.020 * fs))`) для идентичного поведения на `16` и `48 кГц`, а также независимый от длительности чанка коэффициент огибающей RMS-компрессора (`env_alpha` по `dt = n / 16000`).
- **`AudioDecoder`**: добавлено декодирование `ENCODING_PCM_24BIT_PACKED` и `ENCODING_PCM_32BIT` и проверка `isFinite()` для `ENCODING_PCM_FLOAT`.
- **`AudioResampler`**: приоритетный downmix диалогов для объёмного звука **5.1** (`0.20*FL + 0.20*FR + 0.50*FC + 0.05*BL + 0.05*BR`, отбрасывание `LFE`) и защита от `NaN/Inf`.
- **`TinyAsrEngine`**: учёт `totalDroppedSamples` в `FloatAccumulator`, точное смещение таймкодов пре-буфера и `SessionRolled`, а также сканирование до **5 минут** музыкальных/тихих вступлений в файлах с сохранением 10-секундного перекрытия вместо преждевременного отклонения на 30-й секунде.
- **`LiveCaptureService`**: безопасный выход из цикла захвата при `readCount < 0` без холостого спина, защита companion-методов `pause`/`resume`/`stop` и fallback на `stopService`.
- **`LiveSessionController` и `MainViewModel`**: устранена `O(N)` повторная постобработка живого текста, добавлена защита от одновременного запуска живой записи и расшифровки файла, инкрементальное обновление превью файла.
- **`TranscriptRepository` и `VoxGlassApplication`**: автоочистка временных «осиротевших» WAV-файлов при запуске (`pruneOrphanedRecordings`).

### Субтитры и экспорт
- **`SubtitleCaptionBuffer`**: очистка старых строк при паузах сцен (`> 2.5 с`) и по возрасту реплики (`7.5 с`), единая обработка многословных автозамен на границе `[stable + tail]`, точный подбор ширины строки для кириллицы (`portrait = 29`, `landscape = 46`).
- **`ExportFormatter`**: обрезка накладывающихся концовок соседних SRT/WebVTT блоков (`next.start - 0.01s`) и сбалансированный перенос на 2 строки (`42` символа).

### Плавающий оверлей и интерфейс (проверено на Android 14 API 34)
- **`OverlayService` и `OverlayUi`**:
  - окно субтитров переведено с `MATCH_PARENT` на **`WRAP_CONTENT`**, чтобы прозрачные края не перехватывали касания по видеоплееру;
  - полное соответствие Android 12–15 `maximumObscuringOpacityForTouch` в режиме `FLAG_NOT_TOUCHABLE` (ноль предупреждений `WindowManager`);
  - кэширование строк на время затухания (`360 ms`) и скрытие окна через `View.INVISIBLE` — устранено смещение устаревшего буфера SurfaceFlinger;
  - добавлен `OnLayoutChangeListener` для удержания раскрытой капсулы внутри правого края экрана;
  - добавлена реактивная передача `screenWidthDp` для полноценных широкоформатных субтитров в альбомном режиме (`2400×1080`);
  - безопасное сохранение записи при закрытии плавающей кнопки через корзину или `✕`.
- **Дизайн и удобство**:
  - **`StreamScreen`**: замена Material 3 `IconButton` на компактные `HeaderIconCircle` (`36 dp`) — устранено наложение круглых кнопок в шапке, единая высота `36 dp`, компактный заголовок статуса и контрастный цвет `coralInk` на кнопке «Готово».
  - **`GlassTheme`, `QualitySettingsSheet`, `HotwordsSheet`, `ExportSheet`**: полностью непрозрачный фон шторок (`sheetBg`), `SyncModalSheetSystemBars` для корректного цвета иконок статус-бара внутри `ModalBottomSheet`, коралловая кнопка с `coralInk` в светлой теме, заголовок DSP без висячего переноса («Умный голос DSP (85 Гц · кино)»).
  - **`HotwordsSheet`**: разделение черновиков и `debounce 350 ms` с мгновенным сбросом при закрытии — устранено съедание пробелов при вводе названий из нескольких слов (проверено вводом «Интерстеллар фильм» на эмуляторе).
  - **`ExportSheet`, `FilesScreen`, `HistoryScreen`, `TranscriptReader`, `MainActivity`**: индикатор обрезки превью, непереносимые кнопки «Копия» / «Поделиться», `MediaPlayer.prepareAsync()` с `USAGE_MEDIA`, автоскролл поиска в тексте, точный MIME-тип в `ACTION_CREATE_DOCUMENT`, динамические цвета системных баров при смене темы, однострочные метаданные и схлопнутые переносы строк в превью карточки истории, высокий контраст поля переименования.

### CI и тестирование
- **32/32 модульных теста** (добавлены тесты на 5.1 downmix, SRT overlap/wrapping, паузы сцен, кросс-граничные автозамены и ширину кириллицы).
- **`build-android.yml`**: добавлена `concurrency`, строгая C-проверка (`-std=c99 -O2 -Wall -Wextra -Werror`), SHA-256 контрольные суммы моделей Hugging Face и обязательный Release APK Gate (4 модели внутри, `0x4000` ELF alignment, 21 JNI-экспорт, `zipalign -c -P 16 4`, `apksigner verify`).
- **`emulator-verify.yml` и `VoxGlassEmulatorVerificationTest`**: автоматический прогон на KVM-ускоренном **Android 14 (API 34, Pixel 6, x86_64)** с реальным `libtinyasr_jni.so`, захватом **18 скриншотов** (включая портрет, `0%` прозрачность, затухание и настоящий `2400×1080` ландшафт) и проверкой `logcat.txt`.

## [1.1.0] — 2026-12-29

### Добавлено
- **Нативный C DSP (`audio_dsp.h` / `audio_dsp.c`)**:
  - 2nd-order Butterworth HPF **85 Гц** для отсечения гула, ветра и кино-басов;
  - **Mid-Side выделение диалогов** для стерео-захвата системного звука (`CHANNEL_IN_STEREO`), приглушающее широко разведённую музыку и эффекты;
  - мягкий RMS-компрессор с порогом тишины (`0.003`) и `tanh`-лимитером;
  - 5 новых JNI-методов (`nativeDspCreate`, `nativeDspReset`, `nativeDspProcessMono`, `nativeDspStereoToMonoCinema`, `nativeDspFree`).
- **Аппаратное шумоподавление микрофона** через `android.media.audiofx.NoiseSuppressor` (отключаемо в настройках).
- **Режим качества `beam = 8`** (переключатель `4 ↔ 8`) для живого распознавания и файлов.
- **3-уровневый контекст (`ContextProfile`)**: `Тема / Фильм` (`title`), `Словарь подсказок` (`caption`), `Имена и заметки` (`description`), с автоматической миграцией старого `hotwords.json`.
- **Постобработка текста (`TextPostProcessor`)**: правила автозамены «Было → Стало» (с сохранением регистра, пунктуации и поддержкой многословных фраз), удаление случайных повторов-запинок (`< 0.45 с`) и фиксация `join`-флагов для пунктуации.
- **Плавающая кнопка и построчные прозрачные субтитры (`overlay/`)**:
  - плавающая кнопка **Arctic Acoustic Glass** с перетаскиванием, прилипанием к краям, нижней зоной сброса (`✕`) и быстрым меню;
  - независимое полностью прозрачное поле субтитров, где **каждая строка отображается в отдельном компактном блоке** по ширине текста (`SubtitleCaptionBuffer`);
  - сквозной режим нажатий (`🔒` → `FLAG_NOT_TOUCHABLE`) с быстрой разблокировкой на плавающей кнопке;
  - настройка шрифта (`15 / 18 / 21 / 24 sp`), числа строк (`1 / 2 / 3`), фона (`0% / 48% / 74% / 90%`), вертикального положения и поворота экрана;
  - прозрачная `OverlayConsentActivity` для запроса `MediaProjection` прямо поверх видео.
- **Application-scoped `LiveSessionController`**: живое распознавание, субтитры и автосохранение в историю работают независимо от `MainActivity`.
- **Мгновенное переключение `Авто / RU / EN` на лету** с сохранением уже распознанных сегментов при смене нативной сессии.
- **Новое меню «Качество и субтитры» (`QualitySettingsSheet`)** и 2 вкладки в `HotwordsSheet` («Контекст (AI)» и «Автозамены»).
- **Хранилище настроек `AppSettingsStore`** с атомарной записью в `settings.json` и санитизацией значений.
- **Новые unit-тесты**: `TextPostProcessorTest`, `SubtitleCaptionBufferTest`, `AppSettingsStoreTest`, `HotwordsStoreTest`.

### Исправлено
- Добавлена защита `sessionToken` в `LiveCaptureService` от гонки при быстром перезапуске `Стоп → Старт`.
- Устранено дублирование Flow-коллекторов в `OverlayService` при повторных вызовах `onStartCommand`.
- Исправлена правка слов (`editLiveWord`) во время активной записи, чтобы последующий `AsrEvent.Replace` не дублировал активный сегмент.
- Остановлен фоновый таймер опроса в `SubtitlesOverlayContent`, когда субтитры неактивны.

## [1.0.1] — 2026-12-29

### Исправлено
- Переход на 4-состояний языковой фильтр (`OK`, `NO_SPEECH`, `NEED_MORE_SPEECH`, `UNSUPPORTED_LANGUAGE`) с параметром `is_final` — устранены ложные срабатывания на тихой русской речи.
- Захват микрофона переведён на `AudioSource.MIC` + `ENCODING_PCM_16BIT` по умолчанию с fallback на `48 / 44.1 кГц` и мягкой автоподстройкой громкости.
- Загрузка всех 4 `.gz`-моделей в CI напрямую с **Hugging Face** (`TelegramMessenger/TinyASR`).
- Корректная обработка `try/catch` ошибок запуска Foreground Service и сохранение баннера отклонения неподдерживаемого языка.

## [1.0.0] — 2026-12-29

### Добавлено
- Первый релиз **VoxGlass**: офлайн-транскрибация строго для русского (`ru`) и английского (`en`) языков на Android (Kotlin + Jetpack Compose + Rust/C JNI + TinyASR).
- Потоковая запись с микрофона и системного звука (`AudioPlaybackCapture`), декодирование файлов через `MediaExtractor` + `MediaCodec`, плеер, история, словарь подсказок и экспорт TXT / MD / SRT / VTT.
- Автоматическое определение и распаковка `.gz`-моделей с поддержкой AAPT2-распаковки (`ModelInstaller`).
- Оформление **Arctic Acoustic Glass** (тёмная и светлая темы).
