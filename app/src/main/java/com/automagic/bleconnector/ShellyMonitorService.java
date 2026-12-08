package com.automagic.bleconnector;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.IBinder;

public class ShellyMonitorService extends Service {

    private static final String CHANNEL_SERVICE = "shelly_bg_service";
    private static final String CHANNEL_ALERTS = "shelly_events";
    private static final String PREFS_MONITOR = "shelly_monitor";

    private BluetoothLeScanner scanner;
    private boolean escaneando = false;
    public static boolean isRunning = false;

    @Override
    public void onCreate() {
        super.onCreate();
        crearCanalesNotificacion();
        startForeground(1, construirNotificacionServicio());
        isRunning = true;
        LogStore.anotar("Servicio monitor BLE iniciado.");
        iniciarEscaneoBLE();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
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
        Intent abrirApp = new Intent(this, MainActivity.class);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent pi = PendingIntent.getActivity(this, 0, abrirApp, flags);

        Notification.Builder b = (Build.VERSION.SDK_INT >= 26)
                ? new Notification.Builder(this, CHANNEL_SERVICE)
                : new Notification.Builder(this);

        return b.setContentTitle("Monitor Shelly activo")
                .setContentText("Escuchando eventos BLE en segundo plano...")
                .setSmallIcon(R.drawable.ic_launcher)
                .setContentIntent(pi)
                .build();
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
            ScanSettings settings = new ScanSettings.Builder()
                    .setScanMode(ScanSettings.SCAN_MODE_LOW_POWER)
                    .build();
            scanner.startScan(null, settings, scanCallback);
            escaneando = true;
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

            // Manufacturer ID de Shelly = 0x0BA9
            byte[] data = result.getScanRecord().getManufacturerSpecificData(0x0BA9);
            if (data == null || data.length < 5) return;

            // Firma 'XM' (0x58, 0x4D) + idEvento (2 bytes) + estado (1 byte)
            if (data[0] != 0x58 || data[1] != 0x4D) return;

            int idEvento = ((data[2] & 0xFF) << 8) | (data[3] & 0xFF);
            int estado = data[4] & 0xFF;
            if (idEvento == 0) return;

            String mac = result.getDevice().getAddress().toUpperCase();
            SharedPreferences prefs = getSharedPreferences(PREFS_MONITOR, MODE_PRIVATE);
            String claveMac = "last_event_" + mac;
            int ultimoId = prefs.getInt(claveMac, -1);

            if (idEvento != ultimoId) {
                prefs.edit().putInt(claveMac, idEvento).apply();
                procesarNuevoEvento(mac, idEvento, estado);
            }
        }
    } : null;

    private void procesarNuevoEvento(String macAddress, int idEvento, int estado) {
        DeviceStore.BleDeviceConfig dev = DeviceStore.getDeviceByMac(this, macAddress);
        String nombreDev = (dev != null) ? dev.id : macAddress;

        String[] textosEstado = {
                "Inactivo",
                "Cargando Xiaomi",
                "Carga finalizada (corte programado)",
                "Ejecutando corte de 15s"
        };
        String resumen = (estado < textosEstado.length) ? textosEstado[estado] : ("Evento #" + idEvento);

        LogStore.anotar("Broadcast BLE [" + nombreDev + "] #" + idEvento + ": " + resumen);
        lanzarNotificacionEvento(nombreDev, idEvento, resumen);

        // Descarga el componente virtual + KVS y sincroniza la hora por el motor GATT nativo
        BleReceiver.sincronizarYLeerLog(this, macAddress);
    }

    private void lanzarNotificacionEvento(String nombreDev, int idEvento, String resumen) {
        Intent abrirApp = new Intent(this, MainActivity.class);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent pi = PendingIntent.getActivity(this, idEvento, abrirApp, flags);

        Notification.Builder b = (Build.VERSION.SDK_INT >= 26)
                ? new Notification.Builder(this, CHANNEL_ALERTS)
                : new Notification.Builder(this);

        Notification alert = b.setContentTitle("Shelly " + nombreDev + " (#" + idEvento + ")")
                .setContentText(resumen)
                .setSmallIcon(R.drawable.ic_launcher)
                .setAutoCancel(true)
                .setContentIntent(pi)
                .build();

        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.notify(1000 + (idEvento % 500), alert);
        }
    }

    private void crearCanalesNotificacion() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm == null) return;
            nm.createNotificationChannel(new NotificationChannel(
                    CHANNEL_SERVICE, "Servicio monitor BLE", NotificationManager.IMPORTANCE_LOW));
            nm.createNotificationChannel(new NotificationChannel(
                    CHANNEL_ALERTS, "Alertas de carga Shelly", NotificationManager.IMPORTANCE_HIGH));
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
