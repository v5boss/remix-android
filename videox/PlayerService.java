package com.v5boss.videox;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

/* Giữ app chạy khi tắt màn hình + thông báo có nút ⏮ ⏯ ⏭ + điều khiển trên màn hình khoá / tai nghe */
public class PlayerService extends Service {
    static final String ACT_STATE = "state", CH = "rx_play";
    MediaSession ms;
    String title = "VideoX";
    boolean playing = false;
    PowerManager.WakeLock wl;   // giữ máy không ngủ khi đang phát (tắt màn hình vẫn chạy)

    @Override
    public void onCreate() {
        super.onCreate();
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CH, "Đang phát", NotificationManager.IMPORTANCE_LOW));
        ms = new MediaSession(this, "VideoX");
        ms.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { send("toggle"); }
            @Override public void onPause() { send("toggle"); }
            @Override public void onSkipToNext() { send("next"); }
            @Override public void onSkipToPrevious() { send("prev"); }
        });
        ms.setActive(true);
        wl = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "VideoX:play");
        wl.setReferenceCounted(false);
    }

    void send(String c) { if (MainActivity.inst != null) MainActivity.inst.cmd(c); }

    @Override
    public int onStartCommand(Intent i, int flags, int id) {
        String a = i != null ? i.getAction() : null;
        if (ACT_STATE.equals(a)) {
            title = i.getStringExtra("title");
            if (title == null) title = "VideoX";
            playing = i.getBooleanExtra("playing", false);
            try { if (playing) wl.acquire(6 * 60 * 60 * 1000L); else if (wl.isHeld()) wl.release(); } catch (Exception e) { }
        } else if ("toggle".equals(a) || "next".equals(a) || "prev".equals(a)) {
            send(a);
        }
        update();
        return START_NOT_STICKY;
    }

    PendingIntent act(String a, int code) {
        Intent i = new Intent(this, PlayerService.class);
        i.setAction(a);
        return PendingIntent.getService(this, code, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    void update() {
        ms.setMetadata(new MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, "VideoX").build());
        ms.setPlaybackState(new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE
                        | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS)
                .setState(playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f)
                .build());
        Intent open = new Intent(this, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        Notification n = new Notification.Builder(this, CH)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle(title)
                .setContentText("VideoX")
                .setContentIntent(PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE))
                .setOngoing(playing)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .addAction(new Notification.Action.Builder(Icon.createWithResource(this, android.R.drawable.ic_media_previous), "Trước", act("prev", 1)).build())
                .addAction(new Notification.Action.Builder(Icon.createWithResource(this, playing ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play), playing ? "Dừng" : "Phát", act("toggle", 2)).build())
                .addAction(new Notification.Action.Builder(Icon.createWithResource(this, android.R.drawable.ic_media_next), "Sau", act("next", 3)).build())
                .setStyle(new Notification.MediaStyle().setMediaSession(ms.getSessionToken()).setShowActionsInCompactView(0, 1, 2))
                .build();
        // Luôn là dịch vụ nền trước khi app còn mở (đang dừng vẫn giữ, để nút Phát trên thông báo luôn dùng được)
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        else startForeground(1, n);
    }

    @Override
    public void onDestroy() {
        try { if (wl.isHeld()) wl.release(); } catch (Exception e) { }
        ms.release();
        getSystemService(NotificationManager.class).cancel(1);
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent i) { return null; }
}
