package ru.ruvoicelegacy.tts.model;

import ru.ruvoicelegacy.tts.nativebridge.MnnTtsBridge;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Verifies model bundle integrity (SHA-256, file size, format, ABI), unpacks ZIP bundles
 * safely against Zip-Slip traversal, and runs a real native probe synthesis before activation.
 */
public final class ModelVerifier {

    public static final String[] REQUIRED_MNN_FILES = {
            "dur_predictor.mnn",
            "pitch_predictor.mnn",
            "acoustic_enc.mnn",
            "acoustic_dec.mnn",
            "vocoder.mnn",
            "model_meta.json"
    };

    public static final class VerificationResult {
        public final boolean ok;
        public final String message;
        public final String computedSha256;

        public VerificationResult(boolean ok, String message, String computedSha256) {
            this.ok = ok;
            this.message = message;
            this.computedSha256 = computedSha256;
        }
    }

    private ModelVerifier() {
    }

    public static String computeSha256(File file) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IOException("SHA-256 unavailable", e);
        }
        byte[] buf = new byte[65536];
        InputStream in = new BufferedInputStream(new FileInputStream(file), 65536);
        try {
            int n;
            while ((n = in.read(buf)) > 0) {
                digest.update(buf, 0, n);
            }
        } finally {
            in.close();
        }
        return toHex(digest.digest());
    }

    private static String toHex(byte[] bytes) {
        char[] hexChars = "0123456789abcdef".toCharArray();
        char[] out = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            int v = bytes[i] & 0xFF;
            out[i * 2] = hexChars[v >>> 4];
            out[i * 2 + 1] = hexChars[v & 0x0F];
        }
        return new String(out);
    }

    public static VerificationResult verifyPackageFile(File file, ModelManifest expected, String deviceAbi) {
        if (file == null || !file.isFile()) {
            return new VerificationResult(false, "Файл пакета модели не найден", "");
        }
        if (expected != null && !expected.supportsAbi(deviceAbi)) {
            return new VerificationResult(false, "Несовместимый ABI: требуется " + expected.supportedAbis, "");
        }
        if (expected != null && expected.fileSize > 0 && file.length() != expected.fileSize) {
            return new VerificationResult(false,
                    "Размер файла не совпадает: " + file.length() + " != " + expected.fileSize, "");
        }
        String sha;
        try {
            sha = computeSha256(file);
        } catch (IOException e) {
            return new VerificationResult(false, "Ошибка расчёта SHA-256: " + e.getMessage(), "");
        }
        if (expected != null && expected.sha256 != null && expected.sha256.length() == 64) {
            if (!sha.equalsIgnoreCase(expected.sha256)) {
                return new VerificationResult(false,
                        "Несовпадение SHA-256! Ожидалось: " + expected.sha256 + ", получено: " + sha, sha);
            }
        }
        return new VerificationResult(true, "SHA-256 проверен", sha);
    }

    public static void unpackZipSafe(File zipFile, File destDir) throws IOException {
        if (!destDir.exists() && !destDir.mkdirs()) {
            throw new IOException("Не удалось создать каталог: " + destDir.getAbsolutePath());
        }
        String destCanonical = destDir.getCanonicalPath();
        if (!destCanonical.endsWith(File.separator)) {
            destCanonical = destCanonical + File.separator;
        }
        byte[] buf = new byte[65536];
        ZipInputStream zis = new ZipInputStream(new BufferedInputStream(new FileInputStream(zipFile), 65536));
        try {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                File outFile = new File(destDir, entry.getName());
                String outCanonical = outFile.getCanonicalPath();
                if (!outCanonical.startsWith(destCanonical)) {
                    throw new IOException("Обнаружена попытка обхода пути (Zip-Slip): " + entry.getName());
                }
                if (entry.isDirectory()) {
                    if (!outFile.exists() && !outFile.mkdirs()) {
                        throw new IOException("Не удалось создать подкаталог: " + outFile.getName());
                    }
                    continue;
                }
                File parent = outFile.getParentFile();
                if (parent != null && !parent.exists() && !parent.mkdirs()) {
                    throw new IOException("Не удалось создать каталог для " + entry.getName());
                }
                BufferedOutputStream bos = new BufferedOutputStream(new FileOutputStream(outFile), 65536);
                try {
                    int n;
                    while ((n = zis.read(buf)) > 0) {
                        bos.write(buf, 0, n);
                    }
                } finally {
                    bos.close();
                }
                zis.closeEntry();
            }
        } finally {
            zis.close();
        }
    }

    public static VerificationResult verifyModelDirectory(File modelDir, ModelManifest manifest) {
        if (modelDir == null || !modelDir.isDirectory()) {
            return new VerificationResult(false, "Каталог модели не найден", "");
        }
        for (String req : REQUIRED_MNN_FILES) {
            File f = new File(modelDir, req);
            if (!f.isFile() || f.length() <= 0) {
                return new VerificationResult(false, "Отсутствует или пустой файл модели: " + req, "");
            }
            if (manifest != null && manifest.files.containsKey(req)) {
                ModelManifest.InnerFileSpec spec = manifest.files.get(req);
                if (spec.size > 0 && f.length() != spec.size) {
                    return new VerificationResult(false,
                            "Повреждён файл " + req + " (размер " + f.length() + " != " + spec.size + ")", "");
                }
                if (spec.sha256 != null && spec.sha256.length() == 64) {
                    try {
                        String actual = computeSha256(f);
                        if (!actual.equalsIgnoreCase(spec.sha256)) {
                            return new VerificationResult(false,
                                    "Несовпадение SHA-256 файла " + req, actual);
                        }
                    } catch (IOException e) {
                        return new VerificationResult(false, "Ошибка чтения " + req + ": " + e.getMessage(), "");
                    }
                }
            }
        }
        return new VerificationResult(true, "Структура и целостность файлов модели проверены", "");
    }

    public static VerificationResult probeWithNativeEngine(File modelDir, int numThreads) {
        if (!MnnTtsBridge.isLibraryLoaded()) {
            return new VerificationResult(false,
                    "Нативная библиотека MNN не загружена: " + MnnTtsBridge.getLibraryLoadError(), "");
        }
        boolean loaded = MnnTtsBridge.nativeLoadModel(modelDir.getAbsolutePath(), numThreads);
        if (!loaded) {
            return new VerificationResult(false,
                    "Ошибка загрузки модели в MNN: " + MnnTtsBridge.nativeGetLastError(), "");
        }
        boolean probed = MnnTtsBridge.nativeProbeModel();
        if (!probed) {
            String err = MnnTtsBridge.nativeGetLastError();
            MnnTtsBridge.nativeUnloadModel();
            return new VerificationResult(false,
                    "Пробный синтез модели не удался: " + err, "");
        }
        return new VerificationResult(true, "Модель загружена и прошла пробный синтез MNN", "");
    }

    public static String readFileUtf8(File file) throws IOException {
        InputStream in = new FileInputStream(file);
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                bos.write(buf, 0, n);
            }
            return new String(bos.toByteArray(), "UTF-8");
        } finally {
            in.close();
        }
    }
}
