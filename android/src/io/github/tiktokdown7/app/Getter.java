package io.github.tiktokdown7.app;

import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.regex.*;

/** 영상 하나를 받는다. 조각으로 나눠 받고, 멈추면 받은 만큼 기억했다가 이어받는다.
 *  연결은 끊지 않고 다음 조각에 다시 쓴다. 받는 동안 줄마다 속도를 재서 유난히 느린 줄은 버리고 빠른 서버로 옮긴다. */
final class Getter {
  static final int SMALL = 512 << 10, BIG = 4 << 20, PROBE = 192 << 10, WAIT = 5000;
  static final Pattern RANGE = Pattern.compile("bytes (\\d+)-\\d+/(\\d+)");
  interface Net { HttpURLConnection open(String url) throws IOException; }
  interface Show { void at(long got, long total); }
  static final class Stopped extends IOException { }
  static final class Slow extends IOException { }
  /** 줄 하나: 지금 속도(바이트/초)와 잰 때 */
  static final class Line { volatile double rate; volatile long at; }

  final File file; final ExecutorService pool;
  int group;                     // 지금 받고 있는 후보 (화질별 묶음)
  volatile long total = -1;
  volatile long[] have;          // 조각마다 받은 양
  volatile boolean stop, whole;  // whole: 서버가 이어받기를 지원하지 않음
  private int part = SMALL;      // 조각 크기. 작은 영상도 여러 줄로 받도록 전체 크기에 맞춘다
  private volatile int good = 1; // 앞에서부터 이만큼은 처음 재 봤을 때 빨랐던 서버
  final AtomicLong got = new AtomicLong();
  final Map<String, AtomicLong> from = new ConcurrentHashMap<>();        // 서버마다 받은 양
  private final Map<String, double[]> peak = new ConcurrentHashMap<>();  // 서버마다 {최근 좋았던 속도, 잰 때}
  private volatile Line[] lanes = new Line[0];
  private final Set<HttpURLConnection> live = ConcurrentHashMap.newKeySet();
  private volatile long shown;
  private Net net; private Show show;

  Getter(File file, ExecutorService pool) { this.file = file; this.pool = pool; }
  void halt() { stop = true; for (HttpURLConnection c : live) c.disconnect(); }
  void forget() { total = -1; have = null; whole = false; got.set(0); peak.clear(); from.clear(); }
  private void check() throws Stopped { if (stop) throw new Stopped(); }

  void run(String[] urls, int lines, Net net, Show show) throws Exception {
    this.net = net; this.show = show;
    if (whole) forget();
    boolean resume = have != null;
    peak.clear(); good = 1;
    if (urls.length > 1 || resume) urls = rank(urls, resume);
    check();
    try (RandomAccessFile f = new RandomAccessFile(file, "rw")) {
      if (have == null) { f.setLength(0); if (total > 0) have = new long[count()]; else first(f, urls); }
      if (whole) return;
      final String[] u = urls; int n = have.length; AtomicInteger next = new AtomicInteger(); List<Future<?>> l = new ArrayList<>();
      lanes = new Line[Math.min(lines, n)]; for (int t = 0; t < lanes.length; t++) lanes[t] = new Line();
      for (int t = 0; t < lanes.length; t++) { final int me = t; l.add(pool.submit(() -> { int k; while ((k = next.getAndIncrement()) < n) part(f, u, k, lanes[me], me); lanes[me].at = 0; return null; })); }
      Exception bad = null;
      for (Future<?> x : l) try { x.get(); } catch (ExecutionException e) { next.set(n); if (bad == null || e.getCause() instanceof Stopped) bad = (Exception) e.getCause(); }
      check();
      if (bad != null) throw bad;
      if (f.length() != total) throw new IOException("size");
    }
  }
  private int count() { part = (int) Math.max(SMALL, Math.min(BIG, total / 16)); return (int) ((total + part - 1) / part); }
  private long size(int k) { return Math.min(part, total - (long) k * part); }

  /** 후보 서버에서 조금씩 받아 보고 빠른 순서로 세운다. 이어받을 때는 같은 파일인지도 확인한다. */
  private String[] rank(String[] urls, boolean resume) throws Exception {
    final class Try { String url; long total, ms; }
    CompletionService<Try> l = new ExecutorCompletionService<>(pool); Set<String> dead = ConcurrentHashMap.newKeySet();
    for (String u : urls) l.submit(() -> {
      Try t = new Try(); t.url = u; long t0 = System.nanoTime();
      HttpURLConnection c;
      try { c = get(u, 0, PROBE - 1); } catch (IOException e) { dead.add(u); throw e; }
      try {
        Matcher m = RANGE.matcher(String.valueOf(c.getHeaderField("Content-Range")));
        if (c.getResponseCode() != 206 || !m.find()) throw new IOException("no range");
        t.total = Long.parseLong(m.group(2));
        try (InputStream in = c.getInputStream()) { byte[] b = new byte[1 << 14]; while (in.read(b) > 0) check(); }   // 끝까지 읽은 연결은 끊지 않고 다시 쓴다
        t.ms = (System.nanoTime() - t0) / 1000000; return t;
      } catch (Exception e) { shut(c); throw e; } finally { live.remove(c); }
    });
    List<Try> ok = new ArrayList<>(); long end = System.nanoTime() + 7000000000L;
    for (int i = 0; i < urls.length; i++) {
      Future<Try> x = l.poll(Math.max(1, end - System.nanoTime()), TimeUnit.NANOSECONDS);
      if (x == null) break;
      // 하나가 끝나면 나머지는 조금만 더 기다린다. 느린 서버를 끝까지 재지 않는다
      try { Try t = x.get(); ok.add(t); end = Math.min(end, System.nanoTime() + Math.max(400, t.ms / 2) * 1000000L); } catch (ExecutionException e) { }
    }
    check();
    for (HttpURLConnection c : live) c.disconnect();
    if (ok.isEmpty()) { if (resume) forget(); return urls; }
    ok.sort((a, b) -> Long.compare(a.ms, b.ms));
    long want = ok.get(0).total;
    if (resume && total > 0) { boolean same = false; for (Try t : ok) same |= t.total == total; if (same) want = total; else forget(); }
    total = want; int fine = 0;
    for (Try t : ok) if (t.total == want && t.ms <= ok.get(0).ms * 3 + 200) fine++;
    good = Math.max(1, Math.min(4, fine));
    List<String> out = new ArrayList<>(); for (Try t : ok) { if (t.total == want) out.add(t.url); dead.add(t.url); }
    for (String u : urls) if (!dead.contains(u)) out.add(u);
    return out.toArray(new String[0]);
  }

  private HttpURLConnection get(String u, long a, long b) throws IOException {
    for (int hop = 0; hop < 7; hop++) {
      check();
      HttpURLConnection c = net.open(u); c.setReadTimeout(WAIT); live.add(c);
      try {
        c.setInstanceFollowRedirects(false);
        c.setRequestProperty("Accept-Encoding", "identity"); c.setRequestProperty("Range", "bytes=" + a + "-" + b);
        int st = c.getResponseCode(); String to = c.getHeaderField("Location"), type = String.valueOf(c.getContentType());
        if (st >= 300 && st < 400 && to != null) { u = new URL(new URL(u), to).toString(); shut(c); continue; }
        if ((st != 200 && st != 206) || type.startsWith("text/") || type.contains("json")) throw new IOException("HTTP " + st + (st < 300 ? " " + type : ""));
        return c;
      } catch (IOException e) { shut(c); check(); throw e; }
    }
    throw new IOException("redirects");
  }
  private void shut(HttpURLConnection c) { live.remove(c); c.disconnect(); }

  /** 크기를 모를 때 첫 조각을 받으며 알아낸다. 이어받기를 모르는 서버면 통째로 받는다. */
  private void first(RandomAccessFile f, String[] urls) throws Exception {
    IOException last = null;
    for (int a = 0; a < Math.max(4, urls.length); a++) {
      if (a >= urls.length) Thread.sleep(500);
      HttpURLConnection c = null;
      try {
        c = get(urls[a % urls.length], 0, SMALL - 1);
        if (c.getResponseCode() == 206) {
          Matcher m = RANGE.matcher(String.valueOf(c.getHeaderField("Content-Range")));
          if (!m.find()) throw new IOException("range");
          total = Long.parseLong(m.group(2)); have = new long[count()];
          try { read(c, f, 0, Math.min(SMALL, size(0)), null); } catch (IOException e) { check(); }
          return;
        }
        whole = true; have = new long[1]; got.set(0); f.setLength(0); total = c.getContentLengthLong();
        read(c, f, 0, Long.MAX_VALUE, null);
        if (total > 0 && have[0] != total) throw new IOException("cut");
        return;
      } catch (IOException e) { check(); last = e; forget(); } finally { if (c != null) shut(c); }
    }
    throw last;
  }
  /** 다음에 쓸 서버. 처음에는 쓸 만한 서버를 골고루 써 보고, 그다음부터는 실제로 빨랐던 곳을 쓴다. */
  private String pick(String[] urls, int me, String not) {
    String best = null; double top = -1; int n = Math.min(good, urls.length);
    for (int i = 0; i < n; i++) { String u = urls[(me + i) % n]; if (!u.equals(not) && !peak.containsKey(u)) return u; }
    for (int i = 0; i < n; i++) { String u = urls[i]; double[] p = peak.get(u); if (p != null && p[0] > top) { top = p[0]; best = u; } }
    return best != null ? best : urls[0];
  }
  private void rate(String u, Line l, double r) {
    long now = System.currentTimeMillis(); l.rate = r; l.at = now;
    peak.compute(u, (k, p) -> new double[]{p == null ? r : Math.max(r, p[0] * .75), now});
  }
  /** 비교할 속도: 지금 함께 받고 있는 다른 줄. 혼자 남았으면 조금 전까지 나왔던 속도. */
  private double rival(Line me) {
    long now = System.currentTimeMillis(); double top = 0;
    for (Line l : lanes) if (l != me && now - l.at < 4000) top = Math.max(top, l.rate);
    if (top == 0) for (double[] p : peak.values()) if (now - p[1] < 15000) top = Math.max(top, p[0]);
    return top;
  }
  private void part(RandomAccessFile f, String[] urls, int k, Line l, int me) throws Exception {
    IOException last = null; int at = 0, moves = 0; String u = pick(urls, me, null);
    for (int bad = 0, all = 0; bad < 8 && all < 60; all++) {
      if (have[k] >= size(k)) return;
      check();
      long begin = (long) k * part + have[k], before = have[k]; HttpURLConnection c = null; boolean done = false;
      try {
        c = get(u, begin, (long) k * part + size(k) - 1);
        Matcher m = RANGE.matcher(String.valueOf(c.getHeaderField("Content-Range")));
        if (!m.find() || Long.parseLong(m.group(1)) != begin) throw new IOException("range");
        if (Long.parseLong(m.group(2)) != total) throw new IOException("other file");
        read(c, f, k, size(k), new Watch(u, l, moves < 3));
        done = have[k] >= size(k);
      } catch (Slow e) { check(); moves++; u = pick(urls, me, null); continue; }
      catch (IOException e) { check(); last = e; }
      finally { if (c != null) { if (done) live.remove(c); else shut(c); } }
      if (done) return;
      // 끊기면 다른 서버로 옮긴다. 조금이라도 받았으면 실패로 세지 않는다
      peak.remove(u); String was = u;
      for (int i = 0; i < urls.length && u.equals(was); i++) u = urls[at++ % urls.length];
      if (have[k] == before) { bad++; Thread.sleep(300L * bad); }
    }
    throw last != null ? last : new IOException("part");
  }
  /** 줄 하나가 받는 속도를 재고, 다른 줄의 3할도 안 되면 Slow 를 던져 새로 연결하게 한다. */
  private final class Watch {
    final String url; final Line line; final boolean may; long t0 = System.currentTimeMillis(), sum; boolean first = true;
    Watch(String url, Line line, boolean may) { this.url = url; this.line = line; this.may = may; }
    void add(int n, long left) throws Slow {
      sum += n; long now = System.currentTimeMillis(), ms = now - t0;
      if (left == 0 ? sum < 128 << 10 || ms < 20 : ms < (first ? 2000 : 1200)) return;
      double r = sum * 1000.0 / Math.max(1, ms), other = rival(line);
      rate(url, line, r); t0 = now; sum = 0; first = false;
      if (may && left > 0 && r < other * .3 && left / Math.max(1, r) > 1.5) throw new Slow();
    }
  }
  private void read(HttpURLConnection c, RandomAccessFile f, int k, long max, Watch w) throws IOException {
    byte[] b = new byte[1 << 16]; int n; AtomicLong via = from.computeIfAbsent(c.getURL().getHost(), x -> new AtomicLong());
    InputStream in = c.getInputStream();
    while (have[k] < max && (n = in.read(b, 0, (int) Math.min(b.length, max - have[k]))) > 0) {
      check();
      synchronized (f) { f.seek((long) k * part + have[k]); f.write(b, 0, n); }
      have[k] += n; via.addAndGet(n); long g = got.addAndGet(n), now = System.currentTimeMillis();
      if (now - shown > 200) { shown = now; show.at(g, total); }
      if (w != null) w.add(n, max - have[k]);
    }
    if (have[k] >= max && w != null) in.close();   // 다 읽었으면 연결은 다음 조각이 이어 쓴다
  }
  /** 가장 많이 받은 서버 이름 */
  String via() { String best = ""; long top = 0; for (Map.Entry<String, AtomicLong> e : from.entrySet()) if (e.getValue().get() > top) { top = e.getValue().get(); best = e.getKey(); } return best; }
}
