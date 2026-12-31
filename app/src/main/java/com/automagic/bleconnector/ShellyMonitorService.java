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
 * Servicio de escucha pasiva de anuncios BLE en segundo plano.
 * - Soporta tanto Shelly (firma 'XP') como dispositivos BLE genericos guardados en DeviceStore.
 * Usa NormalizedBleMessage + BleAdvParser (Push v2 XP) y ProfileCache.
 * - Mantiene una UNICA notificacion inteligente (sin duplicar tarjeta de servicio + tarjeta de evento).
 * - Vista contraida limpia y vista expandida con tiempos de estado, monitor y ultimas transiciones.
 */
public class ShellyMonitorService extends Service {

    private static final String CHANNEL_SILENT = "ble_monitor_silent";
    private static final String CHANNEL_ALERTS = "ble_eventos";
    private static final String PREFS_MONITOR  = "shelly_monitor";
    private static final int ID_NOTIF_UNICA    = 1001;

    private BluetoothLeScanner scanner;
    private boolean escaneando = false;
    private long inicioMonitorMs = 0L;
    private long ultimaSyncKvsMs = 0L;
    public static boolean isRunning = false;

    @Override
    public void onCreate() {
        super.onCreate();
        inicioMonitorMs = System.currentTimeMillis();
        ProfileCache.get().loadFromPrefs(this);
        crearCanalesNotificacion();
        startForeground(ID_NOTIF_UNICA, construirNotificacionEspera());
        isRunning = true;
        LogStore.anotar("Servicio monitor BLE iniciado (LOW_POWER, Push v2 XP + genérico).");
        iniciarEscaneoBLE();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (!escaneando) {
            ProfileCache.get().loadFromPrefs(this);
            iniciarEscaneoBLE();
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        detenerEscaneoBLE();
        PushStore.volcarADisco(this);
        ProfileCache.get().saveToPrefs(this);
        isRunning = false;
        LogStore.anotar("Servicio monitor BLE detenido.");
        super.onDestroy();
    }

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

            if (filters.isEmpty()) {
                scanner.startScan(null, sb.build(), scanCallback);
            } else {
                scanner.startScan(filters, sb.build(), scanCallback);
            }
            escaneando = true;
            LogStore.anotar("Escaneo BLE activo (" + filters.size() + " dispositivos vigilados).");

            for (DeviceStore.BleDeviceConfig d : guardados) {
                BleDevice dev = BleDevice.Factory.create(d);
                if (dev != null) {
                    dev.onMonitorStarted(this);
                }
            }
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
            DeviceStore.BleDeviceConfig cfg = DeviceStore.getDeviceByMac(ShellyMonitorService.this, mac);
            if (cfg == null) return;

            BleDevice device = BleDevice.Factory.create(cfg);
            NormalizedBleMessage msg = BleAdvParser.parse(ShellyMonitorService.this, result, device, ProfileCache.get());
            if (msg == null) return;

            // Deduplicación por (sesión, secuencia) cuando el protocolo lo soporta
            if (msg.hasSessionAndSequence()) {
                SharedPreferences prefs = getSharedPreferences(PREFS_MONITOR, MODE_PRIVATE);
                String clave = "last_ss_" + mac;
                String valor = prefs.getString(clave, "");
                String actual = msg.sessionId + ":" + msg.sequence;
                if (actual.equals(valor)) return;
                prefs.edit().putString(clave, actual).apply();
            }

            procesarNuevoMensaje(device, mac, msg);
        }

        @Override
        public void onScanFailed(int errorCode) {
            LogStore.anotar("Escaneo BLE falló: código " + errorCode);
            escaneando = false;
        }
    } : null;

    private void procesarNuevoMensaje(BleDevice device, String mac, NormalizedBleMessage msg) {
        String nombreDev = (device != null && device.getId() != null && device.getId().length() > 0)
                ? device.getId() : mac;

        // Si llega un código de perfil >= 5 desconocido (ej. recién aprendido por el Shelly),
        // descargamos los perfiles KVS automáticamente (máximo una vez cada 60s).
        if (msg.stateCode >= 5 && ProfileCache.get().resolveStateName(mac, msg.stateCode) == null) {
            long ahora = System.currentTimeMillis();
            if ((ahora - ultimaSyncKvsMs) > 60000L) {
                ultimaSyncKvsMs = ahora;
                LogStore.anotar("Código de perfil nuevo (0x" + Integer.toHexString(msg.stateCode)
                        + "). Sincronizando KVS con " + nombreDev + "...");
                BleReceiver.sincronizarPerfilesKvs(this, mac);
            }
        }

        LogStore.anotar("Push BLE [" + nombreDev + "] " + msg.stateLabel
                + (msg.rawDetail.length() > 0 ? " (" + msg.rawDetail + ")" : ""));

        // Registrar SIEMPRE en PushStore:
        // - Si el estado ya existía, solo actualiza finMs y valorMax (devuelve false, sin sonar).
        // - Si es un estado nuevo o arranque tras abrir el monitor, crea el tramo (devuelve true).
        boolean esTramoNuevo = PushStore.registrarEvento(this, nombreDev, mac, msg);
        boolean sonar = esTramoNuevo && msg.isStateTransition();

        actualizarNotificacionEstado(nombreDev, msg, sonar);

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

        return b.setContentTitle(getString(R.string.notif_espera_titulo))
                .setContentText(getString(R.string.notif_espera_texto))
                .setSmallIcon(R.drawable.ic_launcher)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setPriority(Notification.PRIORITY_MIN)
                .setContentIntent(crearPendingIntentApp())
                .build();
    }

    private void actualizarNotificacionEstado(String nombreDev, NormalizedBleMessage msg, boolean sonar) {
        String canal = sonar ? CHANNEL_ALERTS : CHANNEL_SILENT;
        Notification.Builder b = (Build.VERSION.SDK_INT >= 26)
                ? new Notification.Builder(this, canal)
                : new Notification.Builder(this);

        List<PushStore.RegistroFuncionamiento> activos = PushStore.obtenerUltimosPorCadaDispositivo(this);
        String tiempoMonitor = PushStore.formatearDuracion(System.currentTimeMillis() - inicioMonitorMs);
        String tituloContraido;
        String subtextoContraido;
        StringBuilder detalle = new StringBuilder();

        if (activos.size() <= 1) {
			// Caso 1: Un unico dispositivo activo (protagonista directo)
            tituloContraido = nombreDev + " · " + msg.stateLabel;
            PushStore.RegistroFuncionamiento tramoActual = PushStore.obtenerUltimoDeDispositivo(nombreDev);
            String tiempoEnEstado = (tramoActual != null)
                    ? PushStore.formatearDuracion(System.currentTimeMillis() - tramoActual.inicioMs)
                    : "< 1 min";
            subtextoContraido = getString(R.string.notif_en_este_estado, tiempoEnEstado);

            detalle.append(getString(R.string.notif_estado_actual, msg.stateLabel, tiempoEnEstado)).append("\n");

            Double pot = msg.getMeasurement("power_w");
            if (pot != null) {
                detalle.append(getString(R.string.notif_potencia, pot)).append("\n");
            }
            if (tramoActual != null && tramoActual.valorMax != null && tramoActual.unidad.length() > 0) {
                detalle.append(getString(R.string.notif_medida_maxima, tramoActual.valorMax, tramoActual.unidad)).append("\n");
            }
            detalle.append(getString(R.string.notif_monitor_activo, tiempoMonitor)).append("\n");

            List<PushStore.RegistroFuncionamiento> ultimos = PushStore.obtenerUltimosDeDispositivo(this, nombreDev, 4);
            if (ultimos.size() > 1) {
                detalle.append("\n").append(getString(R.string.notif_actividad_reciente)).append("\n");
                SimpleDateFormat fmtHora = new SimpleDateFormat("HH:mm", Locale.getDefault());
                for (int i = 1; i < ultimos.size(); i++) {
                    PushStore.RegistroFuncionamiento r = ultimos.get(i);
                    String h = fmtHora.format(new Date(r.inicioMs));
                    String dur = PushStore.formatearDuracion(r.finMs - r.inicioMs);
                    detalle.append("• ").append(h).append(" ").append(r.estadoLegible)
                            .append(" (").append(dur).append(")\n");
                }
            }
        } else {
            tituloContraido = getString(R.string.notif_multi_titulo, activos.size());
            subtextoContraido = nombreDev + " · " + msg.stateLabel;

            for (PushStore.RegistroFuncionamiento r : activos) {
                String dur = PushStore.formatearDuracion(System.currentTimeMillis() - r.inicioMs);
                detalle.append("• ").append(r.deviceId).append(": ")
                        .append(r.estadoLegible).append(" (").append(dur).append(")\n");
            }
            detalle.append("\n").append(getString(R.string.notif_monitor_activo, tiempoMonitor));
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
                    CHANNEL_SILENT, getString(R.string.canal_silencioso_nombre), NotificationManager.IMPORTANCE_LOW);
            silencioso.setDescription(getString(R.string.canal_silencioso_desc));
            silencioso.setShowBadge(false);
            nm.createNotificationChannel(silencioso);

            NotificationChannel alertas = new NotificationChannel(
                    CHANNEL_ALERTS, getString(R.string.canal_alertas_nombre), NotificationManager.IMPORTANCE_HIGH);
            alertas.setDescription(getString(R.string.canal_alertas_desc));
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
