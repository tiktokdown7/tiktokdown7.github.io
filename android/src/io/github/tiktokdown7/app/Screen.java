package io.github.tiktokdown7.app;

import android.content.Context;
import android.graphics.*;
import android.media.*;
import android.net.Uri;
import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.*;
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions;
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions;
import java.io.*;
import java.nio.ByteBuffer;
import java.util.concurrent.TimeUnit;
import org.json.*;

/** 영상 화면에 떠 있는 글자를 휴대폰 안에서 읽는다. 무엇이 자막인지는 화면(index.html)에서 가린다.
    결과: {ko:[[밀리초,[왼쪽,위,너비,높이,확신,글],...],...], zh:[...]}  자리와 크기는 화면을 1000 으로 본 값 */
final class Screen {
  static final long LIMIT = 900_000_000L;   // 말소리와 같이 15분까지만 본다
  interface Tell { void at(int percent); }
  final TextRecognizer ko = TextRecognition.getClient(new KoreanTextRecognizerOptions.Builder().build()), zh = TextRecognition.getClient(new ChineseTextRecognizerOptions.Builder().build());
  final JSONArray kos = new JSONArray(), zhs = new JSONArray();
  int hangul, han, seen; long spent; boolean useKo = true, useZh = true;
  volatile boolean stop; Tell tell;

  JSONObject read(Context c, File f, Uri u) throws Exception {
    try {
      long done = -1;
      try { done = decode(c, f, u); } catch (IOException | RuntimeException e) { android.util.Log.w("Screen", e); }
      if (done < 0 && !stop) { seen = 0; slow(c, f, u); }
      return done();
    } finally { ko.close(); zh.close(); }
  }
  JSONObject done() throws JSONException { JSONObject o = new JSONObject(); if (useKo) o.put("ko", kos); if (useZh) o.put("zh", zhs); ko.close(); zh.close(); return o; }

  /** 느린 휴대폰에서도 영상 길이의 한 배 반(적어도 1분) 안에 끝나도록 간격을 벌린다. 1.5초보다 성기게는 하지 않는다 */
  long pace(long us, long all, long gap) {
    if (seen < 5) return gap;
    long left = Math.max(60_000, Math.min(all, LIMIT) * 3 / 2000) - spent, need = Math.min(all, LIMIT) - us;
    return Math.min(1_500_000, Math.max(gap, left <= 0 ? 1_500_000 : need * (spent / seen) / left));
  }
  /** 0.35초마다 한 장. 긴 영상은 조금 성기게 */
  static long gap(long us) { return Math.max(350_000, Math.min(us, LIMIT) / 900); }

  /** 영상을 처음부터 차례로 풀면서 필요한 장면만 읽는다. 풀 수 없는 영상이면 -1 */
  long decode(Context ctx, File f, Uri u) throws Exception {
    MediaExtractor x = new MediaExtractor(); MediaCodec c = null;
    try {
      if (f != null) x.setDataSource(f.getPath()); else x.setDataSource(ctx, u, null);
      MediaFormat m = Shrink.track(x, "video/"); if (m == null) return 0;
      long all = m.containsKey(MediaFormat.KEY_DURATION) ? m.getLong(MediaFormat.KEY_DURATION) : 60_000_000, gap = gap(all), next = 0; int turn = m.containsKey(MediaFormat.KEY_ROTATION) ? m.getInteger(MediaFormat.KEY_ROTATION) : 0;
      m.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible);
      c = MediaCodec.createDecoderByType(m.getString(MediaFormat.KEY_MIME)); c.configure(m, null, null, 0); c.start();
      MediaCodec.BufferInfo i = new MediaCodec.BufferInfo(); boolean fed = false; long moved = System.currentTimeMillis();
      while (!stop) {
        if (System.currentTimeMillis() - moved > 15000) throw new IOException("stuck");
        if (!fed) { int k = c.dequeueInputBuffer(2000); if (k >= 0) {
          int n = x.readSampleData(c.getInputBuffer(k), 0);
          if (n < 0) { c.queueInputBuffer(k, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); fed = true; } else { c.queueInputBuffer(k, 0, n, Math.max(0, x.getSampleTime()), 0); x.advance(); }
          moved = System.currentTimeMillis();
        } }
        int k = c.dequeueOutputBuffer(i, 2000); if (k < 0) continue;
        moved = System.currentTimeMillis();
        if (i.size > 0 && i.presentationTimeUs >= next) {
          Bitmap b; Image g = c.getOutputImage(k); if (g == null) return -1;
          b = gray(g, 720); g.close(); c.releaseOutputBuffer(k, false);
          look(b, turn, i.presentationTimeUs, all); next = i.presentationTimeUs + pace(i.presentationTimeUs, all, gap) - 20_000; if (spent > 300_000) break; moved = System.currentTimeMillis();
        } else c.releaseOutputBuffer(k, false);
        if ((i.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0 || i.presentationTimeUs > LIMIT) break;
      }
      return seen;
    } finally { x.release(); if (c != null) { try { c.stop(); } catch (RuntimeException e) { } c.release(); } }
  }

  /** 밝기만으로 그림을 만든다. 짧은 쪽을 720 안팎으로 줄여 빠르게 읽는다 */
  static Bitmap gray(Image g, float side) {
    Rect r = g.getCropRect(); Image.Plane p = g.getPlanes()[0]; ByteBuffer b = p.getBuffer(); int row = p.getRowStride(), px = p.getPixelStride(), high = px - 1;   // 10비트 영상은 두 바이트 가운데 윗자리만 쓴다
    float s = Math.max(1, Math.min(r.width(), r.height()) / side); int w = (int) (r.width() / s), h = (int) (r.height() / s), base = b.position();
    int[] out = new int[w * h]; byte[] a = new byte[row], d = new byte[row]; boolean soft = s > 1.2f;
    for (int y = 0; y < h; y++) {
      int sy = r.top + (int) (y * s); line(b, base + sy * row, a); if (soft) line(b, base + Math.min(r.bottom - 1, sy + 1) * row, d);
      for (int x = 0; x < w; x++) {
        int sx = (r.left + (int) (x * s)) * px + high, v = a[sx] & 255;
        if (soft) { int sz = Math.min(sx + px, (r.right - 1) * px + high); v = (v + (a[sz] & 255) + (d[sx] & 255) + (d[sz] & 255)) >> 2; }
        out[y * w + x] = 0xff000000 | v * 0x010101;
      }
    }
    return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888);
  }
  static void line(ByteBuffer b, int at, byte[] a) { ByteBuffer q = b.duplicate(); q.position(at); q.get(a, 0, Math.min(a.length, q.remaining())); }

  /** 위 방법이 통하지 않는 영상은 한 장면씩 찾아서 본다 */
  void slow(Context c, File f, Uri u) throws Exception {
    while (kos.length() > 0) kos.remove(kos.length() - 1); while (zhs.length() > 0) zhs.remove(zhs.length() - 1);
    MediaMetadataRetriever r = new MediaMetadataRetriever();
    try {
      if (f != null) r.setDataSource(f.getPath()); else r.setDataSource(c, u);
      String d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION); long all = d == null ? 0 : Long.parseLong(d) * 1000;
      for (long t = 0; t < Math.min(all, LIMIT) && !stop&& spent < 300_000; t += pace(t, all, Math.max(500_000, gap(all)))) { Bitmap b = r.getScaledFrameAtTime(t, MediaMetadataRetriever.OPTION_CLOSEST, 1280, 1280); if (b != null) look(b.copy(Bitmap.Config.ARGB_8888, false), 0, t, all); }
    } finally { r.release(); }
  }

  void look(Bitmap b, int turn, long us, long all) throws Exception {
    boolean side = turn % 180 != 0; int w = side ? b.getHeight() : b.getWidth(), h = side ? b.getWidth() : b.getHeight();
    keep(b, turn, us / 1000);
    InputImage g = InputImage.fromBitmap(b, turn); long from = System.currentTimeMillis();
    com.google.android.gms.tasks.Task<Text> a = useKo ? ko.process(g) : null, d = useZh ? zh.process(g) : null;
    if (a != null) hangul += put(kos, Tasks.await(a, 30, TimeUnit.SECONDS), us, w, h, '\uac00', '\ud7a3');
    if (d != null) han += put(zhs, Tasks.await(d, 30, TimeUnit.SECONDS), us, w, h, '\u4e00', '\u9fff');
    int bw = b.getWidth(), bh = b.getHeight(); b.recycle(); seen++; long ms = System.currentTimeMillis() - from; spent += ms; if (seen <= 3 || seen % 20 == 0) android.util.Log.i("Screen", seen + " at " + us / 1000 + " took " + ms + " all " + spent + " " + bw + "x" + bh + " " + useKo + useZh);
    // 한쪽 글자만 나오는 영상이면 다른 쪽은 그만 읽는다
    if (useKo && useZh && seen >= 12 && hangul + han >= 60) { if (han < hangul * .3) useZh = false; else if (hangul < han * .3) useKo = false; }
    if (tell != null && all > 0) tell.at((int) Math.min(99, us * 100 / all));
  }
  /** 본 장면을 잠깐 파일로 둔다. 어느 장면의 어디를 다시 볼지는 화면(index.html)이 정한다 */
  File dir; final java.util.TreeMap<Long, File> shots = new java.util.TreeMap<>();
  void keep(Bitmap b, int turn, long ms) {
    if (dir == null) return;
    try {
      Bitmap o = b; if (turn != 0) { Matrix m = new Matrix(); m.postRotate(turn); o = Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true); }
      dir.mkdirs(); File f = new File(dir, ms + ".jpg"); try (OutputStream s = new FileOutputStream(f)) { o.compress(Bitmap.CompressFormat.JPEG, 88, s); } if (o != b) o.recycle();
      synchronized (shots) { shots.put(ms, f); }
    } catch (IOException | RuntimeException e) { android.util.Log.w("Screen", e); }
  }
  /** want: [[밀리초, 위, 아래], ...] (위아래는 1000 기준). 그 장면의 그 높이만 잘라 번호를 붙여 한 장에 쌓는다 -> JPEG */
  byte[] sheet(JSONArray want) throws Exception {
    final int W = 720, L = 80; java.util.List<Bitmap> l = new java.util.ArrayList<>(); int H = 6;
    for (int i = 0; i < want.length(); i++) {
      JSONArray q = want.getJSONArray(i); long at = q.getLong(0); File f; synchronized (shots) { java.util.Map.Entry<Long, File> e = shots.ceilingEntry(at - 1); if (e == null) e = shots.lastEntry(); f = e == null ? null : e.getValue(); }
      Bitmap b = f == null ? null : BitmapFactory.decodeFile(f.getPath()), o = null;
      if (b != null) {
        int y = Math.max(0, Math.min(b.getHeight() - 8, (int) (q.getDouble(1) * b.getHeight() / 1000))), e = Math.max(y + 8, Math.min(b.getHeight(), (int) (q.getDouble(2) * b.getHeight() / 1000)));
        Bitmap c = Bitmap.createBitmap(b, 0, y, b.getWidth(), e - y); o = Bitmap.createScaledBitmap(c, W, Math.max(8, c.getHeight() * W / c.getWidth()), true); if (c != o && c != b) c.recycle(); if (b != o) b.recycle();
      }
      l.add(o); H += Math.max(64, o == null ? 64 : o.getHeight()) + 12;
    }
    Bitmap o = Bitmap.createBitmap(W + L, H, Bitmap.Config.ARGB_8888); Canvas c = new Canvas(o); c.drawColor(Color.BLACK); Paint p = new Paint(Paint.ANTI_ALIAS_FLAG); p.setColor(Color.YELLOW); p.setTextSize(50); int y = 6;
    for (int i = 0; i < l.size(); i++) { Bitmap b = l.get(i); int h = Math.max(64, b == null ? 64 : b.getHeight()); c.drawText(String.valueOf(i + 1), 12, y + h / 2f + 18, p); if (b != null) { c.drawBitmap(b, L, y, null); b.recycle(); } y += h + 12; }
    ByteArrayOutputStream s = new ByteArrayOutputStream(); o.compress(Bitmap.CompressFormat.JPEG, 88, s); o.recycle(); return s.toByteArray();
  }
  void wipe() { synchronized (shots) { for (File f : shots.values()) f.delete(); shots.clear(); } if (dir != null) dir.delete(); }
  static int put(JSONArray to, Text t, long us, int w, int h, char lo, char hi) throws JSONException {
    JSONArray f = new JSONArray().put(us / 1000); int n = 0;
    for (Text.TextBlock k : t.getTextBlocks()) for (Text.Line l : k.getLines()) {
      Rect r = l.getBoundingBox(); String s = l.getText(); if (r == null || s.trim().isEmpty()) continue;
      for (int i = 0; i < s.length(); i++) if (s.charAt(i) >= lo && s.charAt(i) <= hi) n++;
      f.put(new JSONArray().put(r.left * 1000 / w).put(r.top * 1000 / h).put(r.width() * 1000 / w).put(r.height() * 1000 / h).put(Math.round(l.getConfidence() * 100)).put(s));
    }
    to.put(f); return n;
  }
}
