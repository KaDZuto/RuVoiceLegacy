# Архитектура RuVoice Legacy

**RuVoice Legacy** — автономный системный движок синтеза русской речи (`android.speech.tts.TextToSpeechService`) на базе модели **Silero `v5_6_ru`** и нативного runtime **Alibaba MNN 3.6.2**, спроектированный специально для 32-битных устройств **ARMv7 Cortex-A9** под управлением **Android 4.1–4.4+ (API 16 / API 19)** с объёмом ОЗУ ~1 GB.

## 1. Общая схема конвейера синтеза

```mermaid
flowchart LR
    App["Системный или сторонний клиент<br/>android.speech.tts.TextToSpeech"] --> Service["RuVoiceTtsService<br/>(TextToSpeechService, API 16+)"]
    Service --> Pipeline["TextPipeline (Java 8)<br/>9 этапов нормализации и ударений"]
    Pipeline -->|"tokenIds, typeIds, focusMask"| Bridge["MnnTtsBridge (JNI)"]
    Bridge --> Engine["MnnTtsEngine (C++14)"]
    Engine --> Dur["1. dur_predictor.mnn"]
    Engine --> Pit["2. pitch_predictor.mnn"]
    Dur --> PostDur["postprocessDurations()"]
    Pit --> Enc["3. acoustic_enc.mnn"]
    PostDur --> LenReg["4. LengthRegulator (C++)"]
    Enc --> LenReg
    LenReg --> Dec["5. acoustic_dec.mnn (HourGlass)"]
    Dec --> Voc["6. vocoder.mnn (ConvNeXt + Head)"]
    Voc -->|"spec_r, spec_i (1201 x T)"| ISTFT["7. IstftProcessor (C++ Stockham FFT 2400-pt)"]
    ISTFT -->|"16-bit PCM 48 kHz"| Service
    Service -->|"SynthesisCallback.audioAvailable()"| App
```

## 2. Java-модули (`app/src/main/java/ru/ruvoicelegacy/tts/`)

### 2.1 Системный TTS (`service/`)
- `RuVoiceTtsService`: реализация `android.speech.tts.TextToSpeechService` (совместимая с API 14+, без обязательной зависимости от Voice API из API 21+). Реализует `onGetLanguage()`, `onIsLanguageAvailable()`, `onLoadLanguage()`, `onStop()`, `onSynthesizeText()`. Потоково передаёт чанки 16-bit PCM (48 кГц, моно) в `SynthesisCallback` порциями `<= callback.getMaxBufferSize()`, вставляет межабзацные паузы, поддерживает мгновенную отмену и выгрузку модели при OOM.
- `CheckVoiceDataActivity`: обработчик `android.speech.tts.engine.CHECK_TTS_DATA` (сообщает системе доступность `rus-RUS`).
- `GetSampleTextActivity`: обработчик `android.speech.tts.engine.GET_SAMPLE_TEXT`.
- `TtsLog`: компактный кольцевой буфер диагностики для вкладки «Система».

### 2.2 Обработка русского текста (`text/`)
Конвейер не привязан к конкретному формату модели и выполняется в `TextPipeline`:
1. `TextCleaner`: нормализация пробелов, тире (`—` -> `–`), многоточий (`...` -> `…`), перевод комбинирующего акута `U+0301` в префиксное `+`, сохранение границ абзацев.
2. `UserDictionaryStore` (`BEFORE_NORM`): пользовательские замены с приоритетом и областью видимости, импорт/экспорт в TSV и JSON.
3. `DateTimeNormalizer`: даты `ДД.ММ.ГГГГ`, `ГГГГ-ММ-ДД`, `1999 г.`, время `ЧЧ:ММ[:СС]`.
4. `CurrencyUnitsNormalizer`: валюты (`₽`, `$`, `€`, `руб.`, `коп.`), проценты (`%`), температура (`°C`), единицы (`км/ч`, `м/с`, `км`, `м`, `см`, `мм`, `кг`, `г`, `мг`, `т`, `л`, `мл`, `ГБ`, `МБ`, `кБ`, `кВт`, `Вт`, `кГц`, `Гц`, `м²`, `м³`) с корректным согласованием.
5. `NumberNormalizer`: телефонные номера (`+7`/`8`), явные порядковые с окончаниями (`1-й`, `2-я`, `3-е`, `21-м`), римские цифры в русском контексте (`XXI век`, `глава IV`), десятичные дроби, отрицательные и количественные числительные до миллиардов.
6. `AbbrevLatinNormalizer`: спецсимволы (`№`, `§`, `±`, `=`, `&`, `@`, `#`), частые сокращения (`и т.д.`, `ул.`, `д.`, `кв.`, `стр.`), русские аббревиатуры (`РФ`, `МГУ`, `ГОСТ`, `НДС`), словарь и фонетическая транслитерация латиницы (`Android`, `Wi-Fi`, `Bluetooth`, `SHA-256`).
7. `UserDictionaryStore` (`AFTER_NORM` / `TERMS` / `NAMES`): пользовательские правила терминов и имён.
8. `MorphHomographResolver`: контекстное разрешение омографов (`замок`, `мука`, `атлас`, `орган`, `плачу`, `все/всё`, `стрелки`, `трусы`, `белки`, `уже`, `село`, `дома`, `стоит`, `пила`, `хлопок`, `ирис`, `полки`, `кружки`, `мел`) + безопасное восстановление `ё`.
9. `StressPlacer`: приоритет: пользовательский словарь -> явное `+` -> правило `ё` -> встроенная таблица числительных/единиц -> офлайн-словарь `assets/stress_ru.bin` (частотные формы из MIT `RUAccent` и `silero-stress`) -> суффиксальная эвристика.
10. `SentenceSegmenter` и `SileroTokenizer`: нарезка длинных текстов на сегменты (~280 символов) и кодирование в 47-символьный алфавит `v5_6_ru` с классификацией интонационных типов предложений (`st=0`, `wh_q=1`, `general_q=2`, `alternative_q=3`, `tag_q=4`, `exclam=5`).

### 2.3 Менеджер моделей (`model/`)
- `ModelManifest`: парсер 14-польного JSON-манифеста (`model_id`, `repository`, `filename`, `revision`, `commit_hash`, `download_url`, `file_size`, `sha256`, `sha256_source`, `format`, `architecture`, `license`, `runtime`, `supported_abis`, `notes` + `speakers`, `sample_rate`, `files`).
- `ModelDownloader` + `Tls12SocketFactory`: загрузка по HTTPS с поддержкой `Range` resume, отмены и включения TLS 1.2 на API 16–19 **без отключения проверки сертификатов**; при ошибке старых CA выдаёт инструкцию локального импорта с ПК.
- `LocalModelImporter`: API 16-совместимый сканер `Download`/`/sdcard`, выбор через `ACTION_GET_CONTENT` и ручной ввод пути.
- `ModelVerifier`: проверка ABI, размера, SHA-256 (без подмены на ETag), защита от Zip-Slip при распаковке и обязательный пробный синтез `nativeProbeModel()` перед активацией.
- `ModelRepository`: хранение моделей в `getFilesDir()/models/<model_id>/`, гарантия единственного активного runtime в памяти.

### 2.4 Интерфейс (`ui/`)
- `MainActivity` и `DictTabHelper`: 6 лёгких вкладок без AndroidX и анимаций (`Главная`, `Модели`, `Голос`, `Ударения`, `Правила`, `Система`), рассчитанных на 7-дюймовый экран `1024x600`.

## 3. Нативная часть (C++ / JNI, `app/src/main/jni/`)

### 3.1 Контракт 5 подграфов `v5_6_ru` в Alibaba MNN 3.6.2
| Подграф | Входы | Выходы | Примечание |
|---|---|---|---|
| `dur_predictor.mnn` | `text` `[1,T]` int32, `speaker_ids` `[1]` int32, `mask_f` `[1,T]` float32, `type_ids` `[1,T]` int32, `focus_mask` `[1,T]` int32 | `dur_log` `[1,T]` float32 | `dur = exp(dur_log) - 1`, затем `postprocessDurations()` в C++ |
| `pitch_predictor.mnn` | те же (`type_ids % 6`) | `pitch` `[1,1,T]` float32 | 6 базовых типов интонации |
| `acoustic_enc.mnn` | `sequence` `[1,T]` int32, `speaker_ids` `[1]` int32, `gt_pitch` `[1,1,T]` float32, `pitch_coefs` `[1,T]` float32 | `hidden` `[1,T,128]` float32 | Применяет `update_pitch_coef` с `mean_std_coef` |
| *LengthRegulator (C++)* | `hidden` `[1,T,128]`, `dur` `[1,T]` | `expanded` `[1,T_mel,128]` float32 | Повтор кадров без весов (устраняет ONNX `Range`/`ScatterND`) |
| `acoustic_dec.mnn` | `expanded` `[1,T_mel,128]` float32 | `mel` `[1,192,T_mel]` float32 | HourGlass Transformer decoder |
| `vocoder.mnn` | `mel` `[1,192,T_mel]` float32 | `spec_r`, `spec_i` `[1,1201,T_mel]` float32 | ConvNeXt x8 + ISTFTHead без `torch.istft`/`fold` |

### 3.2 Точный C++ iSTFT (`istft.h` / `istft.cpp`)
- `n_fft = 2400 = 4 * 4 * 2 * 3 * 5 * 5`, `hop_length = 600`, `padding = "same"`, окно Ханна 2400 отсчётов из `model_meta.json`.
- Смешанно-радиксный БПФ-алгоритм Стокхэма (`Stockham DIT`, радиксы `4, 2, 3, 5`) в `double` с overlap-add; погрешность относительно `np.fft.irfft` равна `9.71e-17`.

### 3.3 Совместимость с ARMv7 Cortex-A9 и Android API 16
- Сборка **Android NDK r23c (`23.2.8568313`)**, `-DANDROID_PLATFORM=android-16`, `-DANDROID_ABI=armeabi-v7a`, `-DANDROID_STL=c++_static`, статическая `libMNN.a` внутри единой `libruvoice_mnn.so` (1 606 344 байт).
- Флаги компиляции: `-march=armv7-a -mcpu=cortex-a9 -mfpu=neon -mfloat-abi=softfp -DMNN_ARM82=OFF` (исключены VFPv4 `vfma`/`vfms`, аппаратное деление `sdiv`/`udiv` и ARMv8.2).
- `NEEDED` содержит только `{liblog.so, libm.so, libdl.so, libc.so}`; в `tests/elf_audit.log` подтверждено `0` отсутствующих символов для `android-16` и `0` запрещённых инструкций из 346 628 просканированных.

## 4. Инструменты хоста (`tools/`)
- `tools/env.sh` — переменные окружения SDK/NDK/JDK/Gradle/venv.
- `tools/inspect_silero_models.py` — инспекция официальных `.pt` моделей Silero (`docs/silero_models_inspection.json`).
- `tools/export_v5_6_ru.py` — clean-room экспорт `v5_6_ru.pt` в 5 ONNX и 5 MNN-графов + проверка L0/L1/L2 и динамического ресайза.
- `tools/build_stress_data.py` — генерация `app/src/main/assets/stress_ru.bin` из MIT `RUAccent` (основной источник), MIT `silero-stress` (доп. исключения) и частотного списка OpenSubtitles; литературный корпус (опционально) используется только для ранжирования.
- `tools/package_model.py` — сборка `v5_6_ru-mnn-fp32.rvmodel.zip` и 14-польного манифеста.
- `tools/build_mnn_armv7.sh`, `tools/build_jni_armv7.sh` — кросс-компиляция MNN и JNI + аудит ELF/`SIGILL`.
- `tools/run_corpus_benchmark.py` — прогон 30 тестовых текстов из `tests/corpus_ru.json` через MNN и замер памяти/RTF.
