package com.leve.ilha;

import android.content.SharedPreferences;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/** Bloco nos ajustes rápidos para ligar/desligar a ilha. */
public class IlhaTile extends TileService {

    @Override public void onStartListening() { update(); }

    @Override public void onClick() {
        SharedPreferences p = getSharedPreferences("p", MODE_PRIVATE);
        p.edit().putBoolean("enabled", !p.getBoolean("enabled", true)).apply();
        update();
        IslandService s = IslandService.instance;
        if (s != null) s.refresh();
    }

    private void update() {
        Tile t = getQsTile();
        if (t == null) return;
        boolean on = getSharedPreferences("p", MODE_PRIVATE).getBoolean("enabled", true);
        t.setState(on ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        t.setLabel("Ilha Leve");
        t.updateTile();
    }
}
