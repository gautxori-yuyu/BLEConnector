
package com.automagic.bleconnector;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothProfile;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import org.json.JSONObject;

import java.io. ByteArrayOutputStream;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.Charset;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.UUID;

/**
 * Cola de ordenes RPC, intents y aviso a la pantalla.
 * El GATT esta en ShellyGattSession; la firma, en ShellyRpcAuth.
 */
public class BleReceiver extends BroadcastReceiver
{

	private static final String TAG = "BLEConnector";

	static final UUID SHELLY_SERVICE = new UUID(0x5f6d4f535f525043L, 0x5f5356435f49445fL);
	static final UUID SHELLY_DATA = new UUID(0x5f6d4f535f525043L, 0x5f646174615f5f5fL);
	static final UUID SHELLY_TX_CTL = new UUID(0x5f6d4f535f525043L, 0x5f74785f63746c5fL);
	static final UUID SHELLY_RX_CTL = new UUID(0x5f6d4f535f525043L, 0x5f72785f63746c5fL);
	static final UUID CCCD_UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
	static final boolean FORZAR_EMPAREJAMIENTO = true;

	public static final String ACTION_SEND = "com.automagic.bleconnector.SEND";
	public static final String ACTION_RESULT = "com.automagic.bleconnector.RESULT";
	public static final String ACTION_SYNC_AND_FETCH = "com.automagic.bleconnector.SYNC_AND_FETCH_LOG";
	private static final String ACTION_LOG = "com.automagic.bleconnector.LOG";
	public static final String ACTION_START_MONITOR = "com.automagic.bleconnector.START_MONITOR";
	public static final String ACTION_STOP_MONITOR = "com.automagic.bleconnector.STOP_MONITOR";
	private static final int MAX_COLA = 20;
	private static final long TIEMPO_MAX_ORDEN_MS = 15000;

	static final Object LOCK = new Object();
	private static Handler MAIN;
	static Sesion sesion;
	private static BroadcastReceiver vinculoReceiver;

	/** Una orden pendiente o en curso, con los datos para devolver el resultado. */
	static class Orden
		{
		String			payload;

		byte[] datos;
		String			reqId;
		String			cmd;
		String			devId;
		String			mac;
		boolean 		reply;
		String			replyPkg;
		boolean 		agruparLog;
		boolean 		silencioso;
        String          kvsKey; // para recordar qué clave se pidió en kvs_get
		}

	static class Sesion
		{
		BluetoothGatt	gatt;
        GattProtocolHandler  handler;
		String			mac;
		String			user;
		String			pass;
		Orden			actual;

		ArrayDeque <Orden> cola = new ArrayDeque <Orden> ();
		String			originalPayload;

		byte[]			datos;
		int 			offset;
		boolean 		ctlEnviado;
		boolean 		conectada;
		boolean 		ocupada;
		boolean 		authIntentada;
		boolean 		esperandoMtu;
		boolean 		envioArrancado;
		boolean 		respuestaLista;
		int 			mtu = 23;
		int 			expectedRxLen;
		int 			lecturasVacias;
		ByteArrayOutputStream rxBuffer = new ByteArrayOutputStream();
		StringBuilder	bufferLogRemoto = new StringBuilder();
		int 			reintentos;
		// 0 = segun las propiedades GATT. Si el firmware rechaza ese tipo (status 3), se prueba el otro.
		int 			tipoEscritura;
		boolean 		avisoVinculo;
		long			inicio;
		Context 		ctx;
		String			mode;

		// Referencia al temporizador de reintento activo para poder cancelarlo si se cierra la sesion
		Runnable		tareaReintento;
		}

	static Handler main()
		{
		if (MAIN == null)
			{
			MAIN				= new Handler(Looper.getMainLooper());
			}

		return MAIN;
		}

	@Override public void onReceive(final Context context, Intent intent)
		{
		if (intent == null)
			return;

		String accion = intent.getAction();

		if (ACTION_SYNC_AND_FETCH.equals(accion))
			{
			sincronizarYLeerLog(context, intent.getStringExtra("mac"));
			}
		else if (ACTION_START_MONITOR.equals(accion))
			{
			// Arranca el servicio monitor en segundo plano de forma segura
			controlarServicioMonitor(context, true);
			}
		else if (ACTION_STOP_MONITOR.equals(accion))
			{
			// Detiene el servicio monitor para ahorrar bateria cuando sales de casa
			controlarServicioMonitor(context, false);
			}
		else 
			{
			ejecutarOrden(context, intent);
			}
		}

	/**
	 * Arranca o detiene ShellyMonitorService adaptandose a la version de Android.
	 * Captura excepciones por si el sistema bloquea el arranque en modo ahorro (Doze).
	 */
	public static void controlarServicioMonitor(Context context, boolean iniciar)
		{
		if (context == null) return;
		Intent srv = new Intent(context, ShellyMonitorService.class);
		try
			{
			if (iniciar)
				{
				if (Build.VERSION.SDK_INT >= 26)
					{
					// En Android 8.0+ es obligatorio usar startForegroundService desde 2o plano
					context.startForegroundService(srv);
					}
				else
					{
					// En Android 4.3 a 7.1 se usa el arranque clasico sin restricciones
					context.startService(srv);
					}
				trazar(context, "Monitor BLE iniciado por orden externa.", false);
				}
			else
				{
				context.stopService(srv);
				trazar(context, "Monitor BLE detenido por orden externa.", false);
				}
			}
		catch (Throwable t)
			{
			// En Android 12+, si el telefono lleva horas en reposo profundo, el sistema
			// puede impedir arrancar un servicio en primer plano desde segundo plano.
			trazar(context, "No se pudo cambiar estado del monitor: " + t.getMessage(), true);
			}
		}

	/** Encola reloj, componente virtual text:200 y KVS log_xiaomi en la misma sesion GATT. */
	public static void sincronizarYLeerLog(Context context, String mac)
		{
		if (context == null || mac == null || mac.trim().length() == 0)
			return;

		encolarRpc(context, mac, "sync_clock", "id_comp", "201");
		encolarRpc(context, mac, "virtual_text", "id_comp", "200");
		encolarRpc(context, mac, "kvs_get", "key", "log_xiaomi");
		}

    /** Encola la lectura silenciosa del índice de perfiles KVS (dev_index) para actualizar ProfileCache. */
	public static void sincronizarPerfilesKvs(Context context, String mac)
		{
		if (context == null || mac == null || mac.trim().length() == 0)
			return;

		Intent			i	= new Intent(context, BleReceiver.class);
		i.setAction(ACTION_SEND);
		i.putExtra("mac", mac);
		i.putExtra("cmd", "kvs_get_many");
		i.putExtra("match", "dev_*");
		i.putExtra("_silencioso_kvs", true);
		ejecutarOrden(context, i);
		}

	private static void encolarRpc(Context context, String mac, String cmd, String extraClave, String extraValor)
		{
		Intent			i	= new Intent(context, BleReceiver.class);

		i.setAction(ACTION_SEND);
		i.putExtra("mac", mac);
		i.putExtra("cmd", cmd);
		i.putExtra(extraClave, extraValor);
		i.putExtra("_agrupar_log", true);
		ejecutarOrden(context, i);
		}


	public static void ejecutarOrden(final Context context, Intent intent)
		{
		if (intent == null || !ACTION_SEND.equals(intent.getAction()))
			{
			return;
			}

		trazar(context, "onReceive activado", false);

		String			idExtra = intent.getStringExtra("id");
		String			macExtra = intent.getStringExtra("mac");
		String			userExtra = intent.getStringExtra("user");
		String			passExtra = intent.getStringExtra("pass");

		DeviceStore.BleDeviceConfig saved = null;

		if (idExtra != null && idExtra.length() > 0)
			{
			saved				= DeviceStore.getDeviceById(context, idExtra);
			}
		else if (macExtra != null && macExtra.length() > 0)
			{
			saved				= DeviceStore.getDeviceByMac(context, macExtra);
			}

		final String	mac = (macExtra != null &&
			 macExtra.length() > 0) ? macExtra: (saved != null ? saved.mac: null);
		final String	user = (userExtra != null &&
			 userExtra.length() > 0) ? userExtra: (saved != null ? saved.user: "admin");
		final String	pass = (passExtra != null) ? passExtra: (saved != null ? saved.pass: "");
		String			modeExtra = intent.getStringExtra("mode");
		final String	mode = (modeExtra != null) ? modeExtra: (saved != null ? saved.type : "shelly");
		final boolean	isHex = intent.getBooleanExtra("hex", false);

		final Orden 	orden = new Orden();

		orden.cmd			= ShellyCommands.extra(intent, "cmd");
		orden.kvsKey		= ShellyCommands.extra(intent, "key");
		orden.reqId 		= ShellyCommands.extra(intent, "req_id");
		orden.replyPkg		= ShellyCommands.extra(intent, "reply_package");
		orden.reply 		= ShellyCommands.extraBool(intent, "reply", false) || orden.replyPkg != null;
		orden.devId 		= saved != null ? saved.id: (idExtra != null ? idExtra: "");
		orden.mac			= mac;
		orden.agruparLog	= intent.getBooleanExtra("_agrupar_log", false);
		orden.silencioso	= intent.getBooleanExtra("_silencioso_kvs", false);

		String			payloadStr = intent.getStringExtra("payload");

		if (payloadStr == null && orden.cmd != null)
			{
			if (!"shelly".equalsIgnoreCase(mode))
				{
				// En modo "generic", el payload (UUID o UUID|HEX:...) viene en el extra "params" o vacio para "explore"
				String p = intent.getStringExtra("params");
				payloadStr = (p != null) ? p : "";
				}
			else
				{
				try
					{
					payloadStr = ShellyCommands.construir(orden.cmd, intent);
					}
				catch (Exception e)
					{
					rechazar(context, orden, "Orden no valida (" + orden.cmd + "): " + e.getMessage());
					return;
					}
				}
			}

		if (mac == null || payloadStr == null)
			{
			rechazar(context, orden, "Error: dispositivo no encontrado o falta cmd/payload");
			return;
			}

		trazar(context, "Orden " + (orden.cmd != null ? orden.cmd: "payload") + " MAC=" + mac + " user=" + user + " clave=" + (pass.length() ==
			 0 ? "no": "si"), false);

		final BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();

		if (adapter == null)
			{
			rechazar(context, orden, "Error: este dispositivo no tiene Bluetooth");
			return;
			}

		if (!adapter.isEnabled())
			{
			if (!intent.getBooleanExtra("_bt_reintento", false) && encenderBluetooth(adapter))
				{
				trazar(context, "Bluetooth apagado: lo enciendo y reintento la orden...", false);
				intent.putExtra("_bt_reintento", true);
				esperarBluetooth(context, intent, orden, adapter, 0);
				}
			else 
				{
				rechazar(context, orden, "Bluetooth apagado y no se ha podido encender");
				}

			return;
			}

		final			byte[] dataBytes =
			 isHex ? hexStringToByteArray(payloadStr): payloadStr.getBytes(Charset.forName ("UTF-8"));

		if (dataBytes == null)
			{
			rechazar(context, orden, "Error: payload hex invalido");
			return;
			}

		orden.payload		= payloadStr;
		orden.datos 		= dataBytes;
		trazar(context, "JSON " + dataBytes.length + " bytes: " + payloadStr, false);

		final BluetoothDevice device;

		try 
			{
			device				= adapter.getRemoteDevice(mac.toUpperCase());
			}

		catch (IllegalArgumentException e)
			{
			rechazar(context, orden, "MAC invalida (" + mac + ")");
			return;
			}

		DeviceStore.BleDeviceConfig cfgTemp = (saved != null)
				? saved
				: new DeviceStore.BleDeviceConfig(orden.devId, mac, mode, user, pass);
		BleDevice bleDev = BleDevice.Factory.create(cfgTemp);
		final GattProtocolHandler handler = (bleDev != null) ? bleDev.createGattHandler() : null;

		synchronized(LOCK)
			{
			boolean 		atascada = sesion != null && sesion.ocupada && sesion.inicio > 0 &&
				 (System.currentTimeMillis () -sesion.inicio) > TIEMPO_MAX_ORDEN_MS;

			if (atascada)
				{
				trazar(context, "Sesion atascada (>15s). Reiniciando conexion...", false);
				}

			if (!atascada && sesion != null && sesion.gatt != null && mac.equalsIgnoreCase(sesion.mac))
				{
				trazar(context, "Reutilizo la sesion con " + mac, false);
				sesion.ctx			= context.getApplicationContext();
				sesion.mode 		= mode;
				sesion.handler		= handler;
				sesion.user 		= user;
				sesion.pass 		= pass;

				if (sesion.ocupada || !sesion.conectada)
					{
					if (sesion.cola.size() >= MAX_COLA)
						{
						rechazar(context, orden, "Cola de ordenes llena");
						return;
						}

					sesion.cola.add(orden);
					trazar(context, "Orden en cola (" + sesion.cola.size() + " pendientes)", false);
					return;
					}

				iniciarOrden(sesion, orden);
				return;
				}
			}

		final boolean	habiaGatt;

		synchronized(LOCK)
			{
			habiaGatt			= sesion != null && sesion.gatt != null;
			}
		cerrarGatt();
		Runnable		abrir = new Runnable()
			{
			@Override public void run()
				{
				abrirConexion(context.getApplicationContext(), device, mac.toUpperCase(), mode, user, pass, handler, orden);
				}
			};

		if (habiaGatt)
			{
			main().postDelayed(abrir, 600);
			}
		else 
			{
			abrir.run();
			}
		}

	/** Solo funciona si la app se compila con targetSdk 32 o menos (Android 13+ lo prohibe). */
	@SuppressWarnings ("deprecation") private static boolean encenderBluetooth(BluetoothAdapter adapter)
		{
		try 
			{
			return adapter.enable();
			}

		catch (SecurityException e)
			{
			return false;
			}
		}

	private static void esperarBluetooth(final Context context, final Intent intent, final Orden orden, 
		final BluetoothAdapter adapter, final int intento)
		{
		main().postDelayed(new Runnable() { @Override public void run() { if(adapter.isEnabled()) { // pausa para que la pila BLE termine de arrancar
		main().postDelayed(new Runnable() { @Override public void run() { ejecutarOrden(context, intent); } }, 1500);
			 } else if(intento < 25) { esperarBluetooth(context, intent, orden, adapter, intento + 1);
			 } else { rechazar (context, orden, "El Bluetooth no se ha encendido (tiempo agotado)"); } } }, 400);
		}

	private static void rechazar(Context ctx, Orden o, String mensaje)
		{
		trazar(ctx, mensaje, true);
		notificarResultado(ctx, o, false, -1, mensaje, null);
		}

	/** Arranca el envio de una orden sobre una conexion ya abierta. */
	private static void iniciarOrden(Sesion s, Orden o)
		{
		s.actual			= o;
		s.originalPayload	= o.payload;
		s.datos 			= o.datos;
		s.authIntentada 	= false;
		if (s.handler != null)
			{
			s.handler.startCommand(s.gatt, s);
			}
		}

	private static void abrirConexion(Context app, BluetoothDevice device, 
	String mac, String mode, String user, String pass, GattProtocolHandler handler, Orden orden)
		{
		Sesion nueva;
		synchronized(LOCK)
			{
			nueva				= new Sesion();
			sesion				= nueva;
			nueva.mac			= mac;
			nueva.user			= user;
			nueva.pass			= pass;
			nueva.actual		= orden;
			nueva.originalPayload = orden.payload;
			nueva.datos 		= orden.datos;
			nueva.mode			= mode;
			nueva.handler		= handler;
			nueva.ctx			= app;
			nueva.ocupada		= true;
			nueva.inicio		= System.currentTimeMillis();
			}
		trazar(app, "Abriendo connectGatt hacia " + mac + "...", false);

		try 
			{
			BluetoothGatt gatt;

			if (Build.VERSION.SDK_INT >= 23)
				{
				gatt				= device.connectGatt(app, false, BleGattTransport.CALLBACK, 2);
				}
			else
				{
				gatt				= device.connectGatt(app, false, BleGattTransport.CALLBACK);
				}

			synchronized(LOCK)
				{
				if (sesion == nueva)
					nueva.gatt = gatt;
				}
			}

		catch (SecurityException se)
			{
			fallarTodo(nueva, "Falta permiso de Bluetooth: " + se.getMessage());
			}
		}

	/** Transporte GATT (callback, MTU, trozos): ShellyGattSession.
		Firma del RPC: ShellyRpcAuth. */

	/** La orden actual ha fallado (la conexion sigue, se pasa a la siguiente de la cola). */
	static void fin(Sesion s, String mensaje)
		{
		terminarOrden(s, false, -1, mensaje, null);
		}

	static void terminarOrden(Sesion s, boolean ok, int code, String mensaje, Object result)
		{
		Orden o 			= s.actual;
		s.actual			= null;
		s.ocupada			= false;
		s.respuestaLista	= true;

		if (ok)
			{
			trazar(s.ctx, "Dispositivo BLE OK: " + abreviar(ShellyCommands.json(result), 300), false);
			if (o != null && ("kvs_get".equals(o.cmd) || "kvs_get_many".equals(o.cmd)))
				{
				boolean act = ProfileCache.get().syncFromKvsResult(s.ctx, o.mac, o.kvsKey, result);
				if (act)
					{
					trazar(s.ctx, "ProfileCache actualizado desde KVS (" + o.mac + ")", false);
					}
				}
			}
		else 
			{
			trazar(s.ctx, mensaje, true);
			}

		if (o != null && o.silencioso)
			{
			procesarColaSiExiste(s);
			return;
			}

		if (o != null && o.agruparLog)
			{
			String parte		= ok ? ShellyCommands.formatear(o.cmd, result): ("ERROR (" + o.cmd + "): " + mensaje);

			if (s.bufferLogRemoto.length() > 0)
				s.bufferLogRemoto.append("\n\n");

			s.bufferLogRemoto.append(parte);
			boolean quedanDelLote = !s.cola.isEmpty() && s.cola.peek().agruparLog;

			if (!quedanDelLote)
				{
				String textoAgrupado = s.bufferLogRemoto.toString();
				s.bufferLogRemoto.setLength(0);
				Orden resumen		= new Orden();
				resumen.cmd 		= "log_remoto";
				resumen.devId		= o.devId;
				resumen.mac 		= o.mac;
				resumen.reply		= o.reply;
				resumen.replyPkg	= o.replyPkg;
				resumen.reqId		= o.reqId;
				notificarResultado(s.ctx, resumen, true, 0, null, textoAgrupado);
				}

			procesarColaSiExiste(s);
			return;
			}

		notificarResultado(s.ctx, o, ok, code, mensaje, result);
		procesarColaSiExiste(s);
		}

	/** Falla la orden actual y todas las pendientes (conexion perdida, permisos, etc.). */
	static void fallarTodo(Sesion s, String mensaje)
		{
		List <Orden> pendientes = new ArrayList <Orden> ();

		if (s.actual != null)
			pendientes.add(s.actual);

		pendientes.addAll(s.cola);
		s.cola.clear();
		s.actual			= null;
		s.ocupada			= false;
		s.respuestaLista	= true;
		s.bufferLogRemoto.setLength(0);
		trazar(s.ctx, mensaje, true);

		for (Orden o: pendientes)
			{
			notificarResultado(s.ctx, o, false, -1, mensaje, null);
			}
		}

	private static void procesarColaSiExiste(Sesion s)
		{
		if (sesion != s || s.ocupada || s.actual != null)
			return;

		if (!s.conectada || s.gatt == null)
			return;

		Orden siguiente 	= s.cola.poll();

		if (siguiente != null)
			{
			iniciarOrden(s, siguiente);
			}
		}

	/** Guarda el resultado para la pantalla y, si la orden lo pidio, lo envia por broadcast. */
	private static void notificarResultado(Context ctx, Orden o, boolean ok, int code, String mensaje, Object result)
		{
		try 
			{
			String hora 		= new SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date());
			String cabecera 	= "[" + hora + "] " + (o != null && o.cmd != null ? o.cmd: "orden") + (o != null &&
				 o.devId != null && o.devId.length() > 0 ? " - " + o.devId: "");
			String cuerpo;

			if (ok && o != null && "log_remoto".equals(o.cmd) && result instanceof String)
				{
				cuerpo				= (String) result;
				}
			else 
				{
				cuerpo				= ok ? ShellyCommands.formatear(o != null ? o.cmd: null, result): ("ERROR: " + mensaje);
				}

			LogStore.setResultado(cabecera + "\n" + cuerpo);
			avisarPantalla(ctx);

			if (o == null || !o.reply || ctx == null)
				return;

			Intent r			= new Intent(ACTION_RESULT);

			if (o.replyPkg != null && o.replyPkg.length() > 0)
				r.setPackage(o.replyPkg);

			r.putExtra("req_id", o.reqId == null ? "": o.reqId);
			r.putExtra("cmd", o.cmd == null ? "": o.cmd);
			r.putExtra("id", o.devId == null ? "": o.devId);
			r.putExtra("mac", o.mac == null ? "": o.mac);
			r.putExtra("ok", ok);
			r.putExtra("code", code);
			r.putExtra("message", mensaje == null ? "": mensaje);
			r.putExtra("result", ok && result != null ? ShellyCommands.json(result): "");
			r.putExtra("text", cuerpo);

			if (ok)
				ShellyCommands.volcarExtras(r, result);

			ctx.sendBroadcast(r);
			}

		catch (Throwable t)
			{
			android.util.Log.e(TAG, "No pude notificar el resultado", t);
			}
		}

	static String abreviar(String t, int max)
		{
		if (t == null)
			return "";

		return t.length() <= max ? t: t.substring(0, max) + "... (" + t.length() + " caracteres)";
		}

	private static void cerrarGatt()
		{
		if (sesion == null) return;
		synchronized(LOCK)
			{
			// Cancelamos cualquier reintento programado en el hilo principal
			// para evitar que se ejecute sobre una sesion ya cerrada.
			BleGattTransport.cancelarTareaPendiente(sesion);

			if (sesion.actual != null || !sesion.cola.isEmpty())
				{
				fallarTodo(sesion, "Orden cancelada: se reinicia la conexion");
				}

			if (sesion.gatt == null) return;
			BluetoothGatt g 	= sesion.gatt;
			try {
				g.disconnect();
				}

			catch (Throwable ignored) {
				}
			try {
				g.close();
				}

			catch (Throwable ignored) {
				}
			sesion.gatt 		= null;
			sesion.conectada	= false;
			sesion.ocupada		= false;
			sesion				= null;

			}
		}

	/** El telefono cree que sigue emparejado, pero el Shelly ya no acepta ese vinculo. */
	static void renovarVinculo(final Sesion s, final BluetoothGatt gatt)
		{
		if (s == null || s.avisoVinculo)
			return;

		s.avisoVinculo		= true;
		final Context ctx	= s.ctx;
		BluetoothDevice device = null;

		try 
			{
			if (gatt != null)
				device = gatt.getDevice();
			}

		catch (Throwable ignored)
			{
			}

		trazar(ctx, "Vinculo BLE rechazado. Borro el emparejamiento guardado y pido otro.", false);

		try 
			{
			if (gatt != null)
				{
				gatt.disconnect();
				gatt.close();
				}
			}

		catch (Throwable ignored)
			{
			}

		if (s.gatt == gatt)
			s.gatt = null;

		s.conectada 		= false;
		fallarTodo(s, "El Shelly ya no acepta el emparejamiento Bluetooth. Suele pasar al actualizar el firmware. Acepta el aviso del telefono y pulsa el boton otra vez.");

		if (device != null)
			quitarYVolverAEmparejar(ctx, device);
		}

	static void quitarYVolverAEmparejar(final Context ctx, final BluetoothDevice device)
		{
		int estado;

		try 
			{
			estado				= device.getBondState();
			}

		catch (Throwable t)
			{
			trazar(ctx, "No pude leer el vinculo: " + t, false);
			return;
			}

		if (estado != BluetoothDevice.BOND_NONE && !quitarVinculo(device))
			{
			trazar(ctx, "removeBond no ha funcionado. El usuario debe olvidar el Shelly en Ajustes > Bluetooth.", false);
			trazar(ctx, "No he podido borrar el emparejamiento. Olvida el Shelly en Ajustes, Bluetooth, y pulsa otra vez.", true);
			return;
			}

		main().postDelayed(new Runnable()
			{
			int intentos;

			@Override public void run()
				{
				int st;

				try 
					{
					st				= device.getBondState();
					}

				catch (Throwable t)
					{
					return;
					}

				trazar(ctx, "Vinculo tras borrar=" + st, false);

				if (st == BluetoothDevice.BOND_NONE)
					{
					emparejar(ctx, device, new Runnable()
						{
						@Override public void run()
							{
							trazar(ctx, "Emparejamiento nuevo listo. Pulsa el boton otra vez.", true);
							}
						});
					return;
					}

				if (++intentos < 10)
					main().postDelayed(this, 400);
				else 
					trazar(ctx, "El telefono no ha soltado el emparejamiento. Olvida el Shelly en Ajustes, Bluetooth.", true);
				}
			}, 400);
		}

	static boolean quitarVinculo(BluetoothDevice device)
		{
		try 
			{
			Method m			= device.getClass().getMethod("removeBond");
			Object r			= m.invoke(device);

			if (r instanceof Boolean)
				return ((Boolean) r).booleanValue();

			return true;
			}

		catch (Throwable ignored)
			{
			return false;
			}
		}

	static void emparejar(final Context context, final BluetoothDevice device, final Runnable alTerminar)
		{
		final Context app	= context.getApplicationContext();

		if (vinculoReceiver != null)
			{
			try 
				{
				app.unregisterReceiver(vinculoReceiver);
				}

			catch (Throwable ignored)
				{
				}

			vinculoReceiver 	= null;
			}

		vinculoReceiver 	= new BroadcastReceiver()
			{
			@Override public void onReceive(Context c, Intent intent)
				{
				BluetoothDevice d	= intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);

				if (d == null || !device.getAddress().equals(d.getAddress()))
					return;

				int state			= intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.BOND_NONE);

				if (state == BluetoothDevice.BOND_BONDED)
					{
					try 
						{
						c.unregisterReceiver(this);
						}

					catch (Throwable ignored)
						{
						}

					vinculoReceiver 	= null;
					trazar(context, "Emparejamiento BLE completado.", false);
					alTerminar.run();
					}
				else if (state == BluetoothDevice.BOND_NONE &&
					 intent.getIntExtra(BluetoothDevice.EXTRA_PREVIOUS_BOND_STATE, BluetoothDevice.BOND_NONE) ==
					 BluetoothDevice.BOND_BONDING)
					{
					try 
						{
						c.unregisterReceiver(this);
						}

					catch (Throwable ignored)
						{
						}

					vinculoReceiver 	= null;

					if (sesion != null)
						fallarTodo(sesion, "No se ha completado el emparejamiento. Acepta el aviso de Bluetooth del telefono, o activa el modo de emparejar en el Shelly.");
					}
				}
			};

		try 
			{
			app.registerReceiver(vinculoReceiver, new IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED));
			}

		catch (Throwable t)
			{
			vinculoReceiver 	= null;
			trazar(context, "No pude escuchar el emparejamiento: " + t.getMessage(), true);
			return;
			}

		trazar(context, "Emparejando. Acepta el aviso del movil", true);

		if (!createBondLe(device))
			{
			try 
				{
				app.unregisterReceiver(vinculoReceiver);
				}

			catch (Throwable ignored)
				{
				}

			vinculoReceiver 	= null;

			try 
				{
				if (device.getBondState() == BluetoothDevice.BOND_BONDED)
					{
					alTerminar.run();
					return;
					}
				}

			catch (Throwable ignored)
				{
				}

			if (sesion != null)
				fallarTodo(sesion, "No he podido iniciar el emparejamiento Bluetooth. Olvida el Shelly en Ajustes, Bluetooth, y pulsa otra vez.");
			}
		}

	private static boolean createBondLe(BluetoothDevice device)
		{
		try 
			{
			Method m			= device.getClass().getMethod("createBond", int.class);
			Object r			= m.invoke(device, Integer.valueOf(2));

			if (r instanceof Boolean)
				return ((Boolean) r).booleanValue();
			}

		catch (Throwable ignored)
			{
			}

		try 
			{
			return device.createBond();
			}

		catch (Throwable ignored)
			{
			return false;
			}
		}

	private static void avisarPantalla(Context context)
		{
		if (context == null)
			return;

		try 
			{
			Intent tick 		= new Intent(ACTION_LOG);
			tick.setPackage(context.getPackageName());
			context.sendBroadcast(tick);
			}

		catch (Throwable ignored)
			{
			}
		}

	static void trazar(final Context context, final String mensaje, final boolean mostrarToast)
		{
		android.util.Log.d(TAG, mensaje);
		LogStore.anotar(mensaje);
		avisarPantalla(context);

		if (mostrarToast && context != null)
			{
			main().post(new Runnable() { @Override public void run() { Toast.makeText(context.getApplicationContext(), mensaje, Toast.LENGTH_LONG).show();
				 } });
			}
		}

	private static byte[] hexStringToByteArray(String s)
		{
		if (s == null)
			return null;

		s					= s.replace(" ", "");

		if ((s.length() % 2) != 0)
			return null;

		byte[] data 		= new byte[s.length() / 2];

		for (int i = 0; i < s.length(); i += 2)
			{
			int hi				= Character.digit(s.charAt(i), 16);
			int lo				= Character.digit(s.charAt(i + 1), 16);

			if (hi < 0 || lo < 0)
				return null;

			data[i / 2] 		= (byte) ((hi << 4) +lo);
			}

		return data;
		}
}


