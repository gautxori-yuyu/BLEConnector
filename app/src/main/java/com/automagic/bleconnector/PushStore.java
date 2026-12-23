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

<<<<<<< HEAD
    private static final String PREFS = "BlePushStructuredStore";
    private static final String KEY_REGISTROS = "registros_json";
    private static final int MAX_REGISTROS = 500;
=======
    private static final String PREFS = "ShellyPushHistory";
    private static final String KEY_HISTORIAL = "historial";
    private static final String KEY_ULTIMO_CODIGO = "ultimo_codigo";
    private static final String KEY_ULTIMO_TEXTO = "ultimo_texto";
    private static final String KEY_INICIO_TRAMO = "inicio_tramo";
    private static final String KEY_FIN_TRAMO = "fin_tramo";
    private static final String KEY_CONTEO_TRAMO = "conteo_tramo";
    /** Avisos recientes para la notificacion. El mas nuevo va el primero. No lleva el numero de evento. */
    private static final String KEY_RECIENTES = "recientes";
>>>>>>> 8b3ece2fc7295cc86c58f1e40b3aa69e713f5210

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
     * Registra un evento Push estructurado para un dispositivo concreto.
     * Devuelve true si hubo cambio real de estado respecto al ultimo tramo de ese dispositivo.
     */
    public static synchronized boolean registrarEvento(Context ctx, String deviceId, String mac,
                                                       BleAdvParser.EventoPush ev) {
        if (ev == null) return false;
        asegurarCache(ctx);

        String idLimpio = (deviceId != null && deviceId.length() > 0) ? deviceId : mac;
        long ahora = System.currentTimeMillis();
        RegistroFuncionamiento ultimo = obtenerUltimoDeDispositivo(idLimpio);

        if (ultimo != null && ev.firmaEstado.equals(ultimo.firmaEstado)) {
            ultimo.finMs = ahora;
            ultimo.repeticiones++;
            if (ev.valorNumerico != null) {
                if (ultimo.valorMax == null || ev.valorNumerico > ultimo.valorMax) {
                    ultimo.valorMax = ev.valorNumerico;
                    ultimo.estadoLegible = ev.estadoLegible;
                }
            }
            return false;
        }

        if (ultimo != null) {
            ultimo.finMs = ahora;
        }

        RegistroFuncionamiento nuevo = new RegistroFuncionamiento();
        nuevo.deviceId = idLimpio;
        nuevo.mac = mac;
        nuevo.firmaEstado = ev.firmaEstado;
        nuevo.estadoLegible = ev.estadoLegible;
        nuevo.inicioMs = ahora;
        nuevo.finMs = ahora;
        nuevo.valorMax = ev.valorNumerico;
        nuevo.unidad = ev.unidad;
        nuevo.repeticiones = 1;

        listaCache.add(nuevo);
        while (listaCache.size() > MAX_REGISTROS) {
            listaCache.remove(0);
        }

        volcarADisco(ctx);
        return true;
    }

<<<<<<< HEAD
    public static synchronized RegistroFuncionamiento obtenerUltimoDeDispositivo(String deviceId) {
        if (deviceId == null) return null;
        for (int i = listaCache.size() - 1; i >= 0; i--) {
            RegistroFuncionamiento r = listaCache.get(i);
            if (deviceId.equalsIgnoreCase(r.deviceId)) {
                return r;
            }
=======
    /** Un aviso ya traducido a texto humano, para la notificacion (sin numero de evento). */
    public static final class Aviso {
        public final String dispositivo;
        public final String cuando;
        public final String texto;

        Aviso(String dispositivo, String cuando, String texto) {
            this.dispositivo = dispositivo;
            this.cuando = cuando;
            this.texto = texto;
        }
    }

    public static synchronized void anotarAviso(Context ctx, String dispositivo, String texto) {
        if (dispositivo == null || dispositivo.length() == 0) dispositivo = "BLE";
        if (texto == null) texto = "";
        String cuando = new SimpleDateFormat("MM.dd HH:mm", Locale.getDefault()).format(new Date());
        String linea = dispositivo.replace('\n', ' ') + "\u0001" + cuando + "\u0001" + texto.replace('\n', ' ');
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String prev = sp.getString(KEY_RECIENTES, "");
        String nuevo = prev.length() == 0 ? linea : (linea + "\n" + prev);
        int cortes = 0;
        int hasta = nuevo.length();
        for (int i = 0; i < nuevo.length(); i++) {
            if (nuevo.charAt(i) == '\n' && ++cortes == 12) {
                hasta = i;
                break;
            }
        }
        if (hasta < nuevo.length()) nuevo = nuevo.substring(0, hasta);
        sp.edit().putString(KEY_RECIENTES, nuevo).apply();
    }

    /**
     * Lineas de la notificacion: el ultimo aviso de cada dispositivo, como mucho tres.
     * Si solo hay un dispositivo, los tres ultimos avisos de ese.
     */
    public static synchronized List<Aviso> paraNotificacion(Context ctx) {
        List<Aviso> todos = leerRecientes(ctx);
        List<Aviso> salida = new ArrayList<Aviso>();
        if (todos.isEmpty()) return salida;
        Map<String, Aviso> ultimo = new LinkedHashMap<String, Aviso>();
        for (int i = 0; i < todos.size(); i++) {
            Aviso a = todos.get(i);
            if (!ultimo.containsKey(a.dispositivo) && ultimo.size() < 3) {
                ultimo.put(a.dispositivo, a);
            }
        }
        if (ultimo.size() <= 1) {
            int n = Math.min(3, todos.size());
            for (int i = 0; i < n; i++) salida.add(todos.get(i));
            return salida;
        }
        salida.addAll(ultimo.values());
        return salida;
    }

    private static List<Aviso> leerRecientes(Context ctx) {
        List<Aviso> out = new ArrayList<Aviso>();
        String raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_RECIENTES, "");
        if (raw.length() == 0) return out;
        String[] lineas = raw.split("\n");
        for (int i = 0; i < lineas.length; i++) {
            String[] p = lineas[i].split("\u0001", 3);
            if (p.length == 3) out.add(new Aviso(p[0], p[1], p[2]));
        }
        return out;
    }

    public static synchronized String obtenerTextoCompleto(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String hist = sp.getString(KEY_HISTORIAL, "");
        int ultimoCodigo = sp.getInt(KEY_ULTIMO_CODIGO, -999);
        if (ultimoCodigo == -999) {
            return "Sin eventos Push BLE registrados todavia.";
>>>>>>> 8b3ece2fc7295cc86c58f1e40b3aa69e713f5210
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
            return "Todavia no hay actividad registrada de ningun dispositivo.";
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
            return "Sin historial registrado para el dispositivo seleccionado.";
        }

        SimpleDateFormat fmtDia = new SimpleDateFormat("dd/MM/yyyy", Locale.getDefault());
        SimpleDateFormat fmtHora = new SimpleDateFormat("HH:mm", Locale.getDefault());
        StringBuilder sb = new StringBuilder();

        for (Map.Entry<String, List<RegistroFuncionamiento>> entry : porDispositivo.entrySet()) {
            sb.append("========================================\n");
            sb.append("DISPOSITIVO: ").append(entry.getKey()).append("\n");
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
                    sb.append("  [").append(esUltimo ? "desde hace " : "durante ").append(duracion).append("]");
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
