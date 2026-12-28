package io.github.tiktokdown7.app;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentValues;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.view.WindowManager;
import android.webkit.*;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.regex.*;
import org.json.*;

/** 화면은 웹페이지(app/index.html), 접속과 저장은 이 클래스가 휴대폰에서 직접 한다. */
public class MainActivity extends Activity {
  static final String HOME = "https://tiktokdown7.github.io/app/", LOCAL = "file:///android_asset/index.html";
  static final String UA = "Mozilla/5.0 (Linux; Android 14; SM-S918N) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36";
  static final String[] SITES = {"tikwm.com", "tiktok.com", "douyin.com", "iesdouyin.com", "amemv.com", "snssdk.com", "xhslink.com", "xhslink.cn", "xiaohongshu.com", "rednote.com", "douyin-down7.vanillas2ky7.workers.dev"};
  static final int PART = 4 << 20;
  final ExecutorService pool = Executors.newCachedThreadPool();
  WebView web;
  String shared = "";

  @Override protected void onCreate(Bundle b) {
    super.onCreate(b);
    web = new WebView(this);
    web.setBackgroundColor(0xff0d0d10);
    WebSettings s = web.getSettings();
    s.setJavaScriptEnabled(true); s.setDomStorageEnabled(true); s.setTextZoom(100);
    web.addJavascriptInterface(new Bridge(), "Native");
    web.setWebViewClient(new WebViewClient() {
      @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
        if (r.getUrl().toString().startsWith(HOME)) return false;
        view(r.getUrl()); return true;   // 다른 사이트는 이 창에서 절대 열지 않는다
      }
      @Override public void onReceivedError(WebView v, WebResourceRequest r, WebResourceError e) { if (r.isForMainFrame()) v.loadUrl(LOCAL); }
      @Override public void onReceivedHttpError(WebView v, WebResourceRequest r, WebResourceResponse e) { if (r.isForMainFrame()) v.loadUrl(LOCAL); }
    });
    setContentView(web);
    take(getIntent());
    web.loadUrl(HOME);
  }
  @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); take(i); web.evaluateJavascript("window.onShared&&onShared()", null); }
  @Override protected void onDestroy() { pool.shutdownNow(); web.destroy(); super.onDestroy(); }
  @Override public void onBackPressed() { moveTaskToBack(true); }

  void take(Intent i) {
    if (i != null && Intent.ACTION_SEND.equals(i.getAction())) { String t = i.getStringExtra(Intent.EXTRA_TEXT); if (t != null) synchronized (this) { shared += t + "\n"; } }
  }
  void view(Uri u) { try { startActivity(new Intent(Intent.ACTION_VIEW, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK)); } catch (Exception e) { } }
  void emit(String id, String json) { runOnUiThread(() -> web.evaluateJavascript("window.__n&&__n(" + JSONObject.quote(id) + "," + json + ")", null)); }
  void emit(String id, JSONObject o) { emit(id, o.toString()); }
  static JSONObject obj(Object... kv) { JSONObject o = new JSONObject(); try { for (int i = 0; i < kv.length; i += 2) o.put((String) kv[i], kv[i + 1]); } catch (JSONException e) { } return o; }
  static String msg(Throwable e) { return e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage()); }
  static boolean site(String host) { for (String h : SITES) if (host.equals(h) || host.endsWith("." + h)) return true; return false; }

  static HttpURLConnection open(String url, String referer) throws IOException {
    URL u = new URL(url);
    if (!u.getProtocol().equals("https")) throw new IOException("https only");
    HttpURLConnection c = (HttpURLConnection) u.openConnection();
    c.setConnectTimeout(8000); c.setReadTimeout(9000); c.setInstanceFollowRedirects(false);
    c.setRequestProperty("User-Agent", UA);
    c.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9,ko;q=0.8");
    if (referer != null && !referer.isEmpty()) c.setRequestProperty("Referer", referer);
    return c;
  }

  public class Bridge {
    @JavascriptInterface public int version() { return 2; }
    @JavascriptInterface public void copy(String t) { runOnUiThread(() -> ((ClipboardManager) getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("link", t))); }
    @JavascriptInterface public String shared() { synchronized (MainActivity.this) { String t = shared; shared = ""; return t; } }
    @JavascriptInterface public String clip() {
      try { ClipboardManager m = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE); return m.hasPrimaryClip() ? String.valueOf(m.getPrimaryClip().getItemAt(0).coerceToText(MainActivity.this)) : ""; } catch (Exception e) { return ""; }
    }
    @JavascriptInterface public void keepOn(boolean on) { runOnUiThread(() -> { if (on) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); }); }
    @JavascriptInterface public void play(String uri) { if (uri.startsWith("content://media/")) runOnUiThread(() -> view(Uri.parse(uri))); }
    /** body 가 있으면 POST. stop 정규식에 맞는 주소로 넘어가면 열지 않고 그 주소만 돌려준다. */
    @JavascriptInterface public void http(String id, String url, String body, String referer, String stop) {
      pool.execute(() -> { try { emit(id, request(url, body, referer, stop)); } catch (Throwable e) { emit(id, obj("error", msg(e))); } });
    }
    @JavascriptInterface public void page(String id, String url) { runOnUiThread(() -> readPage(id, url)); }
    @JavascriptInterface public void download(String id, String groups, String name, String referer) { download2(id, groups, name, referer, "", ""); }
    @JavascriptInterface public void download2(String id, String groups, String name, String referer, String cookie, String ua) {
      pool.execute(() -> { try { emit(id, save(id, new JSONArray(groups), name, referer, cookie, ua)); } catch (Throwable e) { emit(id, obj("error", msg(e))); } });
    }
  }

  JSONObject request(String url, String body, String referer, String stop) throws Exception {
    Map<String, String> jar = new LinkedHashMap<>();
    for (int hop = 0; hop < 8; hop++) {
      url = url.replaceFirst("^http:", "https:");
      if (!site(new URL(url).getHost())) return obj("status", 0, "url", url, "body", "", "error", "left site");
      if (!stop.isEmpty() && Pattern.compile(stop).matcher(url).find()) return obj("status", 200, "url", url, "body", "");
      HttpURLConnection c = open(url, referer);
      if (!jar.isEmpty()) { StringBuilder k = new StringBuilder(); for (Map.Entry<String, String> e : jar.entrySet()) k.append(e.getKey()).append('=').append(e.getValue()).append("; "); c.setRequestProperty("Cookie", k.toString()); }
      if (!body.isEmpty() && hop == 0) { c.setDoOutput(true); try (OutputStream o = c.getOutputStream()) { o.write(body.getBytes(StandardCharsets.UTF_8)); } }
      try {
        int st = c.getResponseCode();
        String to = c.getHeaderField("Location");
        if (st >= 300 && st < 400 && to != null) {
          List<String> set = c.getHeaderFields().get("Set-Cookie");
          if (set != null) for (String x : set) { String kv = x.split(";")[0]; int i = kv.indexOf('='); if (i > 0) jar.put(kv.substring(0, i), kv.substring(i + 1)); }
          String next = new URL(new URL(url), to).toString();
          if (!base(next).equals(base(url))) jar.clear();
          url = next; continue;
        }
        InputStream in = st >= 400 ? c.getErrorStream() : c.getInputStream();
        ByteArrayOutputStream o = new ByteArrayOutputStream(); byte[] buf = new byte[16384]; int n;
        if (in != null) while ((n = in.read(buf)) > 0 && o.size() < 6 << 20) o.write(buf, 0, n);
        return obj("status", st, "url", url, "body", o.toString("UTF-8"));
      } finally { c.disconnect(); }
    }
    return obj("error", "too many redirects");
  }
  static String base(String u) throws IOException { String[] p = new URL(u).getHost().split("\\."); return p.length < 2 ? u : p[p.length - 2] + "." + p[p.length - 1]; }

  /** 일반 브라우저처럼 페이지를 열어 그 안의 정보를 읽는다. 이 창에는 Native 를 연결하지 않는다. */
  void readPage(String id, String url) {
    WebView w = new WebView(this);
    w.getSettings().setJavaScriptEnabled(true); w.getSettings().setDomStorageEnabled(true); w.getSettings().setBlockNetworkImage(true); w.getSettings().setMediaPlaybackRequiresUserGesture(true);
    w.setWebViewClient(new WebViewClient() { @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) { return !"https".equals(r.getUrl().getScheme()) || !site(String.valueOf(r.getUrl().getHost())); } });
    w.loadUrl(url.replaceFirst("^http:", "https:"));
    final long end = System.currentTimeMillis() + 15000;
    final String js = "(()=>{const s=[...document.scripts].find(x=>x.id==='__UNIVERSAL_DATA_FOR_REHYDRATION__'||x.textContent.includes('window.__INITIAL_STATE__')),v=document.querySelector('video'),m=v&&(v.currentSrc||v.src)||'';return {url:location.href,ua:navigator.userAgent,video:m.startsWith('https')?m:'',body:s?(s.id?s.textContent:'<script>'+s.textContent+'</script>'):''}})()";
    web.postDelayed(new Runnable() { public void run() {
      if (isDestroyed()) return;
      w.evaluateJavascript(js, v -> {
        boolean ok = v != null && (v.contains("__INITIAL_STATE__") || v.contains("itemStruct") || v.contains("\"video\":\"https")), bad = v != null && v.contains("website-login");
        if (ok || bad || System.currentTimeMillis() > end) {
          String k = CookieManager.getInstance().getCookie(String.valueOf(w.getUrl())); w.destroy();
          emit(id, v == null || v.equals("null") ? "{\"error\":\"timeout\"}" : "Object.assign(" + v + ",{cookie:" + JSONObject.quote(k == null ? "" : k) + "})");
        }
        else web.postDelayed(this, 700);
      });
    } }, 1200);
  }

  JSONObject save(String id, JSONArray groups, String name, String referer, String cookie, String ua) throws Exception {
    File tmp = File.createTempFile("video", ".mp4", getCacheDir());
    String err = "no url";
    try {
      for (int g = 0; g < groups.length(); g++) {
        JSONArray a = groups.getJSONArray(g); String[] urls = new String[a.length()];
        for (int i = 0; i < urls.length; i++) urls[i] = a.getString(i).replaceFirst("^http:", "https:");
        if (urls.length == 0) continue;
        try { new Fetch(id, urls, referer, tmp, cookie, ua).run(); return publish(tmp, name); } catch (Exception e) { err = msg(e); }
      }
      return obj("error", err);
    } finally { tmp.delete(); }
  }
  JSONObject publish(File f, String name) throws Exception {
    byte[] h = new byte[12];
    try (DataInputStream d = new DataInputStream(new FileInputStream(f))) { d.readFully(h); }
    if (!new String(h, 4, 4, StandardCharsets.ISO_8859_1).equals("ftyp")) throw new IOException("not a video");
    ContentValues v = new ContentValues();
    v.put(MediaStore.Video.Media.DISPLAY_NAME, name); v.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
    v.put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/일괄다운로드"); v.put(MediaStore.Video.Media.IS_PENDING, 1);
    Uri u = getContentResolver().insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, v);
    if (u == null) throw new IOException("gallery");
    try (InputStream in = new FileInputStream(f); OutputStream o = getContentResolver().openOutputStream(u)) { byte[] b = new byte[1 << 16]; int n; while ((n = in.read(b)) > 0) o.write(b, 0, n); }
    catch (Exception e) { getContentResolver().delete(u, null, null); throw e; }
    v.clear(); v.put(MediaStore.Video.Media.IS_PENDING, 0); getContentResolver().update(u, v, null, null);
    return obj("done", true, "uri", u.toString(), "size", f.length());
  }

  /** 같은 파일을 가진 주소들에서 조각을 나눠 받는다. 끊기거나 느리면 받은 곳부터 다른 주소로 잇는다. */
  class Fetch {
    final String id, ref, cookie, ua; final String[] urls; final File out;
    final AtomicLong got = new AtomicLong(); volatile long total = -1; volatile boolean whole; volatile long shown;
    Fetch(String id, String[] urls, String ref, File out, String cookie, String ua) { this.cookie = cookie; this.ua = ua; this.id = id; this.urls = urls; this.ref = ref; this.out = out; }
    void run() throws Exception {
      try (RandomAccessFile f = new RandomAccessFile(out, "rw")) {
        f.setLength(0); part(f, 0);
        if (!whole) {
          int n = (int) ((total + PART - 1) / PART); AtomicInteger next = new AtomicInteger(1); List<Future<?>> l = new ArrayList<>();
          for (int t = 0; t < Math.min(4, n - 1); t++) l.add(pool.submit(() -> { int k; while ((k = next.getAndIncrement()) < n) part(f, k); return null; }));
          Exception bad = null;
          for (Future<?> x : l) try { x.get(); } catch (ExecutionException e) { next.set(n); bad = new IOException(msg(e.getCause())); }
          if (bad != null) throw bad;
        }
        if (total > 0 && f.length() != total) throw new IOException("size");
      }
    }
    void part(RandomAccessFile f, int k) throws Exception {
      long from = (long) k * PART, have = 0; Exception last = null;
      for (int a = 0; a < 8; a++) {
        long want = total > 0 ? Math.min(PART, total - from) : PART;
        if (total > 0 && have >= want) return;
        if (a >= urls.length) Thread.sleep(500);
        HttpURLConnection c = null;
        try {
          String u = urls[(k + a) % urls.length];
          for (int hop = 0; ; hop++) {
            c = open(u, ref);
            // 틱톡 페이지에서 받은 쿠키는 틱톡 주소에만 보낸다
            if (!cookie.isEmpty() && new URL(u).getHost().endsWith(".tiktok.com")) { c.setRequestProperty("Cookie", cookie); if (!ua.isEmpty()) c.setRequestProperty("User-Agent", ua); }
            c.setRequestProperty("Accept-Encoding", "identity"); c.setRequestProperty("Range", "bytes=" + (from + have) + "-" + (from + want - 1));
            int st = c.getResponseCode(); String to = c.getHeaderField("Location");
            if (st < 300 || st >= 400 || to == null) break;
            c.disconnect(); if (hop > 5) throw new IOException("redirects");
            u = new URL(new URL(u), to).toString().replaceFirst("^http:", "https:");
          }
          int st = c.getResponseCode(); String type = String.valueOf(c.getContentType());
          if (type.startsWith("text/") || type.contains("json")) throw new IOException("HTTP " + st + " " + type);
          if (st == 206) {
            Matcher m = Pattern.compile("bytes (\\d+)-\\d+/(\\d+)").matcher(String.valueOf(c.getHeaderField("Content-Range")));
            if (!m.find() || Long.parseLong(m.group(1)) != from + have) throw new IOException("range");
            long t = Long.parseLong(m.group(2)); if (total > 0 && t != total) throw new IOException("other file"); total = t;
          } else if (st == 200 && k == 0) { whole = true; have = 0; got.set(0); f.setLength(0); total = c.getContentLengthLong(); }
          else throw new IOException("HTTP " + st);
          long t0 = System.currentTimeMillis(), n0 = have; byte[] b = new byte[1 << 15]; int n;
          try (InputStream in = c.getInputStream()) {
            while ((n = in.read(b)) > 0) {
              synchronized (f) { f.seek(from + have); f.write(b, 0, n); }
              have += n; show(got.addAndGet(n));
              long ms = System.currentTimeMillis() - t0;
              if (!whole && urls.length > 1 && a < 4 && ms > 4000 && (have - n0) * 1000 / ms < 120000) throw new IOException("slow");
            }
          }
          if (whole) { if (total > 0 && have != total) throw new IOException("cut"); return; }
        } catch (IOException e) { last = e; } finally { if (c != null) c.disconnect(); }
        if (!whole && total > 0 && have >= Math.min(PART, total - from)) return;
      }
      throw last != null ? last : new IOException("part");
    }
    void show(long n) { long now = System.currentTimeMillis(); if (total > 0 && now - shown > 200) { shown = now; emit(id, obj("got", n, "total", total)); } }
  }
}
