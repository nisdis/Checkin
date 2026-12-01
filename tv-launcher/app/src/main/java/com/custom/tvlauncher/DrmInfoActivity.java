package com.custom.tvlauncher;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.media.MediaDrm;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.UUID;

/**
 * DRM diagnostics: what the box's Widevine / PlayReady actually report.
 * Open with: adb shell am start -n com.custom.tvlauncher/.DrmInfoActivity
 * The same text is written to logcat under the tag "DrmInfo".
 */
public class DrmInfoActivity extends Activity {

    private static final UUID WIDEVINE = UUID.fromString("edef8ba9-79d6-4ace-a3c8-27dcd51d21ed");
    private static final UUID PLAYREADY = UUID.fromString("9a04f079-9840-4286-ab92-e65be0885f95");
    private static final UUID CLEARKEY = UUID.fromString("e2719d58-a985-b3c9-781a-b030af78d30e");

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        StringBuilder sb = new StringBuilder();
        sb.append("DRM check  (Back to close)\n\n");
        report(sb, "Widevine", WIDEVINE, true);
        report(sb, "PlayReady", PLAYREADY, false);
        report(sb, "ClearKey", CLEARKEY, false);

        String text = sb.toString();
        for (String line : text.split("\n")) Log.i("DrmInfo", line);

        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(Color.WHITE);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setTextSize(18);
        tv.setPadding(64, 48, 64, 48);
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(0xFF0B0D17);
        sv.addView(tv);
        setContentView(sv);
    }

    private void report(StringBuilder sb, String name, UUID uuid, boolean widevine) {
        sb.append("== ").append(name).append(" ==\n");
        if (!MediaDrm.isCryptoSchemeSupported(uuid)) {
            sb.append("  supported: NO\n\n");
            return;
        }
        sb.append("  supported: yes\n");
        MediaDrm drm = null;
        try {
            drm = new MediaDrm(uuid);
            String[] props = widevine
                    ? new String[]{"vendor", "version", "description", "securityLevel", "systemId",
                    "hdcpLevel", "maxHdcpLevel", "algorithms", "oemCryptoApiVersion", "provisioningUniqueId"}
                    : new String[]{"vendor", "version", "description", "securityLevel"};
            for (String p : props) {
                sb.append("  ").append(p).append(": ").append(prop(drm, p)).append('\n');
            }
            if (Build.VERSION.SDK_INT >= 28) {
                sb.append("  maxSecurityLevel (API): ").append(levelName(MediaDrm.getMaxSecurityLevel())).append('\n');
            }
            // Opening a session is the real test: a missing/revoked device key fails here.
            try {
                byte[] session = drm.openSession();
                sb.append("  openSession: OK");
                if (Build.VERSION.SDK_INT >= 28) {
                    sb.append(" (session level ").append(levelName(drm.getSecurityLevel(session))).append(')');
                }
                sb.append('\n');
                drm.closeSession(session);
            } catch (android.media.NotProvisionedException e) {
                sb.append("  openSession: NOT PROVISIONED (needs provisioning; may fail if keybox is invalid)\n");
            } catch (Exception e) {
                sb.append("  openSession: FAILED ").append(e.getClass().getSimpleName())
                        .append(": ").append(e.getMessage()).append('\n');
            }
        } catch (Exception e) {
            sb.append("  error: ").append(e.getClass().getSimpleName()).append(": ").append(e.getMessage()).append('\n');
        } finally {
            if (drm != null) {
                if (Build.VERSION.SDK_INT >= 28) drm.close(); else drm.release();
            }
        }
        sb.append('\n');
    }

    private static String prop(MediaDrm drm, String key) {
        try {
            if ("provisioningUniqueId".equals(key)) {
                byte[] b = drm.getPropertyByteArray(key);
                return b == null ? "-" : (b.length + " bytes");
            }
            return drm.getPropertyString(key);
        } catch (Exception e) {
            return "n/a";
        }
    }

    private static String levelName(int level) {
        switch (level) {
            case MediaDrm.SECURITY_LEVEL_SW_SECURE_CRYPTO: return "SW_SECURE_CRYPTO (L3)";
            case MediaDrm.SECURITY_LEVEL_SW_SECURE_DECODE: return "SW_SECURE_DECODE (L3)";
            case MediaDrm.SECURITY_LEVEL_HW_SECURE_CRYPTO: return "HW_SECURE_CRYPTO (L2)";
            case MediaDrm.SECURITY_LEVEL_HW_SECURE_DECODE: return "HW_SECURE_DECODE (L1)";
            case MediaDrm.SECURITY_LEVEL_HW_SECURE_ALL: return "HW_SECURE_ALL (L1)";
            case MediaDrm.SECURITY_LEVEL_UNKNOWN: return "UNKNOWN";
            default: return String.valueOf(level);
        }
    }
}
