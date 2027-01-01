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
          b = gray(g, seen > 3 && spent / seen > 450 ? 540 : 720); g.close(); c.releaseOutputBuffer(k, false);
          look(b, turn, i.presentationTimeUs, all); next = i.presentationTimeUs + pace(i.presentationTimeUs, all, gap) - 20_000; if (spent > 300_000) break; moved = System.currentTimeMillis();
        } else c.releaseOutputBuffer(k, false);
        if ((i.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0 || i.presentationTimeUs > LIMIT) break;
      }
      return seen;
    } finally { x.release(); if (c != null) { try { c.stop(); } catch (RuntimeException e) { } c.release(); } }
  }

  /** 밝기만으로 그림을 만든다. 짧은 쪽을 720(느린 휴대폰은 540) 안팎으로 줄여 빠르게 읽는다 */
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
    InputImage g = InputImage.fromBitmap(b, turn); long from = System.currentTimeMillis();
    com.google.android.gms.tasks.Task<Text> a = useKo ? ko.process(g) : null, d = useZh ? zh.process(g) : null;
    if (a != null) hangul += put(kos, Tasks.await(a, 30, TimeUnit.SECONDS), us, w, h, '\uac00', '\ud7a3');
    if (d != null) han += put(zhs, Tasks.await(d, 30, TimeUnit.SECONDS), us, w, h, '\u4e00', '\u9fff');
    strip(b, turn, us, w, h); int bw = b.getWidth(), bh = b.getHeight(); b.recycle(); seen++; long ms = System.currentTimeMillis() - from; spent += ms; if (seen <= 3 || seen % 20 == 0) android.util.Log.i("Screen", seen + " at " + us / 1000 + " took " + ms + " all " + spent + " " + bw + "x" + bh + " " + useKo + useZh);
    // 한쪽 글자만 나오는 영상이면 다른 쪽은 그만 읽는다
    if (useKo && useZh && seen >= 12 && hangul + han >= 60) { if (han < hangul * .3) useZh = false; else if (hangul < han * .3) useKo = false; }
    if (tell != null && all > 0) tell.at((int) Math.min(99, us * 100 / all));
  }
  /** 자막이 뜨는 자리를 기억해 두었다가, 장면마다 그 띠만 크게 키워 두 번 더 읽는다. 하나는 그대로, 하나는 흰 글자만 남긴 그림이다.
      글 뒤에 1, 2 를 붙여 같은 장면에 넣는다. 처음 읽기가 자막을 통째로 놓쳐도 여기서 잡힌다 */
  final java.util.Map<Integer, java.util.Map<String, Integer>> rows = new java.util.HashMap<>();
  void strip(Bitmap b, int turn, long us, int w, int h) {
    try {
      boolean k = useKo && (!useZh || hangul >= han); JSONArray to = k ? kos : zhs, f = to.getJSONArray(to.length() - 1);
      for (int i = 1; i < f.length(); i++) { JSONArray l = f.getJSONArray(i); String s = l.getString(5).replaceAll("[^\\p{L}\\p{N}]", ""); if (s.length() > 2 && l.getInt(4) >= 40) rows.computeIfAbsent((l.getInt(1) + l.getInt(3) / 2) / 20, x -> new java.util.HashMap<>()).put(s, l.getInt(3)); }
      int best = -1; long most = 0;
      for (Integer r : rows.keySet()) { long n = 0; for (int d = -1; d <= 1; d++) if (rows.containsKey(r + d)) for (String s : rows.get(r + d).keySet()) n += s.length() * (d == 0 ? 2 : 1); if (n > most) { most = n; best = r; } }
      if (best < 0) return;
      java.util.List<Integer> hs = new java.util.ArrayList<>(); for (int d = -1; d <= 1; d++) if (rows.containsKey(best + d)) hs.addAll(rows.get(best + d).values()); java.util.Collections.sort(hs);
      float line = Math.max(12, hs.get(hs.size() / 2) * h / 1000f), mid = (best * 20 + 10) * h / 1000f, top = Math.max(0, mid - line * 1.5f), high = Math.min(h - top, line * 3), z = Math.max(1, Math.min(3, 60 / line)); int W = Math.round(w * z), H = Math.round(high * z), gap = 24;
      Bitmap o = Bitmap.createBitmap(W, H * 2 + gap, Bitmap.Config.ARGB_8888); Canvas c = new Canvas(o); c.drawColor(Color.WHITE); Paint p = new Paint(Paint.FILTER_BITMAP_FLAG);
      Matrix m = new Matrix(); m.postRotate(turn); if (turn == 90) m.postTranslate(b.getHeight(), 0); else if (turn == 180) m.postTranslate(b.getWidth(), b.getHeight()); else if (turn == 270) m.postTranslate(0, b.getWidth());
      m.postTranslate(0, -top); m.postScale(z, z);
      c.save(); c.clipRect(0, 0, W, H); c.drawBitmap(b, m, p); c.restore();
      float g = -3.2f, t = 255 + 3.2f * 165; float[] gray = {.299f * g, .587f * g, .114f * g, 0, t, .299f * g, .587f * g, .114f * g, 0, t, .299f * g, .587f * g, .114f * g, 0, t, 0, 0, 0, 1, 0};
      p.setColorFilter(new ColorMatrixColorFilter(gray)); m.postTranslate(0, H + gap); c.save(); c.clipRect(0, H + gap, W, H * 2 + gap); c.drawBitmap(b, m, p); c.restore();
      Text r = Tasks.await((k ? ko : zh).process(InputImage.fromBitmap(o, 0)), 30, TimeUnit.SECONDS); o.recycle();
      for (Text.TextBlock q : r.getTextBlocks()) for (Text.Line l : q.getLines()) {
        Rect a = l.getBoundingBox(); if (a == null || l.getText().trim().isEmpty()) continue; boolean two = a.centerY() > H + gap / 2; float y = (a.top - (two ? H + gap : 0)) / z + top;
        f.put(new JSONArray().put(Math.round(a.left * 1000f / W)).put(Math.round(y * 1000 / h)).put(Math.round(a.width() * 1000f / W)).put(Math.round(a.height() / z * 1000 / h)).put(Math.round(l.getConfidence() * 100)).put(l.getText()).put(two ? 2 : 1));
      }
    } catch (Exception e) { android.util.Log.w("Screen", "strip " + e); }
  }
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
