# Лицензии и атрибуция компонентов (LICENSES)

Этот документ фиксирует лицензионный статус всех компонентов, использованных, изученных или распространяемых в рамках проекта **RuVoice Legacy**. Лицензии не переносятся между моделями и модулями автоматически.

## 1. Код приложения RuVoice Legacy

- **Компонент:** Собственный исходный код `RuVoice Legacy` (Java-сервис `TextToSpeechService`, UI, нормализатор текста, менеджер моделей, JNI-обёртка C++ и реализация iSTFT).
- **Источник:** Создано с нуля в рамках проекта `RuVoiceLegacy`.
- **Лицензия:** **MITNC-1.0 (MIT + NO CLAUDE)** — см. `LICENSE`. Сторонние компоненты (модели Silero, MNN и словари) остаются под своими лицензиями, перечисленными ниже; при совместном распространении с моделями Silero действуют их условия **CC BY-NC-SA 4.0**.
- **Способ использования:** Исходный код собирается в `RuVoiceLegacy-release.apk`.

## 2. Модели синтеза речи Silero TTS

| Модель | Источник / URL | Размер файла | SHA-256 (вычислен локально) | Лицензия | Использование в проекте |
|---|---|---|---|---|---|
| `v5_6_ru.pt` | `https://models.silero.ai/models/tts/ru/v5_6_ru.pt` (Last-Modified: 2026-10-15) | 147,664,410 байт | `04cc9b1d08ce38bcaa9d02c488d80d3e6806d17f7eaa7c95982f36a3cbf50b2e` | **CC BY-NC-SA 4.0** (см. `snakers4/silero-models/LICENSE`) | Основная модель (`Quality`), экспортируется в MNN FP32 и загружается отдельно в private app storage |
| `v5_5_ru.pt` | `https://models.silero.ai/models/tts/ru/v5_5_ru.pt` (Last-Modified: 2026-04-16) | 145,420,684 байт | `50081637b602126ee06cb3bc8a744d25651d2da149ee8864b9a379bfdd934437` | **CC BY-NC-SA 4.0** | Исследована для сравнения; не встраивается в APK |
| `v4_ru.pt` | `https://models.silero.ai/models/tts/ru/v4_ru.pt` (Last-Modified: 2026-01-15) | 40,107,184 байт | `896ab96347d5bd781ab97959d4fd6885620e5aab52405d3445626eb7c1414b00` | **CC BY-NC-SA 4.0** | Исследована как потенциальный fallback |
| `v3_1_ru.pt` | `https://models.silero.ai/models/tts/ru/v3_1_ru.pt` (Last-Modified: 2026-01-15) | 61,896,251 байт | `cf60b47ec8a9c31046021d2d14b962ea56b8a5bf7061c98accaaaca428522f85` | **CC BY-NC-SA 4.0** | Исследована для сравнения |
| `v5_cis_base.pt` | `https://models.silero.ai/models/tts/ru/v5_cis_base.pt` (Last-Modified: 2026-02-06) | 91,680,514 байт | `ba41b18f6a707ad93605a162998865e7c087153d2e010a26dd02229dab0e672a` | **CC BY-NC-SA 4.0** | Исследована для сравнения |
| `v5_cis_base_nostress.pt` | `https://models.silero.ai/models/tts/ru/v5_cis_base_nostress.pt` (Last-Modified: 2026-02-06) | 91,685,438 байт | `0405777e332906f0644e08a680f7cfdc2137ea864090079c1fdd30a43c1b8761` | **CC BY-NC-SA 4.0** | Исследована для сравнения |

> **Ограничение CC BY-NC-SA 4.0:** Использование моделей Silero допускается только в некоммерческих целях с указанием авторства и сохранением условий ShareAlike. Большие файлы моделей не встраиваются в APK, а загружаются или импортируются пользователем.

## 3. Модуль ударений и словари

- **RUAccent (`ruaccent/accentuator`, MIT):**
  - **Источник:** `https://huggingface.co/ruaccent/accentuator` (`dictionary/accents.json.gz`, `accents_nn.json.gz`, `yo_words.json.gz`, `yo_homographs.json.gz`), `https://github.com/Den4ikAI/ruaccent`
  - **Лицензия:** **MIT License**.
  - **Использование:** Основной источник форм ударений для `app/src/main/assets/stress_ru.bin` (частотный отбор ~600 тыс. форм). Атрибуция сохранена в этом документе; текст лицензии MIT не изменяется.
- **OpenSubtitles frequency list (`hermitdave/FrequencyWords`, MIT):**
  - **Источник:** `https://github.com/hermitdave/FrequencyWords` (`content/2018/ru/ru_full.txt`)
  - **Лицензия:** **MIT License**.
  - **Использование:** Только для ранжирования форм при отборе словаря; список не распространяется в APK.
- **Silero Stress (`snakers4/silero-stress`, PyPI `silero-stress==1.5`):**
  - **Источник:** `https://github.com/snakers4/silero-stress`
  - **Лицензия:** **MIT License** (`models/upstream/silero-stress.LICENSE`).
  - **Использование:** Дополнительные исключения/омографы, объединённые с RUAccent в `stress_ru.bin`; контекстный резолвер омографов `MorphHomographResolver`.
- **RuVoice (`kost-t-human/ruvoice-tts`):**
  - **Источник:** `https://github.com/kost-t-human/ruvoice-tts` (`master`)
  - **Лицензия:** **CC BY-NC-SA 4.0**.
  - **Использование:** Изучен исключительно как архитектурный референс (разделение графа Silero и структура нормализации русского текста). Прямое копирование Kotlin/Android-файлов в проект не выполнялось.
- **AOT morph_dict (`sokirko74/morph_dict`):**
  - **Источник:** `https://github.com/sokirko74/morph_dict`
  - **Лицензия:** В репозитории отсутствуют явные файлы `LICENSE`/`COPYING` в корне; исторически словари AOT распространяются под **LGPL** (Зализняк / RML).
  - **Использование:** Оценён на этапе исследования; бинарные словари AOT **не включены** в дистрибутив APK во избежание юридической неопределённости и излишнего размера на устройствах с 1 GB RAM.

## 4. Runtime и нативные библиотеки

- **Alibaba MNN (`alibaba/MNN`, версия `3.6.2`):**
  - **Источник:** `https://github.com/alibaba/MNN/archive/refs/tags/3.6.2.tar.gz`
  - **Лицензия:** **Apache License 2.0**.
  - **Использование:** Статическая библиотека `libMNN.a` (ARMv7 Cortex-A9 NEON, API 16), слинкованная в `libruvoice_mnn.so` (включая `c++_static` из Android NDK).
- **Android NDK r23c (`ndk;23.2.8568313`) и `libc++_static`:**
  - **Лицензия:** **Apache License 2.0 with LLVM Exception** / Android SDK License Agreement.
  - **Использование:** Кросс-компиляция JNI-библиотеки `libruvoice_mnn.so` для `armeabi-v7a` с `ANDROID_PLATFORM=android-16`.

## 5. Инструменты разработки и конвертации (только build-time, не входят в APK)

- **PyTorch `2.15.0+cpu`:** BSD-3-Clause (используется на хосте для инспекции и экспорта в ONNX).
- **ONNX `1.23.2`, ONNX Runtime `1.32.0`, onnxscript `0.7.2`:** Apache 2.0 / MIT (используются на хосте для экспорта и верификации численной точности).
- **some1-in-here/silero-tts-onnx:** **CC BY-NC-SA 4.0** (изучен как референс структуры eager-портов подграфов Silero `v5_6_ru`).
- **Temurin OpenJDK 17, Gradle 7.6.3, Android Build-Tools 33.0.2:** GPLv2+CPE / Apache 2.0 (инструменты сборки APK на хосте).
