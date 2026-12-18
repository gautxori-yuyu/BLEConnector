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

import java.util.ArrayList;
import java.util.List;

/**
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

    private BluetoothLeScanner scanner;
    private boolean escaneando = false;
    public static boolean isRunning = false;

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

    @Override
    public void onDestroy() {
        detenerEscaneoBLE();
        isRunning = false;
        LogStore.anotar("Servicio monitor BLE detenido.");
        super.onDestroy();
    }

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
                // ALL_MATCHES, no STICKY: el Shelly anuncia un rato y calla.
                sb.setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES);
            }
            ScanSettings settings = sb.build();
            List<ScanFilter> filters = new ArrayList<ScanFilter>();
            filters.add(new ScanFilter.Builder()
                    .setManufacturerData(SHELLY_MFG_ID, new byte[] {})
                    .build());
            scanner.startScan(filters, settings, scanCallback);
            escaneando = true;
            LogStore.anotar("Escaneo BLE activo (LOW_POWER + filtro fabricante Shelly).");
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
            } catch (Throwable ignored) {
            }
        }
        escaneando = false;
    }

    private final ScanCallback scanCallback = (Build.VERSION.SDK_INT >= 21) ? new ScanCallback() {
        @Override
        public void onScanResult(int callbackType, ScanResult result) {
            if (result == null || result.getScanRecord() == null || result.getDevice() == null) return;

            int[] evento = leerEventoShelly(result);
            if (evento == null) return;
            int idEvento = evento[0];
            int estado = evento[1];
            if (idEvento == 0) return;

            String mac = result.getDevice().getAddress().toUpperCase();
            // Solo la red propia. El resto de Shelly cercanos no entran al historial.
            DeviceStore.BleDeviceConfig dev = DeviceStore.getDeviceByMac(ShellyMonitorService.this, mac);
            if (dev == null) return;

            SharedPreferences prefs = getSharedPreferences(PREFS_MONITOR, MODE_PRIVATE);
            String claveMac = "last_event_" + mac;
            int ultimoId = prefs.getInt(claveMac, -1);
            if (idEvento == ultimoId) return;
            prefs.edit().putInt(claveMac, idEvento).apply();
            procesarNuevoEvento(dev, mac, idEvento, estado);
        }

        @Override
        public void onScanFailed(int errorCode) {
            LogStore.anotar("Escaneo BLE fallo: codigo " + errorCode
                    + " (1=already, 2=app-reg, 3=internal, 4=feature, 5=out-of-hw).");
            escaneando = false;
        }
    } : null;

    /**
     * Devuelve {idEvento, codigoEstado} o null si el anuncio no es nuestro.
     * Primero el bloque de fabricante; si Android no lo parsea, el anuncio crudo.
     */
    private static int[] leerEventoShelly(ScanResult result) {
        byte[] data = result.getScanRecord().getManufacturerSpecificData(SHELLY_MFG_ID);
        int[] encontrado = buscarFirmaXm(data);
        if (encontrado != null) return encontrado;
        byte[] crudo = result.getScanRecord().getBytes();
        return buscarFirmaEnAnuncioCrudo(crudo);
    }

    /** Firma 'XM' (0x58, 0x4D) + idEvento (2 bytes) + estado (1 byte), en cualquier offset. */
    private static int[] buscarFirmaXm(byte[] data) {
        if (data == null || data.length < 5) return null;
        for (int i = 0; i <= data.length - 5; i++) {
            if (data[i] == 0x58 && data[i + 1] == 0x4D) {
                int idEvento = ((data[i + 2] & 0xFF) << 8) | (data[i + 3] & 0xFF);
                int estado = data[i + 4] & 0xFF;
                return new int[] { idEvento, estado };
            }
        }
        return null;
    }

    /** Company id Shelly en little-endian (A9 0B) seguido de XM. */
    private static int[] buscarFirmaEnAnuncioCrudo(byte[] raw) {
        if (raw == null || raw.length < 7) return null;
        for (int i = 0; i <= raw.length - 7; i++) {
            if ((raw[i] & 0xFF) == 0xA9 && (raw[i + 1] & 0xFF) == 0x0B
                    && raw[i + 2] == 0x58 && raw[i + 3] == 0x4D) {
                int idEvento = ((raw[i + 4] & 0xFF) << 8) | (raw[i + 5] & 0xFF);
                int estado = raw[i + 6] & 0xFF;
                return new int[] { idEvento, estado };
            }
        }
        return null;
    }

    private void procesarNuevoEvento(DeviceStore.BleDeviceConfig dev, String macAddress,
                                     int idEvento, int estado) {
        String nombreDev = (dev != null && dev.id != null) ? dev.id : macAddress;
        // 0 = salida ON sin carga especial (script: LIBRE). No es "en espera":
        // si hay manta/xiaomi/apagado, el script anuncia ese codigo, no el 0.
        String[] textosEstado = {
                "Enchufe encendido, sin carga detectada",
                "Cargando Xiaomi",
                "Carga finalizada (corte programado)",
                "Ejecutando corte de 15s",
                "Manta / dispositivo de pulsos activo",
                "Enchufe APAGADO"
        };
        String resumen = (estado >= 0 && estado < textosEstado.length)
                ? textosEstado[estado]
                : ("Evento #" + idEvento);
        String linea = "[" + nombreDev + "] #" + idEvento + ": " + resumen;
        LogStore.anotar("Broadcast BLE " + linea);

        boolean cambioReal = PushStore.registrarPush(this, idEvento, estado, linea);
        PushStore.anotarAviso(this, nombreDev, resumen);
        actualizarNotificaciones(cambioReal);

        // Avisa a la pantalla si el historial push o el log estan abiertos.
        // No se llama a sincronizarYLeerLog: el KVS es un pull manual.
        try {
            Intent tick = new Intent("com.automagic.bleconnector.LOG");
            tick.setPackage(getPackageName());
            sendBroadcast(tick);
        } catch (Throwable ignored) {
        }
    }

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

    private void crearCanalesNotificacion() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm == null) return;
            // Canal nuevo: el anterior (shelly_bg_service) ya nacio en LOW y Android no deja bajarlo.
            // MIN lo aparta del grupo de avisos. El sistema exige alguna notificacion de servicio.
            nm.createNotificationChannel(new NotificationChannel(
                    CHANNEL_SERVICE, "Monitor BLE activo", NotificationManager.IMPORTANCE_MIN));
            NotificationChannel eventos = new NotificationChannel(
                    CHANNEL_ALERTS, "Eventos BLE", NotificationManager.IMPORTANCE_HIGH);
            eventos.setDescription("Suena solo cuando cambia el estado, no en cada repeticion.");
            eventos.enableVibration(true);
            eventos.setSound(Settings.System.DEFAULT_NOTIFICATION_URI, new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build());
            nm.createNotificationChannel(eventos);
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
