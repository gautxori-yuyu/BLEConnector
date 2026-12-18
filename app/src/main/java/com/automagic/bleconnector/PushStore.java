package com.automagic.bleconnector;

import android.content.Context;
import android.content.SharedPreferences;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Historial local de los anuncios push del Shelly (modelo baliza de rev-11).
 * El enchufe emite el estado por BLE; esta clase solo lo registra en el telefono.
 * No abre GATT ni lee el KVS: ese log llega aparte, cuando el usuario hace pull.
 * Las repeticiones del mismo codigo de estado se agrupan en un tramo, con conteo,
 * para no llenar el historial si el anuncio se repite.
 */
public final class PushStore {

    private static final String PREFS = "ShellyPushHistory";
    private static final String KEY_HISTORIAL = "historial";
    private static final String KEY_ULTIMO_CODIGO = "ultimo_codigo";
    private static final String KEY_ULTIMO_TEXTO = "ultimo_texto";
    private static final String KEY_INICIO_TRAMO = "inicio_tramo";
    private static final String KEY_FIN_TRAMO = "fin_tramo";
    private static final String KEY_CONTEO_TRAMO = "conteo_tramo";
    /** Avisos recientes para la notificacion. El mas nuevo va el primero. No lleva el numero de evento. */
    private static final String KEY_RECIENTES = "recientes";

    private PushStore() {}

    /**
     * Registra un evento push BLE.
     * Devuelve true si el estado ha cambiado respecto al anterior; false si es repeticion del mismo estado.
     */
    public static synchronized boolean registrarPush(Context ctx, int idEvento, int codigoEstado, String descripcion) {
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        int ultimoCodigo = sp.getInt(KEY_ULTIMO_CODIGO, -999);
        String ahora = new SimpleDateFormat("dd/MM HH:mm:ss", Locale.getDefault()).format(new Date());

        if (codigoEstado == ultimoCodigo) {
            // Mismo estado: solo actualizamos la hora del ultimo mensaje recibido en este tramo
            int n = sp.getInt(KEY_CONTEO_TRAMO, 1) + 1;
            sp.edit()
                    .putString(KEY_FIN_TRAMO, ahora)
                    .putInt(KEY_CONTEO_TRAMO, n)
                    .apply();
            return false;
        }

        // Ha habido un cambio de estado: cerramos el tramo anterior en el historial (si existia)
        String anteriorTexto = sp.getString(KEY_ULTIMO_TEXTO, "");
        String hist = sp.getString(KEY_HISTORIAL, "");
        if (ultimoCodigo != -999 && anteriorTexto.length() > 0) {
            String ini = sp.getString(KEY_INICIO_TRAMO, ahora);
            String fin = sp.getString(KEY_FIN_TRAMO, ini);
            int n = sp.getInt(KEY_CONTEO_TRAMO, 1);
            String lineaCerrada = (n > 1)
                    ? ("[" + ini + " -> " + fin + "] " + anteriorTexto + " (" + n + " avisos)")
                    : ("[" + ini + "] " + anteriorTexto);
            hist = hist.length() == 0 ? lineaCerrada : (hist + "\n" + lineaCerrada);
            if (hist.length() > 15000) {
                int corte = hist.indexOf('\n', hist.length() - 12000);
                if (corte != -1) hist = hist.substring(corte + 1);
            }
        }

        sp.edit()
                .putString(KEY_HISTORIAL, hist)
                .putInt(KEY_ULTIMO_CODIGO, codigoEstado)
                .putString(KEY_ULTIMO_TEXTO, descripcion)
                .putString(KEY_INICIO_TRAMO, ahora)
                .putString(KEY_FIN_TRAMO, ahora)
                .putInt(KEY_CONTEO_TRAMO, 1)
                .apply();
        return true;
    }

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
        }
        String desc = sp.getString(KEY_ULTIMO_TEXTO, "");
        String ini = sp.getString(KEY_INICIO_TRAMO, "");
        String fin = sp.getString(KEY_FIN_TRAMO, ini);
        int n = sp.getInt(KEY_CONTEO_TRAMO, 1);
        String actual = (n > 1)
                ? ("[" + ini + " -> " + fin + "] " + desc + " (ACTUAL, " + n + " avisos)")
                : ("[" + ini + "] " + desc + " (ACTUAL)");

        return hist.length() == 0 ? actual : (hist + "\n" + actual);
    }

    public static synchronized void limpiar(Context ctx) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply();
    }
}
