package io.github.tiktokdown7.app;

import android.media.*;
import java.io.*;
import java.nio.*;
import java.util.*;

/** 영상에서 소리만 꺼내 받아쓰기에 맞는 16kHz 한 줄 소리로 바꾸고, 말이 쉬는 곳에서 28초 이하로 자른다. */
final class Voice {
  static final int RATE = 16000, HOP = 320, MAX = 900;   // 0.02초 단위로 크기를 잰다. 15분까지만 받는다
  final ArrayList<short[]> blocks = new ArrayList<>(); short[] now = new short[RATE]; int at, total;
  float peak; List<Integer> starts = new ArrayList<>();   // 조각마다 시작 시각(밀리초)

  private void put(float v) { if (at == now.length) { blocks.add(now); now = new short[RATE]; at = 0; } now[at++] = (short) Math.max(-32768, Math.min(32767, Math.round(v * 32767))); total++; peak = Math.max(peak, Math.abs(v)); }
  short get(int i) { int b = i / RATE; return b < blocks.size() ? blocks.get(b)[i % RATE] : now[i % RATE]; }

  /** 16kHz 소리(16비트, 작은 자리부터)를 뒤에 잇는다 */
  void add(byte[] b) { ShortBuffer s = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer(); while (s.hasRemaining() && total < RATE * MAX) put(s.get() / 32767f); }
  /** x 는 여기서 닫는다. 소리가 없는 영상이면 빈 목록 */
  List<byte[]> cut(MediaExtractor x) throws IOException {
    Voice v = this;
    try { if (!v.decode(x)) return new ArrayList<>(); } finally { x.release(); }
    return v.parts();
  }

  boolean decode(MediaExtractor x) throws IOException {
    MediaFormat f = Shrink.track(x, "audio/"); if (f == null) return false;
    MediaCodec c = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME));
    try {
      c.configure(f, null, null, 0); c.start();
      MediaCodec.BufferInfo i = new MediaCodec.BufferInfo(); Rate r = null; boolean fed = false; long moved = System.currentTimeMillis();
      int ch = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT), hz = f.getInteger(MediaFormat.KEY_SAMPLE_RATE); boolean real = false;
      while (total < RATE * MAX) {
        if (System.currentTimeMillis() - moved > 15000) throw new IOException("stuck");
        if (!fed) { int k = c.dequeueInputBuffer(2000); if (k >= 0) {
          int n = x.readSampleData(c.getInputBuffer(k), 0);
          if (n < 0) { c.queueInputBuffer(k, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); fed = true; } else { c.queueInputBuffer(k, 0, n, Math.max(0, x.getSampleTime()), 0); x.advance(); }
          moved = System.currentTimeMillis();
        } }
        int k = c.dequeueOutputBuffer(i, 2000);
        if (k == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
          MediaFormat o = c.getOutputFormat(); ch = o.getInteger(MediaFormat.KEY_CHANNEL_COUNT); hz = o.getInteger(MediaFormat.KEY_SAMPLE_RATE);
          real = o.containsKey(MediaFormat.KEY_PCM_ENCODING) && o.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT; r = null;
        }
        if (k < 0) continue;
        moved = System.currentTimeMillis();
        if (i.size > 0) {
          if (r == null) r = new Rate(hz);
          ByteBuffer b = c.getOutputBuffer(k).order(ByteOrder.nativeOrder()); b.position(i.offset).limit(i.offset + i.size);
          int n = i.size / (real ? 4 : 2) / ch; float[] mono = new float[n];
          for (int a = 0; a < n; a++) { float s = 0; for (int j = 0; j < ch; j++) s += real ? b.getFloat() : b.getShort() / 32768f; mono[a] = s / ch; }
          r.push(mono);
        }
        c.releaseOutputBuffer(k, false);
        if ((i.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
      }
      return total > RATE / 2;
    } finally { try { c.stop(); } catch (RuntimeException e) { } c.release(); }
  }

  /** 높은 소리를 걸러 내면서 16kHz 로 바꾼다 */
  final class Rate {
    final double step, cut; final int half; float[] keep; double pos; final float[][] tap = new float[256][];   // 거르는 값은 한 번만 셈해 둔다
    Rate(int hz) { step = hz / (double) RATE; cut = Math.min(1, 1 / step) * .95; half = (int) Math.ceil(12 / cut); keep = new float[half]; pos = half; }
    float[] taps(double at) {
      float[] k = new float[half * 2]; double w = 0;
      for (int j = 0; j < k.length; j++) { double d = j - half + 1 - at, t = d * cut; k[j] = (float) ((Math.abs(t) < 1e-9 ? 1 : Math.sin(Math.PI * t) / (Math.PI * t)) * (.5 + .5 * Math.cos(Math.PI * Math.max(-1, Math.min(1, d / half))))); w += k[j]; }
      for (int j = 0; j < k.length; j++) k[j] /= w; return k;
    }
    void push(float[] in) {
      float[] a = Arrays.copyOf(keep, keep.length + in.length); System.arraycopy(in, 0, a, keep.length, in.length);
      for (; pos + half < a.length; pos += step) {
        int m = (int) pos, q = (int) ((pos - m) * 256), b = Math.max(0, m - half + 1), o = b - (m - half + 1), e = Math.min(a.length - 1, m + half) - b; float[] k = tap[q] == null ? tap[q] = taps(q / 256.0) : tap[q]; float s = 0;
        for (int j = 0; j <= e; j++) s += a[b + j] * k[o + j];
        put(s);
      }
      int drop = Math.max(0, (int) pos - half); keep = Arrays.copyOfRange(a, drop, a.length); pos -= drop;
    }
  }

  List<byte[]> parts() {
    List<byte[]> out = new ArrayList<>(); if (peak < .004f) return out;
    int n = total / HOP; float[] e = new float[n + 1];
    for (int i = 0; i < n; i++) { float s = 0; for (int j = 0; j < HOP; j += 4) s += Math.abs(get(i * HOP + j)); e[i] = s; }
    float gain = Math.min(8, .9f / peak);
    for (int from = 0; from < n; ) {
      int to = n;
      if (n - from > 1400) {   // 14초~28초 사이에서 가장 조용한 곳
        double low = Double.MAX_VALUE;
        for (int i = from + 700; i < from + 1390; i++) { double s = 0; for (int j = i - 8; j < i + 8; j++) s += e[j]; if (s < low) { low = s; to = i; } }
      }
      starts.add(from * 20); out.add(wav(from * HOP, to == n ? total : to * HOP, gain)); from = to;
    }
    return out;
  }
  byte[] wav(int a, int b, float gain) {
    ByteBuffer o = ByteBuffer.allocate(44 + (b - a) * 2).order(ByteOrder.LITTLE_ENDIAN);
    o.put("RIFF".getBytes()).putInt(36 + (b - a) * 2).put("WAVEfmt ".getBytes()).putInt(16).putShort((short) 1).putShort((short) 1).putInt(RATE).putInt(RATE * 2).putShort((short) 2).putShort((short) 16).put("data".getBytes()).putInt((b - a) * 2);
    for (int i = a; i < b; i++) o.putShort((short) Math.max(-32768, Math.min(32767, get(i) * gain)));
    return o.array();
  }
}
