package com.leve.ilha;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.CheckBox;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Lista de apps: marque os que NÃO devem aparecer na ilha. */
public class AppsActivity extends Activity {
    private SharedPreferences p;
    private final List<String[]> apps = new ArrayList<>();   // {pacote, nome}
    private final Map<String, Drawable> icons = new HashMap<>();
    private Set<String> blocked;
    private BaseAdapter adapter;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setTitle("Apps bloqueados");
        p = getSharedPreferences("p", MODE_PRIVATE);
        blocked = new HashSet<>(p.getStringSet("blocked", new HashSet<String>()));

        final ListView lv = new ListView(this);
        setContentView(lv);
        adapter = new BaseAdapter() {
            @Override public int getCount() { return apps.size(); }
            @Override public Object getItem(int i) { return apps.get(i); }
            @Override public long getItemId(int i) { return i; }
            @Override public View getView(int i, View v, ViewGroup parent) {
                LinearLayout row;
                ImageView iv;
                TextView tv;
                CheckBox cb;
                if (v == null) {
                    row = new LinearLayout(AppsActivity.this);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(dp(16), dp(8), dp(16), dp(8));
                    iv = new ImageView(AppsActivity.this);
                    row.addView(iv, new LinearLayout.LayoutParams(dp(40), dp(40)));
                    tv = new TextView(AppsActivity.this);
                    tv.setTextSize(16);
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                            ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                    lp.leftMargin = dp(12);
                    row.addView(tv, lp);
                    cb = new CheckBox(AppsActivity.this);
                    cb.setFocusable(false);
                    cb.setClickable(false);
                    row.addView(cb);
                    row.setTag(new View[]{iv, tv, cb});
                } else {
                    row = (LinearLayout) v;
                }
                View[] t = (View[]) row.getTag();
                iv = (ImageView) t[0];
                tv = (TextView) t[1];
                cb = (CheckBox) t[2];
                String[] a = apps.get(i);
                tv.setText(a[1]);
                cb.setChecked(blocked.contains(a[0]));
                Drawable d = icons.get(a[0]);
                if (d == null) {
                    try { d = getPackageManager().getApplicationIcon(a[0]); } catch (Exception ignored) { }
                    if (d != null) icons.put(a[0], d);
                }
                iv.setImageDrawable(d);
                return row;
            }
        };
        lv.setAdapter(adapter);
        lv.setOnItemClickListener((parent, view, pos, id) -> {
            String pkg = apps.get(pos)[0];
            if (!blocked.remove(pkg)) blocked.add(pkg);
            p.edit().putStringSet("blocked", new HashSet<>(blocked)).apply();
            adapter.notifyDataSetChanged();
        });

        new Thread(() -> {
            PackageManager pm = getPackageManager();
            Intent q = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> l = pm.queryIntentActivities(q, 0);
            final List<String[]> tmp = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            for (ResolveInfo ri : l) {
                String pkg = ri.activityInfo.packageName;
                if (pkg.equals(getPackageName()) || !seen.add(pkg)) continue;
                tmp.add(new String[]{pkg, ri.loadLabel(pm).toString()});
            }
            Collections.sort(tmp, new Comparator<String[]>() {
                @Override public int compare(String[] a, String[] c) {
                    return a[1].compareToIgnoreCase(c[1]);
                }
            });
            runOnUiThread(() -> {
                apps.addAll(tmp);
                adapter.notifyDataSetChanged();
            });
        }).start();
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
