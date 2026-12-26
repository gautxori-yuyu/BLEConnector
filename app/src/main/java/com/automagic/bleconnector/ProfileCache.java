package com.automagic.bleconnector;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Caché local de nombres de estado aprendidos/guardados en KVS del Shelly (códigos >= 5).
 * Implementa BleAdvParser.StateResolver.
 * Se alimenta desde el Pull de sincronización (KVS.Get / GetMany de dev_*).
 */
public final class ProfileCache implements BleAdvParser.StateResolver {

    private static final String PREFS = "ShellyProfileCache";
    private static final ProfileCache INSTANCE = new ProfileCache();

    /** mac (mayúsculas) -> (código de estado -> nombre legible) */
    private final Map<String, Map<Integer, String>> cache = new HashMap<String, Map<Integer, String>>();

    private ProfileCache() {}

    public static ProfileCache get() {
        return INSTANCE;
    }

    @Override
    public String resolveStateName(String mac, int stateCode) {
        if (mac == null || stateCode < 5) return null;
        Map<Integer, String> porCodigo = cache.get(mac.toUpperCase(Locale.US));
        if (porCodigo == null) return null;
        return porCodigo.get(stateCode);
    }

    /** Actualiza o crea la entrada de un perfil concreto. */
    public synchronized void put(String mac, int stateCode, String nombre) {
        if (mac == null || stateCode < 5 || nombre == null || nombre.length() == 0) return;
        String key = mac.toUpperCase(Locale.US);
        Map<Integer, String> map = cache.get(key);
        if (map == null) {
            map = new HashMap<Integer, String>();
            cache.put(key, map);
        }
        map.put(stateCode, nombre);
    }

    /** Carga un mapa completo (por ejemplo tras leer dev_index + dev_*). */
    public synchronized void replaceAll(String mac, Map<Integer, String> perfiles) {
        if (mac == null) return;
        String key = mac.toUpperCase(Locale.US);
        if (perfiles == null || perfiles.isEmpty()) {
            cache.remove(key);
        } else {
            cache.put(key, new HashMap<Integer, String>(perfiles));
        }
    }

    public synchronized void clear(String mac) {
        if (mac != null) cache.remove(mac.toUpperCase(Locale.US));
    }

    public synchronized void clearAll() {
        cache.clear();
    }

    /** Persistencia simple (opcional; se puede llamar tras un Pull exitoso). */
    public void saveToPrefs(Context ctx) {
        if (ctx == null) return;
        try {
            JSONObject root = new JSONObject();
            for (Map.Entry<String, Map<Integer, String>> e : cache.entrySet()) {
                JSONObject sub = new JSONObject();
                for (Map.Entry<Integer, String> p : e.getValue().entrySet()) {
                    sub.put(String.valueOf(p.getKey()), p.getValue());
                }
                root.put(e.getKey(), sub);
            }
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit()
                    .putString("profiles", root.toString())
                    .apply();
        } catch (Exception ignored) {}
    }

    public void loadFromPrefs(Context ctx) {
        if (ctx == null) return;
        try {
            String raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getString("profiles", "{}");
            JSONObject root = new JSONObject(raw);
            cache.clear();
            java.util.Iterator<String> keys = root.keys();
            while (keys.hasNext()) {
                String mac = keys.next();
                JSONObject sub = root.getJSONObject(mac);
                Map<Integer, String> map = new HashMap<Integer, String>();
                java.util.Iterator<String> ck = sub.keys();
                while (ck.hasNext()) {
                    String c = ck.next();
                    map.put(Integer.parseInt(c), sub.getString(c));
                }
                cache.put(mac, map);
            }
        } catch (Exception ignored) {}
    }

    /**
     * Sincroniza perfiles desde una respuesta RPC de Shelly (KVS.Get o KVS.GetMany).
     * Soporta tanto la clave índice "dev_index" como claves individuales "dev_<codigo>".
     */
    public synchronized boolean syncFromKvsResult(Context ctx, String mac, String kvsKey, Object rpcResult) {
        if (mac == null || rpcResult == null) return false;
        boolean actualizado = false;

        try {
            JSONObject obj = (rpcResult instanceof JSONObject)
                    ? (JSONObject) rpcResult
                    : new JSONObject(String.valueOf(rpcResult));

            // Caso 1: KVS.Get devuelve {"value": ..., "etag": ...}
            if (obj.has("value") && kvsKey != null) {
                Object val = obj.get("value");
                actualizado = aplicarClaveValorKvs(mac, kvsKey, val);
            }
            // Caso 2: KVS.GetMany devuelve {"items": {"dev_index": {"value": ...}, "dev_5": {"value": ...}}}
            else if (obj.has("items")) {
                JSONObject items = obj.optJSONObject("items");
                if (items != null) {
                    java.util.Iterator<String> it = items.keys();
                    while (it.hasNext()) {
                        String k = it.next();
                        JSONObject entry = items.optJSONObject(k);
                        if (entry != null && entry.has("value")) {
                            if (aplicarClaveValorKvs(mac, k, entry.get("value"))) {
                                actualizado = true;
                            }
                        }
                    }
                }
            }
        } catch (Throwable ignored) {}

        if (actualizado && ctx != null) {
            saveToPrefs(ctx);
        }
        return actualizado;
    }

    private boolean aplicarClaveValorKvs(String mac, String key, Object rawVal) {
        if (key == null || rawVal == null) return false;
        try {
            Object parsed = rawVal;
            if (rawVal instanceof String) {
                String s = ((String) rawVal).trim();
                if (s.startsWith("{")) parsed = new JSONObject(s);
                else if (s.startsWith("[")) parsed = new org.json.JSONArray(s);
            }
            // Índice completo: {"5": "Lavadora", "6": "Horno"} o {"profiles": {"5": ...}}

            if ("dev_index".equalsIgnoreCase(key) && parsed instanceof JSONObject) {
                JSONObject valJson = (JSONObject) parsed;
                JSONObject mapa = valJson.has("profiles") ? valJson.optJSONObject("profiles") : valJson;
                if (mapa == null) return false;
                Map<Integer, String> nuevos = new HashMap<Integer, String>();
                java.util.Iterator<String> codes = mapa.keys();
                while (codes.hasNext()) {
                    String cStr = codes.next();
                    try {
                        int code = Integer.parseInt(cStr.replace("dev_", ""));
                        if (code >= 5) {
                            Object item = mapa.get(cStr);
                            String nombre = (item instanceof JSONObject)
                                    ? ((JSONObject) item).optString("name", ((JSONObject) item).optString("label", ""))
                                    : String.valueOf(item);
                            if (nombre != null && nombre.trim().length() > 0 && !nombre.startsWith("dev_")) {
                                nuevos.put(code, nombre.trim());
                            }
                        }
                    } catch (NumberFormatException ignored) {}
                }
                if (!nuevos.isEmpty()) {
                    replaceAll(mac, nuevos);
                    return true;
                }
            } else if (key.startsWith("dev_") && parsed instanceof JSONObject) {
            // Perfil individual: "dev_5" -> {"name": "Lavadora", ...}
                int code = Integer.parseInt(key.substring(4));
                if (code >= 5) {
                    JSONObject valJson = (JSONObject) parsed;
                    String nombre = valJson.optString("name", valJson.optString("label", ""));
                    if (nombre != null && nombre.trim().length() > 0) {
                        put(mac, code, nombre.trim());
                        return true;
                    }
                }
            }
        } catch (Throwable ignored) {}
        return false;
    }
}