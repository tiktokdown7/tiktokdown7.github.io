package io.github.tiktokdown7.app;

import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.regex.*;

/** 영상 하나를 받는다. 조각으로 나눠 받고, 멈추면 받은 만큼 기억했다가 이어받는다. */
final class Getter {
  static final int PART = 2 << 20, PROBE = 192 << 10;
  static final Pattern RANGE = Pattern.compile("bytes (\\d+)-\\d+/(\\d+)");
  interface Net { HttpURLConnection open(String url) throws IOException; }
  interface Show { void at(long got, long total); }
  static final class Stopped extends IOException { }

  final File file; final ExecutorService pool;
  int group;                     // 지금 받고 있는 후보 (화질별 묶음)
  volatile long total = -1;
  volatile long[] have;          // 조각마다 받은 양
  volatile boolean stop, whole;  // whole: 서버가 이어받기를 지원하지 않음
  final AtomicLong got = new AtomicLong();
  private final Set<HttpURLConnection> live = ConcurrentHashMap.newKeySet();
  private volatile long shown;
  private Net net; private Show show;

  Getter(File file, ExecutorService pool) { this.file = file; this.pool = pool; }
  void halt() { stop = true; for (HttpURLConnection c : live) c.disconnect(); }
  void forget() { total = -1; have = null; whole = false; got.set(0); }
  private void check() throws Stopped { if (stop) throw new Stopped(); }

  void run(String[] urls, int lines, Net net, Show show) throws Exception {
    this.net = net; this.show = show;
    if (whole) forget();
    boolean resume = have != null;
    if (urls.length > 1 || resume) urls = rank(urls, resume);
    check();
    try (RandomAccessFile f = new RandomAccessFile(file, "rw")) {
      if (have == null) { f.setLength(0); if (total > 0) have = new long[count()]; else first(f, urls); }
      if (whole) return;
      final String[] u = urls; int n = have.length; AtomicInteger next = new AtomicInteger(); List<Future<?>> l = new ArrayList<>();
      for (int t = 0; t < Math.min(lines, n); t++) l.add(pool.submit(() -> { int k; while ((k = next.getAndIncrement()) < n) part(f, u, k); return null; }));
      Exception bad = null;
      for (Future<?> x : l) try { x.get(); } catch (ExecutionException e) { next.set(n); if (bad == null || e.getCause() instanceof Stopped) bad = (Exception) e.getCause(); }
      check();
      if (bad != null) throw bad;
      if (f.length() != total) throw new IOException("size");
    }
  }
  private int count() { return (int) ((total + PART - 1) / PART); }
  private long size(int k) { return Math.min(PART, total - (long) k * PART); }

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
        try (InputStream in = c.getInputStream()) { byte[] b = new byte[1 << 14]; while (in.read(b) > 0) check(); }
        t.ms = (System.nanoTime() - t0) / 1000000; return t;
      } finally { shut(c); }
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
    total = want;
    List<String> out = new ArrayList<>(); for (Try t : ok) { if (t.total == want) out.add(t.url); dead.add(t.url); }
    for (String u : urls) if (!dead.contains(u)) out.add(u);
    return out.toArray(new String[0]);
  }

  private HttpURLConnection get(String u, long a, long b) throws IOException {
    for (int hop = 0; hop < 7; hop++) {
      check();
      HttpURLConnection c = net.open(u); live.add(c);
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
        c = get(urls[a % urls.length], 0, PART - 1);
        if (c.getResponseCode() == 206) {
          Matcher m = RANGE.matcher(String.valueOf(c.getHeaderField("Content-Range")));
          if (!m.find()) throw new IOException("range");
          total = Long.parseLong(m.group(2)); have = new long[count()];
          try { read(c, f, 0, size(0)); } catch (IOException e) { check(); }
          return;
        }
        whole = true; have = new long[1]; got.set(0); f.setLength(0); total = c.getContentLengthLong();
        read(c, f, 0, Long.MAX_VALUE);
        if (total > 0 && have[0] != total) throw new IOException("cut");
        return;
      } catch (IOException e) { check(); last = e; forget(); } finally { if (c != null) shut(c); }
    }
    throw last;
  }
  private void part(RandomAccessFile f, String[] urls, int k) throws Exception {
    IOException last = null; int at = 0;
    for (int bad = 0, all = 0; bad < 6 && all < 60; all++) {
      if (have[k] >= size(k)) return;
      check();
      long from = (long) k * PART + have[k], before = have[k]; HttpURLConnection c = null;
      try {
        c = get(urls[at % urls.length], from, (long) k * PART + size(k) - 1);
        Matcher m = RANGE.matcher(String.valueOf(c.getHeaderField("Content-Range")));
        if (!m.find() || Long.parseLong(m.group(1)) != from) throw new IOException("range");
        if (Long.parseLong(m.group(2)) != total) throw new IOException("other file");
        read(c, f, k, size(k));
      } catch (IOException e) { check(); last = e; } finally { if (c != null) shut(c); }
      if (have[k] >= size(k)) return;
      // 끊겼을 때만 다른 서버로 옮긴다. 조금이라도 받았으면 실패로 세지 않는다
      at++; if (have[k] == before) { bad++; Thread.sleep(400L * bad); }
    }
    throw last != null ? last : new IOException("part");
  }
  private void read(HttpURLConnection c, RandomAccessFile f, int k, long max) throws IOException {
    byte[] b = new byte[1 << 15]; int n;
    try (InputStream in = c.getInputStream()) {
      while (have[k] < max && (n = in.read(b, 0, (int) Math.min(b.length, max - have[k]))) > 0) {
        check();
        synchronized (f) { f.seek((long) k * PART + have[k]); f.write(b, 0, n); }
        have[k] += n; long g = got.addAndGet(n), now = System.currentTimeMillis();
        if (now - shown > 200) { shown = now; show.at(g, total); }
      }
    }
  }
}
