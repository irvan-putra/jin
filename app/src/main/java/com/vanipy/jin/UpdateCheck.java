package com.vanipy.jin;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Checks the public jin repo's GitHub Releases for a strictly newer jin
 * build, the same way tindak's updater does. One unauthenticated api.github.com
 * request per app open; no background polling. Trust rules:
 *  - only the irvan-putra/jin repo is queried (never other repos' releases);
 *  - drafts never qualify. PRERELEASES DO qualify: every jin release is
 *    published as a prerelease, so the /releases/latest endpoint (which excludes
 *    prereleases) would never offer anything;
 *  - only a STRICTLY newer dotted-numeric version is offered (no downgrade/same-version);
 *  - the APK asset must be named exactly jin-v<version>.apk - anything else is ignored;
 *  - the download URL must stay on github.com under this repo's releases path.
 */
public class UpdateCheck {
    private static final String RELEASES =
            "https://api.github.com/repos/irvan-putra/jin/releases?per_page=10";
    private static final String RELEASES_DOWNLOAD_PREFIX =
            "https://github.com/irvan-putra/jin/releases/download/";
    private static final long TIMEOUT_MS = 15000;

    public interface Callback {
        /** assetSha256 is GitHub's reported digest for the asset (no "sha256:" prefix), null when absent. */
        void onResult(String newerVersion, String assetUrl, String releaseUrl, String assetSha256);
    }

    /** Strict dotted-numeric compare: returns true only when candidate > current. */
    static boolean isNewer(String candidate, String current) {
        String[] a = candidate.split("\\."), b = current.split("\\.");
        for (int i = 0; i < Math.max(a.length, b.length); i++) {
            int x = i < a.length ? parse(a[i]) : 0;
            int y = i < b.length ? parse(b[i]) : 0;
            if (x != y) return x > y;
        }
        return false;
    }

    private static int parse(String s) {
        try { return Integer.parseInt(s.replaceAll("[^0-9].*$", "")); }
        catch (Exception e) { return 0; }
    }

    public static void run(Context context, Callback cb) {
        Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            String newer = null, assetUrl = null, releaseUrl = null, assetSha = null;
            try {
                HttpURLConnection conn = (HttpURLConnection) new URL(RELEASES).openConnection();
                conn.setConnectTimeout((int) TIMEOUT_MS);
                conn.setReadTimeout((int) TIMEOUT_MS);
                conn.setInstanceFollowRedirects(false); // api.github.com must answer directly
                conn.setRequestProperty("Accept", "application/vnd.github+json");
                conn.setRequestProperty("User-Agent", "jin-update-check");
                if (conn.getResponseCode() == 200) {
                    StringBuilder sb = new StringBuilder();
                    try (BufferedReader r = new BufferedReader(new InputStreamReader(conn.getInputStream()))) {
                        String line; while ((line = r.readLine()) != null) sb.append(line);
                    }
                    JSONArray list = new JSONArray(sb.toString());
                    // Newest first: the first non-draft release is the candidate;
                    // if it is not strictly newer, no older one can be.
                    for (int i = 0; i < list.length() && newer == null; i++) {
                        JSONObject rel = list.getJSONObject(i);
                        if (rel.optBoolean("draft", false)) continue;
                        String tag = rel.optString("tag_name", "");
                        String latest = tag.startsWith("v") ? tag.substring(1) : tag;
                        String expectedAsset = "jin-v" + latest + ".apk";
                        if (!isNewer(latest, BuildConfig.VERSION_NAME)) break;
                        JSONArray assets = rel.optJSONArray("assets");
                        if (assets == null) break;
                        for (int j = 0; j < assets.length(); j++) {
                            JSONObject a = assets.getJSONObject(j);
                            String dl = a.optString("browser_download_url", "");
                            if (expectedAsset.equals(a.optString("name"))
                                    && dl.startsWith(RELEASES_DOWNLOAD_PREFIX)) {
                                newer = latest;
                                assetUrl = dl;
                                releaseUrl = rel.optString("html_url", "");
                                String digest = a.optString("digest", "");
                                assetSha = digest.startsWith("sha256:") ? digest.substring(7) : null;
                                break;
                            }
                        }
                        break; // only the newest non-draft release is ever considered
                    }
                } // 404 (no releases yet) and any other status: no update info, not an error
                conn.disconnect();
            } catch (Exception ignored) { /* offline or blocked: no update info, not an error */ }
            final String fN = newer, fA = assetUrl, fR = releaseUrl, fS = assetSha;
            main.post(() -> cb.onResult(fN, fA, fR, fS));
        }).start();
    }
}
