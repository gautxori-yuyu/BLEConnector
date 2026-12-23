package com.automagic.bleconnector;

import android.bluetooth.le.ScanRecord;
import android.bluetooth.le.ScanResult;
import android.os.ParcelUuid;
import android.util.SparseArray;

import java.util.Locale;
import java.util.Map;

/**
 * Decodificador unificado de anuncios BLE (Push / Baliza):
 * 1. Protocolo propio Shelly con firma 'XM' (0x0BA9 + 'XM' + idEvento + estado).
 * 2. Perfiles estandar BLE (Bateria 0x180F, Sensores 0x181A, BTHome 0xFCD2)
 *    y cambios en Manufacturer Data para dispositivos genericos.
 */
public final class BleAdvParser {

    private static final int SHELLY_MFG_ID = 0x0BA9;
    private static final String UUID_BTHOME_V2   = "0000fcd2-0000-1000-8000-00805f9b34fb";
    private static final String UUID_BATTERY     = "0000180f-0000-1000-8000-00805f9b34fb";
    private static final String UUID_ENV_SENSING = "0000181a-0000-1000-8000-00805f9b34fb";

    private static final String[] TEXTOS_ESTADO_XM = {
            "Enchufe encendido, sin carga detectada",
            "Cargando Xiaomi",
            "Carga finalizada (corte programado)",
            "Ejecutando corte de 15s",
            "Manta / dispositivo de pulsos activo",
            "Enchufe APAGADO"
    };

    private BleAdvParser() {}

    public static final class EventoPush {
        public final int idEvento;           // ID secuencial para deduplicar repeticiones (0 si no aplica)
        public final String firmaEstado;     // Clave unica de estado para agrupar tramos
        public final String estadoLegible;   // Texto limpio y comprensible para el usuario
        public final Double valorNumerico;   // Metrica opcional para graficas futuras (W, %, C)
        public final String unidad;          // "W", "%", "C", ""
        public final String detalleTecnico;  // Linea tecnica exclusiva para el Log

        public EventoPush(int idEvento, String firmaEstado, String estadoLegible,
                          Double valorNumerico, String unidad, String detalleTecnico) {
            this.idEvento = idEvento;
            this.firmaEstado = firmaEstado;
            this.estadoLegible = estadoLegible;
            this.valorNumerico = valorNumerico;
            this.unidad = (unidad != null) ? unidad : "";
            this.detalleTecnico = (detalleTecnico != null) ? detalleTecnico : "";
        }
    }

    /**
     * Analiza un ScanResult BLE y devuelve un EventoPush estructurado,
     * o null si el paquete no contiene datos de estado relevantes.
     */
    public static EventoPush parsear(ScanResult result, DeviceStore.BleDeviceConfig dev) {
        if (result == null || result.getScanRecord() == null) return null;
        ScanRecord rec = result.getScanRecord();

        // 1. Prioridad: Firma 'XM' del script Shelly (Manufacturer Data 0x0BA9 o anuncio crudo)
        int[] xm = leerEventoShellyXm(rec);
        if (xm != null) {
            int idEvento = xm[0];
            int estado = xm[1];
            if (idEvento == 0) return null;

            String texto = (estado >= 0 && estado < TEXTOS_ESTADO_XM.length)
                    ? TEXTOS_ESTADO_XM[estado]
                    : ("Estado activo (cod. " + estado + ")");
            return new EventoPush(idEvento, "XM_" + estado, texto, null, "",
                    "XM #" + idEvento + " estado=" + estado);
        }

        // 2. Servicios BLE estandar (Bateria, Sensores ambientales, BTHome)
        Map<ParcelUuid, byte[]> serviceData = rec.getServiceData();
        if (serviceData != null) {
            for (Map.Entry<ParcelUuid, byte[]> entry : serviceData.entrySet()) {
                String uuid = entry.getKey().getUuid().toString().toLowerCase(Locale.US);
                byte[] data = entry.getValue();
                if (data == null || data.length == 0) continue;

                if (UUID_BATTERY.equals(uuid) && data.length >= 1) {
                    int bat = data[0] & 0xFF;
                    return new EventoPush(-1, "BAT_" + bat, "Bateria al " + bat + "%",
                            Double.valueOf(bat), "%", "Service 0x180F=" + bat + "%");
                }
                if (UUID_ENV_SENSING.equals(uuid) && data.length >= 2) {
                    int rawTemp = ((data[1] & 0xFF) << 8) | (data[0] & 0xFF);
                    if ((rawTemp & 0x8000) != 0) rawTemp -= 0x10000;
                    double tempC = rawTemp / 100.0;
                    return new EventoPush(-1, "TEMP_" + Math.round(tempC * 10),
                            String.format(Locale.getDefault(), "Temperatura: %.1f °C", tempC),
                            Double.valueOf(tempC), "°C", "Service 0x181A raw=" + rawTemp);
                }
                if (UUID_BTHOME_V2.equals(uuid) && data.length >= 2) {
                    return parsearBTHome(data);
                }
            }
        }

        // 3. Dispositivo Generico BLE: cambios en Manufacturer Data (solo si no es Shelly)
        if (dev != null && !dev.isShelly()) {
            SparseArray<byte[]> mfg = rec.getManufacturerSpecificData();
            if (mfg != null && mfg.size() > 0) {
                int companyId = mfg.keyAt(0);
                byte[] payload = mfg.valueAt(0);
                String hex = bytesAHexCompacto(payload);
                String firma = String.format(Locale.US, "MFG_%04X_%s", companyId, hex);
                return new EventoPush(-1, firma, "Senal activa (trama " + hex + ")", null, "",
                        String.format(Locale.US, "MfgID=0x%04X data=%s rssi=%d", companyId, hex, result.getRssi()));
            }
        }

        return null;
    }

    private static int[] leerEventoShellyXm(ScanRecord rec) {
        byte[] data = rec.getManufacturerSpecificData(SHELLY_MFG_ID);
        if (data != null && data.length >= 5) {
            for (int i = 0; i <= data.length - 5; i++) {
                if (data[i] == 0x58 && data[i + 1] == 0x4D) {
                    int idEvento = ((data[i + 2] & 0xFF) << 8) | (data[i + 3] & 0xFF);
                    int estado = data[i + 4] & 0xFF;
                    return new int[]{idEvento, estado};
                }
            }
        }
        byte[] raw = rec.getBytes();
        if (raw != null && raw.length >= 7) {
            for (int i = 0; i <= raw.length - 7; i++) {
                if ((raw[i] & 0xFF) == 0xA9 && (raw[i + 1] & 0xFF) == 0x0B
                        && raw[i + 2] == 0x58 && raw[i + 3] == 0x4D) {
                    int idEvento = ((raw[i + 4] & 0xFF) << 8) | (raw[i + 5] & 0xFF);
                    int estado = raw[i + 6] & 0xFF;
                    return new int[]{idEvento, estado};
                }
            }
        }
        return null;
    }

    /**
     * Decodifica el formato BTHome v2 emitido por el script/baliza del Shelly.
     * Extrae el codigo de estado (objetos 0x00 / 0x01 / 0x3A / 0x2D) y potencia si viene incluida (0x0B).
     */
    private static EventoPush parsearBTHome(byte[] data) {
        int idPaquete = -1;
        int codigoEstado = -1;
        Double potenciaW = null;
        int idx = 1; // byte 0 es info BTHome (0x40 / 0x44)
        while (idx < data.length) {
            int objId = data[idx++] & 0xFF;
            if (objId == 0x00 && idx < data.length) {
                // Packet ID (1 byte)
                idPaquete = data[idx++] & 0xFF;
            } else if ((objId == 0x01 || objId == 0x2D || objId == 0x3A) && idx < data.length) {
                // Estado binario / evento / estado codificado (1 byte)
                codigoEstado = data[idx++] & 0xFF;
            } else if (objId == 0x0B && idx + 2 < data.length) {
                // Potencia en BTHome v2 (uint24, factor 0.01 W)
                int rawP = (data[idx] & 0xFF)
                        | ((data[idx + 1] & 0xFF) << 8)
                        | ((data[idx + 2] & 0xFF) << 16);
                idx += 3;
                potenciaW = rawP * 0.01;
            } else if (objId == 0x0C && idx + 1 < data.length) {
                // Tension (uint16, factor 0.001 V) -> saltar 2 bytes
                idx += 2;
            } else {
                // Objeto desconocido: salimos para evitar desalineacion
                break;
            }
        }
        if (codigoEstado == -1 && potenciaW == null) return null;
        String desc = (codigoEstado == 0) ? "Apagado" : "Encendido";
        if (potenciaW != null && potenciaW > 0.5) {
            desc += String.format(Locale.getDefault(), " (%.1f W)", potenciaW);
        }
        return new EventoPush(idPaquete, "BTHOME_" + codigoEstado, desc,
                potenciaW, potenciaW != null ? "W" : "", "BTHome pkt=#" + idPaquete);
    }

    private static String bytesAHexCompacto(byte[] bytes) {
        if (bytes == null || bytes.length == 0) return "";
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) sb.append(String.format(Locale.US, "%02X", b));
        return sb.toString();
    }
}
