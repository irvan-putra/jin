package com.vanipy.jin;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.view.View;
import android.webkit.WebView;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import androidx.core.view.GravityCompat;
import androidx.core.view.ViewCompat;
import androidx.drawerlayout.widget.DrawerLayout;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileWriter;
import java.io.InputStream;
import org.json.JSONArray;
import org.json.JSONObject;
import com.vanipy.jin.transport.GrantsStore;

public class MainActivity extends Activity {
    // Bot states, computed from the runtime's own files (no parallel bookkeeping):
    //   SETUP   - no bot account yet
    //   READY   - account created, service stopped
    //   RUNNING - live bot service running
    private static final int SETUP = 0, READY = 1, RUNNING = 2;

    private DrawerLayout drawer;
    private TextView statusTitle, statusText, statusMeta, versionText;
    private Button primary, publishBtn, stopBtn;
    private final Handler handler = new Handler();

    /**
     * The clock the two waits are measured against: the invitation's ten seconds and a publish's
     * sixty. A field rather than a direct call so a test can stand where a wait runs out; the wall
     * clock moves too slowly to wait for.
     */
    java.util.function.LongSupplier clock = System::currentTimeMillis;

    /**
     * Opens the invitation's deep link and says whether the phone had an app for it. A field because
     * a test cannot make the platform refuse an intent, and the refusal is what the user is told.
     */
    /**
     * Where the default opener hands its intent. A field because a test cannot make the platform
     * refuse an intent, and a refusal is the case the opener turns into a "no app" answer.
     */
    java.util.function.Consumer<Intent> activityStarter = this::startActivity;

    /**
     * What the version line reads. A field because a package manager that cannot describe the app
     * cannot be made from a test, and the version line has to survive it.
     */
    java.util.function.Supplier<android.content.pm.PackageInfo> packageInfo =
            () -> {
                try {
                    return getPackageManager().getPackageInfo(getPackageName(), 0);
                } catch (android.content.pm.PackageManager.NameNotFoundException e) {
                    throw new IllegalStateException(e);
                }
            };

    /** Where the app's own files are written; a test makes this throw to reach the failures. */
    FileWriterFactory fileWriter = FileWriterFactory.REAL;

    /** Whether one of the app's own files moves; a test makes this refuse to reach the failure. */
    java.util.function.BiPredicate<File, File> renamer = File::renameTo;

    java.util.function.Predicate<String> deepLinkOpener =
            qr -> {
                try {
                    activityStarter.accept(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(qr)));
                    return true;
                } catch (Exception e) {
                    return false;
                }
            };

    private String lastFingerprint = null;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_main);
        drawer = findViewById(R.id.drawerLayout);
        statusTitle = findViewById(R.id.statusTitle);
        statusText = findViewById(R.id.statusText);
        statusMeta = findViewById(R.id.statusMeta);
        primary = findViewById(R.id.primaryButton);
        publishBtn = findViewById(R.id.publishButton);
        stopBtn = findViewById(R.id.stopButton);
        versionText = findViewById(R.id.versionText);

        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 1);
        }

        primary.setOnClickListener(v -> onPrimary());
        publishBtn.setOnClickListener(v -> startPublishFlow());
        stopBtn.setOnClickListener(v -> {
            // Clear the persisted mode first so START_STICKY / the boot
            // receiver treat this as a real stop, not a restart request.
            getSharedPreferences("bot", MODE_PRIVATE).edit().putString("last_mode", "").apply();
            stopService(new Intent(this, BotService.class));
        });
        findViewById(R.id.menuProbe).setOnClickListener(v -> {
            drawer.closeDrawer(GravityCompat.START);
            startMode("validate");
            Toast.makeText(this, "Offline probe running - see View logs for its output", Toast.LENGTH_LONG).show();
        });
        findViewById(R.id.menuLogs).setOnClickListener(v -> showLogs());
        findViewById(R.id.menuApps).setOnClickListener(v -> showConnectedApps());
        findViewById(R.id.menuPairBidik).setOnClickListener(v -> {
            drawer.closeDrawer(GravityCompat.START);
            showPairBidikDialog();
        });

        try {
            android.content.pm.PackageInfo pi = packageInfo.get();
            long vc = Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode;
            versionText.setText("jin " + pi.versionName + " (" + vc + ")");
        } catch (Exception ignored) {}

        // Menu without visible chrome, same as tindak: left-edge swipe (DrawerLayout)
        // plus long-press anywhere / a TalkBack action as the accessible fallback.
        installMenuAccess(findViewById(R.id.contentRoot));
        // The ScrollView consumes the whole touch stream below the header
        // and never calls View.onTouchEvent, so an OnLongClickListener on
        // it can never fire - detect the long-press from the touch stream
        // directly instead (the documented "long-press anywhere" entry).
        installScrollMenuAccess(findViewById(R.id.contentScroll));

        // Reattach to a publish that is still in flight across recreation:
        // the request or its crash-resume checkpoint must still exist, and
        // the persisted token/sha let the result poll correlate without
        // re-picking or re-queueing the file.
        android.content.SharedPreferences prefs = getSharedPreferences("bot", MODE_PRIVATE);
        String savedToken = prefs.getString("pending_publish_token", null);
        if (savedToken != null
                && (new File(getFilesDir(), "PUBLISH_REQ").exists()
                    || new File(getFilesDir(), "PUBLISH_PROG").exists())) {
            pendingPublishToken = savedToken;
            pendingPublishSha = prefs.getString("pending_publish_sha", null);
            Toast.makeText(this, "A publish is still running - reattached to its result", Toast.LENGTH_SHORT).show();
            pollPublishResult(clock.getAsLong(), savedToken);
        } else if (savedToken != null) {
            // Nothing in flight: drop the stale reference. A completed
            // run's DONE stays as the runtime's dedup input, untouched.
            prefs.edit().remove("pending_publish_sha").remove("pending_publish_token").apply();
        }

        Runnable tick = new Runnable() { public void run() {
            refresh();
            handler.postDelayed(this, 1500);
        }};
        handler.post(tick);
    }

    // ---- state + rendering ----------------------------------------------

    /**
     * Whether the bot's RUNNING marker is there. A field because the marker can go away between
     * the read that chose the invitation and the invitation's own check, and a test cannot delete
     * the file inside that gap.
     */
    java.util.function.BooleanSupplier botRunning =
            () -> new File(getFilesDir(), "RUNNING").exists();

    private int botState() {
        if (botRunning.getAsBoolean()) return RUNNING;
        return botAddr().isEmpty() ? SETUP : READY;
    }

    private String botAddr() {
        File stf = new File(getFilesDir(), "bot_state.json");
        if (!stf.exists()) return "";
        try {
            String a = new JSONObject(read(stf)).optString("bot_addr", "");
            return a.equals("null") ? "" : a;
        } catch (Exception e) { return ""; }
    }

    private int servedChatCount() {
        File stf = new File(getFilesDir(), "bot_state.json");
        if (!stf.exists()) return 0;
        try {
            JSONObject chats = new JSONObject(read(stf)).optJSONObject("chats");
            return chats == null ? 0 : chats.length();
        } catch (Exception e) { return 0; }
    }

    private void onPrimary() {
        switch (botState()) {
            case SETUP:
                startMode("provision");
                Toast.makeText(this, "Creating the bot account...", Toast.LENGTH_SHORT).show();
                break;
            case READY:
                startLiveWithBatteryPrompt();
                break;
            default:
                showInvite();
        }
    }

    private void render() {
        switch (botState()) {
            case SETUP:
                statusTitle.setText("Set up your bot");
                statusText.setText("jin runs a DeltaChat bot on this phone. The bot gets its own account on a public chatmail relay; your personal DeltaChat account is never used.\n\nSetup: 1) create the bot account, 2) start the bot, 3) show its invitation and scan it from DeltaChat, then send the bot a message.");
                statusMeta.setText("Each chat the bot joins gets its own separate list: a group shares one, a direct chat stays personal.");
                primary.setText("Create bot account");
                primary.setVisibility(View.VISIBLE);
                publishBtn.setVisibility(View.GONE);
                stopBtn.setVisibility(View.GONE);
                break;
            case READY:
                statusTitle.setText("Bot account ready");
                statusText.setText("Bot address: " + botAddr());
                statusMeta.setText("Start the bot so it can answer messages and deliver your apps. It keeps working while this app is closed (permanent notification).");
                primary.setText("Start bot");
                primary.setVisibility(View.VISIBLE);
                publishBtn.setVisibility(View.GONE);
                stopBtn.setVisibility(View.GONE);
                break;
            default:
                int n = servedChatCount();
                statusTitle.setText("Bot is running");
                statusText.setText("Bot address: " + botAddr());
                statusMeta.setText(n == 0
                        ? "No chats yet - show the invitation and scan it from DeltaChat, then send the bot any message."
                        : "Serving " + n + (n == 1 ? " chat." : " chats."));
                primary.setText("Show invitation QR");
                primary.setVisibility(View.VISIBLE);
                publishBtn.setVisibility(View.VISIBLE);
                stopBtn.setVisibility(View.VISIBLE);
        }
    }

    private void refresh() {
        // ui-smoke seam, same family as the RUNNING flag: deterministic
        // drawer trigger because synthesized edge swipes and long-presses
        // do not reliably reach the DrawerLayout on the ARM-translating
        // emulator. Visibility is still proven by the screenshot; the
        // harness removes the file after the Back check.
        File probe = new File(getFilesDir(), "MENU_PROBE");
        if (probe.exists() && !drawer.isDrawerOpen(GravityCompat.START)) {
            drawer.openDrawer(GravityCompat.START);
        }
        File f = new File(getFilesDir(), "bot_state.json");
        String fp = (f.exists() ? read(f) : "") + "|" + botState();
        if (fp.equals(lastFingerprint)) return;
        lastFingerprint = fp;
        render();
    }

    private void startLiveWithBatteryPrompt() {
        // Battery cost disclosure + exemption prompt before first live start. minSdk is 26, so the
        // PowerManager call and the exemption API are always there.
        android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
        if (!pm.isIgnoringBatteryOptimizations(getPackageName())) {
            new android.app.AlertDialog.Builder(this)
                .setTitle("Background battery use")
                .setMessage("The bot keeps a permanent notification and a low-power connection to the chatmail relay so it can deliver updates at any time. This uses some battery. Android will next ask to exclude this app from battery optimization; stopping the bot releases everything.")
                .setPositiveButton("Continue", (d, w) -> {
                    try {
                        activityStarter.accept(new Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                android.net.Uri.parse("package:" + getPackageName())));
                    } catch (Exception ignored) {}
                    startMode("live");
                })
                .setNegativeButton("Cancel", null)
                .show();
            return;
        }
        startMode("live");
    }

    private void showInvite() {
        if (!botRunning.getAsBoolean()) {
            Toast.makeText(this, "Start the bot first", Toast.LENGTH_LONG).show();
            return;
        }
        new File(getFilesDir(), "INVITE_DONE").delete();
        try { fileWriter.open(new File(getFilesDir(), "INVITE_REQ"), false).close(); }
        catch (Exception e) { return; }
        Toast.makeText(this, "Preparing the invitation...", Toast.LENGTH_SHORT).show();
        final long tap = clock.getAsLong();
        final Runnable[] poll = new Runnable[1];
        poll[0] = new Runnable() { public void run() {
            File done = new File(getFilesDir(), "INVITE_DONE");
            File svg = new File(getFilesDir(), "invite.svg");
            if (done.exists() && svg.exists() && svg.lastModified() >= tap) {
                WebView w = new WebView(MainActivity.this);
                w.getSettings().setAllowFileAccess(true);
                w.loadUrl("file://" + svg.getAbsolutePath());
                new android.app.AlertDialog.Builder(MainActivity.this)
                    .setTitle("Bot invitation - scan it from your DeltaChat")
                    .setView(w)
                    // Same-device pairing: the QR content IS the deep link
                    // (openpgp4fpr scheme, handled by Delta Chat's exported
                    // RoutingActivity VIEW filter -> checkQr -> SecureJoin).
                    .setPositiveButton("Open in DeltaChat", (d, which) -> {
                        String qr = read(new File(getFilesDir(), "invite.txt")).trim();
                        if (!deepLinkOpener.test(qr)) {
                            Toast.makeText(MainActivity.this, "Delta Chat app not found - scan the QR instead", Toast.LENGTH_LONG).show();
                        }
                    })
                    .setNegativeButton("Close", null)
                    .show();
            } else if (clock.getAsLong() - tap < 10000) {
                handler.postDelayed(poll[0], 500);
            } else {
                Toast.makeText(MainActivity.this, "QR not ready - is the bot service running?", Toast.LENGTH_LONG).show();
            }
        }};
        handler.postDelayed(poll[0], 500);
    }

    private void showLogs() {
        TextView tv = new TextView(this);
        tv.setText(readLog());
        tv.setTextIsSelectable(true);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setTextSize(11f);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        tv.setPadding(pad, pad, pad, pad);
        ScrollView sv = new ScrollView(this);
        sv.addView(tv);
        new android.app.AlertDialog.Builder(this)
            .setTitle("Logs")
            .setView(sv)
            .setPositiveButton("Close", null)
            .show();
    }

    /**
     * The hold's open, as a value a test can run. The platform's post at the long-press timeout does
     * not fire under Robolectric, so the open is a field rather than a lambda buried in the touch
     * listener: the test runs the same Runnable the listener would have posted.
     */
    final Runnable openDrawerFromHold = () -> drawer.openDrawer(GravityCompat.START);

    private void installScrollMenuAccess(final View v) {
        final Handler h = new Handler();
        final int slop = android.view.ViewConfiguration.get(v.getContext()).getScaledTouchSlop();
        final long timeout = android.view.ViewConfiguration.getLongPressTimeout();
        final float[] down = new float[2];
        final Runnable[] check = new Runnable[1];
        v.setOnTouchListener((view, ev) -> {
            switch (ev.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    down[0] = ev.getX();
                    down[1] = ev.getY();
                    check[0] = openDrawerFromHold;
                    h.postDelayed(check[0], timeout);
                    break;
                case android.view.MotionEvent.ACTION_MOVE:
                    if (check[0] != null
                            && (Math.abs(ev.getX() - down[0]) > slop
                                    || Math.abs(ev.getY() - down[1]) > slop)) {
                        h.removeCallbacks(check[0]);
                        check[0] = null;
                    }
                    break;
                case android.view.MotionEvent.ACTION_UP:
                case android.view.MotionEvent.ACTION_CANCEL:
                    if (check[0] != null) {
                        h.removeCallbacks(check[0]);
                        check[0] = null;
                    }
                    break;
                default:
                    break;
            }
            return false; // observe only: scrolling and children keep working
        });
    }

    /** The id the menu's accessible action was registered under; nothing else can call it. */
    int menuAccessActionId = -1;

    private void installMenuAccess(View v) {
        v.setOnLongClickListener(view -> {
            drawer.openDrawer(GravityCompat.START);
            return true;
        });
        menuAccessActionId = ViewCompat.addAccessibilityAction(v, "Open menu", (view, args) -> {
            drawer.openDrawer(GravityCompat.START);
            return true;
        });
    }

    @Override public void onBackPressed() {
        // an open menu consumes Back first; only a shut menu leaves the activity
        if (drawer.isDrawerOpen(GravityCompat.START)) {
            drawer.closeDrawer(GravityCompat.START);
            return;
        }
        super.onBackPressed();
    }

    // Owner-only pairing for the capture route: the address never arrives
    // via chat (a served-chat user must not redirect captures). The python
    // side validates the shape before it lands in state.
    private void showPairBidikDialog() {
        final android.widget.EditText input = new android.widget.EditText(this);
        input.setHint("bidik-address@relay.example");
        input.setInputType(android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        android.widget.FrameLayout box = new android.widget.FrameLayout(this);
        box.setPadding(pad, pad / 2, pad, 0);
        box.addView(input);
        new android.app.AlertDialog.Builder(this)
            .setTitle("Pair Bidik capture device")
            .setMessage("DeltaChat address of the Bidik device that will answer capture requests from this bot's chats.")
            .setView(box)
            .setPositiveButton("Pair", (d, w) -> {
                String addr = input.getText().toString().trim();
                if (addr.isEmpty()) return;
                try {
                    java.io.FileWriter fw = new java.io.FileWriter(new java.io.File(getFilesDir(), "PAIR_BIDIK_REQ"));
                    fw.write(addr);
                    fw.close();
                    startMode("pairbidik");
                    Toast.makeText(this, "Pairing address sent - see View logs", Toast.LENGTH_LONG).show();
                } catch (java.io.IOException e) {
                    Toast.makeText(this, "Could not write pairing request", Toast.LENGTH_LONG).show();
                }
            })
            .setNegativeButton("Cancel", null)
            .show();
    }

    private void startMode(String mode) {
        Intent i = new Intent(this, BotService.class);
        i.putExtra("mode", mode);
        startForegroundService(i);
    }

    // ---- publish flow (app-side only: the runtime refuses chat-originated publishing) ----
    private static final int REQ_PICK_XDC = 43;
    private String pendingPublishSha = null;
    private String pendingPublishToken = null;

    private void startPublishFlow() {
        File stf = new File(getFilesDir(), "bot_state.json");
        String js = stf.exists() ? read(stf) : "";
        boolean prov = false;
        try { prov = new JSONObject(js).optBoolean("provisioned", false); } catch (Exception ignored) {}
        if (!prov) {
            Toast.makeText(this, "Create the bot account first", Toast.LENGTH_LONG).show();
            return;
        }
        if (!new File(getFilesDir(), "RUNNING").exists()) {
            Toast.makeText(this, "Start the bot first", Toast.LENGTH_LONG).show();
            return;
        }
        new android.app.AlertDialog.Builder(this)
            .setTitle("Publish new mini app version")
            .setMessage("Pick the new .xdc file. The bot sends it to EVERY chat it serves (each group and each direct chat with the bot).")
            .setPositiveButton("Pick .xdc", (d, w) -> {
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                i.addCategory(android.content.Intent.CATEGORY_OPENABLE);
                i.setType("*/*");
                startActivityForResult(i, REQ_PICK_XDC);
            })
            .setNegativeButton("Cancel", null)
            .show();
    }

    private void pollPublishResult(final long tap, final String token) {
        final Runnable[] poll = new Runnable[1];
        poll[0] = new Runnable() { public void run() {
            File done = new File(getFilesDir(), "PUBLISH_DONE");
            if (done.exists()) {
                try {
                    JSONObject r = new JSONObject(read(done));
                    // Correlate the result with THIS request: the request
                    // token is echoed back by the runtime, so a DONE from an
                    // earlier publish never shows as this one's result.
                    String doneReq = r.optString("request", "");
                    if (!token.equals(doneReq)) {
                        if (clock.getAsLong() - tap < 60000) handler.postDelayed(poll[0], 1000);
                        return;
                    }
                    String doneSha = r.optString("sha256", "");
                    if (pendingPublishSha != null && !doneSha.isEmpty()
                            && !pendingPublishSha.equals(doneSha)) {
                        if (clock.getAsLong() - tap < 60000) handler.postDelayed(poll[0], 1000);
                        return;
                    }
                    JSONObject pub = r.optJSONObject("published");
                    JSONObject skip = r.optJSONObject("skipped");
                    JSONObject errs = r.optJSONObject("errors");
                    JSONObject part = r.optJSONObject("partial");
                    int nPub = pub == null ? 0 : pub.length();
                    int nSkip = skip == null ? 0 : skip.length();
                    int nAdopt = 0, nHist = 0;
                    if (pub != null) {
                        java.util.Iterator<String> ait = pub.keys();
                        while (ait.hasNext()) {
                            JSONObject ao = pub.optJSONObject(ait.next());
                            if (ao != null && ao.optBoolean("adopted", false)) nAdopt++;
                            if (ao != null && ao.optBoolean("ingest_pending", false)) nHist++;
                        }
                    }
                    int nPart = part == null ? 0 : part.length();
                    StringBuilder msg = new StringBuilder();
                    if (nPart > 0) {
                        // Delivered vs fully-ready counts stay DISTINCT: a
                        // partial run DID deliver the bubble.
                        msg.append("Delivered to ").append(nPub + nPart)
                           .append(" chat(s); fully ready in ").append(nPub).append(".");
                    } else {
                        msg.append("Published to ").append(nPub).append(" chat(s).");
                    }
                    if (nSkip > 0) msg.append(" Already had this exact file: ").append(nSkip).append(".");
                    if (nAdopt > 0) msg.append(" Recovered the already-delivered app bubble without sending a duplicate: ").append(nAdopt).append(".");
                    if (nHist > 0) msg.append(" Earlier history recovery is pending in ").append(nHist).append(" chats.");
                    if (part != null && part.length() > 0) {
                        // Third state: the app WAS delivered (bubble sent +
                        // registered) but the history replay failed. Retrying
                        // the SAME file completes the replay into the existing
                        // instance - no duplicate bubble.
                        msg.append("\n\nDelivered but history replay failed in ")
                           .append(part.length())
                           .append(" chat(s); retry the SAME file to finish:");
                        java.util.Iterator<String> pit = part.keys();
                        while (pit.hasNext()) {
                            String pk = pit.next();
                            JSONObject po = part.optJSONObject(pk);
                            msg.append("\nchat ").append(pk).append(": ")
                               .append(po == null ? "" : po.optString("error"));
                        }
                    }
                    if (errs != null && errs.length() > 0) {
                        msg.append("\n\nErrors:");
                        java.util.Iterator<String> it = errs.keys();
                        while (it.hasNext()) {
                            String k = it.next();
                            msg.append("\nchat ").append(k).append(": ").append(errs.optString(k));
                        }
                    }
                    getSharedPreferences("bot", MODE_PRIVATE).edit()
                        .remove("pending_publish_sha")
                        .remove("pending_publish_token")
                        .apply();
                    new android.app.AlertDialog.Builder(MainActivity.this)
                        .setTitle("Publish result")
                        .setMessage(msg.toString())
                        .setPositiveButton("OK", null)
                        .show();
                } catch (Exception e) {
                    Toast.makeText(MainActivity.this, "Publish result unreadable: " + e, Toast.LENGTH_LONG).show();
                }
                return;
            }
            if (clock.getAsLong() - tap < 60000) {
                handler.postDelayed(poll[0], 1000);
            } else {
                Toast.makeText(MainActivity.this, "Publish timed out - is the bot service running?", Toast.LENGTH_LONG).show();
            }
        }};
        handler.postDelayed(poll[0], 1000);
    }

    // Package-private for the local IPC contract tests. No network/core calls.
    void queuePublish(InputStream input) throws Exception {
        File req = new File(getFilesDir(), "PUBLISH_REQ");
        File prog = new File(getFilesDir(), "PUBLISH_PROG");
        if (req.exists() || prog.exists()) {
            input.close();
            throw new java.io.IOException("A publish is still pending; wait for it or restart the bot to resume");
        }
        File stage = new File(getFilesDir(), "publish-" + java.util.UUID.randomUUID() + ".tmp");
        java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
        try (InputStream in = input; FileOutputStream out = new FileOutputStream(stage)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) != -1) { md.update(buf, 0, n); out.write(buf, 0, n); }
            out.getFD().sync();
        } catch (Exception e) { stage.delete(); throw e; }
        StringBuilder hex = new StringBuilder();
        for (byte bb : md.digest()) hex.append(String.format("%02x", bb));
        pendingPublishSha = hex.toString();
        pendingPublishToken = java.util.UUID.randomUUID().toString();
        File immutable = new File(getFilesDir(), "publish-" + pendingPublishSha + ".xdc");
        if (immutable.exists()) { stage.delete(); }
        else if (!renamer.test(stage, immutable)) throw new java.io.IOException("Could not retain publish file");
        // Never overwrite an older current_app's bytes, nor delete DONE's dedup input.
        File tmp = new File(getFilesDir(), "PUBLISH_REQ.tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write((immutable.getName() + "\n" + pendingPublishToken).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            out.getFD().sync();
        }
        if (!renamer.test(tmp, req)) throw new java.io.IOException("Could not queue publish request");
        // Persist the pending reference privately: if the activity is
        // recreated while the bot is still working, the new instance
        // reattaches to THIS operation instead of losing correlation.
        getSharedPreferences("bot", MODE_PRIVATE).edit()
            .putString("pending_publish_sha", pendingPublishSha)
            .putString("pending_publish_token", pendingPublishToken)
            .apply();
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_XDC) {
            if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
            try {
                queuePublish(getContentResolver().openInputStream(data.getData()));
                final long tap = clock.getAsLong();
                Toast.makeText(this, "Publishing to all served chats...", Toast.LENGTH_SHORT).show();
                pollPublishResult(tap, pendingPublishToken);
            } catch (Exception e) {
                Toast.makeText(this, "Could not read the picked file: " + e, Toast.LENGTH_LONG).show();
            }
            return;
        }
    }

    /**
     * The text of a small file, read in fixed chunks.
     *
     * <p>Not a buffer sized to the file: a buffer of exactly {@code length()} ends on the "buffer
     * full" side of the loop and never on the end-of-stream side, so the ordinary way a read
     * finishes would be a line no test can reach. The same reason the ledger's reader is shaped
     * this way.
     */
    private static String read(File f) {
        try (FileInputStream in = new FileInputStream(f)) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toString("UTF-8");
        } catch (Exception e) { return ""; }
    }

    private String readLog() {
        StringBuilder sb = new StringBuilder();
        for (String name : new String[]{"bot.log", "validation.log"}) {
            try {
                File f = new File(getFilesDir(), name);
                if (f.exists()) {
                    // Read here rather than through read(): read() answers "" for anything it
                    // cannot read, which would turn a log that is not a file into "empty" instead
                    // of the honest "nothing to show".
                    String s;
                    try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
                        byte[] buf = new byte[(int) f.length()];
                        int n = in.read(buf);
                        s = n > 0 ? new String(buf, 0, n) : "";
                    }
                    int cut = Math.max(0, s.length() - 4000);
                    sb.append("== ").append(name).append(" ==\n").append(s.substring(cut)).append("\n\n");
                }
            } catch (Exception ignored) {}
        }
        return sb.length() == 0 ? "(nothing yet)" : sb.toString();
    }

    // Connected apps: default-off grants for other apps that called the
    // transport provider (contract v1). Lists only apps that announced
    // themselves via capabilities(); per-chat toggles once an app is granted.
    private void showConnectedApps() {
        GrantsStore store = new GrantsStore(this);
        java.util.List<GrantsStore.SeenApp> apps = store.seenApps();
        if (apps.isEmpty()) {
            new android.app.AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("Connected apps")
                .setMessage("No apps have connected yet. Apps that ask to work with this bot appear here, and stay blocked until you allow them.")
                .setPositiveButton("OK", null)
                .show();
            return;
        }
        String[] labels = new String[apps.size()];
        boolean[] checked = new boolean[apps.size()];
        for (int i = 0; i < apps.size(); i++) {
            GrantsStore.SeenApp a = apps.get(i);
            labels[i] = a.pkg + "\ncert " + a.cert.substring(0, 12) + "\u2026";
            checked[i] = a.enabled;
        }
        new android.app.AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("Connected apps (blocked unless allowed)")
            .setMultiChoiceItems(labels, checked, (d, which, isChecked) -> {
                GrantsStore.SeenApp a = apps.get(which);
                String prefix = store.prefixFor(a.pkg);
                if (isChecked && prefix.isEmpty()) prefix = "/" + a.pkg.split("\\.")[a.pkg.split("\\.").length - 1];
                store.setEnabled(a.pkg, a.cert, isChecked, prefix);
                if (isChecked) showChatGrants(store, a.pkg);
            })
            .setPositiveButton("Done", null)
            .show();
    }

    /**
     * What the read dialog calls an app's commands: the prefix they carry, or "its" when the app
     * has none. A value of its own rather than a choice buried in a title, so both answers can be
     * asked for directly.
     */
    static String readScopeWords(String prefix) {
        return prefix.isEmpty() ? "its" : prefix;
    }

    private void showChatGrants(GrantsStore store, String pkg) {
        // The python runtime writes SYNC_CHATS (JSON array of {handle,name})
        // whenever the bot runs; without it we can only note the grant is on.
        java.util.List<String[]> chats = new java.util.ArrayList<>();
        try {
            File f = new File(getFilesDir(), "SYNC_CHATS");
            if (f.exists()) {
                JSONArray arr = new JSONArray(read(f));
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.getJSONObject(i);
                    chats.add(new String[]{o.getString("handle"), o.optString("name", o.getString("handle"))});
                }
            }
        } catch (Exception ignored) {}
        if (chats.isEmpty()) {
            Toast.makeText(this, pkg + " allowed. Per-chat choices appear here while the bot is running.", Toast.LENGTH_LONG).show();
            return;
        }
        String[] labels = new String[chats.size()];
        for (int i = 0; i < chats.size(); i++) labels[i] = chats.get(i)[1];
        boolean[] send = new boolean[chats.size()];
        boolean[] recv = new boolean[chats.size()];
        for (int i = 0; i < chats.size(); i++) {
            send[i] = store.isChatSendGranted(pkg, chats.get(i)[0]);
            recv[i] = store.isChatRecvGranted(pkg, chats.get(i)[0]);
        }
        String pfx = store.prefixFor(pkg);
        new android.app.AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(pkg + " may SEND messages into:")
            .setMultiChoiceItems(labels, send,
                (d, which, isChecked) -> store.setChatScope(pkg, chats.get(which)[0], "send", isChecked))
            .setPositiveButton("Next", (d, w) ->
                new android.app.AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                    .setTitle(pkg + " may READ " + readScopeWords(pfx) + " commands from:")
                    .setMultiChoiceItems(labels, recv,
                        (d2, which, isChecked) -> store.setChatScope(pkg, chats.get(which)[0], "recv", isChecked))
                    .setPositiveButton("Done", null)
                    .show())
            .setNegativeButton("Cancel", null)
            .show();
    }
}
