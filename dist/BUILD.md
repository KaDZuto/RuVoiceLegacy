# Инструкция по сборке (BUILD)

## 1. Требования к окружению сборки

- **JDK:** OpenJDK 17 (`Temurin 17.0.21.1`)
- **Gradle:** `7.6.3` (AGP `7.4.2`)
- **Android SDK:** `platforms;android-33`, `platforms;android-16`, `build-tools;33.0.2`
- **Android NDK:** **строго NDK r23c (`ndk;23.2.8568313`)** — NDK r24+ удалил поддержку `android-16`
- **CMake:** `3.22.1` + `ninja`
- **Python 3.12** с CPU PyTorch, `onnx`, `onnxruntime`, `MNN==3.6.2`, `silero-stress`, `soundfile` (для экспорта модели и офлайн-словарей)

Пути локальных инструментов настраиваются через `tools/env.sh`.

## 2. Пошаговая воспроизводимая сборка

```bash
source tools/env.sh

# 1. Экспорт Silero v5_6_ru -> ONNX -> MNN + упаковка .rvmodel.zip
python tools/export_v5_6_ru.py
python tools/build_stress_data.py
python tools/package_model.py

# 2. Кросс-компиляция Alibaba MNN 3.6.2 под ARMv7 Cortex-A9 (API 16, без VFPv4/sdiv/ARM82)
bash tools/build_mnn_armv7.sh

# 3. Сборка libruvoice_mnn.so + статический аудит ELF/API-16/SIGILL
bash tools/build_jni_armv7.sh

# 4. Юнит-тесты и сборка release APK
gradle :app:testDebugUnitTest --no-daemon
gradle :app:assembleRelease --no-daemon

# 5. Выравнивание и подпись (v1 JAR + v2 APK Signature Scheme для совместимости с API 16/19)
zipalign -p -f 4 app/build/outputs/apk/release/app-release-unsigned.apk dist/RuVoiceLegacy-release-aligned.apk
apksigner sign --ks keystore/ruvoicelegacy-release.jks --ks-key-alias ruvoicelegacy \
  --v1-signing-enabled true --v2-signing-enabled true \
  --out dist/RuVoiceLegacy-release.apk dist/RuVoiceLegacy-release-aligned.apk
rm -f dist/RuVoiceLegacy-release-aligned.apk

# 6. Проверка подписи и контрольных сумм
apksigner verify --verbose --print-certs --min-sdk-version 16 dist/RuVoiceLegacy-release.apk > dist/RuVoiceLegacy-release.apk.sig.txt
sha256sum dist/RuVoiceLegacy-release.apk > dist/RuVoiceLegacy-release.apk.sha256
```

## 3. Хранение release keystore (важно для обновлений)

- Keystore создан с нуля в `keystore/ruvoicelegacy-release.jks` (ключ RSA 2048, alias `ruvoicelegacy`).
- Параметры и пароль хранятся **только локально** в `keystore/keystore.properties` (исключён из git через `.gitignore`) и никогда не выводятся в логи или отчёты.
- **Обязательно сохраните резервную копию `keystore/ruvoicelegacy-release.jks` и `keystore/keystore.properties` в надёжном месте.** Все будущие обновления `ru.ruvoicelegacy.tts` должны подписываться тем же ключом; иначе Android откажет в установке обновления поверх существующего приложения.
