package com.automagic.bleconnector;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;

public class DeviceStore {

    private static final String PREFS_NAME = "ShellyBleSecurePrefs";
    private static final String KEY_DEVICES = "devices_json";
    private static final String KEY_SELECTED = "selected_id";

    public static final String TYPE_SHELLY  = "shelly";
    public static final String TYPE_GENERIC = "generic";

    public static class BleDeviceConfig {
        public String id;
        public String mac;
        public String type;
        public String user;
        public String pass;

        public BleDeviceConfig(String id, String mac, String type, String user, String pass) {
            this.id = id;
            this.mac = mac;
            this.type = (type == null || type.trim().isEmpty()) ? TYPE_SHELLY : type.trim().toLowerCase();
            this.user = (user == null || user.isEmpty()) ? "admin" : user;
            this.pass = (pass == null) ? "" : pass;
        }

        public boolean isShelly() {
            return TYPE_SHELLY.equalsIgnoreCase(type);
        }
    }

    public static void saveDevice(Context context, BleDeviceConfig config) {
        List<BleDeviceConfig> list = getAllDevices(context);
        boolean updated = false;
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id.equalsIgnoreCase(config.id)) {
                list.set(i, config);
                updated = true;
                break;
            }
        }
        if (!updated) {
            list.add(config);
        }
        persistList(context, list);
    }

    public static void deleteDevice(Context context, String id) {
        List<BleDeviceConfig> list = getAllDevices(context);
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id.equalsIgnoreCase(id)) {
                list.remove(i);
                break;
            }
        }
        persistList(context, list);
    }

    public static String exportarJson(Context context) throws Exception {
        JSONObject raiz = new JSONObject();
        raiz.put("formato", "BLEConnector-dispositivos");
        raiz.put("version", 2);
        JSONArray arr = new JSONArray();
        for (BleDeviceConfig d : getAllDevices(context)) {
            JSONObject obj = new JSONObject();
            obj.put("id", d.id);
            obj.put("mac", d.mac.toUpperCase());
            obj.put("type", d.type);
            obj.put("user", d.user);
            obj.put("pass", d.pass);
            arr.put(obj);
        }
        raiz.put("dispositivos", arr);
        BleDeviceConfig sel = getSelected(context);
        if (sel != null) raiz.put("seleccionado", sel.id);
        return raiz.toString(2);
    }

	/** Anade o actualiza (por ID) los dispositivos del JSON. Devuelve cuantos ha procesado. */
    public static int importarJson(Context context, String texto) throws Exception {
        JSONObject raiz = new JSONObject(texto);
        JSONArray arr = raiz.getJSONArray("dispositivos");
        int n = 0;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject obj = arr.getJSONObject(i);
            String id = obj.optString("id").trim();
            String mac = obj.optString("mac").trim();
            if (id.length() == 0 || mac.length() == 0) continue;
            saveDevice(context, new BleDeviceConfig(
                    id,
                    mac,
                    obj.optString("type", TYPE_SHELLY),
                    obj.optString("user", "admin"),
                    obj.optString("pass", "")
            ));
            n++;
        }
        String sel = raiz.optString("seleccionado", "");
        if (sel.length() > 0 && getDeviceById(context, sel) != null) setSelectedId(context, sel);
        return n;
    }

    public static void setSelectedId(Context context, String id) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        prefs.edit().putString(KEY_SELECTED, id == null ? "" : id).apply();
    }

    /** Dispositivo seleccionado; si no hay o ya no existe, el primero de la lista (o null). */
    public static BleDeviceConfig getSelected(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        BleDeviceConfig d = getDeviceById(context, prefs.getString(KEY_SELECTED, ""));
        if (d != null) return d;
        List<BleDeviceConfig> all = getAllDevices(context);
        return all.isEmpty() ? null : all.get(0);
    }

    public static BleDeviceConfig getDeviceById(Context context, String id) {
        if (id == null) return null;
        for (BleDeviceConfig d : getAllDevices(context)) {
            if (d.id.equalsIgnoreCase(id.trim())) return d;
        }
        return null;
    }

    public static BleDeviceConfig getDeviceByMac(Context context, String mac) {
        if (mac == null) return null;
        for (BleDeviceConfig d : getAllDevices(context)) {
            if (d.mac.equalsIgnoreCase(mac.trim())) return d;
        }
        return null;
    }

    public static List<BleDeviceConfig> getAllDevices(Context context) {
        List<BleDeviceConfig> list = new ArrayList<BleDeviceConfig>();
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        String raw = prefs.getString(KEY_DEVICES, "[]");
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject obj = arr.getJSONObject(i);
                list.add(new BleDeviceConfig(
                        obj.optString("id"),
                        obj.optString("mac"),
                        obj.optString("type", TYPE_SHELLY),
                        obj.optString("user", "admin"),
                        obj.optString("pass", "")
                ));
            }
        } catch (Exception ignored) {}
        return list;
    }

    private static void persistList(Context context, List<BleDeviceConfig> list) {
        JSONArray arr = new JSONArray();
        try {
            for (BleDeviceConfig d : list) {
                JSONObject obj = new JSONObject();
                obj.put("id", d.id);
                obj.put("mac", d.mac.toUpperCase());
                obj.put("type", d.type);
                obj.put("user", d.user);
                obj.put("pass", d.pass);
                arr.put(obj);
            }
        } catch (Exception ignored) {}
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        prefs.edit().putString(KEY_DEVICES, arr.toString()).apply();
    }
}
