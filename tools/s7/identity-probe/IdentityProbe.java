package io.github.superl3.aurahud.s7.probe;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Bundle;
import java.io.FileInputStream;
import java.io.IOException;
import java.security.MessageDigest;

/** Only public installed-package identity. No permissions, UI, media or network. */
public final class IdentityProbe extends Instrumentation {
    private String role;
    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        role = args == null ? "" : args.getString("role", "");
        start();
    }
    private static String hex(byte[] data) {
        StringBuilder s = new StringBuilder(data.length * 2);
        for (byte b : data) s.append(String.format(java.util.Locale.ROOT, "%02x", b & 255));
        return s.toString();
    }
    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            String target;
            if ("puck".equals(role)) target = "io.github.superl3.aurahud";
            else if ("phone".equals(role)) target = "io.github.superl3.aurahud.phone";
            else throw new IllegalArgumentException("role");
            PackageInfo info = getTargetContext().getPackageManager().getPackageInfo(
                    target, PackageManager.GET_SIGNING_CERTIFICATES);
            Signature[] signers = info.signingInfo.getApkContentsSigners();
            if (signers == null || signers.length != 1)
                throw new IllegalStateException("single signer required");
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            result.putString("package", target);
            result.putString("versionCode", Long.toString(info.getLongVersionCode()));
            result.putString("versionName", info.versionName);
            result.putString("certificateSha256", hex(digest.digest(signers[0].toByteArray())));
            String[] splits = info.applicationInfo.splitSourceDirs;
            result.putString("splitCount", Integer.toString(splits == null ? 0 : splits.length));
            // Optional digest of the public APK code file, not its app data.
            try (FileInputStream in = new FileInputStream(info.applicationInfo.sourceDir)) {
                byte[] buf = new byte[65536]; int count;
                while ((count = in.read(buf)) != -1) digest.update(buf, 0, count);
                result.putString("baseApkSha256", hex(digest.digest()));
            } catch (IOException | SecurityException e) {
                result.putString("baseApkSha256", "UNAVAILABLE");
            }
            result.putString("stream", "\nS7_IDENTITY_PASS\n");
            finish(Activity.RESULT_OK, result);
        } catch (Exception e) {
            result.putString("stream", "\nS7_IDENTITY_FAIL " + e.getClass().getSimpleName() + "\n");
            finish(Activity.RESULT_CANCELED, result);
        }
    }
}
