package io.github.tiktokdown7.app;

import android.graphics.SurfaceTexture;
import android.media.*;
import android.opengl.*;
import android.os.*;
import android.view.Surface;
import java.io.*;
import java.nio.*;
import java.util.concurrent.*;
import java.util.function.*;

/** 받은 영상을 짧은 변 1080 의 HEVC 로 줄인다. 화면은 영상 칩으로 다시 압축하고 소리는 그대로 옮긴다. */
final class Shrink {
  static final int SIDE = 1080;
  private static final Semaphore TURN = new Semaphore(1);   // 한 번에 하나씩만 줄인다
  /** 결과: 압축 방식(hevc/avc). 원본이 이미 1080p 이하면 null */
  static String run(File in, File out, BooleanSupplier stop, IntConsumer show) throws Exception {
    if (side(in) <= SIDE + 8) return null;
    while (!TURN.tryAcquire(300, TimeUnit.MILLISECONDS)) if (stop.getAsBoolean()) throw new InterruptedException();
    try {
      try { new Shrink(in, out, stop, show).go("video/hevc"); return "hevc"; }
      catch (InterruptedException e) { throw e; }
      catch (NoCodec e) { android.util.Log.w("Shrink", "hevc", e); new Shrink(in, out, stop, show).go("video/avc"); return "avc"; }
    } finally { TURN.release(); }
  }
  static final class NoCodec extends Exception { NoCodec(Throwable e) { super(e); } }

  static MediaFormat track(MediaExtractor x, String kind) {
    for (int i = 0; i < x.getTrackCount(); i++) { MediaFormat f = x.getTrackFormat(i); if (String.valueOf(f.getString(MediaFormat.KEY_MIME)).startsWith(kind)) { x.selectTrack(i); return f; } }
    return null;
  }
  static int side(File f) throws IOException {
    MediaExtractor x = new MediaExtractor();
    try { x.setDataSource(f.getPath()); MediaFormat v = track(x, "video/"); return v == null ? 0 : Math.min(v.getInteger(MediaFormat.KEY_WIDTH), v.getInteger(MediaFormat.KEY_HEIGHT)); } finally { x.release(); }
  }

  final File in, out; final BooleanSupplier stop; final IntConsumer show;
  Shrink(File in, File out, BooleanSupplier stop, IntConsumer show) { this.in = in; this.out = out; this.stop = stop; this.show = show; }

  MediaExtractor vx = new MediaExtractor(), ax = new MediaExtractor();
  MediaCodec dec, enc; MediaMuxer mux; Surface from, to; SurfaceTexture tex; HandlerThread ear; boolean started;
  EGLDisplay dpy = EGL14.EGL_NO_DISPLAY; EGLContext ctx = EGL14.EGL_NO_CONTEXT; EGLSurface win = EGL14.EGL_NO_SURFACE;
  final Semaphore fresh = new Semaphore(0);
  ByteBuffer pcm = ByteBuffer.allocateDirect(1 << 20); int vt, at = -1; boolean soundLeft;

  void go(String mime) throws Exception {
    try { work(mime); } finally { close(); }
  }
  void work(String mime) throws Exception {
    vx.setDataSource(in.getPath()); ax.setDataSource(in.getPath());
    MediaFormat v = track(vx, "video/"), a = track(ax, "audio/");
    int w = v.getInteger(MediaFormat.KEY_WIDTH), h = v.getInteger(MediaFormat.KEY_HEIGHT), s = Math.min(w, h);
    int W = Math.round(w * (float) SIDE / s / 2) * 2, H = Math.round(h * (float) SIDE / s / 2) * 2;
    long dur = v.containsKey(MediaFormat.KEY_DURATION) ? v.getLong(MediaFormat.KEY_DURATION) : 0; if (dur <= 0) throw new IOException("duration");
    int fps = 30; try { fps = v.getInteger(MediaFormat.KEY_FRAME_RATE); } catch (RuntimeException e) { } if (fps < 10 || fps > 120) fps = 30;
    // 돌려 찍은 영상은 화면을 돌리지 않고, 돌려서 보여 주라는 표시만 옮긴다
    int turn = v.containsKey(MediaFormat.KEY_ROTATION) ? v.getInteger(MediaFormat.KEY_ROTATION) : 0; v.setInteger(MediaFormat.KEY_ROTATION, 0);
    int tr = v.containsKey(MediaFormat.KEY_COLOR_TRANSFER) ? v.getInteger(MediaFormat.KEY_COLOR_TRANSFER) : 0; boolean hdr = tr == MediaFormat.COLOR_TRANSFER_HLG || tr == MediaFormat.COLOR_TRANSFER_ST2084;
    if (hdr) { if (Build.VERSION.SDK_INT < 31) throw new IOException("hdr"); v.setInteger(MediaFormat.KEY_COLOR_TRANSFER_REQUEST, MediaFormat.COLOR_TRANSFER_SDR_VIDEO); }
    double rate = (double) W * H * 30 * (mime.endsWith("hevc") ? .065 : .1) * (fps > 40 ? 1.5 : 1);
    rate = Math.min(rate, in.length() * 8e6 / dur * .8);

    MediaFormat o = MediaFormat.createVideoFormat(mime, W, H);
    o.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
    o.setInteger(MediaFormat.KEY_BIT_RATE, (int) rate); o.setInteger(MediaFormat.KEY_FRAME_RATE, fps); o.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2);
    o.setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709); o.setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED); o.setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO);
    try { enc = MediaCodec.createEncoderByType(mime); enc.configure(o, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE); to = enc.createInputSurface(); enc.start(); }
    catch (IOException | RuntimeException e) { throw new NoCodec(e); }
    int prog = screen(W, H);
    dec = MediaCodec.createDecoderByType(v.getString(MediaFormat.KEY_MIME)); dec.configure(v, from, null, 0);
    if (hdr && dec.getInputFormat().getInteger(MediaFormat.KEY_COLOR_TRANSFER_REQUEST, 0) != MediaFormat.COLOR_TRANSFER_SDR_VIDEO) throw new IOException("hdr");
    dec.start();
    mux = new MediaMuxer(out.getPath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4); mux.setOrientationHint(turn);
    if (a != null) { at = mux.addTrack(a); soundLeft = true; }

    MediaCodec.BufferInfo i = new MediaCodec.BufferInfo(); float[] m = new float[16];
    boolean fed = false, drawn = false, done = false; long last = 0, moved = SystemClock.elapsedRealtime(); int pct = -1;
    while (!done) {
      if (stop.getAsBoolean()) throw new InterruptedException();
      if (SystemClock.elapsedRealtime() - moved > 15000) throw new IOException("stuck");
      if (!fed) { int k = dec.dequeueInputBuffer(0); if (k >= 0) {
        int n = vx.readSampleData(dec.getInputBuffer(k), 0);
        if (n < 0) { dec.queueInputBuffer(k, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); fed = true; }
        else { dec.queueInputBuffer(k, 0, n, Math.max(0, vx.getSampleTime()), 0); vx.advance(); }
        moved = SystemClock.elapsedRealtime();
      } }
      if (!drawn) { int k = dec.dequeueOutputBuffer(i, 2000); if (k >= 0) {
        boolean end = (i.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0, pic = i.size > 0; long t = i.presentationTimeUs;
        dec.releaseOutputBuffer(k, pic);
        if (pic) {
          if (!fresh.tryAcquire(3, TimeUnit.SECONDS)) throw new IOException("frame");
          tex.updateTexImage(); tex.getTransformMatrix(m); draw(prog, m);
          EGLExt.eglPresentationTimeANDROID(dpy, win, t * 1000);
          if (!EGL14.eglSwapBuffers(dpy, win)) throw new IOException("swap");
        }
        if (end) { enc.signalEndOfInputStream(); drawn = true; }
        moved = SystemClock.elapsedRealtime();
      } }
      for (int k; (k = enc.dequeueOutputBuffer(i, drawn ? 2000 : 0)) != MediaCodec.INFO_TRY_AGAIN_LATER; ) {
        moved = SystemClock.elapsedRealtime();
        if (k == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { if (started) throw new IOException("format"); vt = mux.addTrack(enc.getOutputFormat()); mux.start(); started = true; continue; }
        if (k < 0) continue;
        if (i.size > 0 && (i.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
          last = Math.max(last, i.presentationTimeUs); sound(i.presentationTimeUs);
          mux.writeSampleData(vt, enc.getOutputBuffer(k), i);
          int p = (int) Math.min(99, i.presentationTimeUs * 100 / dur); if (p > pct) show.accept(pct = p);
        }
        enc.releaseOutputBuffer(k, false);
        if ((i.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) { done = true; break; }
      }
    }
    sound(Long.MAX_VALUE); mux.stop(); started = false;
    if (last < dur - 1_500_000) throw new IOException("short");
    if (out.length() >= in.length()) throw new IOException("bigger");
  }
  /** 이 때까지의 소리를 그대로 옮겨 적는다 */
  void sound(long until) {
    MediaCodec.BufferInfo i = new MediaCodec.BufferInfo();
    while (soundLeft && ax.getSampleTime() <= until) {
      int n = ax.readSampleData(pcm, 0); if (n < 0) { soundLeft = false; return; }
      i.set(0, n, Math.max(0, ax.getSampleTime()), (ax.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0 ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0);
      mux.writeSampleData(at, pcm, i); if (!ax.advance()) soundLeft = false;
    }
  }

  /** 압축기로 이어지는 그림판을 만든다 */
  int screen(int W, int H) throws IOException {
    dpy = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY); int[] ver = new int[2]; EGL14.eglInitialize(dpy, ver, 0, ver, 1);
    EGLConfig[] c = new EGLConfig[1]; int[] n = new int[1];
    EGL14.eglChooseConfig(dpy, new int[]{EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGLExt.EGL_RECORDABLE_ANDROID, 1, EGL14.EGL_NONE}, 0, c, 0, 1, n, 0);
    if (n[0] < 1) throw new IOException("egl");
    ctx = EGL14.eglCreateContext(dpy, c[0], EGL14.EGL_NO_CONTEXT, new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE}, 0);
    win = EGL14.eglCreateWindowSurface(dpy, c[0], to, new int[]{EGL14.EGL_NONE}, 0);
    if (!EGL14.eglMakeCurrent(dpy, win, win, ctx)) throw new IOException("egl");
    int p = GLES20.glCreateProgram();
    shader(p, GLES20.GL_VERTEX_SHADER, "attribute vec2 a;uniform mat4 m;varying vec2 v;void main(){gl_Position=vec4(a*2.0-1.0,0.0,1.0);v=(m*vec4(a,0.0,1.0)).xy;}");
    shader(p, GLES20.GL_FRAGMENT_SHADER, "#extension GL_OES_EGL_image_external : require\nprecision mediump float;varying highp vec2 v;uniform samplerExternalOES t;void main(){gl_FragColor=texture2D(t,v);}");
    GLES20.glLinkProgram(p); int[] ok = new int[1]; GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, ok, 0); if (ok[0] == 0) throw new IOException("gl " + GLES20.glGetProgramInfoLog(p));
    GLES20.glUseProgram(p); GLES20.glViewport(0, 0, W, H);
    FloatBuffer q = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer(); q.put(new float[]{0, 0, 1, 0, 0, 1, 1, 1}).position(0);
    int a = GLES20.glGetAttribLocation(p, "a"); GLES20.glEnableVertexAttribArray(a); GLES20.glVertexAttribPointer(a, 2, GLES20.GL_FLOAT, false, 8, q);
    int[] id = new int[1]; GLES20.glGenTextures(1, id, 0); GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, id[0]);
    for (int[] k : new int[][]{{GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR}, {GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR}, {GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE}, {GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE}}) GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, k[0], k[1]);
    ear = new HandlerThread("frames"); ear.start();
    tex = new SurfaceTexture(id[0]); tex.setOnFrameAvailableListener(x -> fresh.release(), new Handler(ear.getLooper())); from = new Surface(tex);
    return p;
  }
  static void shader(int p, int kind, String src) { int s = GLES20.glCreateShader(kind); GLES20.glShaderSource(s, src); GLES20.glCompileShader(s); GLES20.glAttachShader(p, s); }
  static void draw(int p, float[] m) { GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(p, "m"), 1, false, m, 0); GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4); }

  void close() {
    Runnable[] l = {() -> dec.stop(), () -> dec.release(), () -> enc.stop(), () -> enc.release(), () -> { if (started) mux.stop(); }, () -> mux.release(), () -> from.release(), () -> tex.release(), () -> to.release(), () -> ear.quitSafely(),
      () -> { EGL14.eglMakeCurrent(dpy, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT); if (win != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(dpy, win); if (ctx != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(dpy, ctx); EGL14.eglReleaseThread(); },
      () -> vx.release(), () -> ax.release()};
    for (Runnable r : l) try { r.run(); } catch (RuntimeException e) { }   // 만들다 만 것은 없을 수 있다
  }
}
