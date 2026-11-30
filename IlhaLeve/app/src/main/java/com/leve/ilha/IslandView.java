package com.leve.ilha;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityManager;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.Interpolator;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Locale;

/**
 * Janela da ilha. Linha: [pílula principal][bolinha secundária].
 * Estados: CAM (bolinha na câmera) -> COMPACT -> EXPANDED (cartão).
 * A capa/ícone ("hero") viaja de uma forma para a outra; textos entram escalonados;
 * gestos com física (arrastar, puxar para baixo, soltar com mola); vibração leve.
 */
final class IslandView extends FrameLayout {
    static final int ST_NONE = 0, ST_CAM = 1, ST_COMPACT = 2, ST_EXPANDED = 3;
    private static final int GREEN = 0xFF3DDC84;
    private static final int CARD = 0xFF2B2B2B;
    private static final Interpolator SPRING = new Spring(0.62, 2.0, 0.5);
    private static final Interpolator SOFT = new Spring(0.55, 2.4, 0.55);

    private final IslandService svc;
    private final WindowManager wm;
    private final WindowManager.LayoutParams wlp;
    private final LinearLayout row;
    private final FrameLayout pill, bubble;
    private final LinearLayout.LayoutParams pillLp;
    private final GradientDrawable bg = new GradientDrawable();
    private final GradientDrawable cardGrad = new GradientDrawable();
    private final View cardBg;
    private final FrameLayout compact;
    private final LinearLayout expanded, controls, progressRow, replyRow;
    private final FrameLayout.LayoutParams expLp, heroLp;
    private final IconSlot hero, bubbleCover;
    private final IconView leftPhone, bubblePhone, playIc;
    private final Equalizer eq;
    private final TextView timeTv, timeBig, title, text, elapsedTv, durTv, replyChip;
    private final EditText replyEt;
    private final FrameLayout speakerBtn, hangBtn;
    private final ProgressView progress;
    private final int camPx, compactW, compactH, expW, margin, bubbleExtra, rimPx;
    private final int accent, tintMode, tintColor, cornerPx, slop;
    private final boolean glass, rim, pulseOn, haptics;

    private int state = ST_NONE;
    private boolean attached, hasSec, suppressed, swiping, swipedOut, replying, crossed;
    private float radius, ca, ea, downX, downY;
    private ValueAnimator anim, pulseAnim, tintAnim;
    private int animTarget = -1, animTw, animTh, shownBase, pulseColor;
    private Content cur;
    private String lastTime = "00:00", bubbleId, lastAnnounced;

    IslandView(final IslandService s, SharedPreferences p) {
        super(s);
        svc = s;
        wm = (WindowManager) s.getSystemService(Context.WINDOW_SERVICE);
        camPx = dp(p.getInt("cam", 26));
        compactW = dp(p.getInt("cw", 150));
        compactH = dp(36);
        expW = dp(p.getInt("w", 300));
        margin = dp(24);
        bubbleExtra = dp(36);
        accent = p.getInt("accent", GREEN);
        tintMode = p.getInt("tint_mode", 0);
        tintColor = p.getInt("tint_color", 0xFF3A6EA5);
        cornerPx = dp(p.getInt("corner", 28));
        slop = ViewConfiguration.get(s).getScaledTouchSlop();
        glass = p.getBoolean("glass", false);
        rim = p.getBoolean("rim", true);
        pulseOn = p.getBoolean("pulse", true);
        haptics = p.getBoolean("haptics", true);
        rimPx = Math.max(1, dp(1) / 2);

        wlp = new WindowManager.LayoutParams(camPx + 2 * margin, camPx + margin,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        wlp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        wlp.y = dp(p.getInt("y", 8));
        wlp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING;
        if (Build.VERSION.SDK_INT >= 28) {
            wlp.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }

        // detecção de tela cheia: a barra de status some nos insets da nossa janela
        setOnApplyWindowInsetsListener((v, ins) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                s.onInsets(!ins.isVisible(WindowInsets.Type.statusBars()));
            }
            return ins;
        });

        // ---------- linha: pílula + bolinha ----------
        row = new LinearLayout(s);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        addView(row, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.CENTER_HORIZONTAL));

        bg.setColor(0xFF000000);
        bg.setStroke(rimPx, rim ? 0x22FFFFFF : 0);
        pill = new FrameLayout(s);
        pill.setBackground(bg);
        pill.setClipToOutline(true);
        pillLp = new LinearLayout.LayoutParams(camPx, camPx);
        row.addView(pill, pillLp);
        radius = camPx / 2f;
        bg.setCornerRadius(radius);

        bubble = new FrameLayout(s);
        GradientDrawable bb = new GradientDrawable();
        bb.setShape(GradientDrawable.OVAL);
        bb.setColor(0xFF000000);
        bb.setStroke(rimPx, rim ? 0x22FFFFFF : 0);
        bubble.setBackground(bb);
        bubbleCover = new IconSlot(s, false, dp(5), 11);
        bubble.addView(bubbleCover, new FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER));
        bubblePhone = new IconView(s, IconView.PHONE);
        bubblePhone.setColor(GREEN);
        bubble.addView(bubblePhone, new FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER));
        bubble.setOnClickListener(hc(2, () -> s.onBubbleTap()));
        bubble.setVisibility(View.GONE);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(30), dp(30));
        blp.leftMargin = dp(6);
        row.addView(bubble, blp);

        // ---------- fundo do cartão ----------
        cardGrad.setOrientation(GradientDrawable.Orientation.BL_TR);
        cardGrad.setColors(new int[]{CARD, CARD});
        cardBg = new View(s);
        cardBg.setBackground(cardGrad);
        pill.addView(cardBg, new FrameLayout.LayoutParams(-1, -1));

        // ---------- forma compacta ----------
        compact = new FrameLayout(s);
        FrameLayout.LayoutParams llp = new FrameLayout.LayoutParams(dp(24), dp(24),
                Gravity.START | Gravity.CENTER_VERTICAL);
        llp.leftMargin = dp(10);
        leftPhone = new IconView(s, IconView.PHONE);
        leftPhone.setColor(GREEN);
        compact.addView(leftPhone, llp);
        eq = new Equalizer(s);
        eq.setColor(accent);
        FrameLayout.LayoutParams elp = new FrameLayout.LayoutParams(dp(20), dp(14),
                Gravity.END | Gravity.CENTER_VERTICAL);
        elp.rightMargin = dp(12);
        compact.addView(eq, elp);
        timeTv = tv(14, GREEN, true, 1);
        timeTv.setFontFeatureSettings("tnum");
        FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.END | Gravity.CENTER_VERTICAL);
        tlp.rightMargin = dp(14);
        compact.addView(timeTv, tlp);
        compact.setOnClickListener(hc(0, () -> s.onCompactTap()));
        compact.setOnLongClickListener(v -> { haptic(0); s.onLongPress(); return true; });
        pill.addView(compact, new FrameLayout.LayoutParams(compactW, compactH,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL));

        // ---------- cartão expandido ----------
        LinearLayout top = new LinearLayout(s);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(new View(s), new LinearLayout.LayoutParams(dp(52), dp(52)));   // espaço da capa (hero)
        LinearLayout col = new LinearLayout(s);
        col.setOrientation(LinearLayout.VERTICAL);
        title = tv(16, 0xFFFFFFFF, true, 1);
        text = tv(13, 0xFFC4C4C4, false, 1);
        for (TextView t : new TextView[]{title, text}) {
            t.setSingleLine(true);
            t.setEllipsize(TextUtils.TruncateAt.MARQUEE);
            t.setMarqueeRepeatLimit(-1);
            t.setSelected(true);
        }
        col.addView(title);
        col.addView(text);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        clp.leftMargin = dp(12);
        top.addView(col, clp);
        timeBig = tv(16, accent, true, 1);
        timeBig.setFontFeatureSettings("tnum");
        top.addView(timeBig);

        IconView spIc = new IconView(s, IconView.SPEAKER);
        speakerBtn = circleBtn(s, 0x40FFFFFF, spIc);
        speakerBtn.setContentDescription("Viva-voz");
        speakerBtn.setOnClickListener(hc(0, () -> s.callSpeaker()));
        LinearLayout.LayoutParams sbl = new LinearLayout.LayoutParams(dp(42), dp(42));
        sbl.leftMargin = dp(8);
        top.addView(speakerBtn, sbl);
        IconView hgIc = new IconView(s, IconView.HANGUP);
        hangBtn = circleBtn(s, 0xFFFF3B30, hgIc);
        hangBtn.setContentDescription("Desligar");
        hangBtn.setOnClickListener(hc(3, () -> s.callHangup()));
        LinearLayout.LayoutParams hbl = new LinearLayout.LayoutParams(dp(42), dp(42));
        hbl.leftMargin = dp(8);
        top.addView(hangBtn, hbl);
        top.setOnClickListener(hc(0, () -> s.onExpandedTap()));
        top.setOnLongClickListener(v -> { haptic(0); s.onLongPress(); return true; });

        controls = new LinearLayout(s);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        controls.setGravity(Gravity.CENTER);
        FrameLayout prevB = circleBtn(s, 0x33000000, new IconView(s, IconView.PREV));
        playIc = new IconView(s, IconView.PLAYPAUSE);
        FrameLayout playB = circleBtn(s, 0x4D000000, playIc);
        FrameLayout nextB = circleBtn(s, 0x33000000, new IconView(s, IconView.NEXT));
        prevB.setContentDescription("Faixa anterior");
        playB.setContentDescription("Reproduzir ou pausar");
        nextB.setContentDescription("Próxima faixa");
        prevB.setOnClickListener(hc(0, () -> s.mediaPrev()));
        playB.setOnClickListener(hc(0, () -> s.mediaPlayPause()));
        nextB.setOnClickListener(hc(0, () -> s.mediaNext()));
        LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(dp(40), dp(40));
        pl.leftMargin = dp(10);
        pl.rightMargin = dp(10);
        LinearLayout.LayoutParams pbig = new LinearLayout.LayoutParams(dp(54), dp(54));
        pbig.leftMargin = dp(10);
        pbig.rightMargin = dp(10);
        controls.addView(prevB, pl);
        controls.addView(playB, pbig);
        controls.addView(nextB, new LinearLayout.LayoutParams(pl));

        progressRow = new LinearLayout(s);
        progressRow.setOrientation(LinearLayout.HORIZONTAL);
        progressRow.setGravity(Gravity.CENTER_VERTICAL);
        elapsedTv = tv(11, 0xCCFFFFFF, false, 1);
        durTv = tv(11, 0xCCFFFFFF, false, 1);
        elapsedTv.setFontFeatureSettings("tnum");
        durTv.setFontFeatureSettings("tnum");
        progress = new ProgressView(s);
        progress.setOnSeek(f -> s.mediaSeek(f));
        progressRow.addView(elapsedTv);
        LinearLayout.LayoutParams prl = new LinearLayout.LayoutParams(0, dp(22), 1f);
        prl.leftMargin = dp(6);
        prl.rightMargin = dp(6);
        progressRow.addView(progress, prl);
        progressRow.addView(durTv);

        // ---------- resposta rápida ----------
        replyChip = tv(13, 0xFFFFFFFF, true, 1);
        replyChip.setText("Responder");
        replyChip.setPadding(dp(14), dp(7), dp(14), dp(7));
        GradientDrawable chipBg = new GradientDrawable();
        chipBg.setColor(0x33FFFFFF);
        chipBg.setCornerRadius(dp(16));
        replyChip.setBackground(chipBg);
        replyChip.setOnClickListener(hc(0, () -> startReply()));

        replyRow = new LinearLayout(s);
        replyRow.setOrientation(LinearLayout.HORIZONTAL);
        replyRow.setGravity(Gravity.CENTER_VERTICAL);
        replyEt = new EditText(s);
        replyEt.setHint("Responder...");
        replyEt.setHintTextColor(0x99FFFFFF);
        replyEt.setTextColor(0xFFFFFFFF);
        replyEt.setTextSize(15);
        replyEt.setSingleLine(true);
        replyEt.setImeOptions(EditorInfo.IME_ACTION_SEND);
        GradientDrawable etBg = new GradientDrawable();
        etBg.setColor(0x26FFFFFF);
        etBg.setCornerRadius(dp(20));
        replyEt.setBackground(etBg);
        replyEt.setPadding(dp(14), dp(8), dp(14), dp(8));
        replyEt.setOnEditorActionListener((v, actionId, ev) -> { submitReply(); return true; });
        replyRow.addView(replyEt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        IconView sendIc = new IconView(s, IconView.SEND);
        sendIc.setColor(0xFF000000);
        FrameLayout sendB = circleBtn(s, 0xFFFFFFFF, sendIc);
        sendB.setContentDescription("Enviar");
        sendB.setOnClickListener(hc(2, () -> submitReply()));
        LinearLayout.LayoutParams sbtn = new LinearLayout.LayoutParams(dp(38), dp(38));
        sbtn.leftMargin = dp(8);
        replyRow.addView(sendB, sbtn);
        replyRow.setVisibility(View.GONE);

        expanded = new LinearLayout(s);
        expanded.setOrientation(LinearLayout.VERTICAL);
        expanded.setPadding(dp(14), dp(14), dp(14), dp(12));
        expanded.addView(top);
        LinearLayout.LayoutParams rcl = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rcl.topMargin = dp(10);
        expanded.addView(replyChip, rcl);
        LinearLayout.LayoutParams rrl = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rrl.topMargin = dp(10);
        expanded.addView(replyRow, rrl);
        LinearLayout.LayoutParams ctl = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ctl.topMargin = dp(8);
        expanded.addView(controls, ctl);
        LinearLayout.LayoutParams prg = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        prg.topMargin = dp(2);
        expanded.addView(progressRow, prg);
        expLp = new FrameLayout.LayoutParams(expW, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        pill.addView(expanded, expLp);

        // ---------- hero: a capa que viaja entre as formas (fica por cima) ----------
        hero = new IconSlot(s, false, dp(6), 13);
        heroLp = new FrameLayout.LayoutParams(dp(24), dp(24), Gravity.TOP | Gravity.START);
        heroLp.leftMargin = dp(10);
        heroLp.topMargin = (compactH - dp(24)) / 2;
        pill.addView(hero, heroLp);

        setGroupAlpha(0f, 0f);
    }

    // ------------------------------------------------------------------ API

    boolean isActive() { return attached; }

    void show(Content c, Content sec, int target) {
        hasSec = sec != null;
        bind(c, sec);
        if (!attached) {
            try { wm.addView(this, wlp); } catch (Exception e) { return; }
            attached = true;
            state = ST_CAM;
            pillLp.width = camPx;
            pillLp.height = camPx;
            pill.setLayoutParams(pillLp);
            radius = camPx / 2f;
            bg.setCornerRadius(radius);
            pill.invalidateOutline();
            setGroupAlpha(0f, 0f);
        }
        if (swipedOut) {           // item dispensado, mas ainda há algo para mostrar
            swipedOut = false;
            row.setTranslationX(0f);
            row.setTranslationY(0f);
            row.setAlpha(0f);
            row.animate().alpha(1f).setDuration(140).start();
        }
        announce(c);
        goTo(target);
        if (state == ST_COMPACT && (anim == null || !anim.isRunning())) {
            resizeWindow(compactWindowW(), compactH + margin);
        }
    }

    void hide() {
        if (!attached) return;
        if (swipedOut || (state == ST_CAM && pillLp.width == camPx && pillLp.height == camPx)) {
            detach();
            return;
        }
        goTo(ST_CAM);
    }

    void destroy() { detach(); }

    /** Esconde sem desanexar (a janela continua lendo os insets para detectar tela cheia). */
    void setSuppressed(boolean s) {
        if (!attached || suppressed == s) return;
        suppressed = s;
        row.setVisibility(s ? View.INVISIBLE : View.VISIBLE);
        if (s) {
            stopPulse();
            wlp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        } else {
            wlp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        }
        try { wm.updateViewLayout(this, wlp); } catch (Exception ignored) { }
    }

    void setTime(String s) {
        lastTime = s;
        if (cur == null) return;
        if (cur.type == Content.CALL || cur.type == Content.TIMER) timeTv.setText(s);
        if (cur.type == Content.CALL) text.setText(s);
        else if (cur.type == Content.TIMER) timeBig.setText(s);
    }

    void updateProgress() {
        if (cur == null || cur.type != Content.MEDIA) return;
        long dur = cur.duration, pos = cur.currentPos();
        elapsedTv.setText(fmt(pos));
        durTv.setText(dur > 0 ? fmt(dur) : "--:--");
        progress.setFrac(dur > 0 ? pos / (float) dur : 0f);
    }

    // ------------------------------------------------------------- conteúdo

    private void bind(Content c, Content sec) {
        if (replying && (cur == null || !c.id().equals(cur.id()))) endReply();
        cur = c;
        boolean media = c.type == Content.MEDIA;
        boolean call = c.type == Content.CALL;
        boolean timer = c.type == Content.TIMER;
        boolean live = c.type == Content.LIVE;
        boolean badge = c.badge != null;

        // compacta
        leftPhone.setVisibility(call ? View.VISIBLE : View.GONE);
        eq.setVisibility(media ? View.VISIBLE : View.GONE);
        eq.setRunning(media && c.playing);
        timeTv.setVisibility(call || timer || badge ? View.VISIBLE : View.GONE);
        if (badge) {
            timeTv.setText(c.badge);
            timeTv.setTextColor(c.badgeColor);
        } else {
            timeTv.setTextColor(call ? GREEN : accent);
        }

        // hero (capa/ícone/avatar) + textos
        hero.setBg(call ? 0xFF3C9B4D : 0xFF2A2A2A);
        hero.set(c.icon, glyph(c));
        title.setText(c.title);
        if (call) {
            text.setText(lastTime);
            text.setVisibility(View.VISIBLE);
        } else {
            text.setText(c.text);
            text.setVisibility(TextUtils.isEmpty(c.text) ? View.GONE : View.VISIBLE);
        }
        timeBig.setVisibility(timer ? View.VISIBLE : View.GONE);
        speakerBtn.setVisibility(call && c.speaker != null ? View.VISIBLE : View.GONE);
        hangBtn.setVisibility(call && c.hangup != null ? View.VISIBLE : View.GONE);
        controls.setVisibility(media ? View.VISIBLE : View.GONE);
        boolean showProg = media || (live && c.progress >= 0f);
        progressRow.setVisibility(showProg ? View.VISIBLE : View.GONE);
        progress.setSeekable(media);
        playIc.setPause(c.playing, attached && state == ST_EXPANDED && ea > 0.5f);
        replyChip.setVisibility(c.replyAction != null && !replying ? View.VISIBLE : View.GONE);
        replyRow.setVisibility(replying ? View.VISIBLE : View.GONE);
        setBase(tintMode == 1 ? tintColor : c.tint);
        if (media) {
            updateProgress();
        } else if (live && c.progress >= 0f) {
            elapsedTv.setText("");
            durTv.setText(Math.round(c.progress * 100f) + "%");
            progress.setFrac(c.progress);
        }
        updatePulse(c);

        // bolinha secundária
        if (sec != null) {
            boolean sc = sec.type == Content.CALL;
            bubblePhone.setVisibility(sc ? View.VISIBLE : View.GONE);
            bubbleCover.setVisibility(sc ? View.GONE : View.VISIBLE);
            if (!sc) bubbleCover.set(sec.icon, glyph(sec));
            String id = sec.id();
            if (!id.equals(bubbleId)) {
                bubbleId = id;
                if (attached) {
                    bubble.setScaleX(0.5f);
                    bubble.setScaleY(0.5f);
                    bubble.animate().scaleX(1f).scaleY(1f).setDuration(420).setInterpolator(SPRING).start();
                }
            }
        } else {
            bubbleId = null;
        }
        setGroupAlpha(ca, ea);
    }

    private String glyph(Content c) {
        if (c.glyph != null) return c.glyph;
        switch (c.type) {
            case Content.CALL: {
                CharSequence t = c.title;
                return TextUtils.isEmpty(t) ? "?" : t.toString().substring(0, 1).toUpperCase(Locale.ROOT);
            }
            case Content.TIMER: return "\u23F1";
            case Content.MEDIA: return "\u266A";
            default: return "\uD83D\uDD14";
        }
    }

    private void announce(Content c) {
        if (c.type != Content.TOAST || c.id().equals(lastAnnounced)) return;
        lastAnnounced = c.id();
        try {
            AccessibilityManager am = (AccessibilityManager) svc.getSystemService(Context.ACCESSIBILITY_SERVICE);
            if (am != null && am.isEnabled()) {
                announceForAccessibility(c.title + (TextUtils.isEmpty(c.text) ? "" : ". " + c.text));
            }
        } catch (Exception ignored) { }
    }

    private int expandedHeight() {
        expanded.measure(View.MeasureSpec.makeMeasureSpec(expW, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        return expanded.getMeasuredHeight();
    }

    private int compactWindowW() {
        return compactW + (hasSec ? bubbleExtra : 0) + 2 * margin;
    }

    // ------------------------------------------------------- cor, brilho, pulso

    private void setBase(int base) {
        if (shownBase == base) return;
        int from = shownBase;
        shownBase = base;
        if (tintAnim != null) tintAnim.cancel();
        if (from == 0 || !attached || state != ST_EXPANDED) {
            applyCard(base);
            return;
        }
        tintAnim = ValueAnimator.ofObject(new ArgbEvaluator(), from, base);
        tintAnim.setDuration(500);
        tintAnim.addUpdateListener(a -> applyCard((Integer) a.getAnimatedValue()));
        tintAnim.start();
    }

    private void applyCard(int base) {
        int a = glass ? 0xE6 : 0xFF;
        int c1 = (mix(CARD, base, 0.55f) & 0xFFFFFF) | (a << 24);
        int c2 = (CARD & 0xFFFFFF) | (a << 24);
        cardGrad.setColors(new int[]{c1, c2});
    }

    private void updatePulse(Content c) {
        boolean want = pulseOn && (c.type == Content.CALL || c.type == Content.INDICATOR);
        int col = c.type == Content.CALL ? GREEN : c.badgeColor;
        if (!want) {
            stopPulse();
            return;
        }
        if (pulseAnim != null && pulseColor == col) return;
        stopPulse();
        pulseColor = col;
        pulseAnim = ValueAnimator.ofFloat(0f, 1f);
        pulseAnim.setDuration(1100);
        pulseAnim.setRepeatCount(ValueAnimator.INFINITE);
        pulseAnim.setRepeatMode(ValueAnimator.REVERSE);
        pulseAnim.addUpdateListener(a -> {
            float v = (Float) a.getAnimatedValue();
            int al = 0x10 + Math.round(0x70 * v);
            bg.setStroke(Math.max(rimPx, Math.round(rimPx * (1f + v))), (pulseColor & 0xFFFFFF) | (al << 24));
        });
        pulseAnim.start();
    }

    private void stopPulse() {
        if (pulseAnim != null) {
            pulseAnim.cancel();
            pulseAnim = null;
        }
        bg.setStroke(rimPx, rim ? 0x22FFFFFF : 0);
    }

    // ----------------------------------------------------------- animações

    private void goTo(final int target) {
        final int tw, th, winW;
        final float tr;
        if (target == ST_EXPANDED) {
            tw = expW;
            th = expandedHeight();
            tr = cornerPx;
            winW = expW + 2 * margin;
            expLp.height = th;
            expanded.setLayoutParams(expLp);
        } else if (target == ST_COMPACT) {
            tw = compactW;
            th = compactH;
            tr = compactH / 2f;
            winW = compactWindowW();
        } else {
            tw = camPx;
            th = camPx;
            tr = camPx / 2f;
            winW = camPx + 2 * margin;
        }
        if (state == target && pillLp.width == tw && pillLp.height == th) return;
        if (anim != null && anim.isRunning() && animTarget == target
                && animTw == tw && animTh == th) return;

        boolean enteringExpanded = target == ST_EXPANDED && state != ST_EXPANDED;
        resizeWindow(Math.max(wlp.width, winW), Math.max(wlp.height, th + margin));
        state = target;
        if (enteringExpanded) stagger();
        startAnim(tw, th, tr, target);
    }

    private void startAnim(final int tw, final int th, final float tr, final int target) {
        if (anim != null) anim.cancel();
        animTarget = target;
        animTw = tw;
        animTh = th;
        final int sw = pillLp.width, sh = pillLp.height;
        final float sr = radius, sca = ca, sea = ea;
        setRefresh(90f);

        ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
        anim = a;
        a.setDuration(target == ST_EXPANDED ? 520 : target == ST_COMPACT ? 460 : 220);
        a.setInterpolator(target == ST_CAM ? new AccelerateDecelerateInterpolator() : SPRING);
        a.addUpdateListener(va -> {
            float f = (Float) va.getAnimatedValue();
            pillLp.width = Math.max(1, Math.min(wlp.width, Math.round(sw + (tw - sw) * f)));
            pillLp.height = Math.max(1, Math.min(wlp.height, Math.round(sh + (th - sh) * f)));
            pill.setLayoutParams(pillLp);
            float rr = lerp(sr, tr, c01(f));
            rr = Math.min(rr, Math.min(pillLp.width, pillLp.height) / 2f);
            radius = rr;
            bg.setCornerRadius(rr);
            pill.invalidateOutline();
            float g = c01(f);
            if (target == ST_EXPANDED) {
                setGroupAlpha(lerp(sca, 0f, c01(g * 2.5f)), lerp(sea, 1f, c01(g * 3f)));
            } else if (target == ST_COMPACT) {
                setGroupAlpha(lerp(sca, 1f, c01((g - 0.3f) / 0.5f)), lerp(sea, 0f, c01(g * 2.5f)));
            } else {
                setGroupAlpha(lerp(sca, 0f, c01(g * 2.5f)), lerp(sea, 0f, c01(g * 2.5f)));
            }
        });
        a.addListener(new AnimatorListenerAdapter() {
            private boolean canceled;
            @Override public void onAnimationCancel(Animator an) { canceled = true; }
            @Override public void onAnimationEnd(Animator an) {
                if (canceled) return;
                animTarget = -1;
                setGroupAlpha(target == ST_COMPACT ? 1f : 0f, target == ST_EXPANDED ? 1f : 0f);
                if (target != ST_EXPANDED) resetStagger();
                setRefresh(0f);
                if (target == ST_COMPACT) {
                    resizeWindow(compactWindowW(), compactH + margin);
                } else if (target == ST_CAM) {
                    detach();
                }
            }
        });
        a.start();
    }

    /** Textos e botões do cartão entram um após o outro. */
    private void stagger() {
        View[] vs = {title, text, timeBig, speakerBtn, hangBtn, replyChip, controls, progressRow};
        int i = 0;
        for (View v : vs) {
            if (v.getVisibility() != View.VISIBLE) continue;
            v.animate().cancel();
            v.setAlpha(0f);
            v.setTranslationY(dp(8));
            v.animate().alpha(1f).translationY(0f).setStartDelay(70L + 45L * i).setDuration(300)
                    .setInterpolator(new DecelerateInterpolator()).start();
            i++;
        }
    }

    private void resetStagger() {
        View[] vs = {title, text, timeBig, speakerBtn, hangBtn, replyChip, controls, progressRow};
        for (View v : vs) {
            v.animate().cancel();
            v.setAlpha(1f);
            v.setTranslationY(0f);
        }
    }

    private void setGroupAlpha(float c, float e) {
        ca = c;
        ea = e;
        compact.setAlpha(c);
        compact.setVisibility(c <= 0.01f ? View.GONE : View.VISIBLE);
        expanded.setAlpha(e);
        expanded.setVisibility(e <= 0.01f ? View.GONE : View.VISIBLE);
        cardBg.setAlpha(e);
        bubble.setAlpha(c);
        bubble.setVisibility(hasSec && c > 0.01f ? View.VISIBLE : View.GONE);
        bg.setColor(glass ? ((Math.round(lerp(255f, 0f, c01(e))) << 24)) : 0xFF000000);
        layoutHero();
    }

    /** A capa acompanha o tamanho da pílula: pequena à esquerda -> grande no cartão. */
    private void layoutHero() {
        float ex = c01((pillLp.width - compactW) / (float) Math.max(1, expW - compactW));
        int size = Math.round(lerp(dp(24), dp(52), ex));
        heroLp.width = size;
        heroLp.height = size;
        heroLp.leftMargin = Math.round(lerp(dp(10), dp(14), ex));
        heroLp.topMargin = Math.round(lerp((compactH - dp(24)) / 2f, dp(14), ex));
        hero.setRadius(Math.round(lerp(dp(6), dp(12), ex)));
        hero.setLayoutParams(heroLp);
        boolean call = cur != null && cur.type == Content.CALL;
        hero.setAlpha(call ? ea : c01(ca + ea));
    }

    private void setRefresh(float hz) {
        if (!attached || wlp.preferredRefreshRate == hz) return;
        wlp.preferredRefreshRate = hz;
        try { wm.updateViewLayout(this, wlp); } catch (Exception ignored) { }
    }

    private void resizeWindow(int w, int h) {
        if (!attached || (wlp.width == w && wlp.height == h)) return;
        wlp.width = w;
        wlp.height = h;
        try { wm.updateViewLayout(this, wlp); } catch (Exception ignored) { }
    }

    private void detach() {
        if (anim != null) {
            anim.cancel();
            anim = null;
        }
        if (tintAnim != null) {
            tintAnim.cancel();
            tintAnim = null;
        }
        stopPulse();
        if (replying) {
            replying = false;
            svc.holdToast(false);
        }
        animTarget = -1;
        eq.setRunning(false);
        row.animate().cancel();
        row.setTranslationX(0f);
        row.setTranslationY(0f);
        row.setAlpha(1f);
        pill.animate().cancel();
        pill.setScaleX(1f);
        pill.setScaleY(1f);
        swipedOut = false;
        suppressed = false;
        if (attached) {
            try { wm.removeView(this); } catch (Exception ignored) { }
        }
        attached = false;
        state = ST_NONE;
    }

    // -------------------------------------------------------- resposta rápida

    private void startReply() {
        if (cur == null || cur.replyAction == null || replying) return;
        replying = true;
        replyChip.setVisibility(View.GONE);
        replyRow.setVisibility(View.VISIBLE);
        svc.holdToast(true);
        wlp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        try { wm.updateViewLayout(this, wlp); } catch (Exception ignored) { }
        goTo(ST_EXPANDED);                         // a altura muda
        replyEt.requestFocus();
        postDelayed(() -> {
            try {
                InputMethodManager imm = (InputMethodManager) svc.getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null) imm.showSoftInput(replyEt, InputMethodManager.SHOW_IMPLICIT);
            } catch (Exception ignored) { }
        }, 140);
    }

    private void submitReply() {
        String t = replyEt.getText().toString().trim();
        if (t.isEmpty()) return;
        svc.sendReply(t);
        endReply();
    }

    private void endReply() {
        if (!replying) return;
        replying = false;
        try {
            InputMethodManager imm = (InputMethodManager) svc.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(replyEt.getWindowToken(), 0);
        } catch (Exception ignored) { }
        replyEt.setText("");
        replyEt.clearFocus();
        replyRow.setVisibility(View.GONE);
        if (attached) {
            wlp.flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
            try { wm.updateViewLayout(this, wlp); } catch (Exception ignored) { }
        }
        svc.holdToast(false);
    }

    // --------------------------------------------------------------- gestos

    private void haptic(int kind) {
        if (!haptics) return;
        int c;
        switch (kind) {
            case 1:
                c = HapticFeedbackConstants.CLOCK_TICK;
                break;
            case 2:
                c = Build.VERSION.SDK_INT >= 30 ? HapticFeedbackConstants.CONFIRM
                        : HapticFeedbackConstants.VIRTUAL_KEY;
                break;
            case 3:
                c = Build.VERSION.SDK_INT >= 30 ? HapticFeedbackConstants.REJECT
                        : HapticFeedbackConstants.LONG_PRESS;
                break;
            default:
                c = HapticFeedbackConstants.VIRTUAL_KEY;
                break;
        }
        try { performHapticFeedback(c); } catch (Exception ignored) { }
    }

    private View.OnClickListener hc(final int kind, final Runnable r) {
        return v -> {
            haptic(kind);
            r.run();
        };
    }

    @Override public boolean dispatchTouchEvent(MotionEvent e) {
        int a = e.getActionMasked();
        if (a == MotionEvent.ACTION_DOWN && (state == ST_COMPACT || state == ST_EXPANDED)) {
            pill.setPivotX(pill.getWidth() / 2f);
            pill.setPivotY(0f);
            pill.animate().scaleX(0.97f).scaleY(0.97f).setDuration(110)
                    .setInterpolator(new DecelerateInterpolator()).start();
        } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
            pill.animate().scaleX(1f).scaleY(1f).setDuration(420).setInterpolator(SOFT).start();
        }
        return super.dispatchTouchEvent(e);
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getRawX();
                downY = e.getRawY();
                swiping = false;
                crossed = false;
                break;
            case MotionEvent.ACTION_MOVE:
                if (!swiping) {
                    float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
                    boolean horiz = Math.abs(dx) > slop * 2 && Math.abs(dx) > Math.abs(dy);
                    boolean up = dy < -slop * 2 && Math.abs(dy) > Math.abs(dx);
                    boolean down = dy > slop * 2 && Math.abs(dy) > Math.abs(dx) && state == ST_COMPACT;
                    if (horiz || up || down) {
                        swiping = true;
                        return true;
                    }
                }
                break;
            default:
                break;
        }
        return false;
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getRawX();
                downY = e.getRawY();
                return true;
            case MotionEvent.ACTION_MOVE:
                if (swiping) {
                    float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
                    row.setTranslationX(rubber(dx, dp(120)));
                    float ty = dy < 0 ? rubber(dy, dp(70)) : (state == ST_COMPACT ? rubber(dy, dp(40)) : 0f);
                    row.setTranslationY(ty);
                    boolean cross = Math.abs(dx) > dp(60) || dy < -dp(26) || (state == ST_COMPACT && dy > dp(26));
                    if (cross != crossed) {
                        crossed = cross;
                        if (cross) haptic(1);
                    }
                }
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (swiping) {
                    swiping = false;
                    finishSwipe(e.getRawX() - downX, e.getRawY() - downY);
                }
                return true;
            default:
                return true;
        }
    }

    private void finishSwipe(float dx, float dy) {
        float needX = dp(60), needY = dp(26);
        boolean side = Math.abs(dx) > needX;
        boolean up = dy < -needY;
        boolean down = dy > needY && state == ST_COMPACT;
        if (side || up) {
            float tx = side ? Math.signum(dx) * getWidth() : 0f;
            float ty = side ? 0f : -dp(60);
            row.animate().translationX(tx).translationY(ty).alpha(0f).setDuration(160)
                    .withEndAction(() -> {
                        haptic(3);
                        swipedOut = true;
                        svc.onSwipe();
                    }).start();
        } else {
            row.animate().translationX(0f).translationY(0f).setDuration(420)
                    .setInterpolator(SPRING).start();
            if (down) {
                haptic(0);
                svc.onCompactTap();
            }
        }
    }

    // -------------------------------------------------------------- helpers

    private FrameLayout circleBtn(Context c, int color, IconView ic) {
        FrameLayout f = new FrameLayout(c);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(color);
        f.setBackground(g);
        f.addView(ic, new FrameLayout.LayoutParams(-1, -1));
        return f;
    }

    private TextView tv(int sp, int color, boolean bold, int lines) {
        TextView t = new TextView(getContext());
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(null, Typeface.BOLD);
        t.setMaxLines(lines);
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }

    private static String fmt(long ms) {
        long s = ms / 1000;
        return String.format(Locale.US, "%d:%02d", s / 60, s % 60);
    }

    private static int mix(int a, int b, float t) {
        int r = Math.round(((a >> 16) & 255) * (1 - t) + ((b >> 16) & 255) * t);
        int g = Math.round(((a >> 8) & 255) * (1 - t) + ((b >> 8) & 255) * t);
        int bl = Math.round((a & 255) * (1 - t) + (b & 255) * t);
        return 0xFF000000 | (r << 16) | (g << 8) | bl;
    }

    private static float rubber(float d, float limit) {
        float a = Math.abs(d);
        return Math.signum(d) * limit * (1f - (float) Math.exp(-a / limit));
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private static float lerp(float a, float b, float t) { return a + (b - a) * t; }

    private static float c01(float v) { return v < 0f ? 0f : (v > 1f ? 1f : v); }
}
