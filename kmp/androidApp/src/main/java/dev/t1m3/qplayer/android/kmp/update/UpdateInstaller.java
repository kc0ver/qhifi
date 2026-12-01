package dev.t1m3.qplayer.android.kmp.update;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import androidx.core.content.FileProvider;

import dev.t1m3.qplayer.bridge.PlayerController;
import dev.t1m3.qplayer.util.Logger;
import dev.t1m3.qplayer.util.Sha256;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * The controller's in-app update installer: downloads the release APK into app storage
 * with progress, trying each candidate url (fastest mirror first, then the direct
 * GitHub url) until one succeeds, then hands it to the system package installer
 * through the app's {@link FileProvider}.
 */
public final class UpdateInstaller implements PlayerController.Installer {

    private final Context app;
    private final PlayerController controller;
    private final Handler main = new Handler(Looper.getMainLooper());

    /** A downloaded APK awaiting the "install unknown apps" grant; {@link #resumePendingInstall}
     *  retries it (without re-downloading) once the user returns from the settings screen.
     *  Main-thread only. */
    private File pendingInstallApk;

    public UpdateInstaller(Context context, PlayerController controller) {
        this.app = context.getApplicationContext();
        this.controller = controller;
    }

    /** Where the APK lands; {@code res/xml/file_paths.xml} exposes this directory. */
    public static File updatesDir(Context context) {
        return new File(context.getExternalFilesDir(null), "updates");
    }

    /** Cache location for an update package, keyed by the release asset's own file
     *  name (e.g. QHIFI-v1.9.5-hifi.apk): a package downloaded for this release is
     *  reused, while packages from any other release can never be mistaken for it. */
    private File updateApkCacheFile(String[] urls) {
        String name = "qplayer-update.apk";
        for (String url : urls) {
            if (url == null) continue;
            String candidate = url.substring(url.lastIndexOf('/') + 1);
            int query = candidate.indexOf('?');
            if (query >= 0) candidate = candidate.substring(0, query);
            if (candidate.toLowerCase(java.util.Locale.ROOT).endsWith(".apk")
                    && candidate.matches("[A-Za-z0-9._-]+")) {
                name = candidate;
                break;
            }
        }
        return new File(
                updatesDir(app), name);
    }

    /** True only for a complete, parseable package: a truncated download or a mirror
     *  error page saved under an .apk name must never be reused as the cached update. */
    private boolean isCompleteUpdateApk(File apk) {
        return apk.isFile()
                && app.getPackageManager().getPackageArchiveInfo(apk.getAbsolutePath(), 0) != null;
    }

    /** Drop cached packages from other releases plus leftovers of failed attempts. */
    private static void pruneUpdateCache(File dir, String keep) {
        File[] old = dir == null ? null : dir.listFiles();
        if (old == null) return;
        for (File f : old) {
            String name = f.getName();
            if (name.equals(keep)) continue;
            if (name.endsWith(".apk") || name.endsWith(".apk.part")) f.delete();
        }
    }

    /** Download the update APK to app storage with progress, trying each candidate url
     *  (fastest mirror first, then the direct github url) until one succeeds, then hand
     *  it to the system package installer. An already downloaded package for the same
     *  release is installed without downloading it again. The release digest, when the
     *  GitHub API exposes one, is verified for both fresh downloads and cached copies. */
    @Override
    public void downloadAndInstall(String[] urls, String sha256) {
        new Thread(() -> {
            File out = updateApkCacheFile(urls);
            if (isCompleteUpdateApk(out) && (sha256.isEmpty()
                    || Sha256.matches(out, sha256))) {
                Logger.info(
                        "reusing downloaded update apk: {}", out.getName());
                controller.setUpdateProgress(100);
                main.post(() -> installApk(out));
                return;
            }
            File dir = out.getParentFile();
            if (dir != null) dir.mkdirs();
            pruneUpdateCache(dir, out.getName());
            // Download into a .part sidecar and rename only on success, so an
            // interrupted attempt can never masquerade as a cached package.
            File part = new File(dir, out.getName() + ".part");
            for (String url : urls) {
                if (downloadOne(url, part)) {
                    if (!isCompleteUpdateApk(part)) {
                        Logger.warn(
                                "downloaded update is not a valid apk: {}", url);
                        continue;
                    }
                    if (!sha256.isEmpty() && !Sha256.matches(part, sha256)) {
                        Logger.warn(
                                "downloaded update checksum mismatch: {}", url);
                        continue;
                    }
                    out.delete();
                    if (!part.renameTo(out)) {
                        Logger.warn(
                                "update apk rename failed: {}", part.getName());
                        continue;
                    }
                    controller.setUpdateProgress(100);
                    main.post(() -> installApk(out));
                    return;
                }
                Logger.warn("update source failed, trying next: {}", url);
            }
            part.delete();
            controller.setUpdateProgress(-2);
        }, "qplayer-update-dl").start();
    }

    /** Download a single url into {@code out}, reporting progress; false on any failure
     *  (so the caller can try the next mirror). */
    private boolean downloadOne(String url, File out) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setInstanceFollowRedirects(true);
            conn.setConnectTimeout(15_000);
            conn.setReadTimeout(30_000);
            conn.setRequestProperty("User-Agent", "qplayer-updater");
            int code = conn.getResponseCode();
            if (code >= 400) return false;
            int total = conn.getContentLength();
            try (InputStream in = conn.getInputStream();
                 FileOutputStream fos = new FileOutputStream(out)) {
                byte[] buf = new byte[16384];
                long read = 0;
                int n;
                int lastPct = -1;
                while ((n = in.read(buf)) > 0) {
                    fos.write(buf, 0, n);
                    read += n;
                    if (total > 0) {
                        int pct = (int) (read * 100 / total);
                        if (pct != lastPct) {
                            lastPct = pct;
                            controller.setUpdateProgress(pct);
                        }
                    }
                }
            }
            return out.length() > 0;
        } catch (Throwable e) {
            Logger.warn("update download failed {}: {}", url, e.toString());
            return false;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /** Back from the unknown-sources grant: resume the parked install now that the
     *  permission is in place. Main thread (Activity.onResume). */
    public void resumePendingInstall() {
        if (pendingInstallApk == null || !canInstall()) return;
        File apk = pendingInstallApk;
        pendingInstallApk = null;
        if (apk.isFile()) doInstallApk(apk);
    }

    private boolean canInstall() {
        return Build.VERSION.SDK_INT < 26 || app.getPackageManager().canRequestPackageInstalls();
    }

    /** Launch the system package installer for the downloaded APK, requesting the
     *  unknown-sources grant first when needed. */
    private void installApk(File apk) {
        if (!canInstall()) {
            // Park the APK and send the user to grant the permission; resumePendingInstall
            // continues when they come back, so they needn't re-download.
            pendingInstallApk = apk;
            controller.setUpdateProgress(-1);
            try {
                app.startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + app.getPackageName()))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Throwable e) {
                Logger.error("open install-sources settings failed: {}", e.toString());
                controller.setUpdateProgress(-2);
            }
            return;
        }
        doInstallApk(apk);
    }

    private void doInstallApk(File apk) {
        try {
            Uri uri = FileProvider.getUriForFile(app, app.getPackageName() + ".fileprovider", apk);
            app.startActivity(new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK));
            controller.setUpdateProgress(-1);
        } catch (Throwable e) {
            Logger.error("install apk failed: {}", e.toString());
            controller.setUpdateProgress(-2);
        }
    }
}
