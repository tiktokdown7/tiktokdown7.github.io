package io.github.tiktokdown7.app;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.os.*;

/** 받는 동안에만 켜 둔다. 알림이 떠 있는 동안에는 다른 앱을 쓰거나 화면을 꺼도 안드로이드가 앱을 멈추지 않는다. */
public class Work extends Service {
  static final int ID = 1;
  static final String CH = "work";
  static volatile int done, total;
  PowerManager.WakeLock lock;

  static Notification note(Context c) {
    c.getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel(CH, "받는 중 표시", NotificationManager.IMPORTANCE_LOW));
    Intent open = new Intent(c, MainActivity.class).setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    Notification.Builder b = new Notification.Builder(c, CH).setSmallIcon(android.R.drawable.stat_sys_download).setColor(0xfffe2c55)
      .setContentTitle("영상 받는 중").setContentText(total + "개 중 " + done + "개 저장됨").setProgress(total, done, false)
      .setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false).setContentIntent(PendingIntent.getActivity(c, 0, open, PendingIntent.FLAG_IMMUTABLE));
    if (Build.VERSION.SDK_INT >= 31) b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
    return b.build();
  }
  static void show(Context c) { c.getSystemService(NotificationManager.class).notify(ID, note(c)); }

  @Override public int onStartCommand(Intent i, int flags, int id) {
    try { startForeground(ID, note(this), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC); } catch (RuntimeException e) { stopSelf(); return START_NOT_STICKY; }
    if (lock == null) { lock = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "app:work"); lock.setReferenceCounted(false); }
    lock.acquire(6 * 3600_000L);
    return START_NOT_STICKY;
  }
  @Override public void onDestroy() { if (lock != null && lock.isHeld()) lock.release(); stopForeground(STOP_FOREGROUND_REMOVE); super.onDestroy(); }
  @Override public void onTaskRemoved(Intent i) { stopSelf(); }
  @Override public IBinder onBind(Intent i) { return null; }
}
