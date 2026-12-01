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

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * DRM diagnostics: what the box's Widevine / PlayReady actually report.
 * Open with: adb shell am start -n com.custom.tvlauncher/.DrmInfoActivity
 * The same text is written to logcat under the tag "DrmInfo".
 *
 * If Widevine is not provisioned, it runs the standard provisioning flow (the same request
 * any Android player makes on first use: MediaDrm.getProvisionRequest() → Google's
 * provisioning server → provideProvisionResponse()) and reports the server's answer.
 */
public class DrmInfoActivity extends Activity {

    private static final UUID WIDEVINE = UUID.fromString("edef8ba9-79d6-4ace-a3c8-27dcd51d21ed");
    private static final UUID PLAYREADY = UUID.fromString("9a04f079-9840-4286-ab92-e65be0885f95");
    private static final UUID CLEARKEY = UUID.fromString("e2719d58-a985-b3c9-781a-b030af78d30e");

    private TextView tv;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        tv = new TextView(this);
        tv.setText("DRM check running…");
        tv.setTextColor(Color.WHITE);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setTextSize(18);
        tv.setPadding(64, 48, 64, 48);
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(0xFF0B0D17);
        sv.addView(tv);
        setContentView(sv);

        // Provisioning does network I/O, so run everything off the main thread.
        new Thread(() -> {
            StringBuilder sb = new StringBuilder();
            sb.append("DRM check  (Back to close)\n\n");
            report(sb, "Widevine", WIDEVINE, true);
            report(sb, "PlayReady", PLAYREADY, false);
            report(sb, "ClearKey", CLEARKEY, false);
            String text = sb.toString();
            for (String line : text.split("\n")) Log.i("DrmInfo", line);
            runOnUiThread(() -> tv.setText(text));
        }, "drm-check").start();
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
                sb.append("  openSession: NOT PROVISIONED\n");
                if (widevine) {
                    provision(sb, drm);
                    retrySession(sb, drm);
                }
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

    /** Standard Widevine provisioning: POST to the URL from the request with signedRequest appended. */
    private static void provision(StringBuilder sb, MediaDrm drm) {
        sb.append("  provisioning: requesting certificate from Google…\n");
        HttpURLConnection c = null;
        try {
            MediaDrm.ProvisionRequest req = drm.getProvisionRequest();
            String url = req.getDefaultUrl() + "&signedRequest="
                    + new String(req.getData(), StandardCharsets.UTF_8);
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setConnectTimeout(15000);
            c.setReadTimeout(15000);
            c.setRequestProperty("Content-Type", "application/json");
            c.setRequestProperty("Content-Length", "0");
            OutputStream os = c.getOutputStream();
            os.close();
            int code = c.getResponseCode();
            byte[] body = readAll(code < 400 ? c.getInputStream() : c.getErrorStream());
            sb.append("  provisioning: HTTP ").append(code).append('\n');
            if (code != 200) {
                String msg = new String(body, StandardCharsets.UTF_8).replace('\n', ' ');
                sb.append("  provisioning server said: ")
                        .append(msg.length() > 400 ? msg.substring(0, 400) + "…" : msg).append('\n');
                return;
            }
            drm.provideProvisionResponse(body);
            sb.append("  provisioning: certificate accepted by the device\n");
        } catch (android.media.DeniedByServerException e) {
            sb.append("  provisioning: DENIED BY SERVER (device key revoked or invalid): ")
                    .append(e.getMessage()).append('\n');
        } catch (Exception e) {
            sb.append("  provisioning: FAILED ").append(e.getClass().getSimpleName())
                    .append(": ").append(e.getMessage()).append('\n');
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private static void retrySession(StringBuilder sb, MediaDrm drm) {
        try {
            byte[] session = drm.openSession();
            sb.append("  openSession after provisioning: OK");
            if (Build.VERSION.SDK_INT >= 28) {
                sb.append(" (session level ").append(levelName(drm.getSecurityLevel(session))).append(')');
            }
            sb.append('\n');
            drm.closeSession(session);
        } catch (Exception e) {
            sb.append("  openSession after provisioning: FAILED ").append(e.getClass().getSimpleName())
                    .append(": ").append(e.getMessage()).append('\n');
        }
    }

    private static byte[] readAll(InputStream in) throws java.io.IOException {
        if (in == null) return new byte[0];
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        in.close();
        return out.toByteArray();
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
