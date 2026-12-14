package cn.deepseek.rumian.audio;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import cn.deepseek.rumian.LockService;
import cn.deepseek.rumian.MainActivity;
import cn.deepseek.rumian.R;

/**
 * 锁机期间的离线助眠白噪音控制器：
 * 1) 注册系统原生 MediaSession 并发布 MediaStyle 通知，直接对接系统控制中心音乐卡片；
 * 2) 响应手表入睡停播、MediaSession.Callback、AudioFocus 抢占以及耳机断开（BECOMING_NOISY）自动暂停；
 * 3) 支持默认「手表托管（持续至系统停播/起床）」或可选 15 / 30 / 60 分钟备用渐弱定时。
 */
public final class SleepNoiseController {

    public static final String ACTION_TOGGLE = "cn.deepseek.rumian.NOISE_TOGGLE";
    public static final String ACTION_NEXT = "cn.deepseek.rumian.NOISE_NEXT";
    public static final String ACTION_PREV = "cn.deepseek.rumian.NOISE_PREV";
    public static final String ACTION_STOP = "cn.deepseek.rumian.NOISE_STOP";

    private static final String MEDIA_CHANNEL = "rumian_sleep_noise";
    private static final int MEDIA_NOTIF_ID = 2;
    private static final int[] TIMER_CYCLE = {0, 15, 30, 60};

    private final Context app;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final SleepNoiseDsp dsp = new SleepNoiseDsp();
    private final AudioManager audioManager;
    private final Runnable onStateChanged;

    private MediaSession mediaSession;
    private AudioFocusRequest focusRequest;
    private Bitmap coverArt;
    private BroadcastReceiver noisyReceiver;

    private volatile boolean playing = false;
    private volatile boolean ducked = false;
    private volatile int timerMin = 0; // 0 = 手表托管（不主动定时停），15/30/60 = 备用渐弱定时
    private volatile long timerStopAtElapsed = 0L;
    private volatile boolean released = false;

    private Thread audioThread;
    private volatile AudioTrack activeTrack;

    private final AudioManager.OnAudioFocusChangeListener focusListener = focusChange -> {
        if (released) return;
        switch (focusChange) {
            case AudioManager.AUDIOFOCUS_LOSS:
            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT:
                ducked = false;
                pauseInternal();
                break;
            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK:
                ducked = true;
                break;
            case AudioManager.AUDIOFOCUS_GAIN:
                ducked = false;
                break;
        }
    };

    public SleepNoiseController(Context c, Runnable onStateChanged) {
        this.app = c.getApplicationContext();
        this.onStateChanged = onStateChanged;
        this.audioManager = (AudioManager) app.getSystemService(Context.AUDIO_SERVICE);
        createMediaChannel();
        initMediaSession();
        registerNoisyReceiver();
    }

    public boolean isPlaying() { return playing; }

    public SleepNoiseDsp.Preset getPreset() { return dsp.getPreset(); }

    public int getTimerMin() { return timerMin; }

    public String getTimerLabel() {
        if (timerMin <= 0) return "手表托管";
        if (playing && timerStopAtElapsed > 0L) {
            long remMs = Math.max(0L, timerStopAtElapsed - SystemClock.elapsedRealtime());
            long m = Math.max(1L, (remMs + 59_999L) / 60_000L);
            return m + "分后淡出";
        }
        return timerMin + "分钟定时";
    }

    public synchronized void toggle() {
        if (playing) pause();
        else play();
    }

    public synchronized void play() {
        if (released) return;
        if (playing) return;
        if (!requestAudioFocus()) return;
        ducked = false;
        playing = true;
        refreshTimerDeadline();
        startAudioThread();
        updateMediaState();
        postMediaNotification(true);
        notifyUi();
    }

    public synchronized void pause() {
        if (released) return;
        pauseInternal();
    }

    private synchronized void pauseInternal() {
        boolean wasPlaying = playing;
        playing = false;
        timerStopAtElapsed = 0L;
        stopAudioThread();
        if (wasPlaying || mediaSession != null) {
            updateMediaState();
            if (mediaSession != null && mediaSession.isActive()) {
                postMediaNotification(false);
            }
        }
        notifyUi();
    }

    public synchronized void stopAll() {
        playing = false;
        timerStopAtElapsed = 0L;
        stopAudioThread();
        abandonAudioFocus();
        try {
            if (mediaSession != null) {
                mediaSession.setPlaybackState(buildPlaybackState(PlaybackState.STATE_STOPPED));
                mediaSession.setActive(false);
            }
        } catch (Throwable ignored) {}
        clearNotification();
        notifyUi();
    }

    public synchronized void nextPreset() {
        dsp.setPreset(dsp.getPreset().next());
        updateMetadata();
        updateMediaState();
        if (playing || (mediaSession != null && mediaSession.isActive())) {
            postMediaNotification(playing);
        }
        notifyUi();
    }

    public synchronized void prevPreset() {
        dsp.setPreset(dsp.getPreset().prev());
        updateMetadata();
        updateMediaState();
        if (playing || (mediaSession != null && mediaSession.isActive())) {
            postMediaNotification(playing);
        }
        notifyUi();
    }

    public synchronized void selectPreset(SleepNoiseDsp.Preset preset, boolean autoPlay) {
        if (preset == null || released) return;
        dsp.setPreset(preset);
        updateMetadata();
        updateMediaState();
        if (autoPlay && !playing) {
            play();
            return;
        }
        if (playing || (mediaSession != null && mediaSession.isActive())) {
            postMediaNotification(playing);
        }
        notifyUi();
    }

    public synchronized void cycleTimer() {
        int idx = 0;
        for (int i = 0; i < TIMER_CYCLE.length; i++) {
            if (TIMER_CYCLE[i] == timerMin) {
                idx = i;
                break;
            }
        }
        timerMin = TIMER_CYCLE[(idx + 1) % TIMER_CYCLE.length];
        refreshTimerDeadline();
        notifyUi();
    }

    private void refreshTimerDeadline() {
        if (timerMin > 0 && playing) {
            timerStopAtElapsed = SystemClock.elapsedRealtime() + timerMin * 60_000L;
        } else {
            timerStopAtElapsed = 0L;
        }
    }

    public synchronized void release() {
        if (released) return;
        released = true;
        stopAll();
        if (noisyReceiver != null) {
            try { app.unregisterReceiver(noisyReceiver); } catch (Throwable ignored) {}
            noisyReceiver = null;
        }
        if (mediaSession != null) {
            try { mediaSession.release(); } catch (Throwable ignored) {}
            mediaSession = null;
        }
        if (coverArt != null && !coverArt.isRecycled()) {
            try { coverArt.recycle(); } catch (Throwable ignored) {}
            coverArt = null;
        }
    }

    private void initMediaSession() {
        try {
            mediaSession = new MediaSession(app, "NightOrderSleepNoise");
            PendingIntent pi = PendingIntent.getActivity(app, 200,
                    new Intent(app, MainActivity.class),
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            mediaSession.setSessionActivity(pi);
            mediaSession.setCallback(new MediaSession.Callback() {
                @Override public void onPlay() { play(); }
                @Override public void onPause() { pause(); }
                @Override public void onStop() { stopAll(); }
                @Override public void onSkipToNext() { nextPreset(); }
                @Override public void onSkipToPrevious() { prevPreset(); }
            }, mainHandler);
            coverArt = buildMoonCoverArt();
            updateMetadata();
            mediaSession.setPlaybackState(buildPlaybackState(PlaybackState.STATE_PAUSED));
        } catch (Throwable ignored) {}
    }

    private void registerNoisyReceiver() {
        noisyReceiver = new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                if (intent != null && AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(intent.getAction())) {
                    pause();
                }
            }
        };
        try {
            IntentFilter f = new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
            if (Build.VERSION.SDK_INT >= 33) {
                app.registerReceiver(noisyReceiver, f, Context.RECEIVER_NOT_EXPORTED);
            } else {
                app.registerReceiver(noisyReceiver, f);
            }
        } catch (Throwable ignored) {}
    }

    private boolean requestAudioFocus() {
        if (audioManager == null) return true;
        try {
            AudioAttributes attrs = new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build();
            if (Build.VERSION.SDK_INT >= 26) {
                focusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                        .setAudioAttributes(attrs)
                        .setAcceptsDelayedFocusGain(false)
                        .setWillPauseWhenDucked(false)
                        .setOnAudioFocusChangeListener(focusListener, mainHandler)
                        .build();
                return audioManager.requestAudioFocus(focusRequest) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
            }
            @SuppressWarnings("deprecation")
            int res = audioManager.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN);
            return res == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        } catch (Throwable ignored) {
            return true;
        }
    }

    private void abandonAudioFocus() {
        if (audioManager == null) return;
        try {
            if (Build.VERSION.SDK_INT >= 26 && focusRequest != null) {
                audioManager.abandonAudioFocusRequest(focusRequest);
                focusRequest = null;
            }
        } catch (Throwable ignored) {}
    }

    private void startAudioThread() {
        stopAudioThread();
        audioThread = new Thread(() -> {
            AudioTrack track = null;
            try {
                int minBuf = AudioTrack.getMinBufferSize(
                        SleepNoiseDsp.SAMPLE_RATE,
                        AudioFormat.CHANNEL_OUT_MONO,
                        AudioFormat.ENCODING_PCM_16BIT);
                int chunkSamples = 2048;
                int bufBytes = Math.max(minBuf, chunkSamples * 2 * 2);

                AudioAttributes attrs = new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build();
                AudioFormat format = new AudioFormat.Builder()
                        .setSampleRate(SleepNoiseDsp.SAMPLE_RATE)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build();
                track = new AudioTrack(attrs, format, bufBytes,
                        AudioTrack.MODE_STREAM, AudioManager.AUDIO_SESSION_ID_GENERATE);
            } catch (Throwable ignored) {
                return;
            }

            if (track.getState() != AudioTrack.STATE_INITIALIZED) {
                try { track.release(); } catch (Throwable ignored) {}
                return;
            }

            activeTrack = track;
            short[] pcm = new short[2048];
            try {
                track.play();
                while (playing && !Thread.currentThread().isInterrupted()) {
                    float fade = 1.0f;
                    long stopAt = timerStopAtElapsed;
                    if (stopAt > 0L) {
                        long rem = stopAt - SystemClock.elapsedRealtime();
                        if (rem <= 0L) {
                            mainHandler.post(this::pause);
                            break;
                        }
                        if (rem < 8_000L) {
                            fade = Math.max(0.02f, rem / 8_000f);
                        }
                    }
                    float gain = (ducked ? 0.25f : 1.0f) * fade;
                    dsp.fillBuffer(pcm, pcm.length, gain);
                    int written = track.write(pcm, 0, pcm.length);
                    if (written < 0) break;
                }
            } catch (Throwable ignored) {
            } finally {
                try { track.pause(); } catch (Throwable ignored) {}
                try { track.flush(); } catch (Throwable ignored) {}
                try { track.release(); } catch (Throwable ignored) {}
                if (activeTrack == track) activeTrack = null;
            }
        }, "nightorder-sleep-noise");
        audioThread.start();
    }

    private void stopAudioThread() {
        Thread t = audioThread;
        audioThread = null;
        if (t != null) {
            t.interrupt();
        }
        AudioTrack tr = activeTrack;
        if (tr != null) {
            try { tr.pause(); } catch (Throwable ignored) {}
        }
    }

    private void updateMetadata() {
        if (mediaSession == null) return;
        try {
            SleepNoiseDsp.Preset p = dsp.getPreset();
            MediaMetadata.Builder mb = new MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE, p.title)
                    .putString(MediaMetadata.METADATA_KEY_ARTIST, "夜序 · 助眠白噪音")
                    .putString(MediaMetadata.METADATA_KEY_ALBUM, p.subtitle)
                    .putLong(MediaMetadata.METADATA_KEY_DURATION, -1L);
            if (coverArt != null && !coverArt.isRecycled()) {
                mb.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, coverArt)
                        .putBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON, coverArt);
            }
            mediaSession.setMetadata(mb.build());
        } catch (Throwable ignored) {}
    }

    private void updateMediaState() {
        if (mediaSession == null) return;
        try {
            if (playing) {
                mediaSession.setActive(true);
                mediaSession.setPlaybackState(buildPlaybackState(PlaybackState.STATE_PLAYING));
            } else {
                mediaSession.setPlaybackState(buildPlaybackState(PlaybackState.STATE_PAUSED));
            }
        } catch (Throwable ignored) {}
    }

    private PlaybackState buildPlaybackState(int state) {
        long actions = PlaybackState.ACTION_PLAY
                | PlaybackState.ACTION_PAUSE
                | PlaybackState.ACTION_PLAY_PAUSE
                | PlaybackState.ACTION_STOP
                | PlaybackState.ACTION_SKIP_TO_NEXT
                | PlaybackState.ACTION_SKIP_TO_PREVIOUS;
        return new PlaybackState.Builder()
                .setActions(actions)
                .setState(state, 0L, state == PlaybackState.STATE_PLAYING ? 1.0f : 0f)
                .build();
    }

    private void createMediaChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            try {
                NotificationChannel ch = new NotificationChannel(
                        MEDIA_CHANNEL, "助眠白噪音控制", NotificationManager.IMPORTANCE_LOW);
                ch.setShowBadge(false);
                ch.setSound(null, null);
                NotificationManager nm = app.getSystemService(NotificationManager.class);
                if (nm != null) nm.createNotificationChannel(ch);
            } catch (Throwable ignored) {}
        }
    }

    @SuppressWarnings("deprecation")
    private void postMediaNotification(boolean isPlaying) {
        NotificationManager nm = app.getSystemService(NotificationManager.class);
        if (nm == null || mediaSession == null) return;
        try {
            SleepNoiseDsp.Preset p = dsp.getPreset();
            PendingIntent prevPi = serviceActionPi(ACTION_PREV, 211);
            PendingIntent togglePi = serviceActionPi(ACTION_TOGGLE, 212);
            PendingIntent nextPi = serviceActionPi(ACTION_NEXT, 213);

            Notification.Builder b = (Build.VERSION.SDK_INT >= 26)
                    ? new Notification.Builder(app, MEDIA_CHANNEL)
                    : new Notification.Builder(app);
            b.setSmallIcon(R.drawable.ic_stat_night_order)
                    .setContentTitle(p.title)
                    .setContentText(isPlaying ? "夜序 · 助眠白噪音（支持手表自动暂停）" : "已暂停")
                    .setOngoing(isPlaying)
                    .setShowWhen(false)
                    .addAction(new Notification.Action.Builder(
                            android.R.drawable.ic_media_previous, "上一声景", prevPi).build())
                    .addAction(new Notification.Action.Builder(
                            isPlaying ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play,
                            isPlaying ? "暂停" : "播放", togglePi).build())
                    .addAction(new Notification.Action.Builder(
                            android.R.drawable.ic_media_next, "下一声景", nextPi).build())
                    .setStyle(new Notification.MediaStyle()
                            .setMediaSession(mediaSession.getSessionToken())
                            .setShowActionsInCompactView(0, 1, 2));
            if (coverArt != null && !coverArt.isRecycled()) {
                b.setLargeIcon(coverArt);
            }
            nm.notify(MEDIA_NOTIF_ID, b.build());
        } catch (Throwable ignored) {}
    }

    private PendingIntent serviceActionPi(String action, int reqCode) {
        Intent it = new Intent(app, LockService.class).setAction(action);
        return PendingIntent.getService(app, reqCode, it,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private void clearNotification() {
        NotificationManager nm = app.getSystemService(NotificationManager.class);
        if (nm != null) {
            try { nm.cancel(MEDIA_NOTIF_ID); } catch (Throwable ignored) {}
        }
    }

    private Bitmap buildMoonCoverArt() {
        Bitmap bmp = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        c.drawColor(0xFF0A0E17);
        Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
        glow.setShader(new RadialGradient(128, 118, 120,
                new int[]{0x44F0C882, 0x168EA4D2, 0x000A0E17},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(128, 118, 120, glow);

        Paint moon = new Paint(Paint.ANTI_ALIAS_FLAG);
        moon.setColor(0xFFF3D59B);
        moon.setStyle(Paint.Style.STROKE);
        moon.setStrokeWidth(7f);
        moon.setStrokeCap(Paint.Cap.ROUND);
        Path path = new Path();
        RectF outer = new RectF(82, 74, 174, 166);
        path.addArc(outer, -45f, 245f);
        RectF inner = new RectF(115, 78, 172, 134);
        path.arcTo(inner, 195f, -150f, false);
        path.close();
        c.drawPath(path, moon);
        return bmp;
    }

    private void notifyUi() {
        if (onStateChanged != null) {
            mainHandler.post(onStateChanged);
        }
    }
}
