package ru.ruvoicelegacy.tts.ui;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.os.Environment;
import android.text.InputType;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import ru.ruvoicelegacy.tts.model.ModelVerifier;
import ru.ruvoicelegacy.tts.text.UserDictionaryStore;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.util.List;

/**
 * Shared UI builder for Tab 4 (Ударения) and Tab 5 (Правила) without duplicating logic.
 */
public final class DictTabHelper {

    private DictTabHelper() {
    }

    public static View buildTab(final Context ctx, final UserDictionaryStore store, final boolean stressMode) {
        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(16, 12, 16, 12);

        TextView title = new TextView(ctx);
        title.setTextSize(17f);
        title.setText(stressMode
                ? "Пользовательский словарь ударений (приоритет выше системного)"
                : "Правила замены, нормализации, терминов и имён");
        root.addView(title);

        LinearLayout btnBar = new LinearLayout(ctx);
        btnBar.setOrientation(LinearLayout.HORIZONTAL);
        btnBar.setPadding(0, 8, 0, 8);

        Button addBtn = new Button(ctx);
        addBtn.setText(stressMode ? "+ Добавить ударение" : "+ Добавить правило");
        Button exportBtn = new Button(ctx);
        exportBtn.setText("Экспорт TSV");
        Button importBtn = new Button(ctx);
        importBtn.setText("Импорт TSV/JSON");

        btnBar.addView(addBtn);
        btnBar.addView(exportBtn);
        btnBar.addView(importBtn);
        root.addView(btnBar);

        final ScrollView scroll = new ScrollView(ctx);
        final LinearLayout listContainer = new LinearLayout(ctx);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(listContainer);
        root.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT));

        final Runnable refresh = new Runnable() {
            @Override
            public void run() {
                listContainer.removeAllViews();
                List<UserDictionaryStore.Entry> all = store.getAll();
                int shown = 0;
                for (final UserDictionaryStore.Entry e : all) {
                    boolean match = stressMode
                            ? (e.type == UserDictionaryStore.EntryType.STRESS)
                            : (e.type != UserDictionaryStore.EntryType.STRESS);
                    if (!match) continue;
                    shown++;
                    LinearLayout row = new LinearLayout(ctx);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setPadding(4, 6, 4, 6);

                    TextView tv = new TextView(ctx);
                    tv.setTextSize(14f);
                    tv.setText(e.source + "  ->  " + e.replacement
                            + "  [приоритет=" + e.priority + ", область=" + e.scope.name()
                            + (e.enabled ? "" : ", ВЫКЛ") + "]");
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                    row.addView(tv, lp);

                    Button editBtn = new Button(ctx);
                    editBtn.setText("Изм.");
                    editBtn.setOnClickListener(new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            showEntryDialog(ctx, store, stressMode, e, refreshHolder[0]);
                        }
                    });
                    Button delBtn = new Button(ctx);
                    delBtn.setText("Удал.");
                    delBtn.setOnClickListener(new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            store.removeById(e.id);
                            refreshHolder[0].run();
                        }
                    });
                    row.addView(editBtn);
                    row.addView(delBtn);
                    listContainer.addView(row);
                }
                if (shown == 0) {
                    TextView empty = new TextView(ctx);
                    empty.setPadding(4, 12, 4, 12);
                    empty.setText(stressMode
                            ? "Пока нет пользовательских ударений. Пример: \"творог\" -> \"твор+ог\"."
                            : "Пока нет пользовательских правил. Пример: \"ИИ\" -> \"искусственный интелл+ект\".");
                    listContainer.addView(empty);
                }
            }
            final Runnable[] refreshHolder = new Runnable[]{this};
        };

        addBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showEntryDialog(ctx, store, stressMode, null, refresh);
            }
        });

        exportBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    File dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
                    if (!dir.exists() || !dir.canWrite()) {
                        dir = ctx.getExternalFilesDir(null);
                    }
                    if (dir == null) dir = ctx.getFilesDir();
                    if (!dir.exists()) dir.mkdirs();
                    String fname = stressMode ? "ruvoice_stress.tsv" : "ruvoice_rules.tsv";
                    File out = new File(dir, fname);
                    BufferedWriter bw = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(out), "UTF-8"));
                    try {
                        bw.write(store.exportToTsv());
                    } finally {
                        bw.close();
                    }
                    Toast.makeText(ctx, "Экспортировано в: " + out.getAbsolutePath(), Toast.LENGTH_LONG).show();
                } catch (Exception ex) {
                    Toast.makeText(ctx, "Ошибка экспорта: " + ex.getMessage(), Toast.LENGTH_LONG).show();
                }
            }
        });

        importBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                final EditText pathEt = new EditText(ctx);
                File dl = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
                pathEt.setText(new File(dl, stressMode ? "ruvoice_stress.tsv" : "ruvoice_rules.tsv").getAbsolutePath());
                new AlertDialog.Builder(ctx)
                        .setTitle("Импорт словаря (путь к TSV или JSON)")
                        .setView(pathEt)
                        .setPositiveButton("Импортировать", new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                try {
                                    File f = new File(pathEt.getText().toString().trim());
                                    String content = ModelVerifier.readFileUtf8(f);
                                    int n = store.importFromString(content);
                                    refresh.run();
                                    Toast.makeText(ctx, "Импортировано записей: " + n, Toast.LENGTH_LONG).show();
                                } catch (Exception ex) {
                                    Toast.makeText(ctx, "Ошибка импорта: " + ex.getMessage(), Toast.LENGTH_LONG).show();
                                }
                            }
                        })
                        .setNegativeButton("Отмена", null)
                        .show();
            }
        });

        refresh.run();
        return root;
    }

    private static void showEntryDialog(final Context ctx, final UserDictionaryStore store,
                                        final boolean stressMode, final UserDictionaryStore.Entry existing,
                                        final Runnable onSaved) {
        LinearLayout form = new LinearLayout(ctx);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(16, 8, 16, 8);

        final EditText srcEt = new EditText(ctx);
        srcEt.setHint(stressMode ? "Слово (например: творог)" : "Исходный текст / термин");
        if (existing != null) srcEt.setText(existing.source);
        form.addView(srcEt);

        final EditText repEt = new EditText(ctx);
        repEt.setHint(stressMode ? "С ударением (+ перед гласной: твор+ог)" : "Замена (например: искусственный интелл+ект)");
        if (existing != null) repEt.setText(existing.replacement);
        form.addView(repEt);

        final EditText prioEt = new EditText(ctx);
        prioEt.setInputType(InputType.TYPE_CLASS_NUMBER);
        prioEt.setHint("Приоритет (число, по умолч. 10)");
        prioEt.setText(existing != null ? String.valueOf(existing.priority) : "10");
        form.addView(prioEt);

        final Spinner scopeSp = new Spinner(ctx);
        final UserDictionaryStore.Scope[] scopes = UserDictionaryStore.Scope.values();
        String[] scopeNames = new String[scopes.length];
        int selIdx = 0;
        for (int i = 0; i < scopes.length; i++) {
            scopeNames[i] = scopes[i].name();
            if (existing != null && existing.scope == scopes[i]) selIdx = i;
        }
        scopeSp.setAdapter(new ArrayAdapter<String>(ctx, android.R.layout.simple_spinner_dropdown_item, scopeNames));
        scopeSp.setSelection(selIdx);
        if (!stressMode) {
            form.addView(scopeSp);
        }

        new AlertDialog.Builder(ctx)
                .setTitle(existing == null ? "Новая запись" : "Редактирование записи")
                .setView(form)
                .setPositiveButton("Сохранить", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        String src = srcEt.getText().toString().trim();
                        String rep = repEt.getText().toString().trim();
                        if (src.length() == 0 || rep.length() == 0) return;
                        int prio = 10;
                        try {
                            prio = Integer.parseInt(prioEt.getText().toString().trim());
                        } catch (Exception ignored) {}
                        UserDictionaryStore.EntryType type = stressMode
                                ? UserDictionaryStore.EntryType.STRESS
                                : UserDictionaryStore.EntryType.REPLACE;
                        UserDictionaryStore.Scope scope = stressMode
                                ? UserDictionaryStore.Scope.ALL
                                : scopes[scopeSp.getSelectedItemPosition()];
                        String id = existing != null ? existing.id : "";
                        store.addOrUpdate(new UserDictionaryStore.Entry(id, type, src, rep, prio, scope, true));
                        onSaved.run();
                    }
                })
                .setNegativeButton("Отмена", null)
                .show();
    }
}
