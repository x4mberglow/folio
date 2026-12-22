package app.folio.viewer;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.app.PictureInPictureParams;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.util.Rational;
import android.webkit.JavascriptInterface;
import android.graphics.Color;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Environment;
import android.view.Gravity;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.DownloadListener;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;


public class MainActivity extends Activity {
    private static final String HOME_URL = "https://fantia.jp/";
    private static final int FILE_CHOOSER_REQUEST = 1001;
    private static final String PREFS = "folio_prefs";
    private static final String KEY_DARK = "dark_mode";
    private static final String KEY_LOCK = "lock_enabled";
    private static final String KEY_BLUR = "recents_blur";
    private static final String KEY_LOCK_TYPE = "lock_type";
    private static final String UPDATE_API =
            "https://api.github.com/repos/x4mberglow/folio/releases/latest";

    private WebView webView;
    private ProgressBar progressBar;
    private LinearLayout toolbar;
    private TextView titleView;
    private FrameLayout contentFrame;
    private LinearLayout lockScreen;
    private android.widget.ImageView blurOverlay;
    private android.graphics.Bitmap cachedBlur;
    private FrameLayout rootFrame;
    private LinearLayout rootLayout;
    private ValueCallback<Uri[]> filePathCallback;
    private View customView;
    private WebChromeClient.CustomViewCallback customViewCallback;
    private int originalOrientation;
    private int originalSystemUiVisibility;
    private SharedPreferences prefs;
    private boolean unlocked = false;
    private boolean authInProgress = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);

        LinearLayout root = new LinearLayout(this);
        rootLayout = root;
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(isDarkMode() ? Color.BLACK : Color.parseColor("#F7F9FC"));

        toolbar = new LinearLayout(this);
        toolbar.setOrientation(LinearLayout.HORIZONTAL);
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        toolbar.setPadding(dp(16), dp(8), dp(8), dp(8));
        toolbar.setBackgroundColor(Color.WHITE);

        titleView = new TextView(this);
        titleView.setText("Folio");
        titleView.setTextSize(17);
        titleView.setTextColor(Color.parseColor("#2E2629"));
        titleView.setTypeface(null, android.graphics.Typeface.BOLD);
        toolbar.addView(titleView, new LinearLayout.LayoutParams(0, dp(44), 1f));

        Button homeButton = makeButton("ホーム");
        homeButton.setOnClickListener(v -> webView.loadUrl(HOME_URL));
        toolbar.addView(homeButton);

        Button reloadButton = makeButton("更新");
        reloadButton.setOnClickListener(v -> webView.reload());
        toolbar.addView(reloadButton);

        Button menuButton = makeButton("⋮");
        menuButton.setTextSize(20);
        menuButton.setOnClickListener(this::showMenu);
        toolbar.addView(menuButton);

        root.addView(toolbar, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        root.addView(progressBar, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(3)));

        contentFrame = new FrameLayout(this);
        webView = new WebView(this);
        contentFrame.addView(webView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        lockScreen = buildLockScreen();
        contentFrame.addView(lockScreen, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        root.addView(contentFrame, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        rootFrame = new FrameLayout(this);
        rootFrame.addView(root, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        blurOverlay = new android.widget.ImageView(this);
        blurOverlay.setScaleType(android.widget.ImageView.ScaleType.FIT_XY);
        blurOverlay.setVisibility(View.GONE);
        rootFrame.addView(blurOverlay, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        setContentView(rootFrame);

        setupWebView();
        setupLongPressMenu();
        applyToolbarTheme();

        if (savedInstanceState != null) {
            webView.restoreState(savedInstanceState);
        } else {
            webView.loadUrl(HOME_URL);
        }

        if (isLockEnabled()) {
            showLock();
        } else {
            unlocked = true;
            lockScreen.setVisibility(View.GONE);
        }
    }

    private LinearLayout buildLockScreen() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setGravity(Gravity.CENTER);
        layout.setPadding(dp(32), dp(32), dp(32), dp(32));
        layout.setOnClickListener(v -> {
            authenticate();
        });

        TextView label = new TextView(this);
        label.setText("Folio");
        label.setTextSize(28);
        label.setTypeface(null, android.graphics.Typeface.BOLD);
        label.setGravity(Gravity.CENTER);
        label.setTag("lockTitle");
        layout.addView(label);

        TextView sub = new TextView(this);
        sub.setText("ロックされています");
        sub.setTextSize(14);
        sub.setGravity(Gravity.CENTER);
        sub.setPadding(0, dp(8), 0, dp(24));
        sub.setTag("lockSub");
        layout.addView(sub);
        return layout;
    }

    private void applyLockTheme() {
        if (lockScreen == null) return;
        boolean dark = isDarkMode();
        lockScreen.setBackgroundColor(dark ? Color.BLACK : Color.WHITE);
        for (int i = 0; i < lockScreen.getChildCount(); i++) {
            View child = lockScreen.getChildAt(i);
            if (child instanceof TextView) {
                if ("lockTitle".equals(child.getTag())) {
                    ((TextView) child).setTextColor(dark ? Color.WHITE : Color.parseColor("#2E2629"));
                } else {
                    ((TextView) child).setTextColor(dark ? Color.parseColor("#B8AEB3") : Color.parseColor("#8A7F85"));
                }
            }
        }
    }

    private Button makeButton(String text) {
        Button button = new Button(this);
        button.setText(text);
        button.setTextSize(13);
        button.setTextColor(Color.parseColor("#E75480"));
        button.setBackgroundColor(Color.TRANSPARENT);
        button.setPadding(dp(10), 0, dp(10), 0);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        return button;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    // ---------- Lock ----------

    private String lockType() {
        String type = prefs.getString(KEY_LOCK_TYPE, null);
        if (type == null) {
            type = prefs.getBoolean(KEY_LOCK, false) ? "biometric" : "none";
        }
        return type;
    }

    private boolean isLockEnabled() {
        return "biometric".equals(lockType()) || "passcode".equals(lockType());
    }

    private String lockTypeLabel() {
        switch (lockType()) {
            case "passcode": return "PIN";
            case "biometric": return "生体認証";
            default: return "オフ";
        }
    }

    private void showLock() {
        exitCustomView();
        unlocked = false;
        applyLockTheme();
        lockScreen.setVisibility(View.VISIBLE);
        webView.setVisibility(View.INVISIBLE);
        toolbar.setVisibility(View.GONE);
        progressBar.setVisibility(View.GONE);
        authenticate();
    }

    private void unlock() {
        if (blurOverlay != null) { blurOverlay.removeCallbacks(blurRunnable); blurOverlay.setVisibility(View.GONE); }
        unlocked = true;
        authInProgress = false;
        lockScreen.setVisibility(View.GONE);
        webView.setVisibility(View.VISIBLE);
        toolbar.setVisibility(View.VISIBLE);
        progressBar.setVisibility(View.VISIBLE);
    }

    private void authenticate() {
        if (authInProgress || unlocked || !isLockEnabled()) return;
        if ("passcode".equals(lockType())) { promptPin(false); return; }
        if (Build.VERSION.SDK_INT < 28) {
            unlock();
            return;
        }
        BiometricManager manager = (BiometricManager) getSystemService(BIOMETRIC_SERVICE);
        int can = manager != null ? manager.canAuthenticate() : BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE;
        if (can != BiometricManager.BIOMETRIC_SUCCESS) {
            Toast.makeText(this, "生体認証が使えないためロックを解除しました", Toast.LENGTH_SHORT).show();
            unlock();
            return;
        }
        authInProgress = true;
        BiometricPrompt.Builder builder = new BiometricPrompt.Builder(this)
                .setTitle("Folioのロック解除")
                .setSubtitle("生体認証で確認してください");
        if (Build.VERSION.SDK_INT >= 30) {
            builder.setAllowedAuthenticators(
                    BiometricManager.Authenticators.BIOMETRIC_WEAK);
        }
        builder.setNegativeButton("キャンセル", getMainExecutor(), (dialog, which) -> {
            authInProgress = false;
        });
        BiometricPrompt prompt = builder.build();
        prompt.authenticate(new CancellationSignal(), getMainExecutor(),
                new BiometricPrompt.AuthenticationCallback() {
                    @Override
                    public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result) {
                        unlock();
                    }

                    @Override
                    public void onAuthenticationError(int errorCode, CharSequence errString) {
                        authInProgress = false;
                    }
                });
    }



    private static final String KEY_PIN = "pin_hash";

    private String hashPin(String pin) {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(("folio:" + pin).getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) { return pin; }
    }

private void promptPin(boolean setting) {
        boolean dark = isDarkMode();
        android.widget.FrameLayout overlay = new android.widget.FrameLayout(this);
        int blurRes = getResources().getIdentifier(dark ? "blur_dark" : "blur_light", "drawable", getPackageName());
        if (blurRes != 0) {
            android.widget.ImageView bgImg = new android.widget.ImageView(this);
            bgImg.setImageResource(blurRes);
            bgImg.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
            overlay.addView(bgImg, new android.widget.FrameLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT));
        } else {
            overlay.setBackgroundColor(dark ? Color.BLACK : Color.WHITE);
        }
        android.widget.LinearLayout col = new android.widget.LinearLayout(this);
        col.setOrientation(android.widget.LinearLayout.VERTICAL);
        col.setGravity(android.view.Gravity.CENTER);
        android.widget.TextView title = new android.widget.TextView(this);
        title.setText(setting ? "PINを設定" : "PINを入力");
        title.setTextSize(20);
        title.setTextColor(dark ? Color.WHITE : Color.parseColor("#2E2629"));
        title.setGravity(android.view.Gravity.CENTER);
        col.addView(title);
        android.widget.TextView dots = new android.widget.TextView(this);
        dots.setText("○ ○ ○ ○");
        dots.setTextSize(28);
        dots.setTextColor(dark ? Color.WHITE : Color.parseColor("#2E2629"));
        dots.setGravity(android.view.Gravity.CENTER);
        dots.setPadding(0, dp(24), 0, dp(32));
        col.addView(dots);
        StringBuilder entered = new StringBuilder();
        Runnable update = () -> {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 4; i++) {
                if (i > 0) sb.append(' ');
                sb.append(i < entered.length() ? '●' : '○');
            }
            dots.setText(sb.toString());
        };
        String[][] rows = {{"1","2","3"},{"4","5","6"},{"7","8","9"},{"","0","⌫"}};
        for (String[] row : rows) {
            android.widget.LinearLayout r = new android.widget.LinearLayout(this);
            r.setGravity(android.view.Gravity.CENTER);
            for (String label : row) {
                android.widget.Button b = new android.widget.Button(this);
                b.setText(label);
                b.setTextSize(24);
                b.setTextColor(dark ? Color.WHITE : Color.parseColor("#2E2629"));
                android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
                bg.setShape(android.graphics.drawable.GradientDrawable.OVAL);
                bg.setColor(dark ? Color.argb(40,255,255,255) : Color.argb(25,46,38,41));
                b.setBackground(bg);
                android.widget.LinearLayout.LayoutParams lp = new android.widget.LinearLayout.LayoutParams(dp(72), dp(72));
                lp.setMargins(dp(12), dp(8), dp(12), dp(8));
                b.setLayoutParams(lp);
                if (label.isEmpty()) b.setVisibility(View.INVISIBLE);
                b.setOnClickListener(v -> {
                    if ("⌫".equals(label)) {
                        if (entered.length() > 0) entered.deleteCharAt(entered.length()-1);
                    } else if (entered.length() < 4) {
                        entered.append(label);
                    }
                    update.run();
                    if (entered.length() == 4) {
                        String pin = entered.toString();
                        ((android.view.ViewGroup) overlay.getParent()).removeView(overlay);
                        if (setting) {
                            prefs.edit().putString(KEY_PIN, hashPin(pin)).putString(KEY_LOCK_TYPE, "passcode").apply();
                            Toast.makeText(this, "画面ロック（PIN）を有効にしました", Toast.LENGTH_SHORT).show();
                        } else if (hashPin(pin).equals(prefs.getString(KEY_PIN, ""))) {
                            unlock();
                        } else {
                            Toast.makeText(this, "PINが違います", Toast.LENGTH_SHORT).show();
                        }
                    }
                });
                r.addView(b);
            }
            col.addView(r);
        }
        android.widget.Button cancel = new android.widget.Button(this);
        cancel.setText("キャンセル");
        cancel.setTextColor(dark ? Color.WHITE : Color.parseColor("#2E2629"));
        cancel.setBackgroundColor(Color.TRANSPARENT);
        cancel.setOnClickListener(v -> ((android.view.ViewGroup) overlay.getParent()).removeView(overlay));
        col.addView(cancel);
        overlay.addView(col, new android.widget.FrameLayout.LayoutParams(
            android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT));
        rootFrame.addView(overlay, new android.widget.FrameLayout.LayoutParams(
            android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void showLockTypeMenu() {
        String[] items = {"オフ", "PIN", "生体認証"};
        int checked = "passcode".equals(lockType()) ? 1 : ("biometric".equals(lockType()) ? 2 : 0);
        new android.app.AlertDialog.Builder(this)
            .setTitle("画面ロック")
            .setSingleChoiceItems(items, checked, (d, which) -> {
                d.dismiss();
                if (which == 0) {
                    prefs.edit().putString(KEY_LOCK_TYPE, "none").apply();
                    Toast.makeText(this, "画面ロックを無効にしました", Toast.LENGTH_SHORT).show();
                } else if (which == 1) {
                    promptPin(true);
                } else {
                    prefs.edit().putString(KEY_LOCK_TYPE, "biometric").apply();
                    Toast.makeText(this, "画面ロック（生体認証）を有効にしました", Toast.LENGTH_SHORT).show();
                }
            })
            .show();
    }

    // ---------- Menu / dark mode ----------

    private void showMenu(View anchor) {
        PopupMenu menu = new PopupMenu(this, anchor);
        menu.getMenu().add(0, 3, 2, isDarkMode() ? "ダークモード: オン" : "ダークモード: オフ");
        menu.getMenu().add(0, 4, 3, "画面ロック: " + lockTypeLabel());
        menu.getMenu().add(0, 5, 4, "アップデートを確認");
        menu.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 3:
                    setDarkMode(!isDarkMode());
                    return true;
                case 4:
                    showLockTypeMenu();
                    return true;
                case 5:
                    checkForUpdate();
                    return true;
                default:
                    return false;
            }
        });
        menu.show();
    }




    // ---------- Long-press image menu ----------

    private void setupLongPressMenu() {
        webView.setOnLongClickListener(v -> {
            WebView.HitTestResult result = webView.getHitTestResult();
            int type = result.getType();
            String extra = result.getExtra();
            if ((type == WebView.HitTestResult.IMAGE_TYPE
                    || type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE)
                    && extra != null) {
                showImageMenu(extra);
                return true;
            }
            return false;
        });
    }

    private void showImageMenu(String imageUrl) {
        String[] items = {"画像を保存", "画像のURLをコピー", "画像を開く"};
        new AlertDialog.Builder(this)
                .setItems(items, (dialog, which) -> {
                    switch (which) {
                        case 0:
                            downloadFile(imageUrl, null, null);
                            break;
                        case 1:
                            ClipboardManager clipboard = (ClipboardManager)
                                    getSystemService(Context.CLIPBOARD_SERVICE);
                            clipboard.setPrimaryClip(
                                    ClipData.newPlainText("image", imageUrl));
                            Toast.makeText(this, "URLをコピーしました",
                                    Toast.LENGTH_SHORT).show();
                            break;
                        case 2:
                            webView.loadUrl(imageUrl);
                            break;
                    }
                })
                .show();
    }

    private void downloadFile(String url, String contentDisposition, String mimeType) {
        try {
            String fileName = URLUtil.guessFileName(url, contentDisposition, mimeType);
            DownloadManager.Request request = new DownloadManager.Request(Uri.parse(url));
            if (mimeType != null) request.setMimeType(mimeType);
            String cookies = CookieManager.getInstance().getCookie(url);
            if (cookies != null) request.addRequestHeader("Cookie", cookies);
            request.addRequestHeader("User-Agent",
                    webView.getSettings().getUserAgentString());
            request.setTitle(fileName);
            request.setDescription("Fantiaからダウンロード中");
            request.setNotificationVisibility(
                    DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            request.setDestinationInExternalPublicDir(
                    Environment.DIRECTORY_DOWNLOADS, fileName);
            DownloadManager manager = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
            manager.enqueue(request);
            Toast.makeText(this, "ダウンロードを開始しました", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, "ダウンロードできませんでした", Toast.LENGTH_SHORT).show();
        }
    }

    // ---------- Update check ----------

    private void checkForUpdate() {
        Toast.makeText(this, "アップデートを確認しています…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            try {
                HttpURLConnection conn = (HttpURLConnection) new URL(UPDATE_API).openConnection();
                conn.setRequestProperty("Accept", "application/vnd.github+json");
                conn.setRequestProperty("User-Agent", "Folio");
                conn.setConnectTimeout(10000);
                conn.setReadTimeout(10000);
                StringBuilder sb = new StringBuilder();
                try (BufferedReader reader = new BufferedReader(
                        new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) sb.append(line);
                }
                JSONObject release = new JSONObject(sb.toString());
                String tag = release.optString("tag_name", "").replaceFirst("^v", "");
                String apkUrl = null;
                JSONArray assets = release.optJSONArray("assets");
                if (assets != null) {
                    for (int i = 0; i < assets.length(); i++) {
                        JSONObject asset = assets.getJSONObject(i);
                        if (asset.optString("name", "").endsWith(".apk")) {
                            apkUrl = asset.optString("browser_download_url", null);
                            break;
                        }
                    }
                }
                String current = getPackageManager()
                        .getPackageInfo(getPackageName(), 0).versionName;
                final String latest = tag;
                final String url = apkUrl;
                runOnUiThread(() -> {
                    if (url == null || latest.isEmpty()) {
                        Toast.makeText(this, "更新情報を取得できませんでした",
                                Toast.LENGTH_SHORT).show();
                    } else if (compareVersions(latest, current) > 0) {
                        new AlertDialog.Builder(this)
                                .setTitle("アップデートがあります")
                                .setMessage("新しいバージョン v" + latest
                                        + " が公開されています。\n現在: v" + current)
                                .setPositiveButton("更新する",
                                        (d, w) -> downloadAndInstall(url))
                                .setNegativeButton("あとで", null)
                                .show();
                    } else {
                        Toast.makeText(this, "最新バージョンです (v" + current + ")",
                                Toast.LENGTH_SHORT).show();
                    }
                });
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(this,
                        "アップデート確認に失敗しました", Toast.LENGTH_SHORT).show());
            }
        }).start();
    }

    private int compareVersions(String a, String b) {
        String[] pa = a.split("\\.");
        String[] pb = b.split("\\.");
        int len = Math.max(pa.length, pb.length);
        for (int i = 0; i < len; i++) {
            int va = i < pa.length ? parseIntSafe(pa[i]) : 0;
            int vb = i < pb.length ? parseIntSafe(pb[i]) : 0;
            if (va != vb) return Integer.compare(va, vb);
        }
        return 0;
    }

    private int parseIntSafe(String s) {
        try {
            return Integer.parseInt(s.replaceAll("[^0-9]", ""));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private void downloadAndInstall(String url) {
        Toast.makeText(this, "ダウンロードしています…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            try {
                HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setRequestProperty("User-Agent", "Folio");
                conn.setInstanceFollowRedirects(true);
                File apk = new File(getCacheDir(), "update.apk");
                try (InputStream in = conn.getInputStream();
                     FileOutputStream out = new FileOutputStream(apk)) {
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
                }
                runOnUiThread(() -> {
                    Uri uri = Uri.parse("content://" + getPackageName()
                            + ".updateprovider/update.apk");
                    Intent intent = new Intent(Intent.ACTION_VIEW);
                    intent.setDataAndType(uri, "application/vnd.android.package-archive");
                    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                            | Intent.FLAG_ACTIVITY_NEW_TASK);
                    try {
                        startActivity(intent);
                    } catch (ActivityNotFoundException e) {
                        Toast.makeText(this, "インストーラーを開けませんでした",
                                Toast.LENGTH_SHORT).show();
                    }
                });
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(this,
                        "ダウンロードに失敗しました", Toast.LENGTH_SHORT).show());
            }
        }).start();
    }

    private boolean isDarkMode() {
        return prefs.getBoolean(KEY_DARK, false);
    }

    private void setDarkMode(boolean dark) {
        prefs.edit().putBoolean(KEY_DARK, dark).apply();
        applyToolbarTheme();
        applyDarkModeToPage();
    }

    private void applyToolbarTheme() {
        boolean dark = isDarkMode();
        if (rootLayout != null) rootLayout.setBackgroundColor(dark ? Color.BLACK : Color.parseColor("#F7F9FC"));
        if (rootFrame != null) rootFrame.setBackgroundColor(dark ? Color.BLACK : Color.WHITE);
        getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(dark ? Color.BLACK : Color.WHITE));
        toolbar.setBackgroundColor(dark ? Color.parseColor("#1E1A1C") : Color.WHITE);
        titleView.setTextColor(dark ? Color.WHITE : Color.parseColor("#2E2629"));
    }

    private void applyDarkModeToPage() {
        if (webView == null) return;
        webView.setBackgroundColor(isDarkMode() ? Color.BLACK : Color.WHITE);
        String css = isDarkMode()
                ? "html{background:#121212!important;filter:invert(1) hue-rotate(180deg);}"
                        + "img,video,canvas{filter:invert(1) hue-rotate(180deg);}"
                : "";
        String js = "(function(){var id='folio-dark';var el=document.getElementById(id);"
                + "if(!el){el=document.createElement('style');el.id=id;"
                + "document.head.appendChild(el);}el.textContent='" + css + "';})();";
        webView.evaluateJavascript(js, null);
    }

    // ---------- WebView ----------

    private void setupWebView() {
        webView.setBackgroundColor(isDarkMode() ? Color.BLACK : Color.WHITE);
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setLoadWithOverviewMode(true);
        settings.setUseWideViewPort(true);
        settings.setBuiltInZoomControls(true);
        settings.setDisplayZoomControls(false);
        settings.setSupportZoom(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        settings.setSafeBrowsingEnabled(true);

        String userAgent = settings.getUserAgentString();
        if (userAgent != null) {
            settings.setUserAgentString(userAgent.replace("; wv", ""));
        }

        // WebView does not expose the web Picture-in-Picture API, so bridge
        // requestPictureInPicture() calls to the activity PiP mode.
        webView.addJavascriptInterface(new Object() {
            @JavascriptInterface
            public void enter(int width, int height) {
                runOnUiThread(() -> enterPictureInPictureMode(width, height));
            }
        }, "FolioPip");
        setPictureInPictureParams(new PictureInPictureParams.Builder()
                .setAspectRatio(new Rational(16, 9)).build());

        CookieManager cookieManager = CookieManager.getInstance();
        cookieManager.setAcceptCookie(true);
        cookieManager.setAcceptThirdPartyCookies(webView, true);

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return handleUrl(request.getUrl());
            }

            @SuppressWarnings("deprecation")
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return handleUrl(Uri.parse(url));
            }

            @Override
            public void onPageStarted(WebView view, String url, android.graphics.Bitmap favicon) {
                super.onPageStarted(view, url, favicon);
                view.setBackgroundColor(isDarkMode() ? Color.BLACK : Color.WHITE);
                applyDarkModeToPage();
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                applyDarkModeToPage();
                injectPictureInPictureShim();
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                progressBar.setProgress(newProgress);
                progressBar.setVisibility(newProgress >= 100 ? View.GONE : View.VISIBLE);
            }

            // HTML5 video fullscreen: without these callbacks the fullscreen
            // button in the video controls does nothing in a WebView.
            @Override
            public void onShowCustomView(View view, CustomViewCallback callback) {
                if (customView != null) {
                    callback.onCustomViewHidden();
                    return;
                }
                customView = view;
                customViewCallback = callback;
                originalOrientation = getRequestedOrientation();
                originalSystemUiVisibility =
                        getWindow().getDecorView().getSystemUiVisibility();
                view.setBackgroundColor(Color.BLACK);
                rootFrame.addView(view, new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT));
                // Keep the privacy blur above the video for the recents screen.
                if (blurOverlay != null) blurOverlay.bringToFront();
                rootLayout.setVisibility(View.GONE);
                getWindow().getDecorView().setSystemUiVisibility(
                        View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                                | View.SYSTEM_UI_FLAG_FULLSCREEN
                                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
                setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
            }

            @Override
            public void onHideCustomView() {
                exitCustomView();
            }

            @Override
            public boolean onShowFileChooser(WebView webView, ValueCallback<Uri[]> callback,
                                             FileChooserParams params) {
                if (filePathCallback != null) {
                    filePathCallback.onReceiveValue(null);
                }
                filePathCallback = callback;
                Intent intent = params.createIntent();
                try {
                    startActivityForResult(intent, FILE_CHOOSER_REQUEST);
                } catch (ActivityNotFoundException e) {
                    filePathCallback = null;
                    Toast.makeText(MainActivity.this, "ファイル選択アプリが見つかりません", Toast.LENGTH_SHORT).show();
                    return false;
                }
                return true;
            }
        });

        webView.setDownloadListener(new DownloadListener() {
            @Override
            public void onDownloadStart(String url, String userAgent, String contentDisposition,
                                        String mimeType, long contentLength) {
                try {
                    String fileName = URLUtil.guessFileName(url, contentDisposition, mimeType);
                    DownloadManager.Request request = new DownloadManager.Request(Uri.parse(url));
                    request.setMimeType(mimeType);
                    String cookies = CookieManager.getInstance().getCookie(url);
                    if (cookies != null) {
                        request.addRequestHeader("Cookie", cookies);
                    }
                    request.addRequestHeader("User-Agent", userAgent);
                    request.setTitle(fileName);
                    request.setDescription("Fantiaからダウンロード中");
                    request.setNotificationVisibility(
                            DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
                    request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName);
                    DownloadManager manager = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
                    manager.enqueue(request);
                    Toast.makeText(MainActivity.this, "ダウンロードを開始しました", Toast.LENGTH_SHORT).show();
                } catch (Exception e) {
                    Toast.makeText(MainActivity.this, "ダウンロードできませんでした", Toast.LENGTH_SHORT).show();
                }
            }
        });
    }

    private void exitCustomView() {
        if (customView == null) return;
        View view = customView;
        WebChromeClient.CustomViewCallback callback = customViewCallback;
        customView = null;
        customViewCallback = null;
        rootFrame.removeView(view);
        rootLayout.setVisibility(View.VISIBLE);
        getWindow().getDecorView().setSystemUiVisibility(originalSystemUiVisibility);
        setRequestedOrientation(originalOrientation);
        if (callback != null) callback.onCustomViewHidden();
    }

    private void injectPictureInPictureShim() {
        if (webView == null) return;
        String js = "(function(){if(window.__folioPip)return;window.__folioPip=1;"
                + "try{Object.defineProperty(document,'pictureInPictureEnabled',"
                + "{get:function(){return true;}});}catch(e){}"
                + "HTMLVideoElement.prototype.requestPictureInPicture=function(){"
                + "FolioPip.enter(this.videoWidth||16,this.videoHeight||9);"
                + "return Promise.resolve({width:320,height:180,"
                + "addEventListener:function(){},removeEventListener:function(){}});};"
                + "document.exitPictureInPicture=function(){return Promise.resolve();};"
                + "})();";
        webView.evaluateJavascript(js, null);
    }

    private void enterPictureInPictureMode(int width, int height) {
        if (!getPackageManager().hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
            Toast.makeText(this, "この端末ではPiPを使えません", Toast.LENGTH_SHORT).show();
            return;
        }
        if (width <= 0 || height <= 0) { width = 16; height = 9; }
        // PiP aspect ratio must stay within roughly 0.42..2.39.
        double ratio = (double) width / height;
        Rational aspect = ratio > 2.39 ? new Rational(239, 100)
                : ratio < 0.42 ? new Rational(42, 100)
                : new Rational(width, height);
        try {
            enterPictureInPictureMode(new PictureInPictureParams.Builder()
                    .setAspectRatio(aspect).build());
        } catch (IllegalStateException e) {
            Toast.makeText(this, "PiPを開始できませんでした", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    public void onPictureInPictureModeChanged(boolean isInPictureInPictureMode,
                                              Configuration newConfig) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig);
        if (isInPictureInPictureMode) {
            toolbar.setVisibility(View.GONE);
            progressBar.setVisibility(View.GONE);
            if (blurOverlay != null) blurOverlay.setVisibility(View.GONE);
            // Fill the PiP window with the video instead of the whole page.
            String js = "(function(){var vs=[].slice.call(document.querySelectorAll('video'));"
                    + "var v=vs.filter(function(x){return !x.paused;})[0]||vs[0];"
                    + "if(!v)return;v.setAttribute('data-folio-pip','1');"
                    + "var s=document.getElementById('folio-pip');"
                    + "if(!s){s=document.createElement('style');s.id='folio-pip';"
                    + "document.head.appendChild(s);}"
                    + "s.textContent='video[data-folio-pip]{position:fixed!important;"
                    + "inset:0!important;width:100%!important;height:100%!important;"
                    + "max-width:none!important;max-height:none!important;"
                    + "object-fit:contain!important;background:#000!important;"
                    + "z-index:2147483647!important;}"
                    + "html,body{overflow:hidden!important;background:#000!important;}';"
                    + "v.scrollIntoView();})()";
            webView.evaluateJavascript(js, null);
        } else {
            if (unlocked) {
                toolbar.setVisibility(View.VISIBLE);
                progressBar.setVisibility(View.VISIBLE);
            }
            String js = "(function(){var s=document.getElementById('folio-pip');"
                    + "if(s)s.remove();"
                    + "[].forEach.call(document.querySelectorAll('video[data-folio-pip]'),"
                    + "function(v){v.removeAttribute('data-folio-pip');});})()";
            if (webView != null) webView.evaluateJavascript(js, null);
        }
    }

    private boolean handleUrl(Uri uri) {
        if (uri == null) return false;
        String scheme = uri.getScheme();
        if ("http".equals(scheme) || "https".equals(scheme)) {
            String host = uri.getHost();
            if (host != null && (host.equals("fantia.jp") || host.endsWith(".fantia.jp"))) {
                return false;
            }
            openExternal(uri);
            return true;
        }
        openExternal(uri);
        return true;
    }

    private void openExternal(Uri uri) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, uri));
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, "開けるアプリが見つかりません", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == FILE_CHOOSER_REQUEST && filePathCallback != null) {
            Uri[] results = WebChromeClient.FileChooserParams.parseResult(resultCode, data);
            filePathCallback.onReceiveValue(results);
            filePathCallback = null;
        }
    }

    @Override
    public void onBackPressed() {
        if (customView != null) {
            exitCustomView();
        } else if (!unlocked) {
            super.onBackPressed();
        } else if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else {
            super.onBackPressed();
        }
    }


    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (!hasFocus) showBlurOverlay();
        else if (blurOverlay != null) { blurOverlay.removeCallbacks(blurRunnable); blurOverlay.setVisibility(View.GONE); }
    }

    @Override
    protected void onUserLeaveHint() {
        showBlurOverlay();
        super.onUserLeaveHint();
    }

    private boolean isBlurEnabled() {
        return true;
    }

    private final Runnable blurRunnable = () -> {
        if (blurOverlay == null) return;
        int res = getResources().getIdentifier(isDarkMode() ? "blur_dark" : "blur_light", "drawable", getPackageName());
        if (res != 0) blurOverlay.setImageResource(res);
        blurOverlay.setVisibility(View.VISIBLE);
    };

    private void showBlurOverlay() {
        if (blurOverlay == null || isInPictureInPictureMode()) return;
        blurOverlay.removeCallbacks(blurRunnable);
        blurRunnable.run();
        if (true) return;
        int res = getResources().getIdentifier(isDarkMode() ? "blur_dark" : "blur_light", "drawable", getPackageName());
        if (res != 0) blurOverlay.setImageResource(res);
        blurOverlay.setVisibility(View.VISIBLE);
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (webView != null) webView.saveState(outState);
    }

    @Override
    protected void onPause() {
        showBlurOverlay();
        CookieManager.getInstance().flush();
        if (webView != null && !isInPictureInPictureMode()) webView.onPause();
        super.onPause();
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (isLockEnabled() && !isChangingConfigurations()
                && !isInPictureInPictureMode()) {
            unlocked = false;
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (blurOverlay != null) { blurOverlay.removeCallbacks(blurRunnable); blurOverlay.setVisibility(View.GONE); }
        if (webView != null) webView.onResume();
        if (isLockEnabled() && !unlocked && !isInPictureInPictureMode()
                && lockScreen != null
                && lockScreen.getVisibility() != View.VISIBLE) {
            showLock();
        }
    }

    @Override
    protected void onDestroy() {
        if (webView != null) {
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }
}
