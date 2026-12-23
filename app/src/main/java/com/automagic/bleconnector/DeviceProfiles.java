package com.automagic.bleconnector;

import java.util.ArrayList;
import java.util.List;

/**
 * Define las capacidades de interfaz de cada perfil de dispositivo BLE:
 * - CONTROL: Acciones inmediatas de actuacion.
 * - INFORMACION -> PROPIEDADES: Lecturas cambiantes del entorno/carga o caracteristicas GATT.
 * - INFORMACION -> ESTADO: Diagnostico interno, red, firmware y exploracion de servicios.
 * - CONFIGURACION: Parametros persistentes o escritura cruda.
 */
public final class DeviceProfiles {

    private DeviceProfiles() {}

    public static final class AccionUi {
        public final String etiqueta;
        public final String cmd;
        public final String tipoDialogo; // null = directo, "texto", "opcion", "confirmar", "log_remoto", "generic_read", "generic_write"
        public final String paramClave;
        public final String hintOInicial;
        public final String[] opcionesEtiquetas;
        public final String[] opcionesValores;

        public AccionUi(String etiqueta, String cmd) {
            this(etiqueta, cmd, null, null, null, null, null);
        }

        public AccionUi(String etiqueta, String cmd, String tipoDialogo, String paramClave, String hintOInicial) {
            this(etiqueta, cmd, tipoDialogo, paramClave, hintOInicial, null, null);
        }

        public AccionUi(String etiqueta, String cmd, String tipoDialogo, String paramClave,
                        String hintOInicial, String[] opEtiquetas, String[] opValores) {
            this.etiqueta = etiqueta;
            this.cmd = cmd;
            this.tipoDialogo = tipoDialogo;
            this.paramClave = paramClave;
            this.hintOInicial = hintOInicial;
            this.opcionesEtiquetas = opEtiquetas;
            this.opcionesValores = opValores;
        }
    }

    // =========================================================================
    // 1. BLOQUE CONTROL (Botones rapidos)
    // =========================================================================

    public static List<AccionUi> obtenerAccionesControl(DeviceStore.BleDeviceConfig dev) {
        List<AccionUi> list = new ArrayList<AccionUi>();
        if (dev == null) return list;

        if (dev.isShelly()) {
            list.add(new AccionUi("Encender", "on"));
            list.add(new AccionUi("Apagar", "off"));
            list.add(new AccionUi("Alternar", "toggle"));
        } else {
            // En perfil generico BLE, el control directo es escribir trama Hex/Texto en una caracteristica
            list.add(new AccionUi("Enviar comando (Hex/Texto)...", "write", "generic_write", null, null));
        }
        return list;
    }

    // =========================================================================
    // 2A. BLOQUE INFORMACION -> PROPIEDADES (Lecturas variables / sensores)
    // =========================================================================

    public static List<AccionUi> obtenerPropiedades(DeviceStore.BleDeviceConfig dev) {
        List<AccionUi> list = new ArrayList<AccionUi>();
        if (dev == null) return list;

        if (dev.isShelly()) {
            list.add(new AccionUi("Consumo electrico (W, V, A, Temperatura)", "power"));
            list.add(new AccionUi("Log remoto de eventos (KVS)", "log_remoto", "log_remoto", null, null));
        } else {
            list.add(new AccionUi("Leer caracteristica por UUID...", "read", "generic_read", null, null));
        }
        return list;
    }

    // =========================================================================
    // 2B. BLOQUE INFORMACION -> ESTADO (Estado interno del dispositivo)
    // =========================================================================

    public static List<AccionUi> obtenerEstado(DeviceStore.BleDeviceConfig dev) {
        List<AccionUi> list = new ArrayList<AccionUi>();
        if (dev == null) return list;

        if (dev.isShelly()) {
            list.add(new AccionUi("Estado general del dispositivo", "status"));
            list.add(new AccionUi("Datos de hardware y firmware", "info"));
            list.add(new AccionUi("Estado de red Wi-Fi", "wifi_status"));
            list.add(new AccionUi("Estado del sistema (memoria, uptime)", "sys_status"));
            list.add(new AccionUi("Configuracion completa (JSON)", "config"));
            list.add(new AccionUi("Ver ajustes del rele", "switch_config"));
            list.add(new AccionUi("Ver ajustes de LEDs y boton", "leds_config"));
            list.add(new AccionUi("Buscar actualizaciones de firmware", "check_update"));
        } else {
            list.add(new AccionUi("Explorar servicios y caracteristicas GATT", "explore"));
        }
        return list;
    }

    // =========================================================================
    // 3. BLOQUE CONFIGURACION (Escritura de ajustes persistentes)
    // =========================================================================

    public static List<AccionUi> obtenerConfiguracion(DeviceStore.BleDeviceConfig dev) {
        List<AccionUi> list = new ArrayList<AccionUi>();
        if (dev == null) return list;

        if (dev.isShelly()) {
            list.add(new AccionUi("Nombre del dispositivo...", "set_name", "texto", "value", "Nombre"));
            list.add(new AccionUi("LEDs: modo de indicacion...", "led_mode", "opcion", "value", null,
                    new String[]{"Segun consumo (power)", "Segun estado del rele (switch)", "Apagados (off)"},
                    new String[]{"power", "switch", "off"}));
            list.add(new AccionUi("LEDs: brillo (0-100)...", "led_brightness", "texto_num", "value", "100"));
            list.add(new AccionUi("LEDs: modo noche...", "night_mode", "opcion", "value", null,
                    new String[]{"Activar", "Desactivar"}, new String[]{"true", "false"}));
            list.add(new AccionUi("Boton fisico...", "button_mode", "opcion", "value", null,
                    new String[]{"Enciende/apaga el rele (momentary)", "Desconectado del rele (detached)"},
                    new String[]{"momentary", "detached"}));
            list.add(new AccionUi("Apagado automatico (segundos)...", "auto_off", "texto_num", "seconds", "0"));
            list.add(new AccionUi("Encendido automatico (segundos)...", "auto_on", "texto_num", "seconds", "0"));
            list.add(new AccionUi("Estado al arrancar...", "initial_state", "opcion", "value", null,
                    new String[]{"Apagado (off)", "Encendido (on)", "Recordar ultimo (restore_last)", "Segun boton (match_input)"},
                    new String[]{"off", "on", "restore_last", "match_input"}));
            list.add(new AccionUi("Limite de potencia (vatios)...", "power_limit", "texto_num", "value", "2500"));
            list.add(new AccionUi("Reiniciar contadores de energia", "reset_counters", "confirmar", null,
                    "Poner a cero los contadores de energia?"));
            list.add(new AccionUi("Reiniciar el dispositivo", "reboot", "confirmar", null,
                    "Reiniciar el dispositivo? Se perdera la conexion unos segundos."));
        } else {
            list.add(new AccionUi("Escribir trama en caracteristica (UUID)...", "write", "generic_write", null, null));
        }
        return list;
    }
}
