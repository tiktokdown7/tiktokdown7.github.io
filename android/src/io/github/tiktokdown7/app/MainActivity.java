package io.github.tiktokdown7.app;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.*;
import android.widget.FrameLayout;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.*;
import org.json.*;

/** 화면은 웹페이지(app/index.html), 접속과 저장은 이 클래스가 휴대폰에서 직접 한다. */
public class MainActivity extends Activity {
  static final String HOME = "https://tiktokdown7.github.io/app/", LOCAL = "file:///android_asset/index.html";
  static final String UA = "Mozilla/5.0 (Linux; Android 14; SM-S918N) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36";
  static final String[] SITES = {"tikwm.com", "tiktok.com", "douyin.com", "iesdouyin.com", "amemv.com", "snssdk.com", "xhslink.com", "xhslink.cn", "xiaohongshu.com", "rednote.com", "instagram.com", "douyin-down7.vanillas2ky7.workers.dev"};
  static final Pattern MEDIA = Pattern.compile("^https://[\\w.-]*(?:tiktok|tiktokcdn|tiktokcdn-us|tiktokcdn-eu|tiktokv)\\.com/[^?]*(?:video/tos/|aweme/v1/play)");
  final ExecutorService pool = Executors.newCachedThreadPool();
  Page web;
  boolean exiting, working;
  /** 받는 동안에는 화면 밖에서도 보이는 것으로 해 둔다. 안 그러면 웹뷰가 타이머를 1분에 한 번꼴로 늦춘다. */
  class Page extends WebView {
    int real = VISIBLE;
    Page() { super(MainActivity.this); }
    @Override protected void onWindowVisibilityChanged(int v) { real = v; super.onWindowVisibilityChanged(working ? VISIBLE : v); }
    void sync() { super.onWindowVisibilityChanged(working ? VISIBLE : real); }
  }
  void work(boolean on, int percent, String text) {
    if (isDestroyed()) return;
    boolean moved = Work.percent != percent || !Work.text.equals(text); Work.percent = percent; Work.text = text;
    if (on == working) { if (on && moved) Work.show(this); return; }
    Intent i = new Intent(this, Work.class); working = on; web.sync();
    if (!on) { stopService(i); return; }
    if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
    try { startService(i); } catch (IllegalStateException e) { }   // 알림을 못 띄워도 받는 것은 그대로 한다
  }
  @Override public void onRequestPermissionsResult(int c, String[] p, int[] r) { if (working && r.length > 0 && r[0] == PackageManager.PERMISSION_GRANTED) Work.show(this); }
  String shared = "";
  final Map<String, Getter> tasks = new ConcurrentHashMap<>();   // 멈춘 것까지 포함해 받는 중인 영상

  @Override protected void onCreate(Bundle b) {
    super.onCreate(b);
    File[] old = getCacheDir().listFiles((d, n) -> n.startsWith("video") || n.startsWith("small")); if (old != null) for (File f : old) f.delete();
    File[] shots = new File(getCacheDir(), "shots").listFiles(); if (shots != null) for (File d : shots) { File[] in = d.listFiles(); if (in != null) for (File f : in) f.delete(); d.delete(); }
    web = new Page();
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
    FrameLayout box = new FrameLayout(this); box.addView(web); setContentView(box);
    // 예전 버전이 다른 브라우저 이름으로 만들어 둔 방문 기록이 남아 있으면 처음 한 번만 비우고 새로 시작한다
    android.content.SharedPreferences p = getSharedPreferences("app", 0);
    if (p.getInt("jar", 0) < 1) { CookieManager.getInstance().removeAllCookies(null); p.edit().putInt("jar", 1).apply(); }
    take(getIntent());
    web.loadUrl(HOME);
  }
  @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); take(i); web.evaluateJavascript("window.onShared&&onShared()", null); }
  @Override protected void onDestroy() { stopService(new Intent(this, Work.class)); pool.shutdownNow(); web.destroy(); super.onDestroy(); if (exiting) System.exit(0); }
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
    @JavascriptInterface public int version() { return 14; }
    /** 받는 동안 true. 다른 앱을 쓰거나 화면을 꺼도 계속 받게 한다. */
    @JavascriptInterface public void work(boolean on, int done, int total) { work2(on, total > 0 ? done * 100 / total : -1, total + "개 중 " + done + "개 저장됨"); }
    /** percent: 전체 용량 가운데 받은 비율(모르면 -1), text: 알림에 적을 말 */
    @JavascriptInterface public void work2(boolean on, int percent, String text) { runOnUiThread(() -> MainActivity.this.work(on, percent, text)); }
    /** 입력칸 내용. 웹 저장소는 앱이 갑자기 꺼지면 늦게 적힐 수 있어 따로 둔다. 저장한 적이 없으면 null. */
    @JavascriptInterface public String saved() { return getSharedPreferences("app", 0).getString("text", null); }
    @JavascriptInterface public void keep(String t) { getSharedPreferences("app", 0).edit().putString("text", t).apply(); }
    @JavascriptInterface public void exit(String t) {
      getSharedPreferences("app", 0).edit().putString("text", t).commit();
      for (Getter g : tasks.values()) g.stop = true;
      runOnUiThread(() -> { exiting = true; finishAndRemoveTask(); });
    }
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
    @JavascriptInterface public void page(String id, String url) { page2(id, url, false, 15000); }
    @JavascriptInterface public void page2(String id, String url, boolean desktop, int ms) { page3(id, url, desktop, ms, "__INITIAL_STATE__|playAddr", false); }
    @JavascriptInterface public void page3(String id, String url, boolean desktop, int ms, String need, boolean play) { runOnUiThread(() -> readPage(id, url, desktop, ms, need, play)); }
    /** 페이지를 열어 두고 js(마지막인지) 가 null 이 아닌 값을 줄 때까지 0.5초마다 물어본다. */
    @JavascriptInterface public void page4(String id, String url, String ua, int ms, String js) { runOnUiThread(() -> watchPage(id, url, ua, ms, js)); }
    @JavascriptInterface public void film(String id, String key, String url, String ua, int ms, String js) { runOnUiThread(() -> filmPage(id, key, url, ua, ms, js)); }
    @JavascriptInterface public void download(String id, String groups, String name, String referer) { download2(id, groups, name, referer, "", ""); }
    @JavascriptInterface public void download2(String id, String groups, String name, String referer, String cookie, String ua) { download3(id, id, groups, name, referer, cookie, ua, 4); }
    /** 같은 key 로 다시 부르면 받던 곳부터 잇는다. */
    @JavascriptInterface public void download3(String id, String key, String groups, String name, String referer, String cookie, String ua, int lines) { download4(id, key, groups, name, referer, cookie, ua, lines, -1); }
    /** shrink: 이 번째 묶음(샤오홍슈 원본)을 받았으면 1080p 로 줄여서 저장한다. 없으면 -1 */
    @JavascriptInterface public void download4(String id, String key, String groups, String name, String referer, String cookie, String ua, int lines, int shrink) {
      try {
        Getter g = tasks.get(key);
        if (g == null) tasks.put(key, g = new Getter(File.createTempFile("video", ".mp4", getCacheDir()), pool));
        g.stop = false; final Getter t = g;
        pool.execute(() -> { try { emit(id, save(id, key, t, new JSONArray(groups), name, referer, cookie, ua, lines, shrink)); } catch (Throwable e) { emit(id, obj("error", msg(e))); } });
      } catch (IOException e) { emit(id, obj("error", msg(e))); }
    }
    /** 영상을 받아 말소리만 꺼내 둔다. 갤러리에는 저장하지 않는다. -> {done, parts} */
    @JavascriptInterface public void speech(String id, String key, String groups, String referer, String cookie, String ua, int lines) { download4(id, key, groups, "", referer, cookie, ua, lines, VOICE); }
    /** 갤러리에서 고른 영상의 말소리를 꺼내 둔다. */
    @JavascriptInterface public void pick(String id, String key) { runOnUiThread(() -> {
      picking = new String[]{id, key};
      try { startActivityForResult(new Intent(Intent.ACTION_GET_CONTENT).setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"video/*", "audio/*"}).addCategory(Intent.CATEGORY_OPENABLE), 7); }
      catch (ActivityNotFoundException e) { picking = null; emit(id, obj("error", msg(e))); }
    }); }
    /** 꺼내 둔 말소리의 n 번째 조각을 받아쓰기 서버로 보낸다. */
    @JavascriptInterface public void hear(String id, String key, int n, String query) {
      pool.execute(() -> { try {
        List<byte[]> l = voices.get(key); if (l == null) throw new IOException("gone");
        HttpURLConnection c = open("https://douyin-down7.vanillas2ky7.workers.dev/speech?" + query, "");
        try {
          c.setReadTimeout(90000); c.setDoOutput(true); c.setRequestProperty("Content-Type", "text/plain"); byte[] b = android.util.Base64.encode(l.get(n), android.util.Base64.NO_WRAP); c.setFixedLengthStreamingMode(b.length);
          try (OutputStream o = c.getOutputStream()) { o.write(b); }
          int st = c.getResponseCode(); InputStream in = st >= 400 ? c.getErrorStream() : c.getInputStream(); ByteArrayOutputStream o = new ByteArrayOutputStream(); byte[] q = new byte[8192]; int k; if (in != null) while ((k = in.read(q)) > 0) o.write(q, 0, k);
          emit(id, obj("status", st, "body", o.toString("UTF-8")));
        } finally { c.disconnect(); }
      } catch (Throwable e) { emit(id, obj("error", msg(e))); } });
    }
    /** 화면 글자를 다 읽을 때까지 기다렸다가 돌려준다. 그사이 {got:퍼센트} 를 알린다 */
    @JavascriptInterface public void screen(String id, String key) {
      java.util.concurrent.Future<JSONObject> l = looks.get(key); Screen s = screens.get(key); if (l == null || s == null) { emit(id, obj("error", "gone")); return; }
      s.tell = p -> emit(id, obj("got", p));
      pool.execute(() -> { try { JSONObject r = l.get(); s.tell = null; emit(id, r.put("done", true)); } catch (Throwable e) { s.tell = null; emit(id, obj("error", msg(e.getCause() != null ? e.getCause() : e))); } });
    }
    @JavascriptInterface public void mute(String key) { voices.remove(key); looks.remove(key); Screen s = screens.remove(key); if (s != null) { s.stop = true; pool.execute(s::wipe); } }
    /** 봐 둔 장면에서 자막 띠를 잘라 번호를 붙여 한 장에 모은다 -> {image: base64 JPEG} */
    @JavascriptInterface public void sheet(String id, String key, String want) {
      Screen s = screens.get(key); pool.execute(() -> { try { if (s == null) throw new IOException("gone"); emit(id, obj("image", android.util.Base64.encodeToString(s.sheet(new JSONArray(want)), android.util.Base64.NO_WRAP), "done", true)); } catch (Throwable e) { emit(id, obj("error", msg(e))); } });
    }
    @JavascriptInterface public void halt(String key) { Getter g = tasks.get(key); if (g != null) { g.stop = true; pool.execute(g::halt); } }
    @JavascriptInterface public void drop(String key) { Getter g = tasks.remove(key); if (g != null) { g.stop = true; pool.execute(() -> { g.halt(); g.file.delete(); }); } }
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

  /** 일반 브라우저처럼 페이지를 열어 그 안의 정보를 읽는다. 이 창에는 Native 를 연결하지 않는다.
   *  need 정규식에 맞는 내용이 나타날 때까지 기다린다. play 면 재생기가 실제로 부르는 영상 주소를 잡는다. */
  void readPage(String id, String url, boolean desktop, int ms, String need, boolean play) {
    final WebView w = new Page(); final List<String> media = Collections.synchronizedList(new ArrayList<>());
    final Pattern want = Pattern.compile(need);
    WebSettings s = w.getSettings();
    s.setJavaScriptEnabled(true); s.setDomStorageEnabled(true); s.setBlockNetworkImage(true); s.setMediaPlaybackRequiresUserGesture(!play);
    w.setWebViewClient(new WebViewClient() {
      @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) { return !"https".equals(r.getUrl().getScheme()) || !site(String.valueOf(r.getUrl().getHost())); }
      @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
        String u = r.getUrl().toString();
        // 화면 장식용 동영상은 다른 곳(ttwstatic)에서 오므로 걸리지 않는다
        if (MEDIA.matcher(u).find() && !media.contains(u)) media.add(u);
        return null;
      }
    });
    if (desktop) s.setUserAgentString(s.getUserAgentString().replaceFirst("\\([^)]*\\)", "(X11; Linux x86_64)").replace("Version/4.0 ", "").replace(" Mobile", ""));   // 브라우저의 'PC 버전으로 보기'와 같다
    final ViewGroup box = (ViewGroup) web.getParent();
    box.addView(w, 0, new ViewGroup.LayoutParams(720, 1280));   // 화면 뒤에 둔다
    w.loadUrl(url.replaceFirst("^http:", "https:"));
    final long end = System.currentTimeMillis() + ms;
    final String js = "(()=>{const s=[...document.scripts].find(x=>x.id==='__UNIVERSAL_DATA_FOR_REHYDRATION__'||x.id==='__FRONTITY_CONNECT_STATE__'||x.textContent.includes('window.__INITIAL_STATE__'));return {url:location.href,title:document.title,ua:navigator.userAgent,body:s?(s.id?s.textContent:'<script>'+s.textContent+'</script>'):''}})()";
    web.postDelayed(new Runnable() { public void run() {
      if (isDestroyed()) return;
      w.evaluateJavascript(js, v -> {
        boolean ok = play ? !media.isEmpty() : v != null && want.matcher(v).find(), bad = v != null && v.contains("website-login");
        if (ok || bad || System.currentTimeMillis() > end) {
          String k = CookieManager.getInstance().getCookie(String.valueOf(w.getUrl())); box.removeView(w); w.destroy();
          emit(id, v == null || v.equals("null") ? "{\"error\":\"timeout\"}" : "Object.assign(" + v + ",{cookie:" + JSONObject.quote(k == null ? "" : k) + ",media:" + new JSONArray(new ArrayList<>(media)) + "})");
        }
        else web.postDelayed(this, 500);
      });
    } }, 900);
  }

  /** 페이지가 나중에 채우는 정보까지 읽는다. 이 창에도 Native 는 연결하지 않는다. */
  void watchPage(String id, String url, String ua, int ms, String js) {
    final WebView w = new Page(); WebSettings s = w.getSettings();
    s.setJavaScriptEnabled(true); s.setDomStorageEnabled(true); s.setBlockNetworkImage(true); s.setMediaPlaybackRequiresUserGesture(true);
    if (!ua.isEmpty()) s.setUserAgentString(ua);
    s.setUseWideViewPort(true); s.setLoadWithOverviewMode(true); s.setCacheMode(WebSettings.LOAD_NO_CACHE); s.setSupportMultipleWindows(true);
    w.setWebViewClient(new WebViewClient() {
      @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) { return !"https".equals(r.getUrl().getScheme()) || !site(String.valueOf(r.getUrl().getHost())); }
    });
    final ViewGroup box = (ViewGroup) web.getParent();
    box.addView(w, 0, new ViewGroup.LayoutParams(1280, 1280));
    w.loadUrl(url.replaceFirst("^http:", "https:"));
    final long end = System.currentTimeMillis() + ms;
    web.postDelayed(new Runnable() { public void run() {
      if (isDestroyed()) return;
      final boolean last = System.currentTimeMillis() > end;
      w.evaluateJavascript("(" + js + ")(" + last + ")", v -> {
        boolean ok = v != null && !v.equals("null");
        if (ok || last) { box.removeView(w); w.destroy(); emit(id, ok ? "{\"value\":" + v + "}" : "{\"error\":\"timeout\"}"); }
        else web.postDelayed(this, 500);
      });
    } }, 700);
  }

  /** 페이지의 영상을 소리 없이 틀어 놓고, js 가 건네는 장면({img, at, all})의 글자를 차례로 읽고 소리(pcm)를 모은다. 영상은 내려받지 않는다.
   *  js(마지막인지, 밀린 장면 수)가 {end:true, ...} 를 주면 그 값에 읽은 글자(ko, zh)를 붙여 돌려준다. ms 동안 아무 소식이 없으면 끝낸다 */
  void filmPage(String id, String key, String url, String ua, int ms, String js) {
    final WebView w = new Page(); WebSettings s = w.getSettings();
    s.setJavaScriptEnabled(true); s.setDomStorageEnabled(true); s.setBlockNetworkImage(true); s.setMediaPlaybackRequiresUserGesture(false);   // 소리는 js 가 페이지를 열자마자 끈다
    if (!ua.isEmpty()) s.setUserAgentString(ua);
    s.setUseWideViewPort(true); s.setLoadWithOverviewMode(true); s.setCacheMode(WebSettings.LOAD_NO_CACHE); s.setSupportMultipleWindows(true);
    final String host = String.valueOf(Uri.parse(url).getHost());
    w.setWebViewClient(new WebViewClient() { @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) { return !host.equals(r.getUrl().getHost()); }
      @Override public void onPageStarted(WebView v, String u, android.graphics.Bitmap i) { v.evaluateJavascript("(" + js + ")(false,0)", null); } });
    final ViewGroup box = (ViewGroup) web.getParent(); box.addView(w, 0, new ViewGroup.LayoutParams(1280, 1280)); w.loadUrl(url);
    final Screen eye = new Screen(); eye.dir = shotDir(key); Screen was = screens.put(key, eye); if (was != null) was.wipe(); final Voice ear = new Voice(); final ExecutorService line = Executors.newSingleThreadExecutor(); final java.util.concurrent.atomic.AtomicInteger busy = new java.util.concurrent.atomic.AtomicInteger();
    final long[] end = {System.currentTimeMillis() + ms}; final long most = System.currentTimeMillis() + 1_500_000;
    eye.tell = p -> emit(id, obj("got", p));
    web.postDelayed(new Runnable() { public void run() {
      if (isDestroyed()) { eye.stop = true; line.shutdownNow(); return; }
      final boolean last = System.currentTimeMillis() > Math.min(end[0], most);
      w.evaluateJavascript("(" + js + ")(" + last + "," + busy.get() + ")", v -> {
        JSONObject o = null; try { if (v != null && v.startsWith("{")) o = new JSONObject(v); } catch (JSONException e) { }
        final JSONObject r = o; boolean over = last || r != null && r.optBoolean("end");
        if (r != null) end[0] = System.currentTimeMillis() + ms;
        if (r != null && r.has("pcm")) { ear.add(android.util.Base64.decode(r.optString("pcm"), android.util.Base64.DEFAULT)); r.remove("pcm"); }
        if (r != null && r.has("img")) { busy.incrementAndGet(); line.execute(() -> { try {
          byte[] b = android.util.Base64.decode(r.getString("img"), android.util.Base64.DEFAULT); android.graphics.Bitmap m = android.graphics.BitmapFactory.decodeByteArray(b, 0, b.length);
          if (m != null) eye.look(m, 0, r.getLong("at") * 1000, r.getLong("all") * 1000);
        } catch (Throwable e) { android.util.Log.w("Screen", e); } finally { busy.decrementAndGet(); } }); }
        if (!over) { web.postDelayed(this, 90); return; }
        box.removeView(w); w.destroy();
        line.execute(() -> { try { List<byte[]> l = ear.parts(); voices.put(key, l); JSONObject d = eye.done().put("parts", l.size()).put("starts", new JSONArray(ear.starts)); android.util.Log.i("Voice", "film " + r + " sound " + ear.total / 16 + "ms peak " + ear.peak); emit(id, d.put("value", r == null ? new JSONObject() : r).put("done", true)); } catch (Throwable e) { emit(id, obj("error", msg(e))); } });
        line.shutdown();
      });
    } }, 60);
  }

  static final int VOICE = -2;
  final Map<String, List<byte[]>> voices = new ConcurrentHashMap<>();
  String[] picking;
  /** 말소리를 꺼내는 동안 화면 글자도 함께 읽기 시작한다. 다 읽으면 gone 파일을 지운다 */
  JSONObject voice(String key, File f, Uri u, File gone) throws IOException {
    Screen s = new Screen(); s.dir = shotDir(key); Screen was = screens.put(key, s); if (was != null) was.wipe();
    looks.put(key, pool.submit(() -> { try { return s.read(this, f, u); } finally { if (gone != null) gone.delete(); } }));
    try {
      android.media.MediaExtractor x = new android.media.MediaExtractor(); try { if (f != null) x.setDataSource(f.getPath()); else x.setDataSource(this, u, null); } catch (IOException e) { x.release(); throw e; }
      Voice v = new Voice(); List<byte[]> l = v.cut(x); voices.put(key, l); return obj("done", true, "parts", l.size(), "starts", new JSONArray(v.starts));
    } catch (IOException | RuntimeException e) { s.stop = true; try { looks.remove(key).get(40, java.util.concurrent.TimeUnit.SECONDS); } catch (Exception x) { } throw e; }
  }
  File shotDir(String key) { return new File(new File(getCacheDir(), "shots"), key.replaceAll("[^\\w-]", "")); }
  final Map<String, Screen> screens = new ConcurrentHashMap<>();
  final Map<String, java.util.concurrent.Future<JSONObject>> looks = new ConcurrentHashMap<>();
  @Override protected void onActivityResult(int code, int result, Intent i) {
    super.onActivityResult(code, result, i); final String[] p = picking; if (code != 7 || p == null) return; picking = null;
    final Uri u = i == null ? null : i.getData(); if (result != RESULT_OK || u == null) { emit(p[0], obj("stopped", true)); return; }
    pool.execute(() -> { try {
      String name = ""; try (android.database.Cursor c = getContentResolver().query(u, new String[]{MediaStore.MediaColumns.DISPLAY_NAME}, null, null, null)) { if (c != null && c.moveToFirst()) name = String.valueOf(c.getString(0)); } catch (RuntimeException e) { }
      emit(p[0], obj("name", name, "got", 0, "total", 0));
      emit(p[0], voice(p[1], null, u, null).put("name", name));
    } catch (Throwable e) { emit(p[0], obj("error", msg(e))); } });
  }

  JSONObject save(String id, String key, Getter t, JSONArray groups, String name, String referer, String cookie, String ua, int lines, int shrink) throws Exception {
    String err = "no url";
    for (; t.group < groups.length(); t.group++) {
      JSONArray a = groups.getJSONArray(t.group); String[] urls = new String[a.length()];
      for (int i = 0; i < urls.length; i++) urls[i] = a.getString(i);
      if (urls.length == 0) continue;
      try {
        t.run(urls, lines, u -> {
          u = u.replaceFirst("^http:", "https:"); HttpURLConnection c = open(u, referer);
          // 틱톡 페이지에서 받은 쿠키는 틱톡 주소에만 보낸다
          if (!cookie.isEmpty() && new URL(u).getHost().endsWith(".tiktok.com")) { c.setRequestProperty("Cookie", cookie); if (!ua.isEmpty()) c.setRequestProperty("User-Agent", ua); }
          return c;
        }, (n, total) -> { if (total > 0) emit(id, obj("got", n, "total", total)); });
        JSONObject r = (shrink == VOICE ? voice(key, t.file, null, t.file) : t.group == shrink ? small(id, t, name) : publish(t.file, name)).put("via", t.via()).put("group", t.group).put("raw", t.file.length());
        tasks.remove(key, t); if (shrink != VOICE) t.file.delete(); return r;
      } catch (Exception e) {
        if (t.stop) return obj("stopped", true);
        err = msg(e); t.forget();
      }
    }
    tasks.remove(key, t); t.file.delete();
    return obj("error", err);
  }
  /** 원본을 1080p 로 줄여 저장한다. 줄이지 못하면 이미 받은 원본을 그대로 저장한다. */
  JSONObject small(String id, Getter t, String name) throws Exception {
    File out = File.createTempFile("small", ".mp4", getCacheDir()); String how = null, why = "";
    try {
      try { how = Shrink.run(t.file, out, () -> t.stop, p -> emit(id, obj("fit", p))); }
      catch (InterruptedException e) { throw e; }
      catch (Exception e) { why = msg(e); android.util.Log.w("Shrink", e); }
      if (t.stop) throw new InterruptedException();
      File f = how == null ? t.file : out;
      return publish(f, name).put("codec", how == null ? "" : how).put("side", Shrink.side(f)).put("why", why);
    } finally { out.delete(); }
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
}
