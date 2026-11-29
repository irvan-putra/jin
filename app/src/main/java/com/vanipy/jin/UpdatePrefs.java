package com.vanipy.jin;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Small dedicated store for the self-updater: the PackageInstaller session id
 * (so InstallStatusReceiver ignores forged statuses) and the last install
 * outcome (surfaced once by UpdatePrompt on the next app open). Kept apart
 * from the app's own preferences so the updater never touches app data.
 */
final class UpdatePrefs {
    private static final String NAME = "self_update";
    private UpdatePrefs() {}

    private static SharedPreferences get(Context c) {
        return c.getSharedPreferences(NAME, Context.MODE_PRIVATE);
    }

    static void saveInstallSession(Context c, int id) {
        get(c).edit().putInt("install_session", id).commit(); // synchronous: must be durable before session.commit returns
    }

    static int installSession(Context c) {
        return get(c).getInt("install_session", -1);
    }

    static void clearInstallSession(Context c) {
        get(c).edit().remove("install_session").apply();
    }

    static void saveStatus(Context c, String s) {
        get(c).edit().putString("status", s).apply();
    }

    static String status(Context c) {
        return get(c).getString("status", null);
    }

    static void clearStatus(Context c) {
        get(c).edit().remove("status").apply();
    }
}
