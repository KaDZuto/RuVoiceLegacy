# Источники моделей и манифесты (MODEL_SOURCES)

Все исходные модели проверены и загружены напрямую из официального каталога Silero (`https://models.silero.ai/models/tts/ru/`, каталог `https://raw.githubusercontent.com/snakers4/silero-models/master/models.yml`).

> **Важное правило по хешам:** Издатель Silero не публикует официальные SHA-256 в `models.yml`. Заголовок HTTP `ETag` **не** использовался в качестве SHA-256. Все приведённые ниже SHA-256 вычислены локально (`sha256_source: "local_computed"`) после загрузки по HTTPS с проверкой сертификата.

## Официальные upstream-модели (PyTorch `.pt`)

| Модель | URL | Last-Modified | Размер (байт) | SHA-256 (локально вычислен) |
|---|---|---|---|---|
| `v5_6_ru.pt` | `https://models.silero.ai/models/tts/ru/v5_6_ru.pt` | `Thu, 15 Oct 2026 14:24:25 GMT` | `147664410` | `04cc9b1d08ce38bcaa9d02c488d80d3e6806d17f7eaa7c95982f36a3cbf50b2e` |
| `v5_5_ru.pt` | `https://models.silero.ai/models/tts/ru/v5_5_ru.pt` | `Thu, 16 Apr 2026 10:03:41 GMT` | `145420684` | `50081637b602126ee06cb3bc8a744d25651d2da149ee8864b9a379bfdd934437` |
| `v4_ru.pt` | `https://models.silero.ai/models/tts/ru/v4_ru.pt` | `Thu, 15 Jan 2026 08:10:40 GMT` | `40107184` | `896ab96347d5bd781ab97959d4fd6885620e5aab52405d3445626eb7c1414b00` |
| `v3_1_ru.pt` | `https://models.silero.ai/models/tts/ru/v3_1_ru.pt` | `Thu, 15 Jan 2026 08:10:32 GMT` | `61896251` | `cf60b47ec8a9c31046021d2d14b962ea56b8a5bf7061c98accaaaca428522f85` |
| `v5_cis_base.pt` | `https://models.silero.ai/models/tts/ru/v5_cis_base.pt` | `Fri, 06 Feb 2026 07:51:28 GMT` | `91680514` | `ba41b18f6a707ad93605a162998865e7c087153d2e010a26dd02229dab0e672a` |
| `v5_cis_base_nostress.pt` | `https://models.silero.ai/models/tts/ru/v5_cis_base_nostress.pt` | `Fri, 06 Feb 2026 07:51:38 GMT` | `91685438` | `0405777e332906f0644e08a680f7cfdc2137ea864090079c1fdd30a43c1b8761` |

## Конвертированные пакеты для Android MNN runtime

| `model_id` | Файл пакета | Манифест | Размер (байт) | SHA-256 (`local_computed`) | Runtime / ABI |
|---|---|---|---:|---|---|
| `v5_6_ru-mnn-fp32` | `models/v5_6_ru-mnn-fp32.rvmodel.zip` | `model-manifest/v5_6_ru-mnn-fp32.json` | `88851060` | `e0a2bf471d3014d427890c771927d2a3912217014fe7db9b2d4807ac575a5641` | Alibaba MNN 3.6.2 FP32 / `armeabi-v7a` |

Внутри `v5_6_ru-mnn-fp32.rvmodel.zip` (5 подграфов MNN FP32 + метаданные + манифест):
- `dur_predictor.mnn` (2,316,972 байт)
- `pitch_predictor.mnn` (2,315,452 байт)
- `acoustic_enc.mnn` (14,250,864 байт)
- `acoustic_dec.mnn` (11,598,304 байт)
- `vocoder.mnn` (58,316,792 байт)
- `model_meta.json` (таблица символов, голоса, `mean_std_coef`, окно Ханна для iSTFT)

Проверка численной точности (MNN 3.6.2 против эталона `v5_6_ru.pt` PyTorch):
- `dur` max diff = `7.629e-05`
- `pitch` max diff = `9.537e-07`
- `audio` RMSE = `3.706e-04`, **SNR = 48.00 dB**

