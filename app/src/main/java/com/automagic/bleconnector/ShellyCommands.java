package com.automagic.bleconnector;

import android.content.Intent;
import android.os.Bundle;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Iterator;
import java.util.Locale;

/**
 * Catalogo de ordenes para el Shelly Plug M Gen3 (RPC por BLE).
 * Traduce un "cmd" (y sus parametros) a la peticion JSON-RPC y da formato legible a la respuesta.
 */
public final class ShellyCommands {

    private ShellyCommands() {}

    // ------------------------------------------------------------------
    // Lectura de extras (Automagic puede enviar texto, numeros o booleanos)
    // ------------------------------------------------------------------

    public static String extra(Intent in, String key) {
        try {
            Bundle b = in.getExtras();
            if (b == null) return null;
            Object o = b.get(key);
            if (o == null) return null;
            String s = String.valueOf(o).trim();
            return s.length() == 0 ? null : s;
        } catch (Throwable t) {
            return null;
        }
    }

    public static int extraInt(Intent in, String key, int defecto) {
        String s = extra(in, key);
        if (s == null) return defecto;
        try {
            return (int) Math.round(Double.parseDouble(s.replace(',', '.')));
        } catch (Exception e) {
            return defecto;
        }
    }

    public static boolean extraBool(Intent in, String key, boolean defecto) {
        String s = extra(in, key);
        if (s == null) return defecto;
        s = s.toLowerCase(Locale.US);
        if (s.equals("true") || s.equals("1") || s.equals("on") || s.equals("si") || s.equals("yes")) return true;
        if (s.equals("false") || s.equals("0") || s.equals("off") || s.equals("no")) return false;
        return defecto;
    }

    private static String requerido(Intent in, String key) {
        String s = extra(in, key);
        if (s == null) throw new IllegalArgumentException("falta el parametro '" + key + "'");
        return s;
    }

    private static int enteroRequerido(Intent in, String key, int min, int max) {
        String s = requerido(in, key);
        int v;
        try {
            v = (int) Math.round(Double.parseDouble(s.replace(',', '.')));
        } catch (Exception e) {
            throw new IllegalArgumentException("'" + key + "' debe ser un numero");
        }
        if (v < min || v > max) {
            throw new IllegalArgumentException("'" + key + "' debe estar entre " + min + " y " + max);
        }
        return v;
    }

    private static String opcion(Intent in, String key, String... validas) {
        String s = requerido(in, key).toLowerCase(Locale.US);
        for (String v : validas) {
            if (v.equals(s)) return s;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < validas.length; i++) {
            if (i > 0) sb.append(", ");
            sb.append(validas[i]);
        }
        throw new IllegalArgumentException("'" + key + "' debe ser uno de: " + sb);
    }

    // ------------------------------------------------------------------
    // Construccion de la peticion JSON-RPC
    // ------------------------------------------------------------------

    /** Devuelve el JSON-RPC listo para enviar. Lanza IllegalArgumentException si faltan parametros. */
    public static String construir(String cmd, Intent in) throws Exception {
        String c = cmd.trim().toLowerCase(Locale.US);
        String metodo;
        JSONObject p = new JSONObject();

        if (c.equals("on") || c.equals("off")) {
            metodo = "Switch.Set";
            p.put("id", 0);
            p.put("on", c.equals("on"));
            int seg = extraInt(in, "seconds", 0);
            if (seg > 0) p.put("toggle_after", seg);
        } else if (c.equals("toggle")) {
            metodo = "Switch.Toggle";
            p.put("id", 0);
        } else if (c.equals("power")) {
            metodo = "Switch.GetStatus";
            p.put("id", 0);
        } else if (c.equals("status")) {
            metodo = "Shelly.GetStatus";
        } else if (c.equals("info")) {
            metodo = "Shelly.GetDeviceInfo";
        } else if (c.equals("config")) {
            metodo = "Shelly.GetConfig";
        } else if (c.equals("switch_config")) {
            metodo = "Switch.GetConfig";
            p.put("id", 0);
        } else if (c.equals("leds_config")) {
            metodo = "PLUGS_UI.GetConfig";
        } else if (c.equals("sys_status")) {
            metodo = "Sys.GetStatus";
        } else if (c.equals("wifi_status")) {
            metodo = "WiFi.GetStatus";
        } else if (c.equals("check_update")) {
            metodo = "Shelly.CheckForUpdate";
        } else if (c.equals("reset_counters")) {
            metodo = "Switch.ResetCounters";
            p.put("id", 0);
        } else if (c.equals("reboot")) {
            metodo = "Shelly.Reboot";
            int d = extraInt(in, "delay_ms", 0);
            if (d > 0) p.put("delay_ms", d);
        } else if (c.equals("set_name")) {
            metodo = "Sys.SetConfig";
            p.put("config", new JSONObject().put("device", new JSONObject().put("name", requerido(in, "value"))));
        } else if (c.equals("auto_off") || c.equals("auto_on")) {
            // seconds = 0 desactiva la funcion
            int seg = enteroRequerido(in, "seconds", 0, 86400);
            JSONObject cfg = new JSONObject();
            cfg.put(c, seg > 0);
            if (seg > 0) cfg.put(c + "_delay", seg);
            metodo = "Switch.SetConfig";
            p.put("id", 0);
            p.put("config", cfg);
        } else if (c.equals("initial_state")) {
            metodo = "Switch.SetConfig";
            p.put("id", 0);
            p.put("config", new JSONObject().put("initial_state",
                    opcion(in, "value", "off", "on", "restore_last", "match_input")));
        } else if (c.equals("power_limit")) {
            metodo = "Switch.SetConfig";
            p.put("id", 0);
            p.put("config", new JSONObject().put("power_limit", enteroRequerido(in, "value", 0, 5000)));
        } else if (c.equals("led_mode")) {
            metodo = "PLUGS_UI.SetConfig";
            p.put("config", new JSONObject().put("leds", new JSONObject().put("mode",
                    opcion(in, "value", "power", "switch", "off"))));
        } else if (c.equals("led_brightness")) {
            int b = enteroRequerido(in, "value", 0, 100);
            JSONObject sw = new JSONObject();
            sw.put("on", new JSONObject().put("brightness", b));
            sw.put("off", new JSONObject().put("brightness", b));
            JSONObject colors = new JSONObject();
            colors.put("switch:0", sw);
            colors.put("power", new JSONObject().put("brightness", b));
            metodo = "PLUGS_UI.SetConfig";
            p.put("config", new JSONObject().put("leds", new JSONObject().put("colors", colors)));
        } else if (c.equals("night_mode")) {
            JSONObject nm = new JSONObject();
            nm.put("enable", extraBool(in, "value", true));
            String desde = extra(in, "from");
            String hasta = extra(in, "to");
            if (desde != null && hasta != null) {
                nm.put("active_between", new JSONArray().put(desde).put(hasta));
            }
            String br = extra(in, "brightness");
            if (br != null) nm.put("brightness", enteroRequerido(in, "brightness", 0, 100));
            metodo = "PLUGS_UI.SetConfig";
            p.put("config", new JSONObject().put("leds", new JSONObject().put("night_mode", nm)));
        } else if (c.equals("button_mode")) {
            String modo = opcion(in, "value", "momentary", "detached");
            JSONObject sw = new JSONObject().put("in_mode", modo);
            metodo = "PLUGS_UI.SetConfig";
            p.put("config", new JSONObject().put("controls", new JSONObject().put("switch:0", sw)));
        } else if (c.equals("rpc")) {
            metodo = requerido(in, "method");
            String pj = extra(in, "params");
            if (pj != null) p = new JSONObject(pj);
        } else if (c.equals("sync_clock")) {
            metodo = "Number.Set";
            p.put("id", extraInt(in, "id_comp", 201));
            p.put("value", System.currentTimeMillis() / 1000L);
        } else if (c.equals("virtual_text")) {
            metodo = "Text.GetStatus";
            p.put("id", extraInt(in, "id_comp", 200));
        } else if (c.equals("kvs_get")) {
            metodo = "KVS.Get";
            p.put("key", requerido(in, "key"));
        } else {
            throw new IllegalArgumentException("comando desconocido '" + cmd + "'");
        }

        JSONObject req = new JSONObject();
        req.put("id", System.currentTimeMillis() % 100000L);
        req.put("src", "app");
        req.put("method", metodo);
        if (p.length() > 0) req.put("params", p);
        return json(req);
    }

    /** org.json escapa "/" como "\/" y el Shelly no lo interpreta bien: se deshace. */
    public static String json(Object o) {
        return String.valueOf(o).replace("\\/", "/");
    }

    // ------------------------------------------------------------------
    // Formato legible de la respuesta
    // ------------------------------------------------------------------

    public static String formatear(String cmd, Object result) {
        String c = cmd == null ? "" : cmd.toLowerCase(Locale.US);
        try {
            if (result == null || result == JSONObject.NULL) {
                return "OK";
            }
            if (!(result instanceof JSONObject)) {
                return String.valueOf(result);
            }
            JSONObject r = (JSONObject) result;
            if (c.equals("power")) return formatoConsumo(r);
            if (c.equals("info")) return formatoInfo(r);
            if (c.equals("on") || c.equals("off") || c.equals("toggle")) {
                return "Orden ejecutada. Estado anterior: " + (r.optBoolean("was_on") ? "ON" : "OFF");
            }
            if (r.length() == 1 && r.has("restart_required")) {
                return r.optBoolean("restart_required")
                        ? "Ajuste aplicado. El dispositivo necesita reiniciarse para activarlo."
                        : "Ajuste aplicado.";
            }
            if (c.equals("sync_clock")) {
                return "Reloj sincronizado con el movil.";
            }
            if (c.equals("virtual_text")) {
                return "Ultimo evento: " + r.optString("value", "(sin datos)");
            }
            if (c.equals("kvs_get")) {
                return "Historial KVS:\n" + r.optString("value", "(vacio)");
            }
            return json(r.toString(2));
        } catch (Exception e) {
            return json(result);
        }
    }

    private static String num(JSONObject o, String k, String unidad, int dec) {
        if (!o.has(k) || o.isNull(k)) return "-";
        return String.format(Locale.getDefault(), "%." + dec + "f %s", o.optDouble(k), unidad).trim();
    }

    private static String formatoConsumo(JSONObject r) {
        StringBuilder sb = new StringBuilder();
        if (r.has("output")) sb.append("Salida: ").append(r.optBoolean("output") ? "ON" : "OFF").append('\n');
        sb.append("Potencia: ").append(num(r, "apower", "W", 1)).append('\n');
        sb.append("Tension: ").append(num(r, "voltage", "V", 1)).append('\n');
        sb.append("Corriente: ").append(num(r, "current", "A", 3)).append('\n');
        sb.append("Frecuencia: ").append(num(r, "freq", "Hz", 1)).append('\n');
        if (r.has("pf")) sb.append("Factor de potencia: ").append(num(r, "pf", "", 2)).append('\n');
        JSONObject ae = r.optJSONObject("aenergy");
        if (ae != null) {
            double wh = ae.optDouble("total", 0);
            sb.append("Energia total: ").append(String.format(Locale.getDefault(), "%.2f Wh (%.3f kWh)", wh, wh / 1000.0)).append('\n');
        }
        JSONObject t = r.optJSONObject("temperature");
        if (t != null && !t.isNull("tC")) {
            sb.append("Temperatura: ").append(String.format(Locale.getDefault(), "%.1f C", t.optDouble("tC"))).append('\n');
        }
        JSONObject cn = r.optJSONObject("counts");
        if (cn != null) {
            // Plug M: counts.on_time son segundos con la salida ON (sube ~1/s), no minutos.
            // Es el acumulado desde el ultimo reset de contadores, no la sesion de carga.
            sb.append("Tiempo salida ON: ").append(formatearDuracion(cn.optInt("on_time")))
                    .append(", ").append(cn.optInt("switch_on")).append(" conexiones\n");
        }
        JSONArray er = r.optJSONArray("errors");
        if (er != null && er.length() > 0) sb.append("ERRORES: ").append(er.toString()).append('\n');
        return sb.toString().trim();
    }

    /** Segundos acumulados -> "11 h 47 min 0 s". */
    private static String formatearDuracion(int segundos) {
        if (segundos < 0) segundos = 0;
        int h = segundos / 3600;
        int m = (segundos % 3600) / 60;
        int s = segundos % 60;
        if (h > 0) return h + " h " + m + " min " + s + " s";
        if (m > 0) return m + " min " + s + " s";
        return s + " s";
    }

    private static String formatoInfo(JSONObject r) {
        StringBuilder sb = new StringBuilder();
        sb.append("Nombre: ").append(r.isNull("name") ? "-" : r.optString("name", "-")).append('\n');
        sb.append("ID: ").append(r.optString("id", "-")).append('\n');
        sb.append("Modelo: ").append(r.optString("model", "-")).append('\n');
        sb.append("Generacion: ").append(r.optString("gen", "-")).append('\n');
        sb.append("App: ").append(r.optString("app", "-")).append('\n');
        sb.append("Firmware: ").append(r.optString("ver", "-")).append('\n');
        sb.append("Build: ").append(r.optString("fw_id", "-")).append('\n');
        sb.append("MAC: ").append(r.optString("mac", "-")).append('\n');
        sb.append("Clave activa: ").append(r.optBoolean("auth_en") ? "si" : "no");
        return sb.toString();
    }

    /** Copia al intent de resultado las claves simples del resultado (prefijo r_) para usarlas en Automagic. */
    public static void volcarExtras(Intent r, Object result) {
        try {
            if (!(result instanceof JSONObject)) return;
            JSONObject jo = (JSONObject) result;
            Iterator<String> it = jo.keys();
            while (it.hasNext()) {
                String k = it.next();
                Object v = jo.opt(k);
                if (v instanceof Boolean) r.putExtra("r_" + k, ((Boolean) v).booleanValue());
                else if (v instanceof Integer) r.putExtra("r_" + k, ((Integer) v).intValue());
                else if (v instanceof Long) r.putExtra("r_" + k, ((Long) v).longValue());
                else if (v instanceof Double) r.putExtra("r_" + k, ((Double) v).doubleValue());
                else if (v instanceof String) r.putExtra("r_" + k, (String) v);
            }
            JSONObject ae = jo.optJSONObject("aenergy");
            if (ae != null) r.putExtra("r_energy_wh", ae.optDouble("total", 0));
            JSONObject t = jo.optJSONObject("temperature");
            if (t != null && !t.isNull("tC")) r.putExtra("r_temp_c", t.optDouble("tC"));
        } catch (Throwable ignored) {
        }
    }

    // ------------------------------------------------------------------
    // Ayuda mostrada en la app
    // ------------------------------------------------------------------

    public static final String AYUDA =
            "ENVIAR UNA ORDEN (Automagic: Send Intent / Broadcast)\n"
            + "Accion:   com.automagic.bleconnector.SEND\n"
            + "Paquete:  com.automagic.bleconnector\n"
            + "Clase:    com.automagic.bleconnector.BleReceiver\n\n"
            + "Extras (todos de tipo texto):\n"
            + "  id        ID del dispositivo guardado\n"
            + "  mac       MAC (si no se usa id)\n"
            + "  user,pass (opcionales) para no usar los guardados\n"
            + "  cmd       orden (lista abajo)\n"
            + "  req_id    (opcional) se devuelve en el resultado\n"
            + "  reply     true = enviar el resultado por broadcast\n"
            + "  reply_package  (opcional) paquete que lo recibe,\n"
            + "            p.ej. el de Automagic. Mejor ponerlo.\n"
            + "  payload   JSON-RPC completo (modo avanzado, sin cmd)\n\n"
            + "ORDENES (cmd)\n"
            + "Control\n"
            + "  on / off      seconds=N: vuelve al estado contrario tras N s\n"
            + "  toggle\n"
            + "Lectura\n"
            + "  power         potencia, tension, corriente, energia...\n"
            + "  info          datos del dispositivo\n"
            + "  status        estado completo\n"
            + "  config        configuracion completa\n"
            + "  switch_config ajustes del rele\n"
            + "  leds_config   ajustes de los LEDs y del boton\n"
            + "  sys_status    sistema (uptime, memoria, actualizaciones)\n"
            + "  wifi_status   estado del Wi-Fi\n"
            + "  check_update  busca firmware nuevo\n"
            + "Mantenimiento\n"
            + "  reset_counters  pone a cero energia y contadores\n"
            + "  reboot          delay_ms=N (opcional)\n"
            + "Ajustes\n"
            + "  set_name        value=texto\n"
            + "  auto_off        seconds=N (0 = desactivar)\n"
            + "  auto_on         seconds=N (0 = desactivar)\n"
            + "  initial_state   value=off|on|restore_last|match_input\n"
            + "  power_limit     value=vatios\n"
            + "  led_mode        value=power|switch|off\n"
            + "  led_brightness  value=0-100\n"
            + "  night_mode      value=true|false, from=HH:MM,\n"
            + "                  to=HH:MM, brightness=0-100 (opc.)\n"
            + "  button_mode     value=momentary|detached\n"
            + "Cualquier otra\n"
            + "  rpc             method=Nombre.Metodo, params={json}\n\n"
            + "RESULTADO (si reply=true)\n"
            + "Broadcast: com.automagic.bleconnector.RESULT\n"
            + "  req_id, cmd, id, mac\n"
            + "  ok (boolean), code (int), message (texto de error)\n"
            + "  result  JSON de la respuesta\n"
            + "  text    la misma respuesta en texto legible\n"
            + "  r_<campo>  campos simples del resultado, por ejemplo\n"
            + "  r_apower, r_voltage, r_current, r_output, r_was_on,\n"
            + "  r_energy_wh, r_temp_c\n\n"
            + "EJEMPLO: leer consumo\n"
            + "  cmd=power, id=salon, reply=true, req_id=1\n"
            + "  reply_package=<paquete de Automagic>\n";
}
