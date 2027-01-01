package com.tescophil.gummyfin;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.UiModeManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Point;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** The Jellyfin server's own web client, full screen, driven by the TV remote or by touch. */
public class MainActivity extends Activity {
    private static final String PREF_SERVER = "server";
    private static final String PREF_DEVICE_ID = "deviceId";
    private static final int RETRY_MS = 5000;
    private static final int TV_PAGE_WIDTH = 1920;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private boolean tv;

    private FrameLayout root;
    private WebView web;
    private PageLoader loader;
    private String base = "";
    private boolean pageLoaded;

    private View setup;
    private EditText address;
    private TextView status;
    private TextView foundLabel;
    private LinearLayout foundList;
    /** Goes up each time a connection attempt or search is started or abandoned, so late answers are ignored. */
    private int attempt;
    private int search;

    private View customView;
    private WebChromeClient.CustomViewCallback customViewCallback;
    private boolean fullscreen;
    private volatile boolean editing;
    private boolean stopped;
    private boolean backDown;
    private boolean menuDown;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("app", MODE_PRIVATE);
        tv = isTv();

        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        setContentView(root);
        createWebView();
        createSetup();
        applyFullscreen();

        showSetup("");
        String saved = prefs.getString(PREF_SERVER, "");
        if (!saved.isEmpty()) {
            connect(saved, true);
        }
    }

    private boolean isTv() {
        UiModeManager m = (UiModeManager) getSystemService(Context.UI_MODE_SERVICE);
        PackageManager pm = getPackageManager();
        return (m != null && m.getCurrentModeType() == Configuration.UI_MODE_TYPE_TELEVISION)
                || pm.hasSystemFeature("amazon.hardware.fire_tv")
                || pm.hasSystemFeature("android.software.leanback");
    }

    /* ---------- the web client ---------- */

    private void createWebView() {
        web = new WebView(this);
        web.setBackgroundColor(Color.BLACK);
        web.setVisibility(View.INVISIBLE);
        web.setFocusable(true);
        web.setFocusableInTouchMode(true);
        web.setHorizontalScrollBarEnabled(false);
        web.setVerticalScrollBarEnabled(!tv);
        root.addView(web, 0, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setSupportZoom(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        if (tv) {
            s.setTextZoom(100);
        }
        s.setUserAgentString(userAgent(s.getUserAgentString(), tv));

        loader = new PageLoader(getAssets(), tv ? tvViewport() : null);
        loader.setBase(base);
        web.addJavascriptInterface(new Bridge(), "JfWrapper");
        web.setWebViewClient(new Client());
        web.setWebChromeClient(new Chrome());
    }

    /**
     * WebView adds "Version/4.0", which the client takes for the browser version, so it thinks codecs are missing.
     * On a TV, "Mobile" is dropped and "AndroidTV" added so the client picks its TV mode.
     */
    static String userAgent(String ua, boolean tv) {
        ua = ua.replace("Version/4.0 ", "").replace("; wv)", ")");
        return tv ? ua.replace(" Mobile ", " ") + " AndroidTV" : ua;
    }

    /** Lays the page out 1920 wide, as LG TVs do, and scales it to fit. TV boxes otherwise report 960. */
    private String tvViewport() {
        DisplayMetrics m = getResources().getDisplayMetrics();
        float widthDp = Math.max(m.widthPixels, m.heightPixels) / m.density;
        String scale = String.format(java.util.Locale.ROOT, "%.4f", widthDp / TV_PAGE_WIDTH);
        return "width=" + TV_PAGE_WIDTH + ",initial-scale=" + scale + ",minimum-scale=" + scale
                + ",maximum-scale=" + scale + ",user-scalable=no";
    }

    private void openServer(String newBase) {
        base = newBase;
        loader.setBase(base);
        pageLoaded = true;
        setup.setVisibility(View.GONE);
        web.setVisibility(View.VISIBLE);
        web.requestFocus();
        web.loadUrl(base + "/web/");
    }

    private boolean isServerUrl(String url) {
        return !base.isEmpty() && (url.equals(base) || url.startsWith(base + "/"));
    }

    private class Client extends WebViewClient {
        @Override
        public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
            return loader.intercept(request);
        }

        // Added in API 24: overrides at run time, though the platform jar used to compile doesn't know it
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            return request.isForMainFrame() && request.hasGesture() && leaveApp(request.getUrl().toString());
        }

        @Override
        public boolean shouldOverrideUrlLoading(WebView view, String url) {
            return Build.VERSION.SDK_INT < 24 && !url.startsWith("about:") && leaveApp(url);
        }

        private boolean leaveApp(String url) {
            if (isServerUrl(url)) {
                return false;
            }
            openExternal(url);
            return true;
        }

        @Override
        public void onPageStarted(WebView view, String url, Bitmap favicon) {
            editing = false;
            keepAwake(false);
        }

        // Only called for the page itself, not for images and API calls
        @Override
        public void onReceivedError(WebView view, int code, String description, String url) {
            if (!isServerUrl(url)) {
                return;
            }
            view.loadUrl("about:blank");
            pageLoaded = false;
            showSetup("");
            connect(base, true);
        }

        // Added in API 26. Without it, a page that runs out of memory takes the whole app down.
        public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
            if (view != web) {
                return true;
            }
            hideCustomView();
            root.removeView(web);
            web.destroy();
            keepAwake(false);
            editing = false;
            boolean wasShowing = pageLoaded && setup.getVisibility() != View.VISIBLE;
            pageLoaded = false;
            createWebView();
            if (wasShowing) {
                openServer(base);
            }
            return true;
        }
    }

    private class Chrome extends WebChromeClient {
        @Override
        public void onShowCustomView(View view, CustomViewCallback callback) {
            if (customView != null) {
                callback.onCustomViewHidden();
                return;
            }
            customView = view;
            customViewCallback = callback;
            view.setBackgroundColor(Color.BLACK);
            root.addView(view, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            applyFullscreen();
        }

        @Override
        public void onHideCustomView() {
            hideCustomView();
        }

        // Without this, a grey play icon flashes up before each video starts
        @Override
        public Bitmap getDefaultVideoPoster() {
            return Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888);
        }
    }

    private void hideCustomView() {
        if (customView == null) {
            return;
        }
        root.removeView(customView);
        customView = null;
        WebChromeClient.CustomViewCallback callback = customViewCallback;
        customViewCallback = null;
        callback.onCustomViewHidden();
        applyFullscreen();
        web.requestFocus();
    }

    /** What the page can ask the app to do. Called on a WebView thread. */
    private class Bridge {
        @JavascriptInterface
        public String getInfo() {
            Display display = getWindowManager().getDefaultDisplay();
            Point size = new Point();
            display.getRealSize(size);
            if (Build.VERSION.SDK_INT >= 23) {
                // A 4K TV box draws its screens at 1080p; report what the TV itself can show
                for (Display.Mode mode : display.getSupportedModes()) {
                    if ((long) mode.getPhysicalWidth() * mode.getPhysicalHeight() > (long) size.x * size.y) {
                        size.set(mode.getPhysicalWidth(), mode.getPhysicalHeight());
                    }
                }
            }
            JSONObject o = new JSONObject();
            try {
                o.put("tv", tv);
                o.put("deviceId", deviceId());
                o.put("deviceName", deviceName());
                o.put("appName", getString(R.string.app_name) + (tv ? " TV" : " Android"));
                o.put("appVersion", getPackageManager().getPackageInfo(getPackageName(), 0).versionName);
                o.put("screenWidth", size.x);
                o.put("screenHeight", size.y);
            } catch (JSONException e) {
                throw new IllegalStateException(e);
            } catch (PackageManager.NameNotFoundException e) {
                throw new IllegalStateException(e);
            }
            return o.toString();
        }

        @JavascriptInterface
        public void exit() {
            ui.post(new Runnable() {
                @Override
                public void run() {
                    leave();
                }
            });
        }

        @JavascriptInterface
        public void selectServer() {
            ui.post(new Runnable() {
                @Override
                public void run() {
                    changeServer();
                }
            });
        }

        @JavascriptInterface
        public void openUrl(final String url) {
            ui.post(new Runnable() {
                @Override
                public void run() {
                    openExternal(url);
                }
            });
        }

        @JavascriptInterface
        public void setFullscreen(final boolean on) {
            ui.post(new Runnable() {
                @Override
                public void run() {
                    fullscreen = on;
                    applyFullscreen();
                }
            });
        }

        @JavascriptInterface
        public void setKeepAwake(final boolean on) {
            ui.post(new Runnable() {
                @Override
                public void run() {
                    keepAwake(on);
                }
            });
        }

        @JavascriptInterface
        public void setEditing(boolean on) {
            editing = on;
        }
    }

    private synchronized String deviceId() {
        String id = prefs.getString(PREF_DEVICE_ID, "");
        if (id.isEmpty()) {
            id = UUID.randomUUID().toString().replace("-", "");
            prefs.edit().putString(PREF_DEVICE_ID, id).apply();
        }
        return id;
    }

    private String deviceName() {
        String name = Settings.Global.getString(getContentResolver(), "device_name");
        // Goes in a request header, so keep to plain characters
        name = name == null ? "" : name.replaceAll("[^A-Za-z0-9 ._()-]", "").trim();
        return name.isEmpty() ? (Build.MANUFACTURER + " " + Build.MODEL).replaceAll("[^A-Za-z0-9 ._()-]", "") : name;
    }

    private void openExternal(String url) {
        Uri uri = Uri.parse(url);
        if (tv || !("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))) {
            return;
        }
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, uri));
        } catch (android.content.ActivityNotFoundException e) {
            // no browser installed
        }
    }

    private void leave() {
        if (tv) {
            finish();
        } else {
            moveTaskToBack(true);
        }
    }

    private void keepAwake(boolean on) {
        if (on) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
    }

    private void applyFullscreen() {
        boolean on = tv || fullscreen || customView != null;
        root.setSystemUiVisibility(on
                ? View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                : View.SYSTEM_UI_FLAG_VISIBLE);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            applyFullscreen();
        }
    }

    /* ---------- choosing a server ---------- */

    private void createSetup() {
        setup = getLayoutInflater().inflate(R.layout.setup, root, false);
        root.addView(setup);
        address = (EditText) setup.findViewById(R.id.address);
        status = (TextView) setup.findViewById(R.id.status);
        foundLabel = (TextView) setup.findViewById(R.id.found_label);
        foundList = (LinearLayout) setup.findViewById(R.id.found);

        // Keep the form a sensible width on a TV or tablet
        DisplayMetrics m = getResources().getDisplayMetrics();
        int side = Math.max((int) (24 * m.density), (int) (m.widthPixels - 560 * m.density) / 2);
        View box = setup.findViewById(R.id.setup_box);
        box.setPadding(side, box.getPaddingTop(), side, box.getPaddingBottom());

        address.setText(prefs.getString(PREF_SERVER, ""));
        address.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int action, KeyEvent event) {
                if (action == EditorInfo.IME_ACTION_GO) {
                    connectTyped();
                    return true;
                }
                return false;
            }
        });
        // Editing the address gives up on reconnecting to the old one
        address.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                attempt++;
                status.setText("");
            }
        });
        address.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean hasFocus) {
                if (hasFocus && v.isInTouchMode()) {
                    v.callOnClick();
                }
            }
        });
        setup.findViewById(R.id.connect).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                connectTyped();
            }
        });
    }

    private void showSetup(String message) {
        attempt++;
        keepAwake(false);
        fullscreen = false;
        applyFullscreen();
        web.setVisibility(View.INVISIBLE);
        setup.setVisibility(View.VISIBLE);
        status.setText(message);
        setup.findViewById(R.id.connect).requestFocus();
        findServers();
    }

    private void changeServer() {
        web.evaluateJavascript("window.__jfwHidden&&window.__jfwHidden()", null);
        showSetup("");
    }

    private void connectTyped() {
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        imm.hideSoftInputFromWindow(address.getWindowToken(), 0);
        connect(address.getText().toString(), false);
    }

    /** @param retry keep trying until it answers, for a server that is restarting */
    private void connect(final String typed, final boolean retry) {
        final int mine = ++attempt;
        status.setText("Connecting to " + typed + "…");
        new Thread("connect") {
            @Override
            public void run() {
                ServerFinder.Server server = null;
                String error = null;
                try {
                    server = ServerFinder.check(typed);
                } catch (IOException e) {
                    error = e instanceof java.net.SocketTimeoutException || e instanceof java.net.ConnectException
                            || e instanceof java.net.UnknownHostException || e.getMessage() == null
                            ? "No answer from " + typed : e.getMessage();
                } catch (RuntimeException e) {
                    error = "That address doesn't look right";
                }
                final ServerFinder.Server ok = server;
                final String why = error;
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        if (mine != attempt || isFinishing()) {
                            return;
                        }
                        if (ok != null) {
                            prefs.edit().putString(PREF_SERVER, ok.base).apply();
                            address.setText(ok.base);
                            search++;
                            openServer(ok.base);
                        } else if (retry) {
                            status.setText(why + ". Trying again every few seconds…");
                            ui.postDelayed(new Runnable() {
                                @Override
                                public void run() {
                                    if (mine == attempt && !isFinishing()) {
                                        connect(typed, true);
                                    }
                                }
                            }, RETRY_MS);
                        } else {
                            status.setText(why);
                        }
                    }
                });
            }
        }.start();
    }

    private void findServers() {
        final int mine = ++search;
        foundList.removeAllViews();
        foundLabel.setText(R.string.searching);
        new Thread("discover") {
            @Override
            public void run() {
                ServerFinder.discover(new ServerFinder.Found() {
                    @Override
                    public void onFound(final ServerFinder.Server server) {
                        ui.post(new Runnable() {
                            @Override
                            public void run() {
                                if (mine == search) {
                                    addFound(server);
                                }
                            }
                        });
                    }
                });
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        if (mine == search && foundList.getChildCount() == 0) {
                            foundLabel.setText(R.string.none_found);
                        }
                    }
                });
            }
        }.start();
    }

    private void addFound(final ServerFinder.Server server) {
        foundLabel.setText(R.string.found);
        float d = getResources().getDisplayMetrics().density;
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setTextSize(18);
        b.setBackgroundResource(R.drawable.button_bg);
        b.setText(server.name + "  (" + server.base.replaceFirst("^https?://", "") + ")");
        b.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                address.setText(server.base);
                connect(server.base, false);
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (int) (52 * d));
        lp.topMargin = (int) (10 * d);
        foundList.addView(b, lp);
    }

    /* ---------- remote control ---------- */

    /** The page's name for a remote button, or null if it should go through as an ordinary key. */
    static String pageKey(int code) {
        switch (code) {
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
            case KeyEvent.KEYCODE_HEADSETHOOK: return "playpause";
            case KeyEvent.KEYCODE_MEDIA_PLAY: return "play";
            case KeyEvent.KEYCODE_MEDIA_PAUSE: return "pause";
            case KeyEvent.KEYCODE_MEDIA_STOP: return "stop";
            case KeyEvent.KEYCODE_MEDIA_REWIND: return "rewind";
            case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD: return "forward";
            case KeyEvent.KEYCODE_MEDIA_NEXT: return "next";
            case KeyEvent.KEYCODE_MEDIA_PREVIOUS: return "previous";
            case KeyEvent.KEYCODE_CHANNEL_UP: return "chup";
            case KeyEvent.KEYCODE_CHANNEL_DOWN: return "chdown";
            case KeyEvent.KEYCODE_INFO: return "info";
            case KeyEvent.KEYCODE_SEARCH: return "search";
            case KeyEvent.KEYCODE_PROG_RED: return "red";
            case KeyEvent.KEYCODE_PROG_GREEN: return "green";
            case KeyEvent.KEYCODE_PROG_YELLOW:
            case KeyEvent.KEYCODE_CAPTIONS: return "yellow";
            case KeyEvent.KEYCODE_PROG_BLUE:
            case KeyEvent.KEYCODE_GUIDE: return "blue";
            default: return null;
        }
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        int code = e.getKeyCode();
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        boolean up = e.getAction() == KeyEvent.ACTION_UP;

        if (setup.getVisibility() == View.VISIBLE) {
            if (code != KeyEvent.KEYCODE_BACK) {
                return super.dispatchKeyEvent(e);
            }
            if (down && e.getRepeatCount() == 0) {
                backDown = true;
            } else if (up && backDown) {
                backDown = false;
                attempt++;
                if (pageLoaded) {
                    // Came here from "Change server": go back to where we were
                    search++;
                    setup.setVisibility(View.GONE);
                    web.setVisibility(View.VISIBLE);
                    web.requestFocus();
                } else {
                    leave();
                }
            }
            return true;
        }

        if (code == KeyEvent.KEYCODE_BACK) {
            if (down && e.getRepeatCount() == 0) {
                backDown = true;
            } else if (down && backDown && tv && isHeld(e)) {
                backDown = false;
                showMenu();
            } else if (up && backDown) {
                backDown = false;
                if (!e.isCanceled()) {
                    back();
                }
            }
            return true;
        }
        if (code == KeyEvent.KEYCODE_MENU) {
            if (down && e.getRepeatCount() == 0) {
                menuDown = true;
            } else if (down && menuDown && isHeld(e)) {
                menuDown = false;
                showMenu();
            } else if (up && menuDown) {
                menuDown = false;
                pressOrMenu("blue");
            }
            return true;
        }

        String key = pageKey(code);
        if (key != null) {
            if (down || up) {
                send(key, down, e.getRepeatCount() > 0, null);
            }
            return true;
        }

        if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_BUTTON_A) {
            if (editing) {
                if (up) {
                    InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
                    imm.showSoftInput(customView != null ? customView : web, 0);
                }
                return true;
            }
            // The page knows Enter, not the remote's OK
            return super.dispatchKeyEvent(new KeyEvent(e.getDownTime(), e.getEventTime(), e.getAction(),
                    KeyEvent.KEYCODE_ENTER, e.getRepeatCount(), e.getMetaState(), e.getDeviceId(), e.getScanCode(),
                    e.getFlags(), e.getSource()));
        }
        return super.dispatchKeyEvent(e);
    }

    private static boolean isHeld(KeyEvent e) {
        return e.isLongPress() || e.getEventTime() - e.getDownTime() >= 600;
    }

    private void send(String key, boolean down, boolean repeat, ValueCallback<String> result) {
        web.evaluateJavascript("window.__jfwKey?window.__jfwKey('" + key + "'," + down + "," + repeat + "):null", result);
    }

    private void press(String key, ValueCallback<String> result) {
        send(key, true, false, result);
        send(key, false, false, null);
    }

    private void back() {
        if (customView != null) {
            hideCustomView();
            return;
        }
        press("back", new ValueCallback<String>() {
            @Override
            public void onReceiveValue(String handled) {
                if (handled == null || "null".equals(handled)) {
                    // Not on the Jellyfin page, or it never loaded
                    if (web.canGoBack()) {
                        web.goBack();
                    } else {
                        pageLoaded = false;
                        showSetup("");
                    }
                }
            }
        });
    }

    /** Presses a coloured button; if the page has no use for it just now, shows the menu instead. */
    private void pressOrMenu(String key) {
        press(key, new ValueCallback<String>() {
            @Override
            public void onReceiveValue(String handled) {
                if (!"true".equals(handled)) {
                    showMenu();
                }
            }
        });
    }

    /** Buttons that Fire TV remotes don't have, plus the app's own few options. */
    private void showMenu() {
        web.evaluateJavascript("!!(window.__jfwHasNowNext&&window.__jfwHasNowNext()&&document.querySelector('video'))",
                new ValueCallback<String>() {
                    @Override
                    public void onReceiveValue(String liveKeys) {
                        if (!isFinishing() && !stopped) {
                            showMenu("true".equals(liveKeys));
                        }
                    }
                });
    }

    private void showMenu(boolean liveKeys) {
        final List<String> names = new ArrayList<String>();
        final List<String> actions = new ArrayList<String>();
        if (liveKeys) {
            add(names, actions, "TV guide (blue)", "blue");
            add(names, actions, "Subtitles on or off (yellow)", "yellow");
            add(names, actions, "Favourites only (green)", "green");
            add(names, actions, "Mark as favourite (red)", "red");
        }
        add(names, actions, "Reload", "reload");
        add(names, actions, "Change server", "server");
        add(names, actions, "Close app", "close");

        new AlertDialog.Builder(this).setItems(names.toArray(new String[0]), new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                String action = actions.get(which);
                if ("reload".equals(action)) {
                    openServer(base);
                } else if ("server".equals(action)) {
                    changeServer();
                } else if ("close".equals(action)) {
                    finish();
                } else {
                    press(action, null);
                }
            }
        }).show();
    }

    private static void add(List<String> names, List<String> actions, String name, String action) {
        names.add(name);
        actions.add(action);
    }

    /* ---------- leaving and coming back ---------- */

    /** The connection in use; each new one gets another number, also when it is Wi-Fi again. */
    private String network;

    // A phone or tablet moved to another network: the page measures the connection again (see shell.js).
    private final BroadcastReceiver networkChange = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String now = currentNetwork();
            if (now == null || now.equals(network)) {
                return;
            }
            boolean moved = network != null;
            network = now;
            if (moved) {
                web.evaluateJavascript("window.__jfwNetwork&&window.__jfwNetwork()", null);
            }
        }
    };

    private String currentNetwork() {
        ConnectivityManager m = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        NetworkInfo active = m == null ? null : m.getActiveNetworkInfo();
        if (active == null || !active.isConnected()) {
            return null;
        }
        return active.getType() + (Build.VERSION.SDK_INT >= 23 ? "/" + m.getActiveNetwork() : "");
    }

    private final Runnable suspend = new Runnable() {
        @Override
        public void run() {
            if (stopped) {
                web.onPause();
            }
        }
    };

    @Override
    protected void onStop() {
        super.onStop();
        stopped = true;
        if (!tv) {
            unregisterReceiver(networkChange);
        }
        web.evaluateJavascript("!!(window.__jfwHidden&&window.__jfwHidden())", new ValueCallback<String>() {
            @Override
            public void onReceiveValue(String music) {
                if (stopped && !"true".equals(music)) {
                    // Leave time for the page to tell the server that playback stopped
                    ui.postDelayed(suspend, 3000);
                }
            }
        });
    }

    @Override
    protected void onStart() {
        super.onStart();
        stopped = false;
        ui.removeCallbacks(suspend);
        web.onResume();
        if (!tv) {
            // Tells the current network straight away, so a change while the app was left counts too.
            registerReceiver(networkChange, new IntentFilter(ConnectivityManager.CONNECTIVITY_ACTION));
        }
    }

    @Override
    protected void onDestroy() {
        attempt++;
        search++;
        ui.removeCallbacksAndMessages(null);
        hideCustomView();
        root.removeView(web);
        web.destroy();
        super.onDestroy();
    }
}
