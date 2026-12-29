package io.github.tiktokdown7.app;
import com.sun.net.httpserver.*;
import java.io.*; import java.net.*; import java.nio.file.*; import java.util.*; import java.util.concurrent.*; import java.util.concurrent.atomic.*;
public class GetterTest {
  static byte[] A = new byte[15_000_123], B = new byte[9_000_001]; static AtomicLong sent = new AtomicLong(); static Set<String> links = ConcurrentHashMap.newKeySet(); static Map<String, Integer> order = new ConcurrentHashMap<>(), kind = new ConcurrentHashMap<>(); static volatile int far;
  static Map<String, Integer> hits = new ConcurrentHashMap<>();
  static void serve(HttpExchange x) throws IOException {
    String p = x.getRequestURI().getPath(); hits.merge(p, 1, Integer::sum);
    boolean fresh = links.add(p + x.getRemoteAddress()); int link = fresh ? order.merge(p, 1, Integer::sum) : 0;
    if (fresh) kind.put(p + x.getRemoteAddress(), link);
    try {
      if (far > 0 && fresh) Thread.sleep(far * 3);   // 먼 서버: 새로 연결할 때마다 여러 번 오간다
      if (far > 0) Thread.sleep(far);
      if (p.equals("/dead")) { x.sendResponseHeaders(403, -1); return; }
      if (p.equals("/go")) { x.getResponseHeaders().set("Location", "/fast"); x.sendResponseHeaders(302, -1); return; }
      byte[] d = p.equals("/other") ? B : A; int a = 0, b = d.length - 1; x.getResponseHeaders().set("Content-Type", "video/mp4");
      String r = x.getRequestHeaders().getFirst("Range");
      if (!p.equals("/norange") && r != null) { String[] q = r.substring(6).split("-"); a = Integer.parseInt(q[0]); b = Math.min(b, Integer.parseInt(q[1])); x.getResponseHeaders().set("Content-Range", "bytes " + a + "-" + b + "/" + d.length); x.sendResponseHeaders(206, b - a + 1); }
      else x.sendResponseHeaders(200, d.length);
      OutputStream o = x.getResponseBody(); int slow = p.equals("/slow") ? 60 : p.equals("/mid") || p.equals("/norange") ? 6 : 0;
      boolean probe = b - a < 200 << 10; if (p.equals("/fade") && !probe) slow = 120; if (p.equals("/steady")) slow = 3; if (p.equals("/lossy")) slow = kind.get(p + x.getRemoteAddress()) % 3 == 0 ? 150 : 3;
      for (int i = a, n = 0; i <= b; n++) { int c = Math.min(16384, b - i + 1); o.write(d, i, c); o.flush(); i += c; sent.addAndGet(c); if (slow > 0) Thread.sleep(slow); if (p.equals("/cut") && n > 12) { x.close(); return; } if (p.equals("/hang") && n > 14 && hits.get("/hang") < 12) { Thread.sleep(6000); return; } }
    } catch (InterruptedException | IOException e) { } finally { x.close(); }
  }
  static long now() { return java.lang.System.currentTimeMillis(); }
  static String base; static ExecutorService pool = Executors.newCachedThreadPool();
  static Getter.Net net = u -> { HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection(); c.setConnectTimeout(3000); c.setReadTimeout(2000); return c; };
  static String[] u(String... p) { for (int i = 0; i < p.length; i++) p[i] = base + p[i]; return p; }
  static void ok(String n, boolean v, String more) { System.out.println((v ? "ok   " : "FAIL ") + n + "  " + more); if (!v) System.exitValue = 1; }
  static class System { static int exitValue; static PrintStream out = java.lang.System.out; }
  static Getter fresh() throws IOException { sent.set(0); hits.clear(); links.clear(); order.clear(); return new Getter(File.createTempFile("get", ".mp4"), pool); }
  static boolean same(Getter g, byte[] d) throws IOException { return Arrays.equals(Files.readAllBytes(g.file.toPath()), d); }
  static long stopAt(Getter g, String[] urls, long at) throws Exception {
    try { g.run(urls, 4, net, (n, t) -> { if (n > at) pool.submit(g::halt); }); return -1; } catch (Getter.Stopped e) { return g.got.get(); }
  }
  public static void main(String[] z) throws Exception { try { all(); } catch (Throwable t) { t.printStackTrace(); java.lang.System.exit(2); } }
  static void all() throws Exception {
    new Random(1).nextBytes(A); new Random(2).nextBytes(B);
    HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0); s.setExecutor(pool); s.createContext("/", GetterTest::serve); s.start(); base = "http://127.0.0.1:" + s.getAddress().getPort();
    Getter g = fresh(); g.run(u("/fast"), 4, net, (a, b) -> { }); ok("one server", same(g, A), "");
    g = fresh(); g.run(u("/slow", "/dead", "/go"), 4, net, (a, b) -> { }); ok("picks the fast one", same(g, A) && hits.get("/slow") == 1, hits.toString());
    g = fresh(); g.run(u("/cut"), 4, net, (a, b) -> { }); ok("keeps going after cuts", same(g, A), "sent " + sent.get() + " of " + A.length);
    g = fresh(); g.run(u("/hang"), 4, net, (a, b) -> { }); ok("keeps going after stalls", same(g, A), "sent " + sent.get());
    g = fresh(); long at = stopAt(g, u("/mid"), 5_000_000), was = sent.get(); Thread.sleep(300); long quiet = g.got.get();
    ok("stops", at > 0 && quiet == at, "at " + at); g.stop = false; sent.set(0); g.run(u("/mid"), 4, net, (a, b) -> { });
    ok("resumes", same(g, A) && sent.get() < A.length - at + 1_500_000, "sent again " + sent.get() + ", left " + (A.length - at));
    g = fresh(); at = stopAt(g, u("/mid"), 4_000_000); g.stop = false; at = stopAt(g, u("/mid"), 9_000_000); g.stop = false; g.run(u("/fast"), 4, net, (a, b) -> { }); ok("two pauses, new address", same(g, A), "");
    g = fresh(); at = stopAt(g, u("/mid"), 4_000_000); g.stop = false; g.run(u("/other"), 4, net, (a, b) -> { }); ok("file changed: starts over", same(g, B), "");
    g = fresh(); at = stopAt(g, u("/norange"), 3_000_000); g.stop = false; g.run(u("/norange"), 4, net, (a, b) -> { }); ok("no resume support: starts over", same(g, A) && g.got.get() == A.length, "");
    g = fresh(); String e = ""; try { g.run(u("/dead"), 4, net, (a, b) -> { }); } catch (Exception x) { e = x.getMessage(); } ok("reports failure", e.equals("HTTP 403"), e);
    long t; far = 80;
    g = fresh(); t = now(); g.run(u("/steady"), 6, net, (a, b) -> { }); ok("far server: reuses links", same(g, A) && order.get("/steady") <= 8, order.get("/steady") + " links, " + hits.get("/steady") + " requests, " + (now() - t) + " ms");
    g = fresh(); t = now(); g.run(u("/fade", "/steady"), 6, net, (a, b) -> { }); ok("leaves a server that turns slow", same(g, A) && now() - t < 9000, (now() - t) + " ms " + hits);
    g = fresh(); t = now(); g.run(u("/lossy"), 6, net, (a, b) -> { }); ok("drops slow links", same(g, A) && now() - t < 9000, (now() - t) + " ms, " + order);
    g = fresh(); t = now(); g.run(u("/fade"), 6, net, (a, b) -> { }); ok("all slow alike: does not flap", same(g, A) && order.get("/fade") <= 12, (now() - t) + " ms, " + order);
    java.lang.System.exit(System.exitValue);
  }
}
