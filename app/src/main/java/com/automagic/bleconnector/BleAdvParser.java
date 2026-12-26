package com.automagic.bleconnector;

import android.bluetooth.le.ScanRecord;
import android.bluetooth.le.ScanResult;
import android.content.Context;
import android.os.Build;
import android.os.ParcelUuid;
import android.util.SparseArray;

import java.util.Locale;
import java.util.Map;

/**
 * Adaptador de anuncios BLE hacia NormalizedBleMessage.
 * - Push v2 Shelly ("XP", 21 bytes, big-endian).
 * - Soporte parcial BTHome v2 (básico, ampliable).
 * - Batería 0x180F, sensores ambientales 0x181A y Manufacturer Data genérico.
 */
public final class BleAdvParser {

    private static final int SHELLY_MFG_ID = 0x0BA9;

    private static final int FLAG_POWER     = 1;
    private static final int FLAG_VOLTAGE   = 2;
    private static final int FLAG_CURRENT   = 4;
    private static final int FLAG_TIMESTAMP = 8;

    private static final String UUID_BTHOME_V2   = "0000fcd2-0000-1000-8000-00805f9b34fb";
    private static final String UUID_BATTERY     = "0000180f-0000-1000-8000-00805f9b34fb";
    private static final String UUID_ENV_SENSING = "0000181a-0000-1000-8000-00805f9b34fb";

    private static final int[] RES_ESTADOS_BASE_SHELLY = {
            R.string.st_shelly_0,   // 0 INACTIVO
            R.string.st_shelly_1,   // 1 APAGADO
            R.string.st_shelly_2,   // 2 ESPERA_CORTE
            R.string.st_shelly_3,   // 3 CORTE_ACTIVO
            R.string.st_shelly_4    // 4 DESCONOCIDO
    };

    /** Resuelve nombres de códigos de estado >= 5 (perfiles aprendidos). */
    public interface StateResolver {
        String resolveStateName(String mac, int stateCode);
    }

    private BleAdvParser() {}

    public static NormalizedBleMessage parse(Context ctx, ScanResult result, BleDevice device, StateResolver resolver) {
        if (ctx == null || result == null || result.getScanRecord() == null || result.getDevice() == null) {
            return null;
        }

        ScanRecord rec = result.getScanRecord();
        String mac = result.getDevice().getAddress().toUpperCase(Locale.US);
        String devId = (device != null) ? device.getId() : mac;
        long wallMs = System.currentTimeMillis();
        long monoNanos = (Build.VERSION.SDK_INT >= 17) ? result.getTimestampNanos() : 0L;
        int rssi = result.getRssi();

        // 1. Shelly Push v2 ("XP")
        byte[] xp = extraerPayloadXp(rec);
        if (xp != null) {
            return parsearPushV2(ctx, xp, devId, mac, wallMs, monoNanos, rssi, resolver);
        }

        // 2. Servicios BLE estándar (Batería 0x180F, Sensores ambientales 0x181A) + BTHome
        Map<ParcelUuid, byte[]> serviceData = rec.getServiceData();
        if (serviceData != null) {
            for (Map.Entry<ParcelUuid, byte[]> entry : serviceData.entrySet()) {
                String uuid = entry.getKey().getUuid().toString().toLowerCase(Locale.US);
                byte[] data = entry.getValue();
                if (data == null || data.length == 0) continue;

                if (UUID_BATTERY.equals(uuid) && data.length >= 1) {
                    int bat = data[0] & 0xFF;
                    return new NormalizedBleMessage.Builder()
                            .device(devId, mac)
                            .protocol(1, NormalizedBleMessage.MessageType.SAMPLE)
                            .timestamps(0L, wallMs, monoNanos)
                            .state(-1, "BAT_" + bat, ctx.getString(R.string.st_ble_bateria, bat), null)
                            .radio(0, rssi)
                            .addMeasurement("battery_pct", bat)
                            .rawDetail("Service 0x180F=" + bat + "%")
                            .build();
                }

                if (UUID_ENV_SENSING.equals(uuid) && data.length >= 2) {
                    int rawTemp = ((data[1] & 0xFF) << 8) | (data[0] & 0xFF);
                    if ((rawTemp & 0x8000) != 0) rawTemp -= 0x10000;
                    double tempC = rawTemp / 100.0;
                    String label = ctx.getString(R.string.st_ble_temperatura, tempC);
                    return new NormalizedBleMessage.Builder()
                            .device(devId, mac)
                            .protocol(1, NormalizedBleMessage.MessageType.SAMPLE)
                            .timestamps(0L, wallMs, monoNanos)
                            .state(-1, "TEMP_" + Math.round(tempC * 10), label, null)
                            .radio(0, rssi)
                            .addMeasurement("temp_c", tempC)
                            .rawDetail("Service 0x181A raw=" + rawTemp)
                            .build();
                }

                if (UUID_BTHOME_V2.equals(uuid) && data.length >= 2) {
                    NormalizedBleMessage bth = parsearBTHome(ctx, data, devId, mac, wallMs, monoNanos, rssi);
                    if (bth != null) return bth;
                }
            }
        }

        // 3. Manufacturer Data genérico (solo si el dispositivo no es Shelly RPC)
        if (device != null && !device.hasCapability(BleDevice.Capability.SHELLY_RPC)) {
            SparseArray<byte[]> mfg = rec.getManufacturerSpecificData();
            if (mfg != null && mfg.size() > 0) {
                int companyId = mfg.keyAt(0);
                byte[] payload = mfg.valueAt(0);
                String hex = bytesAHexCompacto(payload);
                String key = String.format(Locale.US, "MFG_%04X_%s", companyId, hex);
                return new NormalizedBleMessage.Builder()
                        .device(devId, mac)
                        .protocol(1, NormalizedBleMessage.MessageType.EVENT)
                        .timestamps(0L, wallMs, monoNanos)
                        .state(-1, key, ctx.getString(R.string.st_ble_senal_activa, hex), null)
                        .radio(0, rssi)
                        .rawDetail(String.format(Locale.US, "MfgID=0x%04X data=%s rssi=%d", companyId, hex, rssi))
                        .build();
            }
        }

        return null;
    }

    private static byte[] extraerPayloadXp(ScanRecord rec) {
        byte[] data = rec.getManufacturerSpecificData(SHELLY_MFG_ID);
        if (data != null && data.length >= 21) {
            for (int i = 0; i <= data.length - 21; i++) {
                if (data[i] == 0x58 && data[i + 1] == 0x50 && (data[i + 2] & 0xFF) == 2) {
                    byte[] slice = new byte[21];
                    System.arraycopy(data, i, slice, 0, 21);
                    return slice;
                }
            }
        }
        // Respaldo sobre bytes crudos del advertising
        byte[] raw = rec.getBytes();
        if (raw != null && raw.length >= 23) {
            for (int i = 0; i <= raw.length - 23; i++) {
                if ((raw[i] & 0xFF) == 0xA9 && (raw[i + 1] & 0xFF) == 0x0B
                        && raw[i + 2] == 0x58 && raw[i + 3] == 0x50
                        && (raw[i + 4] & 0xFF) == 2) {
                    byte[] slice = new byte[21];
                    System.arraycopy(raw, i + 2, slice, 0, 21);
                    return slice;
                }
            }
        }
        return null;
    }

    private static NormalizedBleMessage parsearPushV2(Context ctx, byte[] d, String devId, String mac,
                                                      long wallMs, long monoNanos, int rssi,
                                                      StateResolver resolver) {
        int version = d[2] & 0xFF;
        int tipoRaw = d[3] & 0xFF;
        NormalizedBleMessage.MessageType msgType = mapearTipoMensaje(tipoRaw);

        int sesion = readUint16BE(d, 4);
        int secuencia = readUint16BE(d, 6);
        long unixSrc = readUint32BE(d, 8);
        int estadoCod = d[12] & 0xFF;
        boolean releOn = (d[13] & 0xFF) == 1;
        int flags = d[14] & 0xFF;

        int rawW = readUint16BE(d, 15);
        int rawV = readUint16BE(d, 17);
        int rawA = readUint16BE(d, 19);

        if ((flags & FLAG_TIMESTAMP) == 0) {
            unixSrc = 0L;
        }

        String nombreEstado = resolverNombreEstado(ctx, mac, estadoCod, resolver);
        NormalizedBleMessage.Builder b = new NormalizedBleMessage.Builder()
                .device(devId, mac)
                .protocol(version, msgType)
                .sequenceInfo(sesion, secuencia)
                .timestamps(unixSrc, wallMs, monoNanos)
                .state(estadoCod, "SHELLY_ST_" + estadoCod, nombreEstado, releOn)
                .radio(flags, rssi);

        StringBuilder detalle = new StringBuilder();
        detalle.append("XP v").append(version)
                .append(" ").append(msgType.name())
                .append(" ses=").append(sesion)
                .append(" seq=").append(secuencia)
                .append(" st=").append(estadoCod).append(" (").append(nombreEstado).append(")")
                .append(" rele=").append(releOn ? "ON" : "OFF");

        if ((flags & FLAG_POWER) != 0 && rawW != 0xFFFF) {
            double w = rawW / 10.0;
            b.addMeasurement("power_w", w);
            detalle.append(String.format(Locale.US, " %.1fW", w));
        }
        if ((flags & FLAG_VOLTAGE) != 0 && rawV != 0xFFFF) {
            double v = rawV / 10.0;
            b.addMeasurement("voltage_v", v);
            detalle.append(String.format(Locale.US, " %.1fV", v));
        }
        if ((flags & FLAG_CURRENT) != 0 && rawA != 0xFFFF) {
            double a = rawA / 1000.0;
            b.addMeasurement("current_a", a);
            detalle.append(String.format(Locale.US, " %.3fA", a));
        }

        b.rawDetail(detalle.toString());
        return b.build();
    }

    /**
     * Soporte parcial BTHome v2.
     * Extrae packet-id, estado binario/evento y potencia si están presentes.
     * Puede ampliarse en el futuro con más object IDs.
     */
    private static NormalizedBleMessage parsearBTHome(Context ctx, byte[] data, String devId, String mac,
                                                      long wallMs, long monoNanos, int rssi) {
        int idPaquete = -1;
        int codigoEstado = -1;
        Double potenciaW = null;
        int idx = 1; // byte 0 = info BTHome
        while (idx < data.length) {
            int objId = data[idx++] & 0xFF;
            if (objId == 0x00 && idx < data.length) {
                idPaquete = data[idx++] & 0xFF;
            } else if ((objId == 0x01 || objId == 0x2D || objId == 0x3A) && idx < data.length) {
                codigoEstado = data[idx++] & 0xFF;
            } else if (objId == 0x0B && idx + 2 < data.length) {
                int rawP = (data[idx] & 0xFF)
                        | ((data[idx + 1] & 0xFF) << 8)
                        | ((data[idx + 2] & 0xFF) << 16);
                idx += 3;
                potenciaW = rawP * 0.01;
            } else if (objId == 0x0C && idx + 1 < data.length) {
                idx += 2; // tensión, se salta
            } else {
                break;
            }
        }
        if (codigoEstado == -1 && potenciaW == null) return null;

        String desc = ctx.getString(codigoEstado == 0 ? R.string.st_ble_apagado : R.string.st_ble_encendido);
        if (potenciaW != null && potenciaW > 0.5) {
            desc += String.format(Locale.getDefault(), " (%.1f W)", potenciaW);
        }

        NormalizedBleMessage.Builder b = new NormalizedBleMessage.Builder()
                .device(devId, mac)
                .protocol(1, NormalizedBleMessage.MessageType.SAMPLE)
                .timestamps(0L, wallMs, monoNanos)
                .state(codigoEstado, "BTHOME_" + codigoEstado, desc, codigoEstado != 0)
                .radio(0, rssi)
                .rawDetail("BTHome pkt=#" + idPaquete);

        if (potenciaW != null) b.addMeasurement("power_w", potenciaW);
        return b.build();
    }

    private static String resolverNombreEstado(Context ctx, String mac, int codigo, StateResolver resolver) {
        if (codigo >= 0 && codigo < RES_ESTADOS_BASE_SHELLY.length) {
            return ctx.getString(RES_ESTADOS_BASE_SHELLY[codigo]);
        }
        if (resolver != null) {
            String resuelto = resolver.resolveStateName(mac, codigo);
            if (resuelto != null && resuelto.length() > 0) return resuelto;
        }
        return ctx.getString(R.string.st_shelly_perfil, codigo);
    }

    private static NormalizedBleMessage.MessageType mapearTipoMensaje(int t) {
        switch (t) {
            case 0: return NormalizedBleMessage.MessageType.STARTUP;
            case 1: return NormalizedBleMessage.MessageType.EVENT;
            case 2: return NormalizedBleMessage.MessageType.SAMPLE;
            case 3: return NormalizedBleMessage.MessageType.HEARTBEAT;
            default: return NormalizedBleMessage.MessageType.UNKNOWN;
        }
    }

    private static int readUint16BE(byte[] b, int offset) {
        return ((b[offset] & 0xFF) << 8) | (b[offset + 1] & 0xFF);
    }

    private static long readUint32BE(byte[] b, int offset) {
        return ((long) (b[offset] & 0xFF) << 24)
                | ((long) (b[offset + 1] & 0xFF) << 16)
                | ((long) (b[offset + 2] & 0xFF) << 8)
                | ((long) (b[offset + 3] & 0xFF));
    }

    private static String bytesAHexCompacto(byte[] bytes) {
        if (bytes == null || bytes.length == 0) return "";
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) sb.append(String.format(Locale.US, "%02X", b));
        return sb.toString();
    }
}
