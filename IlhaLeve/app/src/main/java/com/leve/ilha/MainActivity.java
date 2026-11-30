package com.leve.ilha;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity {
    private SharedPreferences p;
    private TextView status, setupText;
    private Button setupBtn;
    private int step;     // 0 sobreposição, 1 notificações, 2 bateria, 3 início automático, 4 pronto
    private final Handler handler = new Handler(Looper.getMainLooper());

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        p = getSharedPreferences("p", MODE_PRIVATE);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(20), dp(20), dp(40));

        TextView info = new TextView(this);
        info.setText("Ilha Leve");
        info.setTextSize(24);
        info.setTypeface(null, Typeface.BOLD);
        root.addView(info);

        // ---------- configuração guiada ----------
        setupText = new TextView(this);
        setupText.setTextSize(16);
        setupText.setPadding(0, dp(14), 0, dp(4));
        root.addView(setupText);
        setupBtn = new Button(this);
        setupBtn.setAllCaps(false);
        setupBtn.setOnClickListener(v -> doStep());
        root.addView(setupBtn);
        status = new TextView(this);
        status.setPadding(0, dp(8), 0, 0);
        root.addView(status);
        root.addView(btn("Testar ilha", v -> {
            if (!Settings.canDrawOverlays(this)) {
                toast("Falta a permissão de sobreposição");
            } else if (IslandService.instance == null) {
                toast("Falta o acesso às notificações");
            } else {
                IslandService.instance.showTest();
            }
        }));

        // ---------- temas ----------
        root.addView(head("Temas prontos"));
        LinearLayout themes = new LinearLayout(this);
        themes.setOrientation(LinearLayout.HORIZONTAL);
        themes.addView(themeBtn("Minimalista", 0), weight());
        themes.addView(themeBtn("Colorido", 1), weight());
        themes.addView(themeBtn("Vidro", 2), weight());
        root.addView(themes);

        // ---------- posição e tamanho ----------
        root.addView(head("Posição e tamanho"));
        addSeek(root, "Posição vertical", "y", 0, 80, 8, "dp");
        addSeek(root, "Tamanho da câmera (bolinha inicial)", "cam", 16, 48, 26, "dp");
        addSeek(root, "Largura da forma compacta", "cw", 100, 220, 150, "dp");
        addSeek(root, "Largura do cartão expandido", "w", 240, 360, 300, "dp");
        addSeek(root, "Arredondamento do cartão", "corner", 12, 36, 28, "dp");
        addSeek(root, "Tempo das notificações", "toast_s", 2, 10, 4, "s");

        // ---------- comportamento ----------
        root.addView(head("Comportamento"));
        addSwitch(root, "Ilha ativa", "enabled", true);
        addSwitch(root, "Vibração suave nos toques e gestos", "haptics", true);
        addSwitch(root, "Respeitar o modo Não perturbar", "dnd", true);
        addSwitch(root, "Esconder em tela cheia (jogos, vídeos)", "hide_full", true);
        addSwitch(root, "Esconder na horizontal", "hide_land", true);
        addSwitch(root, "Cancelar a notificação original ao mostrar na ilha", "cancel_orig", false);
        root.addView(btn("Escolher apps bloqueados", v ->
                startActivity(new Intent(this, AppsActivity.class))));

        // ---------- funções ----------
        root.addView(head("Funções"));
        addSwitch(root, "Progresso (downloads, entregas, navegação)", "live", true);
        addSwitch(root, "Indicador de câmera em uso", "ind_cam", true);
        addSwitch(root, "Indicador de microfone em uso", "ind_mic", true);
        addSwitch(root, "Aviso ao conectar o carregador", "ind_charge", true);
        addSwitch(root, "Aviso ao conectar fone", "ind_audio", true);

        // ---------- visual ----------
        root.addView(head("Visual"));
        addSwitch(root, "Vidro (cartão translúcido)", "glass", false);
        addSwitch(root, "Borda sutil ao redor da ilha", "rim", true);
        addSwitch(root, "Brilho pulsante em chamada e câmera", "pulse", true);
        addColors(root, "Cor de destaque (equalizador, timer, progresso)", "accent",
                new int[]{0xFF3DDC84, 0xFF4DA3FF, 0xFFFF9F0A, 0xFFFF5C8A, 0xFFA77BFF, 0xFFFFFFFF},
                0xFF3DDC84);
        final Switch fixed = new Switch(this);
        fixed.setText("Usar cor fixa no cartão (em vez da cor da capa)");
        fixed.setPadding(0, dp(12), 0, 0);
        fixed.setChecked(p.getInt("tint_mode", 0) == 1);
        fixed.setOnCheckedChangeListener((bt, on) -> p.edit().putInt("tint_mode", on ? 1 : 0).apply());
        root.addView(fixed);
        addColors(root, "Cor fixa do cartão", "tint_color",
                new int[]{0xFF3A6EA5, 0xFF2E7D32, 0xFF8E3B46, 0xFF6A4C93, 0xFF8A6D1D, 0xFF3A3A3A},
                0xFF3A6EA5);

        // ---------- segundo plano ----------
        root.addView(head("Segundo plano"));
        final Switch keep = new Switch(this);
        keep.setText("Manter ativo com notificação fixa discreta");
        keep.setChecked(p.getBoolean("keepalive", false));
        keep.setOnCheckedChangeListener((bt, on) -> {
            p.edit().putBoolean("keepalive", on).apply();
            if (on) {
                if (Build.VERSION.SDK_INT >= 33) {
                    requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
                }
                KeepAliveService.start(this);
            } else {
                KeepAliveService.stop(this);
            }
        });
        root.addView(keep);
        TextView tip = new TextView(this);
        tip.setText("Dica: nos apps recentes, segure o card da Ilha Leve e toque no cadeado. "
                + "Não deslize o card para fechar. Você também pode adicionar o bloco "
                + "\"Ilha Leve\" nos ajustes rápidos para ligar e desligar a ilha.");
        tip.setPadding(0, dp(8), 0, 0);
        root.addView(tip);

        ScrollView sv = new ScrollView(this);
        sv.addView(root);
        setContentView(sv);
    }

    @Override protected void onResume() {
        super.onResume();
        refreshStatus();
        handler.postDelayed(this::refreshStatus, 1500);
    }

    @Override protected void onPause() {
        handler.removeCallbacksAndMessages(null);
        super.onPause();
    }

    // ------------------------------------------------------- configuração guiada

    private boolean batteryOk() {
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            return pm.isIgnoringBatteryOptimizations(getPackageName());
        } catch (Exception e) {
            return true;
        }
    }

    private void refreshStatus() {
        boolean ov = Settings.canDrawOverlays(this);
        String flat = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        boolean acc = flat != null && flat.contains(getPackageName());
        boolean run = IslandService.instance != null;
        boolean bat = batteryOk();
        boolean auto = p.getBoolean("auto_done", false);
        if (acc && !run) {
            try {
                NotificationListenerService.requestRebind(new ComponentName(this, IslandService.class));
            } catch (Exception ignored) { }
        }

        if (!ov) {
            step = 0;
            setupText.setText("Passo 1 de 4");
            setupBtn.setText("Permitir exibir sobre outros apps");
        } else if (!acc) {
            step = 1;
            setupText.setText("Passo 2 de 4");
            setupBtn.setText("Permitir acesso às notificações");
        } else if (!bat) {
            step = 2;
            setupText.setText("Passo 3 de 4");
            setupBtn.setText("Ignorar otimização de bateria");
        } else if (!auto) {
            step = 3;
            setupText.setText("Passo 4 de 4");
            setupBtn.setText("Liberar início automático (Xiaomi)");
        } else {
            step = 4;
            setupText.setText("Tudo pronto");
            setupBtn.setText("Testar a ilha");
        }

        String s = "Sobreposição: " + (ov ? "OK" : "falta")
                + "\nAcesso às notificações: " + (acc ? "OK" : "falta")
                + "\nBateria sem restrição: " + (bat ? "OK" : "falta")
                + "\nServiço: " + (run ? "rodando" : acc ? "parado, tentando reconectar..." : "desligado");
        if (p.getBoolean("alive", false) && !run && acc) {
            s += "\nAviso: o Android encerrou a ilha em segundo plano. Use o cadeado nos recentes e a "
                    + "notificação fixa (seção Segundo plano).";
        }
        status.setText(s);
    }

    private void doStep() {
        switch (step) {
            case 0:
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName())));
                break;
            case 1:
                startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
                break;
            case 2:
                try {
                    startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                            Uri.parse("package:" + getPackageName())));
                } catch (Exception e) {
                    openAppDetails();
                }
                break;
            case 3:
                p.edit().putBoolean("auto_done", true).apply();
                openAutostart();
                break;
            default:
                if (IslandService.instance != null) IslandService.instance.showTest();
                else toast("Serviço ainda não conectou");
                break;
        }
    }

    private void openAutostart() {
        try {
            Intent i = new Intent();
            i.setComponent(new ComponentName("com.miui.securitycenter",
                    "com.miui.permcenter.autostart.AutoStartManagementActivity"));
            startActivity(i);
        } catch (Exception e) {
            openAppDetails();
        }
    }

    private void openAppDetails() {
        startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:" + getPackageName())));
    }

    // ----------------------------------------------------------------- temas

    private Button themeBtn(String label, final int mode) {
        Button x = btn(label, v -> theme(mode));
        return x;
    }

    private LinearLayout.LayoutParams weight() {
        return new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
    }

    private void theme(int mode) {
        SharedPreferences.Editor e = p.edit();
        if (mode == 0) {            // Minimalista: cartão cinza liso, sem brilho
            e.putInt("tint_mode", 1).putInt("tint_color", 0xFF2B2B2B).putInt("accent", 0xFFFFFFFF)
                    .putInt("corner", 24).putBoolean("glass", false).putBoolean("rim", false)
                    .putBoolean("pulse", false);
        } else if (mode == 1) {     // Colorido: cor da capa, brilho e destaque azul
            e.putInt("tint_mode", 0).putInt("accent", 0xFF4DA3FF).putInt("corner", 30)
                    .putBoolean("glass", false).putBoolean("rim", true).putBoolean("pulse", true);
        } else {                    // Vidro: cartão translúcido com borda
            e.putInt("tint_mode", 0).putInt("accent", 0xFFFFFFFF).putInt("corner", 28)
                    .putBoolean("glass", true).putBoolean("rim", true).putBoolean("pulse", true);
        }
        e.apply();
        if (IslandService.instance != null && Settings.canDrawOverlays(this)) {
            IslandService.instance.showTest();
        }
        recreate();
    }

    // ------------------------------------------------------------- helpers de UI

    private TextView head(String t) {
        TextView x = new TextView(this);
        x.setText(t);
        x.setTextSize(17);
        x.setTypeface(null, Typeface.BOLD);
        x.setPadding(0, dp(24), 0, dp(4));
        return x;
    }

    private void addSeek(LinearLayout root, final String name, final String key,
                         final int lo, int hi, int def, final String unit) {
        final TextView label = new TextView(this);
        label.setPadding(0, dp(12), 0, 0);
        int cur = p.getInt(key, def);
        label.setText(name + ": " + cur + " " + unit);
        root.addView(label);

        SeekBar s = new SeekBar(this);
        s.setMax(hi - lo);
        s.setProgress(cur - lo);
        s.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int pr, boolean user) {
                p.edit().putInt(key, pr + lo).apply();
                label.setText(name + ": " + (pr + lo) + " " + unit);
            }
            @Override public void onStartTrackingTouch(SeekBar sb) { }
            @Override public void onStopTrackingTouch(SeekBar sb) { }
        });
        root.addView(s);
    }

    private void addSwitch(LinearLayout root, String label, final String key, boolean def) {
        Switch sw = new Switch(this);
        sw.setText(label);
        sw.setPadding(0, dp(10), 0, dp(2));
        sw.setChecked(p.getBoolean(key, def));
        sw.setOnCheckedChangeListener((bt, on) -> {
            p.edit().putBoolean(key, on).apply();
            if ("enabled".equals(key) && IslandService.instance != null) IslandService.instance.refresh();
        });
        root.addView(sw);
    }

    private void addColors(LinearLayout root, String label, final String key,
                           final int[] colors, final int def) {
        TextView l = new TextView(this);
        l.setText(label);
        l.setPadding(0, dp(12), 0, dp(4));
        root.addView(l);

        LinearLayout rowL = new LinearLayout(this);
        rowL.setOrientation(LinearLayout.HORIZONTAL);
        final View[] dots = new View[colors.length];
        final Runnable refresh = () -> {
            int sel = p.getInt(key, def);
            for (int i = 0; i < dots.length; i++) {
                GradientDrawable g = new GradientDrawable();
                g.setShape(GradientDrawable.OVAL);
                g.setColor(colors[i]);
                g.setStroke(dp(3), colors[i] == sel ? 0xFF000000 : 0x33000000);
                dots[i].setBackground(g);
            }
        };
        for (int i = 0; i < colors.length; i++) {
            View v = new View(this);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(38), dp(38));
            lp.rightMargin = dp(10);
            final int c = colors[i];
            v.setOnClickListener(x -> {
                p.edit().putInt(key, c).apply();
                refresh.run();
            });
            dots[i] = v;
            rowL.addView(v, lp);
        }
        refresh.run();
        root.addView(rowL);
    }

    private Button btn(String t, View.OnClickListener l) {
        Button x = new Button(this);
        x.setText(t);
        x.setAllCaps(false);
        x.setOnClickListener(l);
        return x;
    }

    private void toast(String m) { Toast.makeText(this, m, Toast.LENGTH_SHORT).show(); }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
