package com.automagic.bleconnector;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.os.Build;
import android.os.IBinder;
import android.provider.Settings;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
<<<<<<< HEAD
 * Servicio de escucha pasiva de anuncios BLE en segundo plano.
 * - Soporta tanto Shelly (firma 'XM') como dispositivos BLE genericos guardados en DeviceStore.
 * - Mantiene una UNICA notificacion inteligente (sin duplicar tarjeta de servicio + tarjeta de evento).
 * - Vista contraida limpia y vista expandida con tiempos de estado, monitor y ultimas transiciones.
 */
public class ShellyMonitorService extends Service {

	private static final String CHANNEL_SILENT = "ble_monitor_silent";
	private static final String CHANNEL_ALERTS = "ble_eventos";
	private static final String PREFS_MONITOR  = "shelly_monitor";
	private static final int ID_NOTIF_UNICA    = 1001;
=======
 * Registro en el telefono de los anuncios-baliza del Shelly (modelo push de rev-11).
 *
 * El enchufe emite; esta clase no abre GATT ni descarga el KVS. Ese log solo
 * llega cuando el usuario pulsa "Log remoto" (pull explicito en MainActivity).
 * Por eso no hay espera de 45 s entre sincronizaciones: no hay sincronizacion
 * automatica que temporizar. El id de evento, uno por MAC, evita contar dos
 * veces el mismo anuncio si el Shelly lo repite para que un escaneo lento lo vea.
 *
 * Escaneo en LOW_POWER (pedido explicito; rev-11 uso BALANCED). El filtro de
 * fabricante Shelly 0x0BA9 es el de rev-10 y lo hace el controlador, asi el
 * telefono despierta menos. No se usa MATCH_MODE_STICKY: ese modo espera un
 * anuncio persistente y perderia el advertiseOnce corto del script.
 *
 * Solo se registran MAC guardadas en DeviceStore (rev-10), todas ellas, no
 * solo la seleccionada: un segundo enchufe de la red no debe perderse.
 * Las MAC ajenas se ignoran.
 *
 * La firma XM se busca en cualquier offset del manufacturer data (rev-11),
 * porque en revisiones anteriores quedaba detras de bytes de cabecera y el
 * anuncio no se reconocia. Hay un segundo intento sobre el anuncio crudo
 * (secuencia A9 0B 58 4D) por si el parser de Android no entrega el bloque.
 *
 * Una notificacion fija del servicio, con el ultimo aviso (no dice "monitor activo":
 * si se ve, el monitor esta en marcha). Al desplegarla, el ultimo aviso de cada
 * dispositivo, como mucho tres; con un solo dispositivo, sus tres ultimos.
 * El numero de evento no sale aqui: queda en el historial. Suena otra notificacion,
 * breve, solo cuando cambia el codigo de estado.
 */
public class ShellyMonitorService extends Service {

    private static final String CHANNEL_SERVICE = "ble_monitor_fg";
    private static final String CHANNEL_ALERTS = "ble_eventos";
    private static final String PREFS_MONITOR = "shelly_monitor";
    /** Manufacturer ID de Shelly en anuncios BLE. */
    private static final int SHELLY_MFG_ID = 0x0BA9;
    /** Una sola notificacion de estado, se actualiza en el sitio. */
    private static final int ID_NOTIF_ESTADO = 1001;
    private static final int ID_NOTIF_SERVICIO = 1;
    public static final String ACTION_REFRESCAR_NOTIF = "refrescar_notif";
>>>>>>> 8b3ece2fc7295cc86c58f1e40b3aa69e713f5210

	private BluetoothLeScanner scanner;
	private boolean escaneando = false;
	private long inicioMonitorMs = 0L;
	public static boolean isRunning = false;

<<<<<<< HEAD
	@Override
	public void onCreate() {
		super.onCreate();
		inicioMonitorMs = System.currentTimeMillis();
		crearCanalesNotificacion();
		startForeground(ID_NOTIF_UNICA, construirNotificacionEspera());
		isRunning = true;
		LogStore.anotar("Servicio monitor BLE iniciado (LOW_POWER, soporte Shelly + Generico BLE).");
		iniciarEscaneoBLE();
	}

	@Override
	public int onStartCommand(Intent intent, int flags, int startId) {
		if (!escaneando) {
			iniciarEscaneoBLE();
		}
		return START_STICKY;
	}
=======
    @Override
    public void onCreate() {
        super.onCreate();
        crearCanalesNotificacion();
        startForeground(ID_NOTIF_SERVICIO, construirNotificacionServicio());
        isRunning = true;
        LogStore.anotar("Servicio monitor BLE iniciado (LOW_POWER, MAC guardadas, sin pull GATT).");
        iniciarEscaneoBLE();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (ACTION_REFRESCAR_NOTIF.equals(intent != null ? intent.getAction() : null)) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(ID_NOTIF_SERVICIO, construirNotificacionServicio());
        }
        if (!escaneando) {
            iniciarEscaneoBLE();
        }
        return START_STICKY;
    }
>>>>>>> 8b3ece2fc7295cc86c58f1e40b3aa69e713f5210

	@Override
	public void onDestroy() {
		detenerEscaneoBLE();
		PushStore.volcarADisco(this);
		isRunning = false;
		LogStore.anotar("Servicio monitor BLE detenido.");
		super.onDestroy();
	}

<<<<<<< HEAD
	private void iniciarEscaneoBLE() {
		if (Build.VERSION.SDK_INT < 21) {
			LogStore.anotar("Escaneo BLE requiere Android 5.0 o superior.");
			return;
		}
		BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
		if (adapter == null || !adapter.isEnabled()) {
			LogStore.anotar("Monitor BLE: Bluetooth apagado.");
			return;
		}
		scanner = adapter.getBluetoothLeScanner();
		if (scanner == null) return;

		try {
			ScanSettings.Builder sb = new ScanSettings.Builder()
					.setScanMode(ScanSettings.SCAN_MODE_LOW_POWER);
			if (Build.VERSION.SDK_INT >= 23) {
				sb.setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES);
			}

			List<ScanFilter> filters = new ArrayList<ScanFilter>();
			List<DeviceStore.BleDeviceConfig> guardados = DeviceStore.getAllDevices(this);
			for (DeviceStore.BleDeviceConfig d : guardados) {
				if (d.mac != null && d.mac.length() == 17) {
					try {
						filters.add(new ScanFilter.Builder()
								.setDeviceAddress(d.mac.toUpperCase(Locale.US))
								.build());
					} catch (IllegalArgumentException ignored) {}
				}
			}
=======
    private Notification construirNotificacionServicio() {
        return construirResumen(CHANNEL_SERVICE, true);
    }

    /** Titulo = dispositivo. Texto = [mes.dia hora:minuto] mensaje, sin numero de evento. */
    private Notification construirResumen(String canal, boolean fija) {
        List<PushStore.Aviso> avisos = PushStore.paraNotificacion(this);
        Notification.Builder b = (Build.VERSION.SDK_INT >= 26)
                ? new Notification.Builder(this, canal)
                : new Notification.Builder(this);
        b.setSmallIcon(R.drawable.ic_launcher)
                .setContentIntent(pendienteHistorial(0))
                .setOngoing(fija)
                .setAutoCancel(false)
                .setShowWhen(false);
        if (fija) b.setPriority(Notification.PRIORITY_MIN);
        if (!fija) b.setCategory(Notification.CATEGORY_EVENT);
        if (avisos.isEmpty()) {
            b.setContentTitle("BLEConnector");
            return b.build();
        }
        PushStore.Aviso ultimo = avisos.get(0);
        b.setContentTitle(ultimo.dispositivo + ":");
        b.setContentText("[" + ultimo.cuando + "] " + ultimo.texto);
        Notification.InboxStyle estilo = new Notification.InboxStyle();
        estilo.setBigContentTitle(ultimo.dispositivo + ":");
        for (int i = 0; i < avisos.size(); i++) {
            PushStore.Aviso a = avisos.get(i);
            estilo.addLine(a.dispositivo + ": [" + a.cuando + "] " + a.texto);
        }
        b.setStyle(estilo);
        return b.build();
    }

    private PendingIntent pendienteHistorial(int request) {
        Intent abrirApp = new Intent(this, MainActivity.class);
        abrirApp.putExtra(MainActivity.EXTRA_ABRIR_PUSH, true);
        abrirApp.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        return PendingIntent.getActivity(this, request, abrirApp, flags);
    }
>>>>>>> 8b3ece2fc7295cc86c58f1e40b3aa69e713f5210

			if (filters.isEmpty()) {
				scanner.startScan(null, sb.build(), scanCallback);
			} else {
				scanner.startScan(filters, sb.build(), scanCallback);
			}
			escaneando = true;
			LogStore.anotar("Escaneo BLE activo (" + filters.size() + " dispositivos vigilados).");
		} catch (SecurityException se) {
			LogStore.anotar("Monitor BLE sin permiso de escaneo: " + se.getMessage());
		} catch (Throwable t) {
			LogStore.anotar("Error iniciando escaneo BLE: " + t.getMessage());
		}
	}

	private void detenerEscaneoBLE() {
		if (Build.VERSION.SDK_INT >= 21 && scanner != null && escaneando) {
			try {
				scanner.stopScan(scanCallback);
			} catch (Throwable ignored) {}
		}
		escaneando = false;
	}

	private final ScanCallback scanCallback = (Build.VERSION.SDK_INT >= 21) ? new ScanCallback() {
		@Override
		public void onScanResult(int callbackType, ScanResult result) {
			if (result == null || result.getScanRecord() == null || result.getDevice() == null) return;

			String mac = result.getDevice().getAddress().toUpperCase(Locale.US);
			DeviceStore.BleDeviceConfig dev = DeviceStore.getDeviceByMac(ShellyMonitorService.this, mac);
			if (dev == null) return;

			BleAdvParser.EventoPush ev = BleAdvParser.parsear(result, dev);
			if (ev == null) return;

			if (ev.idEvento > 0) {
				SharedPreferences prefs = getSharedPreferences(PREFS_MONITOR, MODE_PRIVATE);
				String claveMac = "last_event_" + mac;
				int ultimoId = prefs.getInt(claveMac, -1);
				if (ev.idEvento == ultimoId) return;
				prefs.edit().putInt(claveMac, ev.idEvento).apply();
			}

			procesarNuevoEvento(dev, mac, ev);
		}

		@Override
		public void onScanFailed(int errorCode) {
			LogStore.anotar("Escaneo BLE fallo: codigo " + errorCode);
			escaneando = false;
		}
	} : null;
	private void procesarNuevoEvento(DeviceStore.BleDeviceConfig dev, String mac, BleAdvParser.EventoPush ev) {
		String nombreDev = (dev != null && dev.id != null && dev.id.length() > 0) ? dev.id : mac;

		LogStore.anotar("Push BLE [" + nombreDev + "] " + ev.estadoLegible
				+ (ev.detalleTecnico.length() > 0 ? " (" + ev.detalleTecnico + ")" : ""));

		boolean cambioReal = PushStore.registrarEvento(this, nombreDev, mac, ev);
		actualizarNotificacionEstado(nombreDev, ev, cambioReal);

		try {
			Intent tick = new Intent("com.automagic.bleconnector.LOG");
			tick.setPackage(getPackageName());
			sendBroadcast(tick);
		} catch (Throwable ignored) {}
	}
    
	private PendingIntent crearPendingIntentApp() {
		Intent abrirApp = new Intent(this, MainActivity.class);
		abrirApp.setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
		int flags = PendingIntent.FLAG_UPDATE_CURRENT;
		if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
		return PendingIntent.getActivity(this, ID_NOTIF_UNICA, abrirApp, flags);
	}

	private Notification construirNotificacionEspera() {
		Notification.Builder b = (Build.VERSION.SDK_INT >= 26)
				? new Notification.Builder(this, CHANNEL_SILENT)
				: new Notification.Builder(this);

<<<<<<< HEAD
		return b.setContentTitle("Monitor BLE en espera")
				.setContentText("Escuchando dispositivos sin actividad reciente")
				.setSmallIcon(R.drawable.ic_launcher)
				.setOngoing(true)
				.setOnlyAlertOnce(true)
				.setPriority(Notification.PRIORITY_MIN)
				.setContentIntent(crearPendingIntentApp())
				.build();
	}
=======
        boolean cambioReal = PushStore.registrarPush(this, idEvento, estado, linea);
        PushStore.anotarAviso(this, nombreDev, resumen);
        actualizarNotificaciones(cambioReal);
>>>>>>> 8b3ece2fc7295cc86c58f1e40b3aa69e713f5210

	private void actualizarNotificacionEstado(String nombreDev, BleAdvParser.EventoPush ev, boolean sonar) {
		String canal = sonar ? CHANNEL_ALERTS : CHANNEL_SILENT;
		Notification.Builder b = (Build.VERSION.SDK_INT >= 26)
				? new Notification.Builder(this, canal)
				: new Notification.Builder(this);

<<<<<<< HEAD
		List<PushStore.RegistroFuncionamiento> activos = PushStore.obtenerUltimosPorCadaDispositivo(this);
		String tiempoMonitor = PushStore.formatearDuracion(System.currentTimeMillis() - inicioMonitorMs);
		String tituloContraido;
		String subtextoContraido;
		StringBuilder detalle = new StringBuilder();
=======
    private void actualizarNotificaciones(boolean sonar) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) return;
        nm.notify(ID_NOTIF_SERVICIO, construirNotificacionServicio());
        if (!sonar) return;
        Notification.Builder b = (Build.VERSION.SDK_INT >= 26)
                ? new Notification.Builder(this, CHANNEL_ALERTS)
                : new Notification.Builder(this);
        List<PushStore.Aviso> avisos = PushStore.paraNotificacion(this);
        if (avisos.isEmpty()) return;
        PushStore.Aviso ultimo = avisos.get(0);
        b.setSmallIcon(R.drawable.ic_launcher)
                .setContentIntent(pendienteHistorial(ID_NOTIF_ESTADO))
                .setContentTitle(ultimo.dispositivo + ":")
                .setContentText("[" + ultimo.cuando + "] " + ultimo.texto)
                .setWhen(System.currentTimeMillis())
                .setShowWhen(true)
                .setCategory(Notification.CATEGORY_EVENT)
                .setAutoCancel(true)
                .setOnlyAlertOnce(false)
                .setPriority(Notification.PRIORITY_HIGH);
        if (Build.VERSION.SDK_INT < 26) {
            b.setDefaults(Notification.DEFAULT_SOUND | Notification.DEFAULT_VIBRATE);
        }
        if (Build.VERSION.SDK_INT >= 26) {
            b.setTimeoutAfter(12000);
        }
        Notification.InboxStyle estilo = new Notification.InboxStyle();
        for (int i = 0; i < avisos.size(); i++) {
            PushStore.Aviso a = avisos.get(i);
            estilo.addLine(a.dispositivo + ": [" + a.cuando + "] " + a.texto);
        }
        b.setStyle(estilo);
        nm.cancel(ID_NOTIF_ESTADO);
        nm.notify(ID_NOTIF_ESTADO, b.build());
    }
>>>>>>> 8b3ece2fc7295cc86c58f1e40b3aa69e713f5210

		if (activos.size() <= 1) {
			// Caso 1: Un unico dispositivo activo (protagonista directo)
			tituloContraido = nombreDev + " \u00b7 " + ev.estadoLegible;
			PushStore.RegistroFuncionamiento tramoActual = PushStore.obtenerUltimoDeDispositivo(nombreDev);
			String tiempoEnEstado = (tramoActual != null)
					? PushStore.formatearDuracion(System.currentTimeMillis() - tramoActual.inicioMs)
					: "< 1 min";
			subtextoContraido = "En este estado: " + tiempoEnEstado;

			detalle.append("Estado actual: ").append(ev.estadoLegible)
					.append(" (desde hace ").append(tiempoEnEstado).append(")\n");

			if (tramoActual != null && tramoActual.valorMax != null && tramoActual.unidad.length() > 0) {
				detalle.append(String.format(Locale.getDefault(),
						"Medida maxima en tramo: %.1f %s\n", tramoActual.valorMax, tramoActual.unidad));
			}
			detalle.append("Monitor activo: ").append(tiempoMonitor).append("\n");

			List<PushStore.RegistroFuncionamiento> ultimos = PushStore.obtenerUltimosDeDispositivo(this, nombreDev, 4);
			if (ultimos.size() > 1) {
				detalle.append("\nActividad reciente:\n");
				SimpleDateFormat fmtHora = new SimpleDateFormat("HH:mm", Locale.getDefault());
				for (int i = 1; i < ultimos.size(); i++) {
					PushStore.RegistroFuncionamiento r = ultimos.get(i);
					String h = fmtHora.format(new Date(r.inicioMs));
					String dur = PushStore.formatearDuracion(r.finMs - r.inicioMs);
					detalle.append("\u2022 ").append(h).append(" ").append(r.estadoLegible)
							.append(" (").append(dur).append(")\n");
				}
			}
		} else {
			// Caso 2: Varios dispositivos BLE activos simultaneamente
			tituloContraido = activos.size() + " dispositivos BLE activos";
			subtextoContraido = nombreDev + " \u00b7 " + ev.estadoLegible;

			for (PushStore.RegistroFuncionamiento r : activos) {
				String dur = PushStore.formatearDuracion(System.currentTimeMillis() - r.inicioMs);
				detalle.append("\u2022 ").append(r.deviceId).append(": ")
						.append(r.estadoLegible).append(" (").append(dur).append(")\n");
			}
			detalle.append("\nMonitor activo: ").append(tiempoMonitor);
		}

		b.setContentTitle(tituloContraido)
				.setContentText(subtextoContraido)
				.setStyle(new Notification.BigTextStyle().bigText(detalle.toString().trim()))
				.setSmallIcon(R.drawable.ic_launcher)
				.setWhen(System.currentTimeMillis())
				.setShowWhen(true)
				.setOngoing(true)
				.setCategory(Notification.CATEGORY_STATUS)
				.setContentIntent(crearPendingIntentApp());

		if (sonar) {
			b.setOnlyAlertOnce(false);
			b.setPriority(Notification.PRIORITY_HIGH);
			if (Build.VERSION.SDK_INT < 26) {
				b.setDefaults(Notification.DEFAULT_SOUND | Notification.DEFAULT_VIBRATE);
			}
		} else {
			b.setOnlyAlertOnce(true);
			b.setPriority(Notification.PRIORITY_LOW);
		}

		NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
		if (nm != null) {
			if (sonar) nm.cancel(ID_NOTIF_UNICA);
			nm.notify(ID_NOTIF_UNICA, b.build());
		}
	}

	private void crearCanalesNotificacion() {
		if (Build.VERSION.SDK_INT >= 26) {
			NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
			if (nm == null) return;

			NotificationChannel silencioso = new NotificationChannel(
					CHANNEL_SILENT, "Estado continuo BLE", NotificationManager.IMPORTANCE_LOW);
			silencioso.setDescription("Muestra el estado actual del dispositivo sin sonar.");
			silencioso.setShowBadge(false);
			nm.createNotificationChannel(silencioso);

			NotificationChannel alertas = new NotificationChannel(
					CHANNEL_ALERTS, "Cambios de estado BLE", NotificationManager.IMPORTANCE_HIGH);
			alertas.setDescription("Suena solo cuando un dispositivo cambia realmente de estado.");
			alertas.enableVibration(true);
			alertas.setSound(Settings.System.DEFAULT_NOTIFICATION_URI, new AudioAttributes.Builder()
					.setUsage(AudioAttributes.USAGE_NOTIFICATION)
					.setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
					.build());
			nm.createNotificationChannel(alertas);
		}
	}

	@Override
	public IBinder onBind(Intent intent) {
		return null;
	}
}
