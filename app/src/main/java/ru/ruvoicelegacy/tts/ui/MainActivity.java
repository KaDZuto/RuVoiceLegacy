package ru.ruvoicelegacy.tts.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Color;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.Build;
import android.os.Bundle;
import android.os.Debug;
import android.speech.tts.TextToSpeech;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import ru.ruvoicelegacy.tts.R;
import ru.ruvoicelegacy.tts.model.LocalModelImporter;
import ru.ruvoicelegacy.tts.model.ModelDownloader;
import ru.ruvoicelegacy.tts.model.ModelManifest;
import ru.ruvoicelegacy.tts.model.ModelRepository;
import ru.ruvoicelegacy.tts.model.ModelVerifier;
import ru.ruvoicelegacy.tts.nativebridge.MnnTtsBridge;
import ru.ruvoicelegacy.tts.service.PcmGain;
import ru.ruvoicelegacy.tts.service.TtsLog;
import ru.ruvoicelegacy.tts.text.StressPlacer;
import ru.ruvoicelegacy.tts.text.TextPipeline;
import ru.ruvoicelegacy.tts.text.UserDictionaryStore;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;

/**
 * Lightweight 6-tab UI designed for 7" 1024x600 Android 4.1+ (API 16+) tablets without AndroidX.
 * Tabs: Главная | Модели | Голос | Ударения | Правила | Система
 */
public class MainActivity extends Activity {

    private static final int REQ_PICK_MODEL_ZIP = 1001;

    private ModelRepository repo;
    private UserDictionaryStore userDict;
    private StressPlacer stressPlacer;
    private TextPipeline pipeline;

    private FrameLayout contentFrame;
    private final Button[] tabButtons = new Button[6];
    private int currentTab = 0;

    // Playback state for quick test
    private volatile boolean stopDirectPlay = false;
    private AudioTrack activeAudioTrack;
    private TextToSpeech systemTtsTest;
    private ModelDownloader activeDownloader;
    private ModelManifest pendingPickManifest;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        repo = new ModelRepository(this);
        repo.ensureModelActiveForService();
        userDict = new UserDictionaryStore(new File(getFilesDir(), "user_dicts.json"));
        stressPlacer = new StressPlacer();
        try {
            InputStream in = getAssets().open("stress_ru.bin");
            stressPlacer.loadFromStream(in);
        } catch (Exception e) {
            TtsLog.log("UI", "stress_ru.bin load error: " + e.getMessage());
        }
        pipeline = new TextPipeline(stressPlacer, userDict);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);

        HorizontalScrollView tabScroller = new HorizontalScrollView(this);
        tabScroller.setFillViewport(true);
        LinearLayout tabBar = new LinearLayout(this);
        tabBar.setOrientation(LinearLayout.HORIZONTAL);
        tabBar.setBackgroundColor(Color.rgb(235, 240, 248));

        String[] titles = {"Главная", "Модели", "Голос", "Ударения", "Правила", "Система"};
        for (int i = 0; i < 6; i++) {
            final int idx = i;
            Button b = new Button(this);
            b.setText(titles[i]);
            b.setTextSize(13f);
            b.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    selectTab(idx);
                }
            });
            tabButtons[i] = b;
            tabBar.addView(b);
        }
        tabScroller.addView(tabBar);
        root.addView(tabScroller);

        contentFrame = new FrameLayout(this);
        root.addView(contentFrame, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT));

        setContentView(root);
        selectTab(0);
    }

    @Override
    protected void onDestroy() {
        stopDirectPlay = true;
        if (activeAudioTrack != null) {
            try { activeAudioTrack.stop(); activeAudioTrack.release(); } catch (Exception ignored) {}
            activeAudioTrack = null;
        }
        if (systemTtsTest != null) {
            try { systemTtsTest.shutdown(); } catch (Exception ignored) {}
            systemTtsTest = null;
        }
        super.onDestroy();
    }

    private void selectTab(int idx) {
        currentTab = idx;
        for (int i = 0; i < 6; i++) {
            tabButtons[i].setEnabled(i != idx);
        }
        contentFrame.removeAllViews();
        switch (idx) {
            case 0: contentFrame.addView(buildHomeTab()); break;
            case 1: contentFrame.addView(buildModelsTab()); break;
            case 2: contentFrame.addView(buildVoiceTab()); break;
            case 3: contentFrame.addView(DictTabHelper.buildTab(this, userDict, true)); break;
            case 4: contentFrame.addView(DictTabHelper.buildTab(this, userDict, false)); break;
            case 5: contentFrame.addView(buildDiagnosticsTab()); break;
        }
    }

    // -----------------------------------------------------------------------
    // Tab 1: Главная
    // -----------------------------------------------------------------------
    private View buildHomeTab() {
        ScrollView sv = new ScrollView(this);
        LinearLayout ll = new LinearLayout(this);
        ll.setOrientation(LinearLayout.VERTICAL);
        ll.setPadding(16, 12, 16, 12);

        ModelManifest active = repo.getActiveManifest();
        TextView statusTv = new TextView(this);
        statusTv.setTextSize(15f);
        if (active != null && repo.isModelInstalled(active.modelId)) {
            statusTv.setText("Активная модель: " + active.modelId
                    + "\nВерсия: " + active.revision
                    + "\nRuntime: " + active.runtime
                    + "\nГолос: " + repo.getSelectedSpeaker()
                    + "\nРежим: Полностью офлайн (синтез на устройстве)");
        } else {
            statusTv.setText("Активная модель не установлена.\n"
                    + "Перейдите во вкладку «Модели», чтобы скачать или импортировать пакет v5_6_ru-mnn-fp32.rvmodel.zip.");
        }
        ll.addView(statusTv);

        final EditText inputEt = new EditText(this);
        inputEt.setMinLines(3);
        inputEt.setText(getString(R.string.sample_text_ru));
        ll.addView(inputEt);

        final TextView previewTv = new TextView(this);
        previewTv.setTextSize(13f);
        previewTv.setPadding(0, 6, 0, 8);
        ll.addView(previewTv);

        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        Button speakBtn = new Button(this);
        speakBtn.setText("Озвучить (MNN)");
        Button stopBtn = new Button(this);
        stopBtn.setText("Стоп");
        Button sysTtsBtn = new Button(this);
        sysTtsBtn.setText("Тест System TTS");
        row1.addView(speakBtn);
        row1.addView(stopBtn);
        row1.addView(sysTtsBtn);
        ll.addView(row1);

        Button settingsBtn = new Button(this);
        settingsBtn.setText("Открыть системные настройки TTS");
        settingsBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    startActivity(new Intent("com.android.settings.TTS_SETTINGS"));
                } catch (Exception e) {
                    Toast.makeText(MainActivity.this, "Откройте Настройки -> Язык и ввод -> Синтез речи", Toast.LENGTH_LONG).show();
                }
            }
        });
        ll.addView(settingsBtn);

        speakBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                final String raw = inputEt.getText().toString();
                final TextPipeline.PipelineResult res = pipeline.process(raw);
                previewTv.setText("Нормализовано и ударения:\n" + res.stressedText);
                if (!repo.isModelInstalled(repo.getActiveModelId())) {
                    Toast.makeText(MainActivity.this, "Сначала установите и активируйте модель!", Toast.LENGTH_LONG).show();
                    return;
                }
                stopDirectPlay = false;
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        runDirectMnnPlayback(res);
                    }
                }, "RuVoiceDirectPlay").start();
            }
        });

        stopBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                stopDirectPlay = true;
                if (MnnTtsBridge.isLibraryLoaded()) MnnTtsBridge.nativeCancel();
                if (activeAudioTrack != null) {
                    try { activeAudioTrack.stop(); } catch (Exception ignored) {}
                }
                if (systemTtsTest != null) {
                    try { systemTtsTest.stop(); } catch (Exception ignored) {}
                }
            }
        });

        sysTtsBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                final String txt = inputEt.getText().toString();
                if (systemTtsTest != null) {
                    try { systemTtsTest.shutdown(); } catch (Exception ignored) {}
                }
                systemTtsTest = new TextToSpeech(getApplicationContext(), new TextToSpeech.OnInitListener() {
                    @Override
                    public void onInit(int status) {
                        if (status == TextToSpeech.SUCCESS) {
                            systemTtsTest.setLanguage(new Locale("ru", "RU"));
                            HashMap<String, String> params = new HashMap<String, String>();
                            params.put(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, "ruvoice_test");
                            systemTtsTest.speak(txt, TextToSpeech.QUEUE_FLUSH, params);
                        } else {
                            runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    Toast.makeText(MainActivity.this, "System TTS init error: " + status, Toast.LENGTH_LONG).show();
                                }
                            });
                        }
                    }
                }, getPackageName());
            }
        });

        sv.addView(ll);
        return sv;
    }

    private void runDirectMnnPlayback(final TextPipeline.PipelineResult res) {
        if (!repo.ensureActiveModelLoaded()) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    Toast.makeText(MainActivity.this, "Ошибка загрузки MNN: " + MnnTtsBridge.nativeGetLastError(), Toast.LENGTH_LONG).show();
                }
            });
            return;
        }
        MnnTtsBridge.nativeResetCancel();
        int sr = Math.max(16000, MnnTtsBridge.nativeGetSampleRate());
        int minBuf = AudioTrack.getMinBufferSize(sr, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
        AudioTrack track = new AudioTrack(AudioManager.STREAM_MUSIC, sr,
                AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT,
                Math.max(minBuf, 8192), AudioTrack.MODE_STREAM);
        activeAudioTrack = track;
        try {
            track.play();
            int spkId = repo.getSelectedSpeakerId();
            float rate = repo.getSpeechRate();
            float pitch = repo.getPitchScale();
            for (TextPipeline.ProcessedSegment seg : res.segments) {
                if (stopDirectPlay) break;
                short[] pcm = MnnTtsBridge.nativeSynthesizeSegment(
                        seg.encoded.tokenIds, seg.encoded.typeIds, seg.encoded.focusMask,
                        spkId, rate, pitch);
                if (stopDirectPlay) break;
                if (pcm != null && pcm.length > 0) {
                    PcmGain.apply(pcm, repo.getVolumeGain());
                    track.write(pcm, 0, pcm.length);
                }
            }
        } catch (Throwable t) {
            TtsLog.log("UI", "Direct play error: " + t.getMessage());
        } finally {
            try { track.stop(); } catch (Exception ignored) {}
            try { track.release(); } catch (Exception ignored) {}
            if (activeAudioTrack == track) activeAudioTrack = null;
        }
    }

    // -----------------------------------------------------------------------
    // Tab 2: Модели
    // -----------------------------------------------------------------------
    private View buildModelsTab() {
        ScrollView sv = new ScrollView(this);
        final LinearLayout ll = new LinearLayout(this);
        ll.setOrientation(LinearLayout.VERTICAL);
        ll.setPadding(16, 12, 16, 12);

        TextView head = new TextView(this);
        head.setTextSize(16f);
        head.setText("Менеджер моделей (private app storage, SHA-256 + пробный синтез)");
        ll.addView(head);

        final TextView dlStatusTv = new TextView(this);
        dlStatusTv.setPadding(0, 6, 0, 4);
        ll.addView(dlStatusTv);

        final ProgressBar pb = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        pb.setMax(100);
        pb.setVisibility(View.GONE);
        ll.addView(pb);

        // Local import controls
        LinearLayout importBar = new LinearLayout(this);
        importBar.setOrientation(LinearLayout.HORIZONTAL);
        Button scanStorageBtn = new Button(this);
        scanStorageBtn.setText("Найти в памяти / Download");
        Button pickFileBtn = new Button(this);
        pickFileBtn.setText("Выбрать файл");
        Button addHfBtn = new Button(this);
        addHfBtn.setText("+ Hugging Face");
        importBar.addView(scanStorageBtn);
        importBar.addView(pickFileBtn);
        importBar.addView(addHfBtn);
        ll.addView(importBar);

        scanStorageBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showStorageScannerDialog();
            }
        });
        pickFileBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pendingPickManifest = null;
                Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
                intent.setType("*/*");
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                try {
                    startActivityForResult(Intent.createChooser(intent, "Выберите .rvmodel.zip"), REQ_PICK_MODEL_ZIP);
                } catch (Exception e) {
                    showManualImportPathDialog(null);
                }
            }
        });
        addHfBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showAddHuggingFaceDialog();
            }
        });

        List<ModelManifest> catalog = repo.loadCatalog();
        String activeId = repo.getActiveModelId();
        for (final ModelManifest m : catalog) {
            boolean installed = repo.isModelInstalled(m.modelId);
            boolean isActive = m.modelId.equals(activeId) && installed;

            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(12, 10, 12, 10);
            card.setBackgroundColor(isActive ? Color.rgb(225, 245, 228) : Color.rgb(245, 245, 245));

            TextView info = new TextView(this);
            info.setTextSize(14f);
            info.setText(m.modelId + (isActive ? " [АКТИВНА]" : (installed ? " [УСТАНОВЛЕНА]" : " [НЕ УСТАНОВЛЕНА]"))
                    + "\nРепозиторий: " + m.repository
                    + "\nВерсия/commit: " + m.revision + " | Лицензия: " + m.license
                    + "\nRuntime: " + m.runtime + " | ABI: " + m.supportedAbis
                    + "\nГолоса: " + m.speakers
                    + "\nSHA-256 (" + m.sha256Source + "): " + m.sha256);
            card.addView(info);

            LinearLayout btns = new LinearLayout(this);
            btns.setOrientation(LinearLayout.HORIZONTAL);

            if (!installed) {
                Button dlBtn = new Button(this);
                dlBtn.setText("Скачать HTTPS");
                dlBtn.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        startModelDownload(m, dlStatusTv, pb);
                    }
                });
                Button impBtn = new Button(this);
                impBtn.setText("Импорт с ПК");
                impBtn.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        showManualImportPathDialog(m);
                    }
                });
                btns.addView(dlBtn);
                btns.addView(impBtn);
            } else {
                if (!isActive) {
                    Button actBtn = new Button(this);
                    actBtn.setText("Проверить и активировать");
                    actBtn.setOnClickListener(new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            dlStatusTv.setText("Проверка целостности и пробный синтез MNN...");
                            new Thread(new Runnable() {
                                @Override
                                public void run() {
                                    final ModelVerifier.VerificationResult r = repo.verifyAndActivate(m);
                                    runOnUiThread(new Runnable() {
                                        @Override
                                        public void run() {
                                            Toast.makeText(MainActivity.this, r.message, Toast.LENGTH_LONG).show();
                                            selectTab(1);
                                        }
                                    });
                                }
                            }).start();
                        }
                    });
                    btns.addView(actBtn);
                } else {
                    Button deactBtn = new Button(this);
                    deactBtn.setText("Деактивировать");
                    deactBtn.setOnClickListener(new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            repo.deactivateActiveModel();
                            selectTab(1);
                        }
                    });
                    btns.addView(deactBtn);
                }
                Button delBtn = new Button(this);
                delBtn.setText("Удалить");
                delBtn.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        repo.deleteModel(m.modelId);
                        selectTab(1);
                    }
                });
                btns.addView(delBtn);
            }
            card.addView(btns);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            clp.setMargins(0, 8, 0, 8);
            ll.addView(card, clp);
        }

        sv.addView(ll);
        return sv;
    }

    private void startModelDownload(final ModelManifest m, final TextView statusTv, final ProgressBar pb) {
        if (activeDownloader != null) {
            activeDownloader.cancel();
            activeDownloader = null;
            statusTv.setText("Загрузка отменена.");
            pb.setVisibility(View.GONE);
            return;
        }
        String url = m.downloadUrl;
        if (url == null || url.length() == 0) {
            statusTv.setText("URL загрузки не задан.");
            return;
        }
        if (!m.filename.endsWith(".zip") && url.endsWith(".pt")) {
            statusTv.setText("Примечание: прямая ссылка ведёт на исходный PyTorch .pt (" + url
                    + "). Для работы на Android ARMv7 требуется конвертированный пакет " + m.filename
                    + ". Укажите URL на .rvmodel.zip или импортируйте файл с ПК.");
            return;
        }
        final ModelDownloader dl = new ModelDownloader();
        activeDownloader = dl;
        pb.setVisibility(View.VISIBLE);
        pb.setProgress(0);
        statusTv.setText("Загрузка " + m.filename + "...");
        final File tmpZip = new File(getCacheDir(), m.filename);
        new Thread(new Runnable() {
            @Override
            public void run() {
                dl.download(url, tmpZip, m.sha256, new ModelDownloader.Listener() {
                    @Override
                    public void onProgress(final long downloadedBytes, final long totalBytes) {
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                if (totalBytes > 0) {
                                    int pct = (int) ((downloadedBytes * 100L) / totalBytes);
                                    pb.setProgress(pct);
                                    statusTv.setText("Загружено: " + (downloadedBytes / 1048576L)
                                            + " / " + (totalBytes / 1048576L) + " МБ (" + pct + "%)");
                                } else {
                                    statusTv.setText("Загружено: " + (downloadedBytes / 1024L) + " КБ");
                                }
                            }
                        });
                    }

                    @Override
                    public void onCompleted(final File downloadedFile, final String sha256) {
                        activeDownloader = null;
                        final ModelVerifier.VerificationResult r = LocalModelImporter.importFromZipFile(
                                MainActivity.this, repo, downloadedFile, m);
                        downloadedFile.delete();
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                pb.setVisibility(View.GONE);
                                statusTv.setText(r.message);
                                Toast.makeText(MainActivity.this, r.message, Toast.LENGTH_LONG).show();
                                if (currentTab == 1) selectTab(1);
                            }
                        });
                    }

                    @Override
                    public void onError(final String message) {
                        activeDownloader = null;
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                pb.setVisibility(View.GONE);
                                statusTv.setText(message);
                            }
                        });
                    }

                    @Override
                    public void onCancelled() {
                        activeDownloader = null;
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                pb.setVisibility(View.GONE);
                                statusTv.setText("Загрузка прервана пользователем (можно продолжить позже).");
                            }
                        });
                    }
                });
            }
        }).start();
    }

    private void showStorageScannerDialog() {
        final List<File> found = LocalModelImporter.findCandidateFilesOnStorage();
        if (found.isEmpty()) {
            showManualImportPathDialog(null);
            return;
        }
        String[] labels = new String[found.size() + 1];
        for (int i = 0; i < found.size(); i++) {
            labels[i] = found.get(i).getAbsolutePath() + " (" + (found.get(i).length() / 1048576L) + " MB)";
        }
        labels[found.size()] = "Ввести путь вручную...";
        new AlertDialog.Builder(this)
                .setTitle("Найденные пакеты моделей")
                .setItems(labels, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (which == found.size()) {
                            showManualImportPathDialog(null);
                        } else {
                            runImportZipAsync(found.get(which), null);
                        }
                    }
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void showManualImportPathDialog(final ModelManifest expected) {
        final EditText et = new EditText(this);
        et.setText("/sdcard/Download/v5_6_ru-mnn-fp32.rvmodel.zip");
        new AlertDialog.Builder(this)
                .setTitle("Локальный импорт (.rvmodel.zip)")
                .setMessage("Укажите полный путь к файлу пакета модели на устройстве:")
                .setView(et)
                .setPositiveButton("Импортировать", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        File f = new File(et.getText().toString().trim());
                        runImportZipAsync(f, expected);
                    }
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void runImportZipAsync(final File f, final ModelManifest expected) {
        Toast.makeText(this, "Проверка SHA-256 и распаковка...", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                final ModelVerifier.VerificationResult r = LocalModelImporter.importFromZipFile(
                        MainActivity.this, repo, f, expected);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        Toast.makeText(MainActivity.this, r.message, Toast.LENGTH_LONG).show();
                        selectTab(1);
                    }
                });
            }
        }).start();
    }

    private void showAddHuggingFaceDialog() {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(16, 8, 16, 8);
        final EditText repoEt = new EditText(this);
        repoEt.setHint("Hugging Face repository ID (user/repo)");
        final EditText fileEt = new EditText(this);
        fileEt.setHint("Имя файла (например: v5_6_ru-mnn-fp32.rvmodel.zip)");
        final EditText revEt = new EditText(this);
        revEt.setHint("Revision / commit hash (обязательно зафиксировать)");
        final EditText shaEt = new EditText(this);
        shaEt.setHint("Ожидаемый SHA-256 (64 hex-символа)");
        form.addView(repoEt);
        form.addView(fileEt);
        form.addView(revEt);
        form.addView(shaEt);

        new AlertDialog.Builder(this)
                .setTitle("Добавить модель Hugging Face")
                .setView(form)
                .setPositiveButton("Сохранить", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        String repoId = repoEt.getText().toString().trim();
                        String fn = fileEt.getText().toString().trim();
                        String rev = revEt.getText().toString().trim();
                        if (repoId.length() == 0 || fn.length() == 0 || rev.length() == 0) {
                            Toast.makeText(MainActivity.this, "Заполните repo ID, имя файла и commit/revision", Toast.LENGTH_LONG).show();
                            return;
                        }
                        ModelManifest m = new ModelManifest();
                        m.modelId = fn.replace(".rvmodel.zip", "").replace(".zip", "");
                        m.repository = repoId;
                        m.filename = fn;
                        m.revision = rev;
                        m.commitHash = rev;
                        m.downloadUrl = ModelRepository.buildHuggingFaceResolveUrl(repoId, rev, fn);
                        m.sha256 = shaEt.getText().toString().trim().toLowerCase(Locale.US);
                        m.sha256Source = m.sha256.length() == 64 ? "publisher" : "local_computed";
                        m.format = "mnn-fp32-bundle";
                        m.runtime = "Alibaba MNN 3.6.2 (CPU FP32)";
                        m.supportedAbis.add("armeabi-v7a");
                        try {
                            repo.saveCustomManifest(m);
                            selectTab(1);
                        } catch (Exception e) {
                            Toast.makeText(MainActivity.this, "Ошибка: " + e.getMessage(), Toast.LENGTH_LONG).show();
                        }
                    }
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_MODEL_ZIP && resultCode == RESULT_OK && data != null && data.getData() != null) {
            final android.net.Uri uri = data.getData();
            Toast.makeText(this, "Импорт выбранного файла...", Toast.LENGTH_SHORT).show();
            new Thread(new Runnable() {
                @Override
                public void run() {
                    final ModelVerifier.VerificationResult r = LocalModelImporter.importFromUri(
                            MainActivity.this, repo, uri, pendingPickManifest);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            Toast.makeText(MainActivity.this, r.message, Toast.LENGTH_LONG).show();
                            selectTab(1);
                        }
                    });
                }
            }).start();
        }
    }

    // -----------------------------------------------------------------------
    // Tab 3: Голос
    // -----------------------------------------------------------------------
    private View buildVoiceTab() {
        LinearLayout ll = new LinearLayout(this);
        ll.setOrientation(LinearLayout.VERTICAL);
        ll.setPadding(16, 12, 16, 12);

        ModelManifest active = repo.getActiveManifest();
        TextView tv = new TextView(this);
        tv.setTextSize(15f);
        if (active == null || !repo.isModelInstalled(active.modelId)) {
            tv.setText("Нет активной модели. Активируйте модель во вкладке «Модели», чтобы выбрать поддерживаемый голос.");
            ll.addView(tv);
            return ll;
        }
        final List<String> speakers = active.getSpeakersUnmodifiable();
        if (speakers.isEmpty()) {
            tv.setText("Манифест активной модели не содержит списка поддерживаемых голосов.");
            ll.addView(tv);
            return ll;
        }
        tv.setText("Голос модели " + active.modelId + " (только подтверждённые):");
        ll.addView(tv);

        Spinner spkSpinner = new Spinner(this);
        spkSpinner.setAdapter(new ArrayAdapter<String>(this, android.R.layout.simple_spinner_dropdown_item, speakers));
        int curIdx = speakers.indexOf(repo.getSelectedSpeaker());
        if (curIdx >= 0) spkSpinner.setSelection(curIdx);
        spkSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                repo.setSelectedSpeaker(speakers.get(pos));
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });
        ll.addView(spkSpinner);

        final TextView rateTv = new TextView(this);
        rateTv.setText(String.format(Locale.US, "Темп речи: %.2fx", repo.getSpeechRate()));
        ll.addView(rateTv);
        SeekBar rateBar = new SeekBar(this);
        rateBar.setMax(150); // 0.50 .. 2.00
        rateBar.setProgress(Math.round((repo.getSpeechRate() - 0.5f) * 100));
        rateBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                float r = 0.5f + p / 100.0f;
                repo.setSpeechRate(r);
                rateTv.setText(String.format(Locale.US, "Темп речи: %.2fx", r));
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {}
        });
        ll.addView(rateBar);

        final TextView pitchTv = new TextView(this);
        pitchTv.setText(String.format(Locale.US, "Высота тона: %.2fx", repo.getPitchScale()));
        ll.addView(pitchTv);
        SeekBar pitchBar = new SeekBar(this);
        pitchBar.setMax(100); // 0.50 .. 1.50
        pitchBar.setProgress(Math.round((repo.getPitchScale() - 0.5f) * 100));
        pitchBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                float v = 0.5f + p / 100.0f;
                repo.setPitchScale(v);
                pitchTv.setText(String.format(Locale.US, "Высота тона: %.2fx", v));
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {}
        });
        ll.addView(pitchBar);

        final TextView volTv = new TextView(this);
        volTv.setText(String.format(Locale.US, "Громкость: %.2fx", repo.getVolumeGain()));
        ll.addView(volTv);
        SeekBar volBar = new SeekBar(this);
        volBar.setMax(300); // 0.00 .. 3.00
        volBar.setProgress(Math.round(repo.getVolumeGain() * 100));
        volBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                float g = p / 100.0f;
                repo.setVolumeGain(g);
                volTv.setText(String.format(Locale.US, "Громкость: %.2fx", g));
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {}
        });
        ll.addView(volBar);

        final TextView thrTv = new TextView(this);
        thrTv.setText("Потоки CPU MNN: " + repo.getNumThreads() + " (рекомендуется 2 для Dual Cortex-A9)");
        ll.addView(thrTv);
        SeekBar thrBar = new SeekBar(this);
        thrBar.setMax(3); // 1..4
        thrBar.setProgress(repo.getNumThreads() - 1);
        thrBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                int th = p + 1;
                repo.setNumThreads(th);
                thrTv.setText("Потоки CPU MNN: " + th);
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {}
        });
        ll.addView(thrBar);

        return ll;
    }

    // -----------------------------------------------------------------------
    // Tab 6: Система / диагностика
    // -----------------------------------------------------------------------
    private View buildDiagnosticsTab() {
        ScrollView sv = new ScrollView(this);
        LinearLayout ll = new LinearLayout(this);
        ll.setOrientation(LinearLayout.VERTICAL);
        ll.setPadding(16, 12, 16, 12);

        final TextView diagTv = new TextView(this);
        diagTv.setTextSize(13f);
        diagTv.setText(collectDiagnosticsText());
        ll.addView(diagTv);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        Button refreshBtn = new Button(this);
        refreshBtn.setText("Обновить");
        Button selfTestBtn = new Button(this);
        selfTestBtn.setText("Самопроверка синтеза + RTF");
        Button unloadBtn = new Button(this);
        unloadBtn.setText("Выгрузить модель из RAM");
        bar.addView(refreshBtn);
        bar.addView(selfTestBtn);
        bar.addView(unloadBtn);
        ll.addView(bar);

        refreshBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { diagTv.setText(collectDiagnosticsText()); }
        });
        unloadBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (MnnTtsBridge.isLibraryLoaded()) MnnTtsBridge.nativeUnloadModel();
                diagTv.setText(collectDiagnosticsText());
            }
        });
        selfTestBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                diagTv.setText("Выполняется самопроверка MNN на устройстве...");
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        String msg;
                        if (!repo.ensureActiveModelLoaded()) {
                            msg = "Самопроверка невозможна: активная модель не загружена (" + MnnTtsBridge.nativeGetLastError() + ")";
                        } else {
                            TextPipeline.PipelineResult res = pipeline.process("В замке играл орган, а за окном белки ели орехи.");
                            long t0 = System.currentTimeMillis();
                            TextPipeline.ProcessedSegment seg = res.segments.get(0);
                            short[] pcm = MnnTtsBridge.nativeSynthesizeSegment(
                                    seg.encoded.tokenIds, seg.encoded.typeIds, seg.encoded.focusMask,
                                    repo.getSelectedSpeakerId(), 1.0f, 1.0f);
                            long dt = System.currentTimeMillis() - t0;
                            if (pcm == null) {
                                msg = "Ошибка синтеза: " + MnnTtsBridge.nativeGetLastError();
                            } else {
                                double dur = pcm.length / (double) Math.max(1, MnnTtsBridge.nativeGetSampleRate());
                                double rtf = dur > 0 ? (dt / 1000.0) / dur : 0.0;
                                msg = String.format(Locale.US, "OK: %.2fс звука за %d мс (RTF=%.2f, samples=%d)",
                                        dur, dt, rtf, pcm.length);
                            }
                        }
                        TtsLog.log("Diag", msg);
                        runOnUiThread(new Runnable() {
                            @Override public void run() { diagTv.setText(collectDiagnosticsText()); }
                        });
                    }
                }).start();
            }
        });

        sv.addView(ll);
        return sv;
    }

    private String collectDiagnosticsText() {
        Debug.MemoryInfo mi = new Debug.MemoryInfo();
        Debug.getMemoryInfo(mi);
        Runtime rt = Runtime.getRuntime();
        long javaUsedMb = (rt.totalMemory() - rt.freeMemory()) / 1048576L;
        int totalPssMb = mi.getTotalPss() / 1024;

        StringBuilder sb = new StringBuilder();
        sb.append("Android: ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(")\n");
        sb.append("Устройство: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n');
        sb.append("Primary ABI: ").append(ModelRepository.getPrimaryAbi()).append('\n');
        sb.append("Словарь ударений: ").append(stressPlacer.getDictionarySize()).append(" слов\n");
        sb.append("Native MNN lib: ").append(MnnTtsBridge.isLibraryLoaded()
                ? MnnTtsBridge.nativeGetRuntimeInfo()
                : ("НЕ ЗАГРУЖЕНА: " + MnnTtsBridge.getLibraryLoadError())).append('\n');
        sb.append("Активная модель: ").append(repo.getActiveModelId()).append('\n');
        sb.append("Память процесса: PSS ~").append(totalPssMb).append(" MB, Java heap ").append(javaUsedMb).append(" MB\n");
        sb.append("\n--- CPU (/proc/cpuinfo) ---\n").append(readCpuInfoSummary());
        sb.append("\n--- Журнал работы ---\n").append(TtsLog.dump());
        return sb.toString();
    }

    private static String readCpuInfoSummary() {
        StringBuilder sb = new StringBuilder();
        BufferedReader br = null;
        try {
            br = new BufferedReader(new FileReader("/proc/cpuinfo"));
            String line;
            int lines = 0;
            while ((line = br.readLine()) != null && lines < 14) {
                if (line.startsWith("Processor") || line.startsWith("Features") || line.startsWith("Hardware") || line.startsWith("CPU")) {
                    sb.append(line).append('\n');
                    lines++;
                }
            }
        } catch (Exception e) {
            sb.append("(недоступно: ").append(e.getMessage()).append(")\n");
        } finally {
            if (br != null) try { br.close(); } catch (Exception ignored) {}
        }
        return sb.toString();
    }
}
