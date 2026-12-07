package ru.ruvoicelegacy.tts.model;

import android.os.Build;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLException;

/**
 * HTTPS downloader with standard TLS certificate validation (plus TLS 1.2 on API 16-19),
 * HTTP Range resume, progress reporting, and cancellation.
 * Never disables certificate verification and never treats ETag as SHA-256.
 */
public final class ModelDownloader {

    public interface Listener {
        void onProgress(long downloadedBytes, long totalBytes);
        void onCompleted(File downloadedFile, String sha256);
        void onError(String message);
        void onCancelled();
    }

    private final AtomicBoolean cancelled = new AtomicBoolean(false);

    public void cancel() {
        cancelled.set(true);
    }

    public void download(String urlStr, File destFile, String expectedSha256, Listener listener) {
        cancelled.set(false);
        if (urlStr == null || !urlStr.toLowerCase().startsWith("https://")) {
            listener.onError("Разрешена загрузка только по HTTPS (с проверкой сертификатов).");
            return;
        }

        File partFile = new File(destFile.getAbsolutePath() + ".part");
        File parent = partFile.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }

        long existingBytes = partFile.isFile() ? partFile.length() : 0L;
        HttpURLConnection conn = null;
        InputStream in = null;
        FileOutputStream fos = null;
        try {
            URL url = new URL(urlStr);
            conn = (HttpURLConnection) url.openConnection();
            if (conn instanceof HttpsURLConnection && Build.VERSION.SDK_INT >= 16 && Build.VERSION.SDK_INT < 21) {
                try {
                    ((HttpsURLConnection) conn).setSSLSocketFactory(new Tls12SocketFactory());
                } catch (Exception ignored) {
                    // Keep system default factory
                }
            }
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(30000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", "RuVoiceLegacy/1.0 (Android API " + Build.VERSION.SDK_INT + ")");
            if (existingBytes > 0) {
                conn.setRequestProperty("Range", "bytes=" + existingBytes + "-");
            }

            int code = conn.getResponseCode();
            boolean append = false;
            long totalBytes = -1L;
            if (code == HttpURLConnection.HTTP_PARTIAL) {
                append = true;
                long contentLen = conn.getContentLength();
                totalBytes = (contentLen > 0) ? (existingBytes + contentLen) : -1L;
            } else if (code == HttpURLConnection.HTTP_OK) {
                existingBytes = 0L;
                totalBytes = conn.getContentLength();
            } else if (code == 416 && existingBytes > 0) {
                // Already fully downloaded? Verify hash below
                totalBytes = existingBytes;
            } else {
                listener.onError("Сервер вернул код HTTP " + code);
                return;
            }

            if (code != 416) {
                in = new BufferedInputStream(conn.getInputStream(), 32768);
                fos = new FileOutputStream(partFile, append);
                byte[] buf = new byte[32768];
                long downloaded = existingBytes;
                int n;
                long lastReport = 0L;
                while ((n = in.read(buf)) > 0) {
                    if (cancelled.get()) {
                        listener.onCancelled();
                        return;
                    }
                    fos.write(buf, 0, n);
                    downloaded += n;
                    long now = System.currentTimeMillis();
                    if (now - lastReport > 200) {
                        lastReport = now;
                        listener.onProgress(downloaded, totalBytes);
                    }
                }
                fos.flush();
                listener.onProgress(downloaded, totalBytes);
            }

            String sha = ModelVerifier.computeSha256(partFile);
            if (expectedSha256 != null && expectedSha256.length() == 64 && !sha.equalsIgnoreCase(expectedSha256)) {
                partFile.delete();
                listener.onError("SHA-256 загруженного файла не совпадает! Файл удалён.");
                return;
            }

            if (destFile.exists()) {
                destFile.delete();
            }
            if (!partFile.renameTo(destFile)) {
                listener.onError("Не удалось сохранить итоговый файл модели.");
                return;
            }
            listener.onCompleted(destFile, sha);
        } catch (SSLException sslEx) {
            listener.onError("Ошибка TLS/сертификата на старом Android (" + sslEx.getMessage()
                    + "). Не отключайте проверку TLS: скачайте пакет v5_6_ru-mnn-fp32.rvmodel.zip на ПК "
                    + "и используйте «Локальный импорт» во вкладке «Модели».");
        } catch (IOException ioEx) {
            listener.onError("Сетевая ошибка загрузки: " + ioEx.getMessage());
        } finally {
            if (fos != null) {
                try { fos.close(); } catch (IOException ignored) {}
            }
            if (in != null) {
                try { in.close(); } catch (IOException ignored) {}
            }
            if (conn != null) {
                conn.disconnect();
            }
        }
    }
}
