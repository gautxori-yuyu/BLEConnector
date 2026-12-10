package com.automagic.bleconnector;

import android.content.Context;
import android.content.SharedPreferences;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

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
