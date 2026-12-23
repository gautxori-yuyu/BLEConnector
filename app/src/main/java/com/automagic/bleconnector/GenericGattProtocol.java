package com.automagic.bleconnector;

import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattService;

import java.nio.charset.Charset;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Protocolo GATT estandar para dispositivos BLE genericos (sin RPC Shelly).
 * Soporta:
 * - "explore": lista todos los servicios y caracteristicas con sus permisos.
 * - "read": lee una caracteristica por UUID y devuelve Hex + texto legible.
 * - "write": escribe bytes (Hex o UTF-8) en una caracteristica por UUID.
 */
public final class GenericGattProtocol {

    private GenericGattProtocol() {}

    static void iniciarProtocolo(BluetoothGatt gatt, BleReceiver.Sesion s) {
        if (s == null || s.actual == null) {
            BleReceiver.fin(s, "Sin orden pendiente en protocolo generico");
            return;
        }

        String accion = s.actual.method != null ? s.actual.method.trim().toLowerCase(Locale.US) : "explore";
        String params = s.actual.paramsJson != null ? s.actual.paramsJson.trim() : "";

        if ("explore".equals(accion)) {
            explorarServicios(gatt, s);
        } else if ("read".equals(accion)) {
            iniciarLectura(gatt, s, params);
        } else if ("write".equals(accion)) {
            iniciarEscritura(gatt, s, params);
        } else {
            BleReceiver.fin(s, "Accion generica no reconocida: " + accion);
        }
    }

    private static void explorarServicios(BluetoothGatt gatt, BleReceiver.Sesion s) {
        List<BluetoothGattService> servicios = gatt.getServices();
        if (servicios == null || servicios.isEmpty()) {
            BleReceiver.terminarOrden(s, true, 0, null, "El dispositivo no anuncia servicios GATT.");
            return;
        }

        StringBuilder sb = new StringBuilder();
        sb.append("Servicios GATT encontrados (").append(servicios.size()).append("):\n");

        for (BluetoothGattService srv : servicios) {
            sb.append("\n[Servicio] ").append(srv.getUuid().toString()).append("\n");
            List<BluetoothGattCharacteristic> chars = srv.getCharacteristics();
            if (chars == null || chars.isEmpty()) {
                sb.append("   (Sin caracteristicas)\n");
                continue;
            }
            for (BluetoothGattCharacteristic ch : chars) {
                sb.append("   • Char: ").append(ch.getUuid().toString())
                  .append(" [").append(describirPropiedades(ch.getProperties())).append("]\n");
            }
        }

        s.respuestaLista = true;
        BleReceiver.terminarOrden(s, true, 0, null, sb.toString());
    }
    private static void iniciarLectura(BluetoothGatt gatt, BleReceiver.Sesion s, String uuidStr) {
        BluetoothGattCharacteristic ch = buscarCaracteristica(gatt, uuidStr);
        if (ch == null) {
            BleReceiver.fin(s, "No se encontro la caracteristica: " + uuidStr);
            return;
        }
        s.ocupada = true;
        s.respuestaLista = false;
        if (!gatt.readCharacteristic(ch)) {
            BleReceiver.fin(s, "No se pudo iniciar la lectura de " + uuidStr);
        }
    }

    private static void iniciarEscritura(BluetoothGatt gatt, BleReceiver.Sesion s, String params) {
        // Formato esperado en params: "UUID|HEX:0102FF" o "UUID|TXT:hola"
        int sep = params.indexOf('|');
        if (sep <= 0) {
            BleReceiver.fin(s, "Formato invalido. Usa UUID|HEX:... o UUID|TXT:...");
            return;
        }
        String uuidStr = params.substring(0, sep).trim();
        String payload = params.substring(sep + 1).trim();

        BluetoothGattCharacteristic ch = buscarCaracteristica(gatt, uuidStr);
        if (ch == null) {
            BleReceiver.fin(s, "No se encontro la caracteristica: " + uuidStr);
            return;
        }

        byte[] datos = parsearPayload(payload);
        if (datos == null || datos.length == 0) {
            BleReceiver.fin(s, "Datos a escribir vacios o formato hexadecimal incorrecto.");
            return;
        }

        s.ocupada = true;
        s.respuestaLista = false;
        if (!BleGattTransport.escribirBytes(gatt, ch, datos, 0)) {
            BleReceiver.fin(s, "Fallo al enviar escritura a " + uuidStr);
        }
    }

    static void onCharacteristicRead(BleReceiver.Sesion s, BluetoothGattCharacteristic ch, int status) {
        if (status != BluetoothGatt.GATT_SUCCESS) {
            BleReceiver.fin(s, "Error leyendo caracteristica (status " + status + ")");
            return;
        }
        s.respuestaLista = true;
        byte[] val = ch.getValue();
        String texto = "UUID: " + ch.getUuid().toString()
                + "\nHEX:  " + bytesAHex(val)
                + "\nUTF8: " + bytesATextoSeguro(val);
        BleReceiver.terminarOrden(s, true, 0, null, texto);
    }

    static void onCharacteristicWrite(BluetoothGatt gatt, BleReceiver.Sesion s,
                                      BluetoothGattCharacteristic ch, int status) {
        if (status != BluetoothGatt.GATT_SUCCESS) {
            BleReceiver.fin(s, "Error escribiendo caracteristica (status " + status + ")");
            return;
        }
        s.respuestaLista = true;
        BleReceiver.terminarOrden(s, true, 0, null, "Escritura completada en " + ch.getUuid().toString());
    }

    static void onCharacteristicChanged(BleReceiver.Sesion s, BluetoothGattCharacteristic ch) {
        byte[] val = ch.getValue();
        BleReceiver.trazar(s.ctx, "Notificacion [" + ch.getUuid() + "]: " + bytesAHex(val), false);
    }

    // =========================================================================
    // UTILIDADES DE BUSQUEDA Y CONVERSION HEX / ASCII
    // =========================================================================

    private static BluetoothGattCharacteristic buscarCaracteristica(BluetoothGatt gatt, String uuidStr) {
        UUID buscado;
        try {
            buscado = UUID.fromString(uuidStr.trim());
        } catch (IllegalArgumentException e) {
            return null;
        }
        for (BluetoothGattService srv : gatt.getServices()) {
            BluetoothGattCharacteristic ch = srv.getCharacteristic(buscado);
            if (ch != null) return ch;
        }
        return null;
    }

    private static byte[] parsearPayload(String payload) {
        if (payload.startsWith("TXT:")) {
            return payload.substring(4).getBytes(Charset.forName("UTF-8"));
        }
        String hex = payload.startsWith("HEX:") ? payload.substring(4) : payload;
        hex = hex.replaceAll("\\s+", "");
        if (hex.length() == 0 || (hex.length() % 2) != 0) return null;

        byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < hex.length(); i += 2) {
            int hi = Character.digit(hex.charAt(i), 16);
            int lo = Character.digit(hex.charAt(i + 1), 16);
            if (hi == -1 || lo == -1) return null;
            out[i / 2] = (byte) ((hi << 4) + lo);
        }
        return out;
    }

    private static String describirPropiedades(int p) {
        StringBuilder sb = new StringBuilder();
        if ((p & BluetoothGattCharacteristic.PROPERTY_READ) != 0) sb.append("READ ");
        if ((p & BluetoothGattCharacteristic.PROPERTY_WRITE) != 0) sb.append("WRITE ");
        if ((p & BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0) sb.append("WRITE_NR ");
        if ((p & BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0) sb.append("NOTIFY ");
        if ((p & BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0) sb.append("INDICATE ");
        String res = sb.toString().trim();
        return res.isEmpty() ? "NONE" : res;
    }

    private static String bytesAHex(byte[] data) {
        if (data == null || data.length == 0) return "(vacio)";
        StringBuilder sb = new StringBuilder(data.length * 3);
        for (byte b : data) {
            sb.append(String.format(Locale.US, "%02X ", b));
        }
        return sb.toString().trim();
    }

    private static String bytesATextoSeguro(byte[] data) {
        if (data == null || data.length == 0) return "";
        StringBuilder sb = new StringBuilder(data.length);
        for (byte b : data) {
            char c = (char) (b & 0xFF);
            sb.append((c >= 32 && c <= 126) ? c : '.');
        }
        return sb.toString();
    }
}
