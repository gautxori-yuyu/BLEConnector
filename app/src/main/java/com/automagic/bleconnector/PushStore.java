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
 * Optimizado con cache en memoria RAM: los avisos repetidos del mismo estado
 * se acumulan en memoria sin escribir en disco hasta que ocurre un cambio de estado.
 */
public final class PushStore {

	private static final String PREFS = "ShellyPushHistory";
	private static final String KEY_HISTORIAL = "historial";
	private static final String KEY_ULTIMO_CODIGO = "ultimo_codigo";
	private static final String KEY_ULTIMO_TEXTO = "ultimo_texto";
	private static final String KEY_INICIO_TRAMO = "inicio_tramo";
	private static final String KEY_FIN_TRAMO = "fin_tramo";
	private static final String KEY_CONTEO_TRAMO = "conteo_tramo";

	// Variables en memoria RAM para evitar escrituras repetitivas en SharedPreferences
	private static boolean cacheCargada = false;
	private static String memHistorial = "";
	private static int memUltimoCodigo = -999;
	private static String memUltimoTexto = "";
	private static String memInicioTramo = "";
	private static String memFinTramo = "";
	private static int memConteoTramo = 1;

	private PushStore() {}

	/** Carga los datos desde SharedPreferences a RAM una sola vez. */
	private static void asegurarCache(Context ctx) {
		if (cacheCargada) return;
		SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
		memHistorial = sp.getString(KEY_HISTORIAL, "");
		memUltimoCodigo = sp.getInt(KEY_ULTIMO_CODIGO, -999);
		memUltimoTexto = sp.getString(KEY_ULTIMO_TEXTO, "");
		memInicioTramo = sp.getString(KEY_INICIO_TRAMO, "");
		memFinTramo = sp.getString(KEY_FIN_TRAMO, memInicioTramo);
		memConteoTramo = sp.getInt(KEY_CONTEO_TRAMO, 1);
		cacheCargada = true;
	}

	/** Vuelca el estado actual de la memoria RAM al almacenamiento persistente. */
	public static synchronized void volcarADisco(Context ctx) {
		if (!cacheCargada || ctx == null) return;
		ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
				.putString(KEY_HISTORIAL, memHistorial)
				.putInt(KEY_ULTIMO_CODIGO, memUltimoCodigo)
				.putString(KEY_ULTIMO_TEXTO, memUltimoTexto)
				.putString(KEY_INICIO_TRAMO, memInicioTramo)
				.putString(KEY_FIN_TRAMO, memFinTramo)
				.putInt(KEY_CONTEO_TRAMO, memConteoTramo)
				.apply();
	}

	/**
	 * Registra un evento push BLE.
	 * Devuelve true si el estado cambio respecto al anterior (sonara notificacion).
	 * Devuelve false si es repeticion del mismo estado (solo actualiza contador en RAM).
	 */
	public static synchronized boolean registrarPush(Context ctx, int idEvento, int codigoEstado, String descripcion) {
		asegurarCache(ctx);
		String ahora = new SimpleDateFormat("dd/MM HH:mm:ss", Locale.getDefault()).format(new Date());

		if (codigoEstado == memUltimoCodigo) {
			// Mismo estado: actualizamos hora final y contador solo en RAM (cero desgaste de disco)
			memFinTramo = ahora;
			memConteoTramo++;
			return false;
		}

		// Ha habido un cambio real de estado: cerramos el tramo anterior y lo pasamos al historial
		if (memUltimoCodigo != -999 && memUltimoTexto.length() > 0) {
			String lineaCerrada = (memConteoTramo > 1)
					? ("[" + memInicioTramo + " -> " + memFinTramo + "] " + memUltimoTexto + " (" + memConteoTramo + " avisos)")
					: ("[" + memInicioTramo + "] " + memUltimoTexto);
			memHistorial = memHistorial.length() == 0 ? lineaCerrada : (memHistorial + "\n" + lineaCerrada);
			if (memHistorial.length() > 15000) {
				int corte = memHistorial.indexOf('\n', memHistorial.length() - 12000);
				if (corte != -1) memHistorial = memHistorial.substring(corte + 1);
			}
		}

		// Iniciamos el nuevo tramo y guardamos en disco al tratarse de un cambio real
		memUltimoCodigo = codigoEstado;
		memUltimoTexto = descripcion;
		memInicioTramo = ahora;
		memFinTramo = ahora;
		memConteoTramo = 1;
		volcarADisco(ctx);
		return true;
	}

	public static synchronized String obtenerTextoCompleto(Context ctx) {
		asegurarCache(ctx);
		if (memUltimoCodigo == -999) {
			return "Sin eventos Push BLE registrados todavia.";
		}
		String actual = (memConteoTramo > 1)
				? ("[" + memInicioTramo + " -> " + memFinTramo + "] " + memUltimoTexto + " (ACTUAL, " + memConteoTramo + " avisos)")
				: ("[" + memInicioTramo + "] " + memUltimoTexto + " (ACTUAL)");

		return memHistorial.length() == 0 ? actual : (memHistorial + "\n" + actual);
	}

	public static synchronized void limpiar(Context ctx) {
		memHistorial = "";
		memUltimoCodigo = -999;
		memUltimoTexto = "";
		memInicioTramo = "";
		memFinTramo = "";
		memConteoTramo = 1;
		cacheCargada = true;
		ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply();
	}
}
