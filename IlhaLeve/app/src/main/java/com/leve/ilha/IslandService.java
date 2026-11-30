package com.leve.ilha;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Icon;
import android.hardware.camera2.CameraManager;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.AudioRecordingConfiguration;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.text.TextUtils;
import android.widget.Toast;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Cérebro da ilha. Itens: ligação, timer, música, progresso (downloads/entregas/navegação) e
 * indicadores (câmera/microfone). O principal fica na pílula, o segundo vira a bolinha.
 * Notificações comuns, carregador e fone aparecem como cartão por alguns segundos.
 */
public class IslandService extends NotificationListenerService {
    static IslandService instance;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private IslandView view;
    private Content toast, call, timer, media, live, indicator, shownPrimary, shownSecondary;
    private String callKey, timerKey, liveKey;
    private final Set<String> dismissed = new HashSet<>();
    private boolean userExpanded, fullscreen, forceShow, screenOn = true, registered, holding;
    private int forced = -1;
    private long lastAudioToast;

    private MediaSessionManager msm;
    private MediaController mc;

    private final Set<String> camBusy = new HashSet<>();
    private boolean micBusy;
    private long adStart;

    private final Runnable clearToastTask = () -> {
        if (holding) return;           // digitando uma resposta
        toast = null;
        render();
    };
    private final Runnable collapseTask = () -> { userExpanded = false; render(); };
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            Content p = shownPrimary;
            if (view == null || p == null) return;
            if (p.type == Content.CALL || p.type == Content.TIMER) view.setTime(timeText(p));
            else if (p.type == Content.MEDIA) view.updateProgress();
            handler.postDelayed(this, 1000);
        }
    };

    private final MediaSessionManager.OnActiveSessionsChangedListener sessListener =
            this::pickController;

    private final MediaController.Callback mcCb = new MediaController.Callback() {
        @Override public void onPlaybackStateChanged(PlaybackState s) { refreshMedia(); }
        @Override public void onMetadataChanged(MediaMetadata m) { refreshMedia(); }
        @Override public void onSessionDestroyed() {
            handler.post(() -> {
                try {
                    pickController(msm.getActiveSessions(new ComponentName(
                            IslandService.this, IslandService.class)));
                } catch (Exception e) {
                    pickController(null);
                }
            });
        }
    };

    private final CameraManager.AvailabilityCallback camCb = new CameraManager.AvailabilityCallback() {
        @Override public void onCameraUnavailable(String id) { camBusy.add(id); updateIndicator(); }
        @Override public void onCameraAvailable(String id) { camBusy.remove(id); updateIndicator(); }
    };

    private final AudioManager.AudioRecordingCallback micCb = new AudioManager.AudioRecordingCallback() {
        @Override public void onRecordingConfigChanged(List<AudioRecordingConfiguration> configs) {
            micBusy = configs != null && !configs.isEmpty();
            updateIndicator();
        }
    };

    private final AudioDeviceCallback adCb = new AudioDeviceCallback() {
        @Override public void onAudioDevicesAdded(AudioDeviceInfo[] added) {
            if (SystemClock.elapsedRealtime() - adStart < 2500) return;      // ignora os já conectados
            if (!prefs.getBoolean("ind_audio", true)) return;
            for (AudioDeviceInfo d : added) {
                int t = d.getType();
                if (t == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || t == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                        || t == AudioDeviceInfo.TYPE_WIRED_HEADSET || t == AudioDeviceInfo.TYPE_WIRED_HEADPHONES
                        || t == AudioDeviceInfo.TYPE_USB_HEADSET || t == 26 /* BLE headset */) {
                    long now = SystemClock.elapsedRealtime();
                    if (now - lastAudioToast < 3000) return;
                    lastAudioToast = now;
                    CharSequence n = d.getProductName();
                    postToast(TextUtils.isEmpty(n) ? "Fone" : n.toString(), "Conectado", "\uD83C\uDFA7");
                    return;
                }
            }
        }
    };

    private final BroadcastReceiver rx = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            String a = i.getAction();
            if (Intent.ACTION_SCREEN_OFF.equals(a)) {
                screenOn = false;
                render();
            } else if (Intent.ACTION_SCREEN_ON.equals(a)) {
                screenOn = true;
                render();
            } else if (Intent.ACTION_POWER_CONNECTED.equals(a) && prefs.getBoolean("ind_charge", true)) {
                Intent b = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
                int pct = -1;
                if (b != null) {
                    int lvl = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                    int scale = b.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                    if (lvl >= 0 && scale > 0) pct = lvl * 100 / scale;
                }
                postToast("Carregando", pct >= 0 ? "Bateria em " + pct + "%" : null, "\uD83D\uDD0C");
            }
        }
    };

    // ------------------------------------------------------------ ciclo de vida

    @Override public void onCreate() {
        super.onCreate();
        prefs = getSharedPreferences("p", MODE_PRIVATE);
    }

    @Override public void onListenerConnected() {
        instance = this;
        prefs.edit().putBoolean("alive", true).apply();
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        screenOn = pm == null || pm.isInteractive();
        if (!registered) {
            registered = true;
            try {
                msm = (MediaSessionManager) getSystemService(Context.MEDIA_SESSION_SERVICE);
                ComponentName cn = new ComponentName(this, IslandService.class);
                msm.addOnActiveSessionsChangedListener(sessListener, cn, handler);
                pickController(msm.getActiveSessions(cn));
            } catch (Exception ignored) { }
            try {
                ((CameraManager) getSystemService(Context.CAMERA_SERVICE))
                        .registerAvailabilityCallback(camCb, handler);
            } catch (Exception ignored) { }
            try {
                AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
                am.registerAudioRecordingCallback(micCb, handler);
                adStart = SystemClock.elapsedRealtime();
                am.registerAudioDeviceCallback(adCb, handler);
            } catch (Exception ignored) { }
            try {
                IntentFilter f = new IntentFilter();
                f.addAction(Intent.ACTION_SCREEN_OFF);
                f.addAction(Intent.ACTION_SCREEN_ON);
                f.addAction(Intent.ACTION_POWER_CONNECTED);
                if (Build.VERSION.SDK_INT >= 33) registerReceiver(rx, f, Context.RECEIVER_NOT_EXPORTED);
                else registerReceiver(rx, f);
            } catch (Exception ignored) { }
        }
        try {
            for (StatusBarNotification s : getActiveNotifications()) handle(s, false);
        } catch (Exception ignored) { }
        if (prefs.getBoolean("keepalive", false)) KeepAliveService.start(this);
    }

    @Override public void onListenerDisconnected() { cleanup(); }

    @Override public void onDestroy() {
        cleanup();
        super.onDestroy();
    }

    @Override public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        render();
    }

    private void cleanup() {
        instance = null;
        if (prefs != null) prefs.edit().putBoolean("alive", false).apply();
        handler.removeCallbacksAndMessages(null);
        if (registered) {
            registered = false;
            try { if (msm != null) msm.removeOnActiveSessionsChangedListener(sessListener); }
            catch (Exception ignored) { }
            try {
                ((CameraManager) getSystemService(Context.CAMERA_SERVICE))
                        .unregisterAvailabilityCallback(camCb);
            } catch (Exception ignored) { }
            try {
                AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
                am.unregisterAudioRecordingCallback(micCb);
                am.unregisterAudioDeviceCallback(adCb);
            } catch (Exception ignored) { }
            try { unregisterReceiver(rx); } catch (Exception ignored) { }
        }
        if (mc != null) {
            try { mc.unregisterCallback(mcCb); } catch (Exception ignored) { }
            mc = null;
        }
        if (view != null) {
            view.destroy();
            view = null;
        }
        toast = call = timer = media = live = indicator = shownPrimary = shownSecondary = null;
        callKey = timerKey = liveKey = null;
        camBusy.clear();
        micBusy = false;
        dismissed.clear();
        userExpanded = false;
        holding = false;
        forced = -1;
    }

    // ------------------------------------------------------------- notificações

    @Override public void onNotificationPosted(StatusBarNotification sbn) { handle(sbn, true); }

    @Override public void onNotificationRemoved(StatusBarNotification sbn) {
        String k = sbn.getKey();
        boolean changed = false;
        if (k != null && k.equals(callKey)) { call = null; callKey = null; changed = true; }
        if (k != null && k.equals(timerKey)) { timer = null; timerKey = null; changed = true; }
        if (k != null && k.equals(liveKey)) { live = null; liveKey = null; changed = true; }
        if (changed) render();
    }

    private boolean blocked(String pkg) {
        Set<String> b = prefs.getStringSet("blocked", null);
        return b != null && b.contains(pkg);
    }

    private void handle(StatusBarNotification sbn, boolean fresh) {
        if (getPackageName().equals(sbn.getPackageName())) return;
        Notification n = sbn.getNotification();
        if ((n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return;
        Bundle e = n.extras;
        if (Notification.CATEGORY_TRANSPORT.equals(n.category)
                || e.containsKey(Notification.EXTRA_MEDIA_SESSION)) return; // música vem da sessão

        CharSequence t = e.getCharSequence(Notification.EXTRA_TITLE);
        CharSequence x = e.getCharSequence(Notification.EXTRA_TEXT);
        boolean ongoing = (n.flags & (Notification.FLAG_ONGOING_EVENT
                | Notification.FLAG_FOREGROUND_SERVICE)) != 0;
        boolean isCall = Notification.CATEGORY_CALL.equals(n.category);
        boolean chrono = e.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false);

        if (isCall && ongoing) {
            boolean isNew = !sbn.getKey().equals(callKey);
            call = make(Content.CALL, sbn, t, x);
            callKey = sbn.getKey();
            if (toast != null && toast.type == Content.CALL) toast = null;
            if (isNew) forced = -1;
            if (isNew && fresh && !chrono) {       // chamada tocando: expande por alguns segundos
                setToast(call, 8000);
            } else {
                render();
            }
            return;
        }
        if (!isCall && ongoing && chrono) {
            boolean isNew = !sbn.getKey().equals(timerKey);
            timer = make(Content.TIMER, sbn, t, x);
            timerKey = sbn.getKey();
            if (isNew) forced = -1;
            render();
            return;
        }
        if (ongoing) {
            int max = e.getInt(Notification.EXTRA_PROGRESS_MAX, 0);
            boolean indet = e.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false);
            boolean hasProg = max > 0 && !indet;
            boolean nav = "navigation".equals(n.category);
            if (prefs.getBoolean("live", true) && (hasProg || nav) && !blocked(sbn.getPackageName())
                    && !(TextUtils.isEmpty(t) && TextUtils.isEmpty(x))) {
                Content c = make(Content.LIVE, sbn, t, x);
                if (hasProg) {
                    c.progress = Math.min(1f, e.getInt(Notification.EXTRA_PROGRESS, 0) / (float) max);
                    c.badge = Math.round(c.progress * 100f) + "%";
                    c.badgeColor = prefs.getInt("accent", 0xFF3DDC84);
                }
                live = c;
                liveKey = sbn.getKey();
                render();
            }
            return;
        }
        if (!fresh || blocked(sbn.getPackageName()) || dndActive()) return;
        if (TextUtils.isEmpty(t) && TextUtils.isEmpty(x)) return;
        Content tc = make(Content.TOAST, sbn, t, x);
        long ms = prefs.getInt("toast_s", 4) * 1000L;
        if (tc.replyAction != null) ms = Math.max(ms, 6000L);
        setToast(tc, ms);
        if (prefs.getBoolean("cancel_orig", false)) {
            try { cancelNotification(sbn.getKey()); } catch (Exception ignored) { }
        }
    }

    private Content make(int type, StatusBarNotification sbn, CharSequence t, CharSequence x) {
        Notification n = sbn.getNotification();
        Content c = new Content();
        c.type = type;
        c.key = sbn.getKey();
        c.title = TextUtils.isEmpty(t) ? x : t;
        c.text = TextUtils.isEmpty(t) ? null : x;
        if (TextUtils.isEmpty(c.title)) c.title = type == Content.CALL ? "Chamada" : "Timer";
        c.tap = n.contentIntent;
        c.when = n.when;
        c.chrono = n.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false);
        c.countdown = n.extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN, false);
        if (type == Content.TOAST || type == Content.LIVE) {
            try { c.icon = getPackageManager().getApplicationIcon(sbn.getPackageName()); }
            catch (Exception ignored) { }
            if (type == Content.TOAST && n.actions != null) {
                for (Notification.Action a : n.actions) {
                    RemoteInput[] ris = a.getRemoteInputs();
                    if (ris == null || a.actionIntent == null) continue;
                    for (RemoteInput ri : ris) {
                        if (ri.getAllowFreeFormInput()) {
                            c.replyAction = a;
                            c.replyInput = ri;
                            break;
                        }
                    }
                    if (c.replyAction != null) break;
                }
            }
        } else if (type == Content.CALL) {
            c.tint = 0xFF2E7D32;
            try {
                Icon li = n.getLargeIcon();
                if (li != null) c.icon = li.loadDrawable(this);
            } catch (Exception ignored) { }
            if (n.actions != null) {
                for (Notification.Action a : n.actions) {
                    String ttl = a.title == null ? "" : a.title.toString().toLowerCase(Locale.ROOT);
                    if (ttl.contains("desligar") || ttl.contains("encerrar") || ttl.contains("hang")
                            || ttl.contains("end") || ttl.contains("decline") || ttl.contains("recusar")) {
                        c.hangup = a.actionIntent;
                    } else if (ttl.contains("viva") || ttl.contains("alto") || ttl.contains("speaker")) {
                        c.speaker = a.actionIntent;
                    }
                }
                if (c.hangup == null && n.actions.length == 1) c.hangup = n.actions[0].actionIntent;
            }
        }
        return c;
    }

    private void setToast(Content c, long ms) {
        toast = c;
        handler.removeCallbacks(clearToastTask);
        handler.postDelayed(clearToastTask, ms);
        render();
    }

    private void postToast(String title, String text, String glyph) {
        if (dndActive()) return;
        Content c = new Content();
        c.type = Content.TOAST;
        c.title = title;
        c.text = text;
        c.glyph = glyph;
        setToast(c, 3500);
    }

    // -------------------------------------------------------------- indicadores

    private void updateIndicator() {
        boolean cam = prefs.getBoolean("ind_cam", true) && !camBusy.isEmpty();
        boolean mic = prefs.getBoolean("ind_mic", true) && micBusy;
        if (!cam && !mic) {
            indicator = null;
        } else {
            Content c = new Content();
            c.type = Content.INDICATOR;
            c.key = "ind" + cam + mic;
            c.title = cam && mic ? "Câmera e microfone em uso" : cam ? "Câmera em uso" : "Microfone em uso";
            c.glyph = cam ? "\uD83D\uDCF7" : "\uD83C\uDFA4";
            c.badge = "\u25CF";
            c.badgeColor = cam ? 0xFF3DDC84 : 0xFFFF9F0A;
            indicator = c;
        }
        render();
    }

    // -------------------------------------------------------------------- mídia

    private void pickController(List<MediaController> list) {
        MediaController best = null;
        if (list != null) {
            for (MediaController c : list) {
                PlaybackState s = c.getPlaybackState();
                if (s != null && s.getState() == PlaybackState.STATE_PLAYING) { best = c; break; }
            }
            if (best == null && mc != null) {
                for (MediaController c : list) {
                    if (c.getSessionToken().equals(mc.getSessionToken())) { best = c; break; }
                }
            }
            if (best == null && !list.isEmpty()) best = list.get(0);
        }
        if (mc != null && (best == null || !best.getSessionToken().equals(mc.getSessionToken()))) {
            try { mc.unregisterCallback(mcCb); } catch (Exception ignored) { }
            mc = null;
        }
        if (best != null && mc == null) {
            mc = best;
            mc.registerCallback(mcCb, handler);
        }
        refreshMedia();
    }

    private void refreshMedia() {
        Content c = null;
        if (mc != null) {
            PlaybackState s = mc.getPlaybackState();
            int st = s == null ? PlaybackState.STATE_NONE : s.getState();
            MediaMetadata m = mc.getMetadata();
            if ((st == PlaybackState.STATE_PLAYING || st == PlaybackState.STATE_PAUSED) && m != null) {
                c = new Content();
                c.type = Content.MEDIA;
                c.playing = st == PlaybackState.STATE_PLAYING;
                String title = m.getString(MediaMetadata.METADATA_KEY_TITLE);
                c.title = TextUtils.isEmpty(title) ? "Reproduzindo" : title;
                c.text = m.getString(MediaMetadata.METADATA_KEY_ARTIST);
                c.key = c.title + "|" + c.text;
                Bitmap b = m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
                if (b == null) b = m.getBitmap(MediaMetadata.METADATA_KEY_ART);
                if (b == null) b = m.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON);
                if (b != null) {
                    c.icon = new BitmapDrawable(getResources(), b);
                    c.tint = Colors.dominant(b);
                }
                c.tap = mc.getSessionActivity();
                c.duration = m.getLong(MediaMetadata.METADATA_KEY_DURATION);
                c.position = s.getPosition();
                c.posTime = s.getLastPositionUpdateTime();
                c.speed = s.getPlaybackSpeed();
            }
        }
        media = c;
        render();
    }

    void mediaPrev() {
        if (mc != null) mc.getTransportControls().skipToPrevious();
        bump();
    }

    void mediaNext() {
        if (mc != null) mc.getTransportControls().skipToNext();
        bump();
    }

    void mediaPlayPause() {
        if (mc != null) {
            PlaybackState s = mc.getPlaybackState();
            if (s != null && s.getState() == PlaybackState.STATE_PLAYING) {
                mc.getTransportControls().pause();
            } else {
                mc.getTransportControls().play();
            }
        }
        bump();
    }

    void mediaSeek(float frac) {
        if (mc != null && media != null && media.duration > 0) {
            mc.getTransportControls().seekTo((long) (frac * media.duration));
        }
        bump();
    }

    // ------------------------------------------------------------------ ligação

    void callHangup() {
        if (call != null && call.hangup != null) {
            try { call.hangup.send(); } catch (Exception ignored) { }
        }
    }

    void callSpeaker() {
        if (call != null && call.speaker != null) {
            try { call.speaker.send(); } catch (Exception ignored) { }
        }
        bump();
    }

    // ---------------------------------------------------------- resposta / extras

    /** Enviado pela ilha: manda o texto pela resposta rápida da própria notificação. */
    void sendReply(String text) {
        Content c = shownPrimary;
        if (c == null || c.replyAction == null || c.replyInput == null) return;
        try {
            android.content.Intent i = new android.content.Intent();
            Bundle res = new Bundle();
            res.putCharSequence(c.replyInput.getResultKey(), text);
            RemoteInput.addResultsToIntent(new RemoteInput[]{c.replyInput}, i, res);
            c.replyAction.actionIntent.send(this, 0, i);
        } catch (PendingIntent.CanceledException e) {
            Toast.makeText(this, "Não foi possível enviar", Toast.LENGTH_SHORT).show();
            return;
        } catch (Exception ignored) { return; }
        holding = false;
        handler.removeCallbacks(clearToastTask);
        toast = null;
        render();
        handler.postDelayed(() -> postToast("Enviado", null, "\u2714"), 250);
    }

    /** Segura (ou solta) o cartão enquanto o usuário digita. */
    void holdToast(boolean h) {
        holding = h;
        handler.removeCallbacks(clearToastTask);
        if (!h && toast != null) handler.postDelayed(clearToastTask, 2500);
    }

    void refresh() { render(); }

    private boolean dndActive() {
        if (!prefs.getBoolean("dnd", true)) return false;
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            int f = nm.getCurrentInterruptionFilter();
            return f != NotificationManager.INTERRUPTION_FILTER_ALL
                    && f != NotificationManager.INTERRUPTION_FILTER_UNKNOWN;
        } catch (Exception e) {
            return false;
        }
    }

    // ------------------------------------------------------------------ toques

    void onCompactTap() {
        userExpanded = true;
        bump();
        render();
    }

    void onBubbleTap() {
        if (shownSecondary == null) return;
        forced = shownSecondary.type;     // a bolinha vira a principal
        userExpanded = true;
        bump();
        render();
    }

    void onExpandedTap() { openAndCollapse(); }

    void onLongPress() { openAndCollapse(); }

    private void openAndCollapse() {
        Content c = shownPrimary;
        if (c != null && c.tap != null) {
            try { c.tap.send(); } catch (Exception ignored) { }
        }
        holding = false;
        handler.removeCallbacks(clearToastTask);
        handler.removeCallbacks(collapseTask);
        toast = null;
        userExpanded = false;
        render();
    }

    /** Arrastou de lado ou para cima: dispensa o cartão, recolhe ou esconde o item. */
    void onSwipe() {
        if (toast != null) {
            holding = false;
            handler.removeCallbacks(clearToastTask);
            toast = null;
        } else if (userExpanded) {
            handler.removeCallbacks(collapseTask);
            userExpanded = false;
        } else if (shownPrimary != null) {
            dismissed.add(shownPrimary.id());
        }
        render();
    }

    /** A janela da ilha informa se a barra de status sumiu (app em tela cheia). */
    void onInsets(final boolean full) {
        handler.post(() -> {
            if (full != fullscreen) {
                fullscreen = full;
                render();
            }
        });
    }

    private void bump() {
        if (!userExpanded) return;
        handler.removeCallbacks(collapseTask);
        handler.postDelayed(collapseTask, 6000);
    }

    void showTest() {
        forceShow = true;
        if (view != null) {
            view.destroy();
            view = null;
        }
        Content c = new Content();
        c.type = Content.TOAST;
        c.title = "Ilha Leve";
        c.text = "Funcionando! Arraste para dispensar.";
        setToast(c, 4000);
        // Auto-calibração: o teste roda com o app aberto (barra de status visível).
        // Se mesmo assim a detecção disser "tela cheia", ela não funciona neste aparelho.
        handler.postDelayed(() -> {
            forceShow = false;
            if (fullscreen && prefs.getBoolean("hide_full", true)) {
                prefs.edit().putBoolean("hide_full", false).apply();
                fullscreen = false;
                Toast.makeText(this, "A detecção de tela cheia não funciona neste aparelho e foi desativada.",
                        Toast.LENGTH_LONG).show();
                render();
            }
        }, 1800);
    }

    // ------------------------------------------------------------------ render

    private Content find(int type) {
        switch (type) {
            case Content.CALL: return call;
            case Content.TIMER: return timer;
            case Content.MEDIA: return media;
            case Content.LIVE: return live;
            case Content.INDICATOR: return indicator;
            default: return null;
        }
    }

    private Content[] items() {
        return new Content[]{call, timer, media != null && media.playing ? media : null, live, indicator};
    }

    private void validateForced() {
        if (forced < 0) return;
        Content f = find(forced);
        if (f == null || (forced == Content.MEDIA && !f.playing && !userExpanded)) forced = -1;
    }

    private void pruneDismissed() {
        if (dismissed.isEmpty()) return;
        Set<String> present = new HashSet<>();
        for (Content c : new Content[]{call, timer, media, live, indicator}) {
            if (c != null) present.add(c.id());
        }
        dismissed.retainAll(present);
    }

    private Content pickPrimary() {
        if (forced >= 0) {
            Content f = find(forced);
            if (f != null && !dismissed.contains(f.id())) return f;
        }
        for (Content c : items()) {
            if (c != null && !dismissed.contains(c.id())) return c;
        }
        return null;
    }

    private Content pickSecondary(Content p) {
        if (p == null) return null;
        for (Content c : items()) {
            if (c != null && c != p && !dismissed.contains(c.id())) return c;
        }
        return null;
    }

    private boolean landscape() {
        return getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
    }

    private void render() {
        if (!prefs.getBoolean("enabled", true)) {
            handler.removeCallbacks(tick);
            if (view != null) view.destroy();
            return;
        }
        Content p, sec;
        int target;
        if (toast != null) {
            p = toast;
            sec = null;
            target = IslandView.ST_EXPANDED;
        } else {
            validateForced();
            pruneDismissed();
            p = pickPrimary();
            sec = pickSecondary(p);
            target = userExpanded ? IslandView.ST_EXPANDED : IslandView.ST_COMPACT;
        }
        if (p == null) {
            shownPrimary = shownSecondary = null;
            userExpanded = false;
            forced = -1;
            handler.removeCallbacks(tick);
            handler.removeCallbacks(collapseTask);
            if (view != null) view.hide();
            return;
        }
        shownPrimary = p;
        shownSecondary = sec;
        if (!Settings.canDrawOverlays(this)) return;

        boolean hideNow = !screenOn
                || (!forceShow && prefs.getBoolean("hide_land", true) && landscape());
        if (hideNow) {                       // nada desenhado (tela apagada ou na horizontal)
            handler.removeCallbacks(tick);
            if (view != null) view.destroy();
            return;
        }
        if (view == null || !view.isActive()) {
            view = new IslandView(this, prefs);
        }
        view.show(p, sec, target);
        boolean sup = !forceShow && prefs.getBoolean("hide_full", true) && fullscreen;
        view.setSuppressed(sup);

        handler.removeCallbacks(tick);
        boolean needTick = p.type == Content.CALL || p.type == Content.TIMER
                || (p.type == Content.MEDIA && target == IslandView.ST_EXPANDED);
        if (needTick && !sup) tick.run();
    }

    private String timeText(Content c) {
        if (!c.chrono) return "";
        long now = System.currentTimeMillis();
        long ms = c.countdown ? c.when - now : now - c.when;
        if (ms < 0) ms = 0;
        long s = ms / 1000;
        long h = s / 3600, m = (s % 3600) / 60, sec = s % 60;
        return h > 0
                ? String.format(Locale.US, "%d:%02d:%02d", h, m, sec)
                : String.format(Locale.US, "%02d:%02d", m, sec);
    }
}
