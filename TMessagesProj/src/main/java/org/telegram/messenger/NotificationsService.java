/*
 * This is the source code of Telegram for Android v. 1.3.x.
 * It is licensed under GNU GPL v. 2 or later.
 * You should have received a copy of the license in this archive (see LICENSE).
 *
 * Copyright Nikolai Kudashov, 2013-2018.
 */

package org.telegram.messenger;

import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.IBinder;

public class NotificationsService extends Service {

    @Override
    public void onCreate() {
        super.onCreate();
        ApplicationLoader.postInitApplication();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (LiteGramConfig.notificationsEnabled()) {
            try {
                // LiteGram: keep a live connection so messages arrive instantly (no Google push for this app)
                android.app.NotificationManager nm = (android.app.NotificationManager) getSystemService(NOTIFICATION_SERVICE);
                if (android.os.Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel("litegram_bg") == null) {
                    android.app.NotificationChannel ch = new android.app.NotificationChannel("litegram_bg", "اتصال LiteGram", android.app.NotificationManager.IMPORTANCE_MIN);
                    ch.setShowBadge(false);
                    ch.setDescription("يبقي LiteGram متصل حتى توصلك الإشعارات فوراً");
                    nm.createNotificationChannel(ch);
                }
                android.content.Intent open = new android.content.Intent(this, org.telegram.ui.LaunchActivity.class);
                android.app.PendingIntent pi = android.app.PendingIntent.getActivity(this, 0, open, android.app.PendingIntent.FLAG_IMMUTABLE);
                android.app.Notification n = new androidx.core.app.NotificationCompat.Builder(this, "litegram_bg")
                        .setSmallIcon(R.drawable.notification)
                        .setContentTitle("LiteGram")
                        .setContentText("متصل لاستلام الإشعارات")
                        .setPriority(androidx.core.app.NotificationCompat.PRIORITY_MIN)
                        .setOngoing(true)
                        .setShowWhen(false)
                        .setContentIntent(pi)
                        .build();
                if (android.os.Build.VERSION.SDK_INT >= 29) {
                    startForeground(9876, n, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
                } else {
                    startForeground(9876, n);
                }
            } catch (Throwable e) {
                FileLog.e(e);
            }
        }
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    public void onDestroy() {
        super.onDestroy();
        SharedPreferences preferences = MessagesController.getGlobalNotificationsSettings();
        if (preferences.getBoolean("pushService", true)) {
            Intent intent = new Intent("org.telegram.start");
            intent.setPackage(getPackageName());
            sendBroadcast(intent);
        }
    }
}
