package ru.ruvoicelegacy.tts.model;

import android.content.ContentResolver;
import android.content.Context;
import android.net.Uri;
import android.os.Environment;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Imports local .rvmodel.zip packages or unpacked model directories into private app storage.
 * Compatible with Android API 16 without relying on Storage Access Framework (API 19+).
 */
public final class LocalModelImporter {

    private LocalModelImporter() {
    }

    public static List<File> findCandidateFilesOnStorage() {
        List<File> found = new ArrayList<File>();
        List<File> dirs = new ArrayList<File>();
        dirs.add(Environment.getExternalStorageDirectory());
        dirs.add(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS));
        dirs.add(new File("/sdcard/Download"));
        dirs.add(new File("/sdcard"));

        for (File dir : dirs) {
            if (dir == null || !dir.isDirectory() || !dir.canRead()) continue;
            File[] list = dir.listFiles();
            if (list == null) continue;
            for (File f : list) {
                String nm = f.getName().toLowerCase();
                if (f.isFile() && (nm.endsWith(".rvmodel.zip") || nm.endsWith(".zip"))) {
                    if (!found.contains(f)) found.add(f);
                } else if (f.isDirectory() && new File(f, "dur_predictor.mnn").isFile()) {
                    if (!found.contains(f)) found.add(f);
                }
            }
        }
        return found;
    }

    public static ModelVerifier.VerificationResult importFromZipFile(
            Context context, ModelRepository repo, File zipFile, ModelManifest expectedManifest) {
        if (zipFile == null || !zipFile.isFile()) {
            return new ModelVerifier.VerificationResult(false, "Файл не найден", "");
        }
        ModelVerifier.VerificationResult pkgRes = ModelVerifier.verifyPackageFile(
                zipFile, expectedManifest, ModelRepository.getPrimaryAbi());
        if (!pkgRes.ok) {
            return pkgRes;
        }

        File stagingDir = new File(context.getCacheDir(), "import_stage_" + System.currentTimeMillis());
        try {
            ModelVerifier.unpackZipSafe(zipFile, stagingDir);
            ModelManifest effective = expectedManifest;
            File innerManifest = new File(stagingDir, "manifest.json");
            if (innerManifest.isFile()) {
                try {
                    ModelManifest parsed = ModelManifest.fromJson(ModelVerifier.readFileUtf8(innerManifest));
                    if (effective == null) {
                        effective = parsed;
                    }
                } catch (Exception e) {
                    return new ModelVerifier.VerificationResult(false,
                            "Повреждённый manifest.json внутри архива: " + e.getMessage(), pkgRes.computedSha256);
                }
            }
            if (effective == null || effective.modelId.length() == 0) {
                effective = new ModelManifest();
                effective.modelId = zipFile.getName().replace(".rvmodel.zip", "").replace(".zip", "");
                effective.filename = zipFile.getName();
                effective.sha256 = pkgRes.computedSha256;
                effective.sha256Source = "local_computed";
                effective.format = "mnn-fp32-bundle";
                effective.runtime = "Alibaba MNN 3.6.2 (CPU FP32)";
                effective.supportedAbis.add("armeabi-v7a");
            }

            ModelVerifier.VerificationResult dirCheck = ModelVerifier.verifyModelDirectory(stagingDir, effective);
            if (!dirCheck.ok) {
                return dirCheck;
            }

            File targetDir = repo.getModelDir(effective.modelId);
            repo.deleteModel(effective.modelId);
            if (!stagingDir.renameTo(targetDir)) {
                copyDirectory(stagingDir, targetDir);
            }
            repo.saveCustomManifest(effective);
            return repo.verifyAndActivate(effective);
        } catch (Exception e) {
            return new ModelVerifier.VerificationResult(false,
                    "Ошибка импорта модели: " + e.getMessage(), pkgRes.computedSha256);
        } finally {
            deleteRecursive(stagingDir);
        }
    }

    public static ModelVerifier.VerificationResult importFromUri(
            Context context, ModelRepository repo, Uri uri, ModelManifest expectedManifest) {
        if (uri == null) {
            return new ModelVerifier.VerificationResult(false, "URI не выбран", "");
        }
        if ("file".equalsIgnoreCase(uri.getScheme()) && uri.getPath() != null) {
            return importFromZipFile(context, repo, new File(uri.getPath()), expectedManifest);
        }
        File tempZip = new File(context.getCacheDir(), "uri_import_" + System.currentTimeMillis() + ".zip");
        ContentResolver cr = context.getContentResolver();
        InputStream in = null;
        BufferedOutputStream bos = null;
        try {
            in = cr.openInputStream(uri);
            if (in == null) {
                return new ModelVerifier.VerificationResult(false, "Не удалось открыть поток файла", "");
            }
            bos = new BufferedOutputStream(new FileOutputStream(tempZip), 65536);
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) {
                bos.write(buf, 0, n);
            }
            bos.flush();
            bos.close();
            bos = null;
            return importFromZipFile(context, repo, tempZip, expectedManifest);
        } catch (Exception e) {
            return new ModelVerifier.VerificationResult(false, "Ошибка чтения URI: " + e.getMessage(), "");
        } finally {
            if (bos != null) try { bos.close(); } catch (IOException ignored) {}
            if (in != null) try { in.close(); } catch (IOException ignored) {}
            tempZip.delete();
        }
    }

    private static void copyDirectory(File src, File dst) throws IOException {
        if (!dst.exists() && !dst.mkdirs()) {
            throw new IOException("Cannot create dir " + dst);
        }
        File[] files = src.listFiles();
        if (files == null) return;
        byte[] buf = new byte[65536];
        for (File f : files) {
            File target = new File(dst, f.getName());
            if (f.isDirectory()) {
                copyDirectory(f, target);
            } else {
                java.io.FileInputStream fis = new java.io.FileInputStream(f);
                java.io.FileOutputStream fos = new java.io.FileOutputStream(target);
                try {
                    int n;
                    while ((n = fis.read(buf)) > 0) {
                        fos.write(buf, 0, n);
                    }
                } finally {
                    fis.close();
                    fos.close();
                }
            }
        }
    }

    private static void deleteRecursive(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) {
            File[] ch = f.listFiles();
            if (ch != null) {
                for (File c : ch) deleteRecursive(c);
            }
        }
        f.delete();
    }
}
