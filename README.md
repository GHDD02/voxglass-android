# VoxGlass

Офлайн-приложение для преобразования речи в текст на **Android** (Kotlin + Jetpack Compose + Rust/C JNI) на базе [dkaraush/tinyasr](https://github.com/dkaraush/tinyasr).

## Возможности

- **Строго русский (`ru`) и английский (`en`)** — 100% офлайн, без облака и аккаунтов.
- **Строгий фильтр неподдерживаемых языков**: анализируются сырые вероятности `tinylid` по всем 78+ языкам и классу `other` (без перераспределения родственных языков). Речь на других языках отклоняется сообщением *«Не удалось распознать речь»* без галлюцинаций.
- **Максимальное качество распознавания**: модель `en-ru-uk.tzf`, `silero_vad.onnx`, `tinylid.bin`, `tinypar.tpar` (автоабзацы), `beam = 4`, контекстный словарь подсказок (`set_context`), привязка нативного потока к big-ядрам (`pin_to_big_cores`).
- **Потоковый режим**: захват **микрофона** (`VOICE_RECOGNITION`) и **системного звука** (`AudioPlaybackCapture` / `MediaProjection` на Android 10+). Foreground Service с разделением типов Android 14/15 (`microphone` / `mediaProjection`) и уведомлением.
- **Файлы и Share Intent**: нативное декодирование `MP3`, `WAV`, `OGG/Opus` (голосовые Telegram), `M4A/AAC`, `FLAC`, `MP4`, `WebM` через `MediaExtractor` + `MediaCodec` (без FFmpeg). Синхронизированный плеер (`-5с`, `+5с`, `1.0×–2.0×`) и клик по слову для перемотки.
- **Удобное чтение и история**: оформление **Arctic Acoustic Glass** (тёмная/светлая тема), волновая дорожка с метками `★` и отметками поиска, поиск `‹/›`, размер шрифта `Aa` (15/18/21sp), таймкоды абзацев, умный автоскролл `↓ К новому`, правка слов по тапу, экспорт **TXT / Markdown / SRT / VTT**.

> **Ограничение Android OS**: без root-доступа ОС не позволяет захватывать звук сотовых звонков (`VOICE_COMMUNICATION`) и DRM-приложений с запретом `allowAudioPlaybackCapture`.

## Сборка APK

Модели (~38 МБ сжатыми) не хранятся в Git. Workflow [`.github/workflows/build-android.yml`](.github/workflows/build-android.yml) автоматически:
1. Загружает все 4 `.gz`-модели напрямую с **Hugging Face** ([`TelegramMessenger/TinyASR`](https://huggingface.co/TelegramMessenger/TinyASR)) в `app/src/main/assets/models/`.
2. Загружает и кросс-компилирует нативный движок `libtinyasr.a` из [`dkaraush/tinyasr`](https://github.com/dkaraush/tinyasr) (`8bdecc4d2bdd3eb53f3c7961372f8b102ea86dd0`) для `aarch64-linux-android` (`--release --features c-api`).
3. Собирает `libtinyasr_jni.so` с выравниванием страниц `16 KB` для Android 15+.
4. Запускает unit-тесты, lint и сборку `VoxGlass-debug.apk` / `VoxGlass-release.apk`.

## Локальная проверка Kotlin (без NDK)

```bash
./gradlew testDebugUnitTest compileDebugKotlin lintDebug -PskipNativeBuild=true
```

## Лицензия

GPL-3.0-or-later с дополнительным разрешением для магазинов приложений — см. [LICENSE](LICENSE), [LICENSE-EXCEPTION.md](LICENSE-EXCEPTION.md) и [NOTICE](NOTICE).
