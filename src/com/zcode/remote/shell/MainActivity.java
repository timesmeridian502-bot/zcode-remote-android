package com.zcode.remote.shell;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.net.http.SslError;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.DownloadListener;
import android.webkit.PermissionRequest;
import android.webkit.SslErrorHandler;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;

public class MainActivity extends Activity {

    /** 本地扫码页面使用独立的安全来源，不与远程网站共享相机授权。 */
    private static final String SCANNER_ORIGIN = "https://scanner.invalid/";

    private static final String PREF = "zcode_shell";
    private static final String KEY_URL = "remote_url";
    private static final String KEY_WEB_STATE = "web_state";
    private static final String KEY_LAST_URL = "last_url";
    private static final String KEY_INCOMING_URL = "incoming_url";
    private static final String KEY_RESUME_TRACE = "resume_trace";
    private static final int REQ_FILE = 1001;
    private static final int REQ_CAMERA = 1002;

    private WebView web;
    private FrameLayout root;
    private View splash;
    private LinearLayout errorPanel;
    private TextView errorText;
    private ProgressBar bar;
    private TextView chip;
    private ValueCallback<Uri[]> fileCallback;
    private String startUrl;
    private String handledIncomingUrl;
    private boolean scanning = false;
    /** 从被回收状态恢复时不显示启动页和进度条，避免视觉上的“重新打开”。 */
    private boolean resumingSession = false;
    private boolean started;
    private boolean resumed;
    private boolean retryAfterError;
    private boolean triedRendererRecovery;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable rendererRecovery = new Runnable() {
        @Override public void run() {
            if (!started || web != null || isFinishing() || isDestroyed()) return;
            createWebView();
            if (startUrl == null) {
                showMenu();
            } else if (triedRendererRecovery) {
                showError(false);
            } else {
                triedRendererRecovery = true;
                recordTrace("重建网页渲染器");
                openRemote(true);
            }
        }
    };
    private final Runnable initialMenu = new Runnable() {
        @Override public void run() { if (started && startUrl == null && !scanning) showMenu(); }
    };
    private final Runnable splashTimeout = new Runnable() {
        @Override public void run() { hideSplash(); }
    };
    private final Runnable autoRetry = new Runnable() {
        @Override public void run() {
            if (resumed && web != null && retryAfterError
                    && errorPanel.getVisibility() == View.VISIBLE) openRemote(false);
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(0xFF161616);
        getWindow().setNavigationBarColor(0xFF161616);

        root = new FrameLayout(this);
        root.setBackgroundColor(0xFF161616);
        root.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        createWebView();

        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        root.addView(bar, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(2), Gravity.TOP));

        splash = buildSplash();
        root.addView(splash, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        errorPanel = buildError();
        root.addView(errorPanel, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        chip = buildChip();
        root.addView(chip, chipParams());

        setContentView(root);

        recordTrace(state == null ? "创建 Activity" : "重建 Activity");
        handledIncomingUrl = state == null ? null : state.getString(KEY_INCOMING_URL);
        String incoming = extractFromIntent(getIntent());
        boolean newIncoming = incoming != null && !incoming.equals(handledIncomingUrl);
        startUrl = savedUrl();
        if (newIncoming) {
            handledIncomingUrl = incoming;
            startUrl = incoming;
            saveUrl(incoming);
        }

        // 只恢复同一条已选中的连接；旧的启动 Intent 不能覆盖之后的扫码结果。
        boolean restoredState = false;
        if (state != null && !newIncoming && startUrl != null
                && startUrl.equals(state.getString(KEY_LAST_URL))) {
            Bundle webState = state.getBundle(KEY_WEB_STATE);
            if (webState != null) {
                try {
                    resumingSession = true;
                    android.webkit.WebBackForwardList history = web.restoreState(webState);
                    restoredState = history != null && history.getCurrentItem() != null
                            && startUrl.equals(history.getCurrentItem().getUrl());
                    if (!restoredState) web.stopLoading();
                } catch (Exception ignored) { }
            }
        }

        if (startUrl == null) {
            hideSplash();
            bar.setVisibility(View.GONE);
        } else if (restoredState) {
            recordTrace("恢复网页导航状态");
            hideSplash();
            bar.setVisibility(View.GONE);
        } else {
            openRemote(state != null && !newIncoming);
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (handledIncomingUrl != null) outState.putString(KEY_INCOMING_URL, handledIncomingUrl);
        if (startUrl != null) outState.putString(KEY_LAST_URL, startUrl);
        try {
            if (web != null && !scanning && startUrl != null && startUrl.equals(web.getUrl())) {
                Bundle webState = new Bundle();
                if (web.saveState(webState) != null) outState.putBundle(KEY_WEB_STATE, webState);
            }
        } catch (Exception ignored) { }
    }

    // ---------------------------------------------------------------- 链接来源

    private String savedUrl() {
        String saved = getSharedPreferences(PREF, MODE_PRIVATE).getString(KEY_URL, null);
        return RemoteLink.isValid(saved) ? saved : null;
    }

    private String extractFromIntent(Intent in) {
        if (in == null) return null;
        String action = in.getAction();
        if (Intent.ACTION_VIEW.equals(action) && in.getData() != null) {
            return RemoteLink.fromText(in.getData().toString());
        }
        if (Intent.ACTION_SEND.equals(action)) {
            return RemoteLink.fromText(in.getStringExtra(Intent.EXTRA_TEXT));
        }
        return null;
    }

    private void saveUrl(String u) {
        getSharedPreferences(PREF, MODE_PRIVATE).edit().putString(KEY_URL, u).apply();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        String u = extractFromIntent(intent);
        if (u == null) return;
        handledIncomingUrl = u;
        if (u.equals(startUrl) && web != null && !scanning
                && errorPanel.getVisibility() != View.VISIBLE) return;
        loadRemote(u);
    }

    private void loadRemote(String url) {
        triedRendererRecovery = false;
        if (!url.equals(startUrl)) saveUrl(url);
        startUrl = url;
        openRemote(false);
    }

    private void openRemote(boolean recovering) {
        cancelLoadCallbacks();
        if (web == null || startUrl == null) return;
        scanning = false;
        resumingSession = recovering;
        chip.setVisibility(View.VISIBLE);
        errorPanel.setVisibility(View.GONE);
        if (recovering) {
            hideSplash();
            bar.setVisibility(View.GONE);
        } else {
            showSplash();
            bar.setVisibility(View.VISIBLE);
            ui.postDelayed(splashTimeout, 8000);
        }
        recordTrace("App 请求加载网页");
        web.loadUrl(startUrl);
    }

    private void cancelLoadCallbacks() {
        ui.removeCallbacks(autoRetry);
        ui.removeCallbacks(initialMenu);
        ui.removeCallbacks(splashTimeout);
    }


    private void leaveScanner() {
        scanning = false;
        chip.setVisibility(View.VISIBLE);
        if (web == null) return;
        web.stopLoading();
        if (startUrl != null) {
            loadRemote(startUrl);
        } else {
            web.loadUrl("about:blank");
            hideSplash();
            showMenu();
        }
    }

    // ---------------------------------------------------------------- 菜单 / 扫码

    private void showMenu() {
        final String[] items = new String[]{
                "扫码连接（对准电脑上的二维码）",
                "粘贴远程链接",
                startUrl == null ? "重新加载缓存地址" : "重新加载当前页面",
                "切回诊断"
        };
        new AlertDialog.Builder(this)
                .setTitle("连接桌面端")
                .setItems(items, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        if (which == 0) startScan();
                        else if (which == 1) askUrl();
                        else if (which == 2) reload();
                        else showResumeTrace();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void recordTrace(String event) {
        SharedPreferences sp = getSharedPreferences(PREF, MODE_PRIVATE);
        String recent = sp.getString(KEY_RESUME_TRACE, "");
        String time = android.text.format.DateFormat.format("MM-dd HH:mm:ss", System.currentTimeMillis()).toString();
        String[] lines = recent.split("\n");
        StringBuilder text = new StringBuilder();
        for (int i = Math.max(0, lines.length - 19); i < lines.length; i++) {
            if (!lines[i].isEmpty()) text.append(lines[i]).append('\n');
        }
        text.append(time).append("  ").append(event);
        sp.edit().putString(KEY_RESUME_TRACE, text.toString()).apply();
    }

    private void showResumeTrace() {
        String recent = getSharedPreferences(PREF, MODE_PRIVATE).getString(KEY_RESUME_TRACE, "");
        new AlertDialog.Builder(this)
                .setTitle("切回诊断")
                .setMessage("仅保留最近 20 条事件，旧到新，只在本机显示。\n"
                        + "如果出现加载画面却没有重建或主页面导航，可能是网页内部重连。\n\n"
                        + recent)
                .setPositiveButton("关闭", null)
                .show();
    }

    private void startScan() {
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_CAMERA);
            return;
        }
        loadScanner();
    }

    private void loadScanner() {
        try {
            if (web == null) return;
            String html = readAsset("scan.html");
            String js = readAsset("jsqr.js");
            html = html.replace("/*__JSQR__*/", js);
            cancelLoadCallbacks();
            scanning = true;
            chip.setVisibility(View.GONE);
            bar.setVisibility(View.GONE);
            hideSplash();
            errorPanel.setVisibility(View.GONE);
            web.loadDataWithBaseURL(SCANNER_ORIGIN, html, "text/html", "UTF-8", SCANNER_ORIGIN);
        } catch (Exception e) {
            Toast.makeText(this, "扫码页面加载失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private String readAsset(String name) throws Exception {
        InputStream is = getAssets().open(name);
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
        is.close();
        return new String(bos.toByteArray(), "UTF-8");
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] results) {
        if (req == REQ_CAMERA) {
            if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) {
                loadScanner();
            } else {
                Toast.makeText(this, "没有相机权限，可以改用「粘贴远程链接」", Toast.LENGTH_LONG).show();
                showMenu();
            }
            return;
        }
        super.onRequestPermissionsResult(req, perms, results);
    }

    private void handleScanResult(String text) {
        String u = RemoteLink.fromText(text);
        if (u == null) {
            Toast.makeText(this, "请扫描 ZCode 桌面端的远程控制二维码。",
                    Toast.LENGTH_LONG).show();
            leaveScanner();
            if (startUrl != null) showMenu();
            return;
        }
        loadRemote(u);
        Toast.makeText(this, "已识别链接，正在连接…", Toast.LENGTH_SHORT).show();
    }

    private void askUrl() {
        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_TEXT_VARIATION_URI);
        input.setText(startUrl == null ? "" : startUrl);
        input.setHint("https://zcode.z.ai/remote/v4?sid=…");
        input.setSelectAllOnFocus(true);
        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("粘贴远程链接")
                .setMessage("在电脑端「移动端远程控制」里点「复制链接」，把完整链接粘到这里。")
                .setView(input)
                .setPositiveButton("保存并加载", null)
                .setNegativeButton("取消", null)
                .create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String url = RemoteLink.fromText(input.getText().toString());
            if (url == null) {
                input.setError("请粘贴桌面端生成的完整 HTTPS 远程控制链接");
                return;
            }
            dialog.dismiss();
            loadRemote(url);
        });
    }

    // ---------------------------------------------------------------- WebView

    private void createWebView() {
        web = new WebView(this);
        web.setBackgroundColor(0xFF161616);
        configureWebView();
        root.addView(web, 0, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void configureWebView() {
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setJavaScriptCanOpenWindowsAutomatically(true);
        s.setSupportMultipleWindows(false);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setDisplayZoomControls(false);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        s.setTextZoom(100);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);

        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(web, true);

        web.setVerticalScrollBarEnabled(true);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);

        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest req) {
                if (v != web) return true;
                Uri uri = req.getUrl();
                if ("zcode-shell".equals(uri.getScheme()) && !req.isForMainFrame()) return true;
                return handleUrl(uri);
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView v, String url) {
                return v != web || handleUrl(Uri.parse(url));
            }

            @Override
            public void onPageStarted(WebView v, String url, android.graphics.Bitmap favicon) {
                if (v != web) return;
                if (!scanning) recordTrace("主页面开始导航");
                if (!resumingSession) bar.setVisibility(View.VISIBLE);
                errorPanel.setVisibility(View.GONE);
            }

            @Override
            public void onPageFinished(WebView v, String url) {
                if (v != web || !url.equals(v.getUrl())) return;
                ui.removeCallbacks(splashTimeout);
                bar.setVisibility(View.GONE);
                resumingSession = false;
                if (!scanning) recordTrace("主页面加载结束");
                hideSplash();
            }

            @Override
            public void onPageCommitVisible(WebView v, String url) {
                if (v == web && errorPanel.getVisibility() != View.VISIBLE
                        && RemoteLink.isValid(url)) triedRendererRecovery = false;
            }

            @Override
            public void onReceivedError(WebView v, WebResourceRequest req, WebResourceError err) {
                if (v == web && req.isForMainFrame() && !scanning) {
                    recordTrace("主页面加载失败");
                    showError(true);
                }
            }

            @Override
            public void onReceivedSslError(WebView v, SslErrorHandler handler, SslError e) {
                handler.cancel();
            }

            @Override
            public boolean onRenderProcessGone(WebView v, android.webkit.RenderProcessGoneDetail d) {
                if (v != web) return true;
                recordTrace(d.didCrash() ? "网页渲染进程崩溃" : "网页渲染进程退出");
                cancelLoadCallbacks();
                // 已退出的 WebView 不能再使用。仅在前台重建，并始终使用最新选择的链接。
                web = null;
                root.removeView(v);
                v.destroy();
                scanning = false;
                chip.setVisibility(View.VISIBLE);
                hideSplash();
                bar.setVisibility(View.GONE);
                if (started) ui.post(rendererRecovery);
                return true;
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView v, int p) {
                if (v != web) return;
                bar.setProgress(p);
                if (p >= 100) {
                    bar.setVisibility(View.GONE);
                } else if (!resumingSession) {
                    bar.setVisibility(View.VISIBLE);
                }
            }

            @Override
            public void onPermissionRequest(final PermissionRequest request) {
                final WebView requester = web;
                ui.post(new Runnable() {
                    @Override public void run() {
                        if (requester != null && requester == web && resumed && scanning
                                && isScannerOrigin(request.getOrigin())
                                && checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                                && java.util.Arrays.asList(request.getResources())
                                        .contains(PermissionRequest.RESOURCE_VIDEO_CAPTURE)) {
                            request.grant(new String[]{PermissionRequest.RESOURCE_VIDEO_CAPTURE});
                        } else {
                            request.deny();
                        }
                    }
                });
            }

            @Override
            public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb,
                                             FileChooserParams params) {
                fileCallback = cb;
                Intent i = new Intent(Intent.ACTION_GET_CONTENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("*/*");
                try {
                    startActivityForResult(Intent.createChooser(i, "选择文件"), REQ_FILE);
                    return true;
                } catch (Exception e) {
                    fileCallback = null;
                    return false;
                }
            }
        });

        web.setDownloadListener(new DownloadListener() {
            @Override
            public void onDownloadStart(String url, String ua, String cd, String mime, long len) {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
                } catch (Exception e) {
                    Toast.makeText(MainActivity.this, "无法打开下载链接", Toast.LENGTH_SHORT).show();
                }
            }
        });
    }

    private static boolean isScannerOrigin(Uri uri) {
        return uri != null && "https".equals(uri.getScheme())
                && "scanner.invalid".equals(uri.getHost())
                && (uri.getPort() == -1 || uri.getPort() == 443);
    }

    private boolean handleUrl(Uri u) {
        String scheme = u.getScheme() == null ? "" : u.getScheme();
        if (scheme.equals("zcode-shell")) {
            if (!scanning || web.getUrl() == null || !isScannerOrigin(Uri.parse(web.getUrl()))) return true;
            String host = u.getHost();
            if ("scan".equals(host)) {
                handleScanResult(u.getQueryParameter("u"));
            } else if ("cancel".equals(host)) {
                leaveScanner();
            }
            return true;
        }
        if (scanning) return true;
        if (scheme.equals("http") || scheme.equals("https")) return false;
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, u));
        } catch (Exception ignored) { }
        return true;
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        if (req == REQ_FILE) {
            if (fileCallback == null) return;
            Uri[] out = null;
            if (res == RESULT_OK && data != null) {
                if (data.getClipData() != null) {
                    int n = data.getClipData().getItemCount();
                    out = new Uri[n];
                    for (int i = 0; i < n; i++) out[i] = data.getClipData().getItemAt(i).getUri();
                } else if (data.getData() != null) {
                    out = new Uri[]{data.getData()};
                }
            }
            fileCallback.onReceiveValue(out);
            fileCallback = null;
            return;
        }
        super.onActivityResult(req, res, data);
    }

    // ---------------------------------------------------------------- UI 组件

    private TextView buildChip() {
        final TextView t = new TextView(this);
        t.setText("扫码");
        t.setTextSize(12);
        t.setTextColor(0xFFFFFFFF);
        t.setGravity(Gravity.CENTER);
        t.setBackgroundColor(0x66141414);
        t.setAlpha(0.55f);
        t.setPadding(dp(12), dp(7), dp(12), dp(7));
        t.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showMenu(); }
        });
        t.setOnTouchListener(new View.OnTouchListener() {
            float downRawX, downRawY;
            float startX, startY;
            boolean moved;
            @Override public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downRawX = e.getRawX(); downRawY = e.getRawY();
                        startX = v.getX(); startY = v.getY();
                        moved = false;
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        float nx = startX + (e.getRawX() - downRawX);
                        float ny = startY + (e.getRawY() - downRawY);
                        if (Math.abs(nx - startX) > dp(6) || Math.abs(ny - startY) > dp(6)) moved = true;
                        nx = Math.max(0, Math.min(root.getWidth() - v.getWidth(), nx));
                        ny = Math.max(0, Math.min(root.getHeight() - v.getHeight(), ny));
                        v.setX(nx); v.setY(ny);
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                        if (!moved) v.performClick();
                        return true;
                    default:
                        return false;
                }
            }
        });
        return t;
    }

    private FrameLayout.LayoutParams chipParams() {
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END);
        lp.topMargin = dp(10);
        lp.rightMargin = dp(10);
        return lp;
    }

    private View buildSplash() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setBackgroundColor(0xFF161616);

        TextView t = new TextView(this);
        t.setText("ZCode");
        t.setTextColor(0xFFEDEDED);
        t.setTextSize(26);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setGravity(Gravity.CENTER);
        box.addView(t);

        TextView sub = new TextView(this);
        sub.setText("正在连接桌面端…");
        sub.setTextColor(0xFF8A8A8A);
        sub.setTextSize(13);
        sub.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(10);
        box.addView(sub, lp);
        return box;
    }

    private LinearLayout buildError() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setBackgroundColor(0xFF161616);
        box.setVisibility(View.GONE);
        box.setPadding(dp(28), dp(28), dp(28), dp(28));

        TextView title = new TextView(this);
        title.setText("连接失败");
        title.setTextColor(0xFFEDEDED);
        title.setTextSize(20);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.CENTER);
        box.addView(title);

        errorText = new TextView(this);
        errorText.setTextColor(0xFF9A9A9A);
        errorText.setTextSize(13);
        errorText.setGravity(Gravity.CENTER);
        errorText.setLineSpacing(dp(4), 1f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(14);
        box.addView(errorText, lp);

        Button scan = new Button(this);
        scan.setText("扫码连接");
        scan.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { startScan(); }
        });
        LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp1.topMargin = dp(22);
        box.addView(scan, lp1);

        Button retry = new Button(this);
        retry.setText("重试");
        retry.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { reload(); }
        });
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp2.topMargin = dp(6);
        box.addView(retry, lp2);

        Button edit = new Button(this);
        edit.setText("粘贴链接");
        edit.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { askUrl(); }
        });
        LinearLayout.LayoutParams lp3 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp3.topMargin = dp(6);
        box.addView(edit, lp3);

        return box;
    }

    private void reload() {
        errorPanel.setVisibility(View.GONE);
        ui.removeCallbacks(autoRetry);
        if (startUrl == null) { showMenu(); return; }
        loadRemote(startUrl);
    }

    private void showError(boolean automaticRetry) {
        cancelLoadCallbacks();
        retryAfterError = automaticRetry;
        bar.setVisibility(View.GONE);
        hideSplash();
        errorPanel.setVisibility(View.VISIBLE);
        if (automaticRetry) {
            errorText.setText("连不上 " + (startUrl == null ? "桌面端" : Uri.parse(startUrl).getHost())
                    + "\n检查手机网络后重试；链接失效时请扫码或粘贴电脑上的新链接。");
            if (resumed) ui.postDelayed(autoRetry, 5000);
        } else {
            errorText.setText("网页渲染器连续退出，请点「重试」。");
        }
    }

    private void showSplash() { splash.setVisibility(View.VISIBLE); }

    private void hideSplash() {
        if (splash != null) splash.setVisibility(View.GONE);
    }

    @Override
    public void onBackPressed() {
        if (scanning) {
            leaveScanner();
            return;
        }
        if (errorPanel.getVisibility() == View.VISIBLE) {
            errorPanel.setVisibility(View.GONE);
            reload();
            return;
        }
        if (web != null && web.canGoBack()) {
            web.goBack();
        } else if (startUrl == null) {
            showMenu();
        } else {
            moveTaskToBack(true);
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        started = true;
        recordTrace("回到前台");
        if (web == null) ui.post(rendererRecovery);
        else if (startUrl == null && !scanning) ui.postDelayed(initialMenu, 350);
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (web != null) web.onResume();
        if (scanning) {
            // 后台期间摄像头已停止，回前台重新打开扫码页恢复预览。
            loadScanner();
        } else if (retryAfterError && web != null
                && errorPanel.getVisibility() == View.VISIBLE) {
            // 错误面板还在时，回前台继续自动重试。
            ui.removeCallbacks(autoRetry);
            ui.postDelayed(autoRetry, 5000);
        }
    }

    @Override
    protected void onPause() {
        resumed = false;
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        ui.removeCallbacks(autoRetry);
        if (scanning && web != null) {
            // 让本地扫码页收到 pagehide，停掉摄像头；不触碰远程页面的 onPause。
            web.evaluateJavascript(
                    "window.dispatchEvent(new Event('pagehide'))", null);
        }
        super.onPause();
    }

    @Override
    protected void onStop() {
        started = false;
        ui.removeCallbacks(initialMenu);
        ui.removeCallbacks(rendererRecovery);
        recordTrace("进入后台");
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        if (web != null) {
            WebView old = web;
            web = null;
            root.removeView(old);
            old.destroy();
        }
        super.onDestroy();
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
