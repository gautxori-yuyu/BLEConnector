package com.automagic.bleconnector;

import android.content.Context;

import java.util.ArrayList;
import java.util.List;

/**
 * Define las capacidades de interfaz de cada perfil de dispositivo BLE:
 * - CONTROL: Acciones inmediatas de actuación.
 * - INFORMACION -> PROPIEDADES: Lecturas cambiantes del entorno/carga o características GATT.
 * - INFORMACION -> ESTADO: Diagnóstico interno, red, firmware y exploración de servicios.
 * - CONFIGURACION: Parámetros persistentes o escritura cruda.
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

    // ---------- SHELLY ----------
    public static List<AccionUi> accionesControlShelly(Context ctx) {
        List<AccionUi> list = new ArrayList<AccionUi>();
        list.add(new AccionUi(ctx.getString(R.string.acc_encender), "on"));
        list.add(new AccionUi(ctx.getString(R.string.acc_apagar), "off"));
        list.add(new AccionUi(ctx.getString(R.string.acc_alternar), "toggle"));
        return list;
    }

    public static List<AccionUi> propiedadesShelly(Context ctx) {
        List<AccionUi> list = new ArrayList<AccionUi>();
        list.add(new AccionUi(ctx.getString(R.string.acc_consumo), "power"));
        list.add(new AccionUi(ctx.getString(R.string.acc_log_remoto), "log_remoto", "log_remoto", null, null));
        list.add(new AccionUi(ctx.getString(R.string.acc_gestionar_cargas), "gestionar_cargas", "gestion_cargas", null, null));
        return list;
    }

    public static List<AccionUi> estadoShelly(Context ctx) {
        List<AccionUi> list = new ArrayList<AccionUi>();
        list.add(new AccionUi(ctx.getString(R.string.acc_estado_general), "status"));
        list.add(new AccionUi(ctx.getString(R.string.acc_info_hw), "info"));
        list.add(new AccionUi(ctx.getString(R.string.acc_wifi_status), "wifi_status"));
        list.add(new AccionUi(ctx.getString(R.string.acc_sys_status), "sys_status"));
        list.add(new AccionUi(ctx.getString(R.string.acc_config_json), "config"));
        list.add(new AccionUi(ctx.getString(R.string.acc_switch_config), "switch_config"));
        list.add(new AccionUi(ctx.getString(R.string.acc_leds_config), "leds_config"));
        list.add(new AccionUi(ctx.getString(R.string.acc_check_update), "check_update"));
        return list;
    }

    public static List<AccionUi> configuracionShelly(Context ctx) {
        List<AccionUi> list = new ArrayList<AccionUi>();
        list.add(new AccionUi(ctx.getString(R.string.acc_cfg_nombre), "set_name", "texto", "value",
                ctx.getString(R.string.hint_nombre)));
        list.add(new AccionUi(ctx.getString(R.string.acc_cfg_led_modo), "led_mode", "opcion", "value", null,
                new String[]{
                        ctx.getString(R.string.op_led_power),
                        ctx.getString(R.string.op_led_switch),
                        ctx.getString(R.string.op_led_off)
                },
                new String[]{"power", "switch", "off"}));
        list.add(new AccionUi(ctx.getString(R.string.acc_cfg_led_brillo), "led_brightness", "texto_num", "value", "100"));
        list.add(new AccionUi(ctx.getString(R.string.acc_cfg_noche), "night_mode", "opcion", "value", null,
                new String[]{ctx.getString(R.string.op_activar), ctx.getString(R.string.op_desactivar)},
                new String[]{"true", "false"}));
        list.add(new AccionUi(ctx.getString(R.string.acc_cfg_boton), "button_mode", "opcion", "value", null,
                new String[]{
                        ctx.getString(R.string.op_btn_momentary),
                        ctx.getString(R.string.op_btn_detached)
                },
                new String[]{"momentary", "detached"}));
        list.add(new AccionUi(ctx.getString(R.string.acc_cfg_auto_off), "auto_off", "texto_num", "seconds", "0"));
        list.add(new AccionUi(ctx.getString(R.string.acc_cfg_auto_on), "auto_on", "texto_num", "seconds", "0"));
        list.add(new AccionUi(ctx.getString(R.string.acc_cfg_estado_inicial), "initial_state", "opcion", "value", null,
                new String[]{
                        ctx.getString(R.string.op_ini_off),
                        ctx.getString(R.string.op_ini_on),
                        ctx.getString(R.string.op_ini_restore),
                        ctx.getString(R.string.op_ini_match)
                },
                new String[]{"off", "on", "restore_last", "match_input"}));
        list.add(new AccionUi(ctx.getString(R.string.acc_cfg_limite_pot), "power_limit", "texto_num", "value", "2500"));
        list.add(new AccionUi(ctx.getString(R.string.acc_cfg_reset_contadores), "reset_counters", "confirmar", null,
                ctx.getString(R.string.confirm_reset_contadores)));
        list.add(new AccionUi(ctx.getString(R.string.acc_cfg_reiniciar), "reboot", "confirmar", null,
                ctx.getString(R.string.confirm_reiniciar)));
        return list;
    }

    // ---------- GENÉRICO BLE ----------
    public static List<AccionUi> accionesControlGenerico(Context ctx) {
        List<AccionUi> list = new ArrayList<AccionUi>();
        list.add(new AccionUi(ctx.getString(R.string.acc_gen_enviar), "write", "generic_write", null, null));
        return list;
    }

    public static List<AccionUi> propiedadesGenerico(Context ctx) {
        List<AccionUi> list = new ArrayList<AccionUi>();
        list.add(new AccionUi(ctx.getString(R.string.acc_gen_leer), "read", "generic_read", null, null));
        return list;
    }

    public static List<AccionUi> estadoGenerico(Context ctx) {
        List<AccionUi> list = new ArrayList<AccionUi>();
        list.add(new AccionUi(ctx.getString(R.string.acc_gen_explorar), "explore"));
        return list;
    }

    public static List<AccionUi> configuracionGenerico(Context ctx) {
        List<AccionUi> list = new ArrayList<AccionUi>();
        list.add(new AccionUi(ctx.getString(R.string.acc_gen_escribir), "write", "generic_write", null, null));
        return list;
    }
}
