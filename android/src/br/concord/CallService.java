package br.concord;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

/** Mantém a chamada viva fora da tela e mostra a notificação com Mutar e Sair. */
public class CallService extends Service {
    private static final String CHANNEL = "call", MIC_ON = "micOn";
    private static final String TOGGLE = "toggle", LEAVE = "leave";
    private static final int ID = 1;

    private PowerManager.WakeLock wakeLock;

    static void show(Context c, boolean micOn) {
        c.startForegroundService(new Intent(c, CallService.class).putExtra(MIC_ON, micOn));
    }

    static void update(Context c, boolean micOn) {
        c.getSystemService(NotificationManager.class).notify(ID, build(c, micOn));
    }

    static void hide(Context c) {
        c.stopService(new Intent(c, CallService.class));
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent.getAction();
        if (TOGGLE.equals(action) || LEAVE.equals(action)) {
            if (!MainActivity.run(TOGGLE.equals(action) ? "toggleMic" : "leave")) stopSelf();
            return START_NOT_STICKY;
        }

        Notification n = build(this, intent.getBooleanExtra(MIC_ON, true));
        if (Build.VERSION.SDK_INT >= 30) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
        else startForeground(ID, n);

        if (wakeLock == null) {
            wakeLock = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "concord:call");
            wakeLock.acquire();
        }
        return START_NOT_STICKY;
    }

    private static Notification build(Context c, boolean micOn) {
        NotificationChannel channel = new NotificationChannel(CHANNEL, "Chamada", NotificationManager.IMPORTANCE_LOW);
        channel.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        c.getSystemService(NotificationManager.class).createNotificationChannel(channel);

        PendingIntent open = PendingIntent.getActivity(c, 0, new Intent(c, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = new Notification.Builder(c, CHANNEL)
                .setSmallIcon(R.drawable.ic_heart)
                .setColor(0xFFFF6F91)
                .setContentTitle(micOn ? "Em chamada" : "Em chamada, mutado")
                .setContentIntent(open)
                .setOngoing(true)
                .setShowWhen(false)
                .setCategory(Notification.CATEGORY_CALL)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .addAction(action(c, 1, micOn ? "Mutar" : "Desmutar", TOGGLE))
                .addAction(action(c, 2, "Sair", LEAVE));
        if (Build.VERSION.SDK_INT >= 31) b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        return b.build();
    }

    private static Notification.Action action(Context c, int code, String label, String action) {
        PendingIntent p = PendingIntent.getService(c, code, new Intent(c, CallService.class).setAction(action), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Action.Builder(null, label, p).build();
    }

    /** App fechado na lista de recentes: a chamada acabou. */
    @Override
    public void onTaskRemoved(Intent rootIntent) {
        stopSelf();
    }

    @Override
    public void onDestroy() {
        if (wakeLock != null) wakeLock.release();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
