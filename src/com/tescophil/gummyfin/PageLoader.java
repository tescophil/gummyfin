package com.tescophil.gummyfin;

import android.content.res.AssetManager;
import android.net.Uri;
import android.webkit.CookieManager;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Serves the web client's index page with shell.js added at the top. Everything else goes straight to the server.
 * The page always comes from the server, so script tags that plugins add to it are kept.
 */
final class PageLoader {
    private static final String SHELL = "__jfw/shell.js";
    private static final Pattern HEAD = Pattern.compile("<head[^>]*>", Pattern.CASE_INSENSITIVE);
    private static final Pattern VIEWPORT = Pattern.compile("<meta\\s+name=\"?viewport\"?[^>]*>", Pattern.CASE_INSENSITIVE);

    private final AssetManager assets;
    /** Viewport to use instead of the page's own, or null to leave it alone. */
    private final String viewport;
    private volatile String base = "";

    PageLoader(AssetManager assets, String viewport) {
        this.assets = assets;
        this.viewport = viewport;
    }

    void setBase(String base) {
        this.base = base;
    }

    WebResourceResponse intercept(WebResourceRequest request) {
        String url = request.getUrl().toString();
        String web = base + "/web/";
        if (base.isEmpty() || !url.startsWith(web) || !"GET".equals(request.getMethod())) {
            return null;
        }
        try {
            if (url.equals(web + SHELL)) {
                WebResourceResponse r = new WebResourceResponse("application/javascript", "utf-8", assets.open("shell.js"));
                Map<String, String> h = new HashMap<String, String>();
                h.put("Cache-Control", "no-store");
                r.setResponseHeaders(h);
                return r;
            }
            Uri uri = request.getUrl();
            String path = uri.getPath();
            if (request.isForMainFrame() && path != null && (path.endsWith("/web/") || path.endsWith("/web/index.html"))) {
                return fetchPage(url, request.getRequestHeaders());
            }
        } catch (IOException e) {
            // Let the WebView try for itself. If the server is down it reports the error in the usual way.
        }
        return null;
    }

    private WebResourceResponse fetchPage(String url, Map<String, String> requestHeaders) throws IOException {
        int hash = url.indexOf('#');
        HttpURLConnection c = (HttpURLConnection) new URL(hash < 0 ? url : url.substring(0, hash)).openConnection();
        try {
            c.setConnectTimeout(8000);
            c.setReadTimeout(20000);
            c.setInstanceFollowRedirects(false);
            c.setUseCaches(false);
            for (Map.Entry<String, String> h : requestHeaders.entrySet()) {
                // Leave these out so the reply is a complete page, already unzipped
                String k = h.getKey();
                if (!k.equalsIgnoreCase("Accept-Encoding") && !k.equalsIgnoreCase("Range") && !k.toLowerCase(java.util.Locale.ROOT).startsWith("if-")) {
                    c.setRequestProperty(k, h.getValue());
                }
            }
            CookieManager cookies = CookieManager.getInstance();
            String cookie = cookies.getCookie(url);
            if (cookie != null) {
                c.setRequestProperty("Cookie", cookie);
            }
            String type = c.getResponseCode() == 200 ? c.getContentType() : null;
            if (type == null || !type.toLowerCase(java.util.Locale.ROOT).contains("html")) {
                return null;
            }
            String html = inject(new String(ServerFinder.readAll(c.getInputStream()), "UTF-8"), viewport);

            Map<String, String> headers = new HashMap<String, String>();
            for (Map.Entry<String, List<String>> h : c.getHeaderFields().entrySet()) {
                String k = h.getKey();
                if (k == null) {
                    continue;
                }
                if (k.equalsIgnoreCase("Set-Cookie")) {
                    for (String v : h.getValue()) {
                        cookies.setCookie(url, v);
                    }
                } else if (!k.equalsIgnoreCase("Content-Length") && !k.equalsIgnoreCase("Content-Encoding")
                        && !k.equalsIgnoreCase("Transfer-Encoding") && !k.equalsIgnoreCase("Content-Type")
                        && !k.equalsIgnoreCase("Cache-Control") && !k.equalsIgnoreCase("ETag")) {
                    headers.put(k, h.getValue().get(0));
                }
            }
            headers.put("Cache-Control", "no-store");
            return new WebResourceResponse("text/html", "utf-8", 200, "OK", headers,
                    new ByteArrayInputStream(html.getBytes("UTF-8")));
        } finally {
            c.disconnect();
        }
    }

    static String inject(String html, String viewport) {
        if (viewport != null) {
            html = VIEWPORT.matcher(html).replaceFirst(
                    Matcher.quoteReplacement("<meta name=\"viewport\" content=\"" + viewport + "\">"));
        }
        return HEAD.matcher(html).replaceFirst("$0<script src=\"" + SHELL + "\"></script>");
    }
}
