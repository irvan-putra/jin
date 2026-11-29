package com.vanipy.jin;

import android.app.Activity;
import android.app.AlertDialog;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

/**
 * Uniform self-update UI, the user-facing half of the tindak-style updater:
 * on app open, offer a newer GitHub release in a dialog ("Update available:
 * vX" - Download / Later), show honest download progress, then hand off to
 * the Android package installer, which shows the system's own install
 * confirmation. Nothing installs silently and nothing downloads in the
 * background. The offer appears at most once per process; the recorded
 * install outcome (success/failure from InstallStatusReceiver) is shown
 * once and cleared.
 */
public final class UpdatePrompt {
    private UpdatePrompt() {}

    private static boolean downloadRunning;
    private static boolean offeredThisProcess;

    /** Call from the main activity's onResume. */
    public static void check(Activity act) {
        String recorded = UpdatePrefs.status(act);
        if (recorded != null) {
            UpdatePrefs.clearStatus(act);
            if (!act.isFinishing() && !act.isDestroyed()) {
                new AlertDialog.Builder(act)
                        .setMessage(recorded)
                        .setPositiveButton("OK", null)
                        .show();
            }
        }
        if (downloadRunning || offeredThisProcess) return;
        UpdateCheck.run(act, (newer, assetUrl, releaseUrl, assetSha256) -> {
            if (newer == null || downloadRunning || offeredThisProcess
                    || act.isFinishing() || act.isDestroyed()) return;
            offeredThisProcess = true;
            new AlertDialog.Builder(act)
                    .setTitle("Update available: v" + newer)
                    .setMessage("Download and install jin v" + newer
                            + " now? Android asks you to confirm before anything is installed.")
                    .setPositiveButton("Download",
                            (d, w) -> startDownload(act, assetUrl, assetSha256))
                    .setNegativeButton("Later", null)
                    .show();
        });
    }

    private static void startDownload(Activity act, String assetUrl, String assetSha256) {
        if (!UpdateInstall.canInstall(act)) {
            new AlertDialog.Builder(act)
                    .setMessage("Allow installs from this app, then try the update again.")
                    .setPositiveButton("Open settings",
                            (d, w) -> UpdateInstall.openInstallPermissionSettings(act))
                    .setNegativeButton("Cancel", null)
                    .show();
            return;
        }
        downloadRunning = true;
        int pad = (int) (24 * act.getResources().getDisplayMetrics().density);
        ProgressBar bar = new ProgressBar(act, null, android.R.attr.progressBarStyleHorizontal);
        bar.setIndeterminate(true);
        TextView text = new TextView(act);
        text.setText("downloading update...");
        text.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad, pad, 0);
        box.addView(bar, new LinearLayout.LayoutParams(-1, -2));
        box.addView(text, new LinearLayout.LayoutParams(-1, -2));
        AlertDialog dlg = new AlertDialog.Builder(act)
                .setTitle("Updating jin")
                .setView(box)
                .setCancelable(false)
                .create();
        dlg.show();
        UpdateInstall.downloadAndInstall(act, assetUrl, assetSha256, new UpdateInstall.Callback() {
            @Override public void onStatus(String message) {
                downloadRunning = false;
                if (dlg.isShowing()) dlg.dismiss();
                if (!act.isFinishing() && !act.isDestroyed()) {
                    new AlertDialog.Builder(act)
                            .setMessage(message)
                            .setPositiveButton("OK", null)
                            .show();
                }
            }

            @Override public void onProgress(long done, long total) {
                if (total > 0) {
                    bar.setIndeterminate(false);
                    bar.setMax(100);
                    bar.setProgress((int) (done * 100 / total));
                    text.setText("downloading update: " + UpdateInstall.mb(done)
                            + " / " + UpdateInstall.mb(total));
                } else {
                    // honest unknown total: bytes only, never a fake percent
                    bar.setIndeterminate(true);
                    text.setText("downloading update: " + UpdateInstall.mb(done));
                }
            }
        });
    }
}
