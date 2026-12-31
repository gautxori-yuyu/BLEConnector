package com.automagic.bleconnector;

import android.content.Context;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Caché local de nombres de estado guardados en KVS del Shelly (códigos >= 5).
 * Calcula el mismo hash de 1 byte que el script mJS del Shelly sobre `dev_<ID>`
 * sin depender de `dev_index`.
 */
public final class ProfileCache implements BleAdvParser.StateResolver {

    private static final String PREFS = "ShellyProfileCache";
    private static final int ESTADO_BASE_PERFILES = 5;
    private static final ProfileCache INSTANCE = new ProfileCache();

    /** mac (mayúsculas) -> (código de estado -> nombre legible) */
    private final Map<String, Map<Integer, String>> cache = new HashMap<String, Map<Integer, String>>();

    private ProfileCache() {}

    public static ProfileCache get() {
        return INSTANCE;
    }

    /** Réplica exacta de `calcularCodigoId` del script mJS del Shelly. */
    public static int calcularCodigoId(String id, Set<Integer> usados) {
        return ShellyLoadProfile.calcularCodigoId(id, usados);
    }

    @Override
    public String resolveStateName(String mac, int stateCode) {
        if (mac == null || stateCode < ESTADO_BASE_PERFILES) return null;
        Map<Integer, String> porCodigo = cache.get(mac.toUpperCase(Locale.US));
        if (porCodigo == null) return null;
        return porCodigo.get(stateCode);
    }

    /** Actualiza o crea la entrada de un perfil concreto. */
    public synchronized void put(String mac, int stateCode, String nombre) {
        if (mac == null || stateCode < ESTADO_BASE_PERFILES || nombre == null || nombre.length() == 0) return;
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
            Iterator<String> keys = root.keys();
            while (keys.hasNext()) {
                String mac = keys.next();
                JSONObject sub = root.getJSONObject(mac);
                Map<Integer, String> map = new HashMap<Integer, String>();
                Iterator<String> ck = sub.keys();
                while (ck.hasNext()) {
                    String c = ck.next();
                    map.put(Integer.parseInt(c), sub.getString(c));
                }
                cache.put(mac, map);
            }
        } catch (Exception ignored) {}
    }

    /**
     * Sincroniza perfiles desde KVS.GetMany({ match: "dev_*" }) o KVS.Get.
     * Soporta el formato compacto `nombre|tipo|minW|maxW|picoMinW|ciclo|niveles`
     * y mapea cada `dev_<ID>` mediante `calcularCodigoId`.
     */
    public synchronized boolean syncFromKvsResult(Context ctx, String mac, String kvsKey, Object rpcResult) {
        if (mac == null || rpcResult == null) return false;
        boolean actualizado = false;

        try {
            JSONObject obj = (rpcResult instanceof JSONObject)
                    ? (JSONObject) rpcResult
                    : new JSONObject(String.valueOf(rpcResult));

            // Caso 1: KVS.Get devuelve {"value": ..., "etag": ...}
            if (obj.has("value") && kvsKey != null && kvsKey.startsWith("dev_")) {
                ShellyLoadProfile p = ShellyLoadProfile.fromKvsEntry(kvsKey, obj.optString("value", ""));
                if (p != null) {
                    int code = ShellyLoadProfile.calcularCodigoId(p.id, null);
                    put(mac, code, p.nombre);
                    actualizado = true;
                }
            // Caso 2: KVS.GetMany
            } else if (obj.has("items")) {
                Map<String, String> entradasKvs = new HashMap<String, String>();

                // Formato array (Shelly Gen3)
                org.json.JSONArray itemsArray = obj.optJSONArray("items");
                if (itemsArray != null) {
                    for (int i = 0; i < itemsArray.length(); i++) {
                        JSONObject entry = itemsArray.optJSONObject(i);
                        if (entry == null) continue;
                        String k = entry.optString("key", "");
                        if (k.startsWith("dev_") && !"dev_index".equalsIgnoreCase(k) && entry.has("value")) {
                            entradasKvs.put(k, entry.optString("value", ""));
                        }
                    }
                } else {
                    // Formato objeto (respaldo)
                    JSONObject itemsObj = obj.optJSONObject("items");
                    if (itemsObj != null) {
                        Iterator<String> it = itemsObj.keys();
                        while (it.hasNext()) {
                            String k = it.next();
                            if (k.startsWith("dev_") && !"dev_index".equalsIgnoreCase(k)) {
                                JSONObject entry = itemsObj.optJSONObject(k);
                                if (entry != null && entry.has("value")) {
                                    entradasKvs.put(k, entry.optString("value", ""));
                                }
                            }
                        }
                    }
                }

                if (!entradasKvs.isEmpty()) {
                    List<String> claves = new ArrayList<String>(entradasKvs.keySet());
                    Collections.sort(claves);

                    Set<Integer> usados = new HashSet<Integer>();
                    Map<Integer, String> nuevos = new HashMap<Integer, String>();

                    for (String k : claves) {
                        ShellyLoadProfile p = ShellyLoadProfile.fromKvsEntry(k, entradasKvs.get(k));
                        if (p != null) {
                            int code = ShellyLoadProfile.calcularCodigoId(p.id, usados);
                            nuevos.put(code, p.nombre);
                        }
                    }

                    if (!nuevos.isEmpty()) {
                        replaceAll(mac, nuevos);
                        actualizado = true;
                    }
                }
            }
        } catch (Throwable ignored) {}

        if (actualizado && ctx != null) {
            saveToPrefs(ctx);
        }
        return actualizado;
    }
}
