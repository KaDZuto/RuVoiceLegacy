# Совместимость с устройствами (DEVICE_COMPATIBILITY)

> **Честный статус проверки:** **TurboPad 910** проверен на физическом устройстве (установка APK, импорт и активация модели, синтез MNN, системный TTS, загрузка словаря ударений). **Samsung Galaxy Tab 3 7.0 (SM-T210/T211)** на момент публикации не тестировался. Ниже чётко разделены параметры, **подтверждённые инструментальной проверкой** на этапе сборки/тестов, и проверки, которые **необходимо выполнить на физическом устройстве**.

## 1. Целевые устройства

| Параметр | Samsung Galaxy Tab 3 7.0 (SM-T210 / SM-T211) | TurboPad 910 |
|---|---|---|
| Android / API | Android 4.1.2 -> 4.4.2 (**API 19**) | Android 4.1 (**API 16**) |
| SoC | Marvell Armada Mobile PXA986 | RockChip RK3066 |
| CPU | Dual-core ARM Cortex-A9 (1.2 ГГц) | Dual-core ARM Cortex-A9 (1.6 ГГц) |
| ABI | `armeabi-v7a` | `armeabi-v7a` |
| Расширения FPU/SIMD | VFPv3-D32 + NEONv1 (**без** VFPv4, **без** `sdiv`/`udiv`, **без** ARMv8.2) | VFPv3-D32 + NEONv1 (**без** VFPv4, **без** `sdiv`/`udiv`, **без** ARMv8.2) |
| ОЗУ | 1 GB RAM | 1 GB RAM |

## 2. Что реально проверено статически и на хосте

1. **Манифест APK и ресурсы (`aapt dump badging`):**
   - `minSdkVersion`: `16` (Android 4.1)
   - `targetSdkVersion`: `28`
   - `native-code`: только `armeabi-v7a` (нет ARM64-only зависимостей)
   - Регистрация сервиса `android.intent.action.TTS_SERVICE`, `CHECK_TTS_DATA`, `GET_SAMPLE_TEXT`
   - Отсутствие AndroidX и Kotlin stdlib (чистая Java 8 для совместимости с Dalvik на API 16)
2. **Подпись APK (`apksigner verify --min-sdk-version 16`):**
   - Включены и проверены схемы **v1 (JAR signing)** и **v2**, что обязательно для установки на Android 4.1 (API 16) и Android 4.4 (API 19).
3. **ELF / ABI / `SIGILL` / API-16 аудит (`tests/elf_audit.log`):**
   - Библиотека `libruvoice_mnn.so` (1,606,344 байт) собрана NDK r23c с `-DANDROID_PLATFORM=android-16`, `c++_static`, статической `libMNN.a`, `-march=armv7-a -mcpu=cortex-a9 -mfpu=neon -mfloat-abi=softfp -DMNN_ARM82=OFF`.
   - `NEEDED`: только `{liblog.so, libm.so, libdl.so, libc.so}` (нет `libc++_shared.so`, нет RPATH/RUNPATH).
   - Проверка всех `UND` символов против NDK r23c `android-16` sysroot: **0 отсутствующих символов**.
   - Дизассемблирование `llvm-objdump -d` (**346 628 инструкций**): **0 запрещённых инструкций** для Cortex-A9 (`vfma`, `vfms`, `vfnma`, `vfnms`, `sdiv`, `udiv`, `vdot`).
4. **Java API-level lint (`lintRelease`):** проверка отсутствия неподдерживаемых вызовов API > 16 без runtime-проверок.
5. **Оценка памяти:** MNN 3.6.2 с `v5_6_ru` (x86_64 host) потребляет ~129 MB RSS после загрузки 5 сессий и ~261 MB peak HWM во время синтеза 9.4-секундного фрагмента — в пределах целевого ориентира <= 350 MB для 1 GB RAM планшета.

## 3. Физическое тестирование

### 3.1 TurboPad 910 (RK3066, Android 4.1.1, API 16) - ПРОВЕРЕНО

- APK установлен и запускается; модель `v5_6_ru-mnn-fp32` импортирована и активирована.
- `libruvoice_mnn.so` загружается на RK3066 без аппаратных исключений.
- Синтез MNN выполняется, воспроизведение работает; системный TTS (`TextToSpeech`) подключается к `RuVoiceTtsService`.
- Словарь ударений загружается (569 097 форм).
- Тяжёлые файлы модели размещены на SD-карте, чего достаточно для работы при 1 GB RAM.

### 3.2 Samsung Galaxy Tab 3 7.0 (SM-T210/T211, API 19) - НЕ ПРОВЕРЕНО

- Реальная установка APK на физическом Android 4.4 (API 19).
- Реальный запуск `libruvoice_mnn.so` на железе PXA986.
- Реальный RTF и пиковая память процесса Android (Dalvik + native MNN heap) на физическом Dual Cortex-A9 1.2 ГГц.
- Выбор RuVoice Legacy в системных настройках Android и вызов из стороннего приложения-читалки.
- Работа HTTPS-загрузки в зависимости от корневых CA-сертификатов конкретной прошивки Android 4.1/4.4 (при устаревших CA-сертификатах предусмотрен понятный переход на локальный импорт `.rvmodel.zip` с ПК).
