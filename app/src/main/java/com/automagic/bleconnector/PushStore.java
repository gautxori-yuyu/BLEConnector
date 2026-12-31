package com.automagic.bleconnector;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Historial estructurado de funcionamiento de los dispositivos BLE.
 * - Guarda los tramos separados por dispositivo en JSON (preparado para graficas).
 * - Mantiene cache en RAM para no bloquear el hilo principal en anuncios repetidos.
 * - Genera un resumen claro y comprensible para la pantalla de Historial.
 */
public final class PushStore {

    private static final String PREFS = "BlePushStructuredStore";
    private static final String KEY_REGISTROS = "registros_json";
    private static final int MAX_REGISTROS = 500;

    private PushStore() {}

    public static final class RegistroFuncionamiento {
        public String deviceId;
        public String mac;
        public String firmaEstado;
        public String estadoLegible;
        public long inicioMs;
        public long finMs;
        public Double valorMax;
        public String unidad;
        public int repeticiones;

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("deviceId", deviceId);
                o.put("mac", mac);
                o.put("firma", firmaEstado);
                o.put("estado", estadoLegible);
                o.put("inicioMs", inicioMs);
                o.put("finMs", finMs);
                if (valorMax != null) o.put("valor", valorMax.doubleValue());
                o.put("unidad", unidad != null ? unidad : "");
                o.put("reps", repeticiones);
            } catch (Exception ignored) {}
            return o;
        }

        public static RegistroFuncionamiento fromJson(JSONObject o) {
            RegistroFuncionamiento r = new RegistroFuncionamiento();
            r.deviceId = o.optString("deviceId", "Dispositivo");
            r.mac = o.optString("mac", "");
            r.firmaEstado = o.optString("firma", "");
            r.estadoLegible = o.optString("estado", "");
            r.inicioMs = o.optLong("inicioMs", 0L);
            r.finMs = o.optLong("finMs", r.inicioMs);
            if (o.has("valor")) r.valorMax = o.optDouble("valor");
            r.unidad = o.optString("unidad", "");
            r.repeticiones = o.optInt("reps", 1);
            return r;
        }
    }

    private static boolean cacheCargada = false;
    private static final List<RegistroFuncionamiento> listaCache = new ArrayList<RegistroFuncionamiento>();

    private static synchronized void asegurarCache(Context ctx) {
        if (cacheCargada || ctx == null) return;
        listaCache.clear();
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String raw = sp.getString(KEY_REGISTROS, "[]");
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                listaCache.add(RegistroFuncionamiento.fromJson(arr.getJSONObject(i)));
            }
        } catch (Exception ignored) {}
        cacheCargada = true;
    }

    public static synchronized void volcarADisco(Context ctx) {
        if (!cacheCargada || ctx == null) return;
        JSONArray arr = new JSONArray();
        for (RegistroFuncionamiento r : listaCache) {
            arr.put(r.toJson());
        }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_REGISTROS, arr.toString())
                .apply();
    }

    /**
     * Registra un mensaje BLE normalizado para un dispositivo concreto.
     * Devuelve true si hubo cambio real de estado respecto al ultimo tramo de ese dispositivo.
     */
    public static synchronized boolean registrarEvento(Context ctx, String deviceId, String mac,
                                                       NormalizedBleMessage msg) {
        if (msg == null) return false;
        asegurarCache(ctx);

        String idLimpio = (deviceId != null && deviceId.length() > 0) ? deviceId : mac;
        long ahora = msg.receivedWallMs > 0 ? msg.receivedWallMs : System.currentTimeMillis();
        RegistroFuncionamiento ultimo = obtenerUltimoDeDispositivo(idLimpio);

        Double valorNum = msg.getMeasurement("power_w");
        String unidad = (valorNum != null) ? "W" : "";
        if (valorNum == null) {
            valorNum = msg.getMeasurement("temp_c");
            if (valorNum != null) unidad = "°C";
        }
        if (valorNum == null) {
            valorNum = msg.getMeasurement("battery_pct");
            if (valorNum != null) unidad = "%";
        }

        if (ultimo != null && msg.stateKey.equals(ultimo.firmaEstado)) {
            ultimo.finMs = ahora;
            ultimo.repeticiones++;
            if (valorNum != null && (ultimo.valorMax == null || valorNum > ultimo.valorMax)) {
                ultimo.valorMax = valorNum;
            }
            // Si el nombre del estado cambió (p. ej. renombrado en KVS), actualizar etiqueta y volcar
            if (msg.stateLabel != null && !msg.stateLabel.equals(ultimo.estadoLegible)) {
                ultimo.estadoLegible = msg.stateLabel;
                volcarADisco(ctx);
                return true;
            }
            return false;
        }

        if (ultimo != null) {
            ultimo.finMs = ahora;
        }

        RegistroFuncionamiento nuevo = new RegistroFuncionamiento();
        nuevo.deviceId = idLimpio;
        nuevo.mac = mac;
        nuevo.firmaEstado = msg.stateKey;
        nuevo.estadoLegible = msg.stateLabel;
        nuevo.inicioMs = ahora;
        nuevo.finMs = ahora;
        nuevo.valorMax = valorNum;
        nuevo.unidad = unidad;
        nuevo.repeticiones = 1;

        listaCache.add(nuevo);
        while (listaCache.size() > MAX_REGISTROS) {
            listaCache.remove(0);
        }

        volcarADisco(ctx);
        return true;
    }

    public static synchronized RegistroFuncionamiento obtenerUltimoDeDispositivo(String deviceId) {
        if (deviceId == null) return null;
        for (int i = listaCache.size() - 1; i >= 0; i--) {
            RegistroFuncionamiento r = listaCache.get(i);
            if (deviceId.equalsIgnoreCase(r.deviceId)) {
                return r;
            }
        }
        return null;
    }
    /**
     * Genera el resumen legible agrupado por dispositivo y dia.
     * Mantiene el nombre de metodo esperado por MainActivity.
     */
    public static synchronized String obtenerTextoCompleto(Context ctx) {
        return obtenerTextoComprensible(ctx, null);
    }

    public static synchronized String obtenerTextoComprensible(Context ctx, String filtroDeviceId) {
        asegurarCache(ctx);
        if (listaCache.isEmpty()) {
            return ctx.getString(R.string.push_sin_actividad);
        }

        Map<String, List<RegistroFuncionamiento>> porDispositivo = new LinkedHashMap<String, List<RegistroFuncionamiento>>();
        for (RegistroFuncionamiento r : listaCache) {
            if (filtroDeviceId != null && filtroDeviceId.length() > 0
                    && !filtroDeviceId.equalsIgnoreCase(r.deviceId)) {
                continue;
            }
            List<RegistroFuncionamiento> sub = porDispositivo.get(r.deviceId);
            if (sub == null) {
                sub = new ArrayList<RegistroFuncionamiento>();
                porDispositivo.put(r.deviceId, sub);
            }
            sub.add(r);
        }

        if (porDispositivo.isEmpty()) {
            return ctx.getString(R.string.push_sin_historial_dev);
        }

        SimpleDateFormat fmtDia = new SimpleDateFormat("dd/MM/yyyy", Locale.getDefault());
        SimpleDateFormat fmtHora = new SimpleDateFormat("HH:mm", Locale.getDefault());
        StringBuilder sb = new StringBuilder();

        for (Map.Entry<String, List<RegistroFuncionamiento>> entry : porDispositivo.entrySet()) {
            sb.append("========================================\n");
            sb.append(ctx.getString(R.string.push_cabecera_dispositivo, entry.getKey())).append("\n");
            sb.append("========================================\n");

            String diaAnterior = "";
            List<RegistroFuncionamiento> regs = entry.getValue();

            for (int i = 0; i < regs.size(); i++) {
                RegistroFuncionamiento r = regs.get(i);
                String diaActual = fmtDia.format(new Date(r.inicioMs));
                if (!diaActual.equals(diaAnterior)) {
                    sb.append("\n--- ").append(diaActual).append(" ---\n");
                    diaAnterior = diaActual;
                }

                String hInicio = fmtHora.format(new Date(r.inicioMs));
                boolean esUltimo = (i == regs.size() - 1);
                long finRef = esUltimo ? System.currentTimeMillis() : r.finMs;
                String duracion = formatearDuracion(finRef - r.inicioMs);

                sb.append("\u2022 ").append(hInicio).append(" -> ").append(r.estadoLegible);
                if (duracion.length() > 0) {
                    String tramo = esUltimo
                            ? ctx.getString(R.string.push_desde_hace, duracion)
                            : ctx.getString(R.string.push_durante, duracion);
                    sb.append("  [").append(tramo).append("]");
                }
                sb.append("\n");
            }
            sb.append("\n");
        }

        return sb.toString().trim();
    }

    /** Devuelve las ultimas N transiciones de un dispositivo para mostrar en la notificacion expandida. */
    public static synchronized List<RegistroFuncionamiento> obtenerUltimosDeDispositivo(Context ctx, String deviceId, int max) {
        asegurarCache(ctx);
        List<RegistroFuncionamiento> res = new ArrayList<RegistroFuncionamiento>();
        if (deviceId == null) return res;
        for (int i = listaCache.size() - 1; i >= 0 && res.size() < max; i--) {
            RegistroFuncionamiento r = listaCache.get(i);
            if (deviceId.equalsIgnoreCase(r.deviceId)) {
                res.add(r);
            }
        }
        return res;
    }

    /** Serie temporal en JSON limpia para pintar graficas historicas en el futuro. */
    public static synchronized String exportarSerieGraficaJson(Context ctx, String deviceId) {
        asegurarCache(ctx);
        JSONArray arr = new JSONArray();
        for (RegistroFuncionamiento r : listaCache) {
            if (deviceId == null || deviceId.equalsIgnoreCase(r.deviceId)) {
                arr.put(r.toJson());
            }
        }
        return arr.toString();
    }

    public static synchronized void limpiar(Context ctx) {
        listaCache.clear();
        cacheCargada = true;
        if (ctx != null) {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply();
        }
    }

    public static String formatearDuracion(long ms) {
        if (ms < 60000L) return "< 1 min";
        long totalMin = ms / 60000L;
        long horas = totalMin / 60L;
        long mins = totalMin % 60L;
        if (horas >= 24) {
            return (horas / 24L) + "d " + (horas % 24L) + "h";
        }
        if (horas > 0) {
            return horas + "h " + mins + "m";
        }
        return mins + " min";
    }
    
    /** Devuelve el ultimo tramo registrado de cada dispositivo distinto (para notificaciones multi-dispositivo). */
    public static synchronized List<RegistroFuncionamiento> obtenerUltimosPorCadaDispositivo(Context ctx) {
        asegurarCache(ctx);
        Map<String, RegistroFuncionamiento> mapa = new LinkedHashMap<String, RegistroFuncionamiento>();
        for (RegistroFuncionamiento r : listaCache) {
            mapa.put(r.deviceId, r);
        }
        return new ArrayList<RegistroFuncionamiento>(mapa.values());
    }
}
