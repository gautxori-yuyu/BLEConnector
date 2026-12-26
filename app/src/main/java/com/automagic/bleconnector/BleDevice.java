package com.automagic.bleconnector;

import android.content.Context;
import android.os.Bundle;

import java.util.List;
import java.util.Set;


/**
 * Abstracción genérica de un dispositivo BLE.
 * La aplicación y la UI operan exclusivamente contra esta interfaz y sus capacidades.
 */
public interface BleDevice {

    enum Capability {
        CONTROL_SWITCH,      // Encendido / apagado directo
        READ_PROPERTIES,     // Lectura de consumo, sensores o características
        READ_SYSTEM_STATE,   // Diagnóstico, firmware, red o exploración GATT
        CONFIGURE_SETTINGS,  // Ajustes persistentes o escritura cruda
        SHELLY_RPC,          // Soporta RPC Shelly (auth, KVS, virtual components)
        PUSH_TELEMETRY       // Emite anuncios Push estructurados
    }

    String getId();
    String getMac();
    String getSummaryInfo(Context ctx);
    Set<Capability> getCapabilities();
    boolean hasCapability(Capability cap);

    // Acciones declaradas para la UI (desacopladas de MainActivity)
    List<DeviceProfiles.AccionUi> getControlActions(Context ctx);
    List<DeviceProfiles.AccionUi> getPropertyActions(Context ctx);
    List<DeviceProfiles.AccionUi> getStateActions(Context ctx);
    List<DeviceProfiles.AccionUi> getConfigurationActions(Context ctx);

    // Ejecución de órdenes y ciclo de vida de sesión GATT
    void sendCommand(Context ctx, String cmd, Bundle extras);
    void onMonitorStarted(Context ctx);
    GattProtocolHandler createGattHandler();

    /** Factoría única para instanciar la implementación adecuada desde la configuración persistida. */
    final class Factory {
        private Factory() {}

        public static BleDevice create(DeviceStore.BleDeviceConfig cfg) {
            if (cfg == null) return null;
            if (cfg.isShelly()) {
                return new ShellyDevice(cfg);
            }
            return new GenericBleDevice(cfg);
        }
    }
}
