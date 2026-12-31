package com.automagic.bleconnector;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Locale;

public final class AppConfig {

    private static final String PREFS_NAME = "ble_connector_config";
    private static final String KEY_SCRIPT_ID_PREFIX = "shelly_script_id_";

    private AppConfig() {}

    /** Devuelve el ID cacheado para esa MAC, o -1 si aún no se ha descubierto. */
    public static int getShellyScriptId(Context ctx, String mac) {
        if (ctx == null || mac == null || mac.trim().isEmpty()) return -1;
        SharedPreferences sp = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        return sp.getInt(KEY_SCRIPT_ID_PREFIX + mac.trim().toUpperCase(Locale.US), -1);
    }

    public static void setShellyScriptId(Context ctx, String mac, int scriptId) {
        if (ctx == null || mac == null || mac.trim().isEmpty()) return;
        SharedPreferences.Editor ed = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit();
        String key = KEY_SCRIPT_ID_PREFIX + mac.trim().toUpperCase(Locale.US);
        if (scriptId > 0) {
            ed.putInt(key, scriptId);
        } else {
            ed.remove(key);
        }
        ed.apply();
    }

    /**
     * Parsea la respuesta de `Script.List` y devuelve el ID del script cuyo nombre
     * coincide exactamente con `nombreBuscado` (ej. "BLEConnector"), o -1 si no existe.
     */
    public static int extraerScriptIdPorNombre(String scriptListJson, String nombreBuscado) {
        if (scriptListJson == null || nombreBuscado == null) return -1;
        try {
            JSONObject root = new JSONObject(scriptListJson);
            JSONArray scripts = root.optJSONArray("scripts");
            if (scripts == null) return -1;
            for (int i = 0; i < scripts.length(); i++) {
                JSONObject s = scripts.optJSONObject(i);
                if (s == null) continue;
                String name = s.optString("name", "").trim();
                if (nombreBuscado.equalsIgnoreCase(name)) {
                    return s.optInt("id", -1);
                }
            }
        } catch (Exception ignored) {}
        return -1;
    }
}
