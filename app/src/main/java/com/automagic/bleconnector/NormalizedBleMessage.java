package com.automagic.bleconnector;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Modelo común normalizado para cualquier anuncio BLE recibido (Push v2, BTHome, estándar, genérico).
 * Separa identidad, sesión/secuencia, tiempos de origen vs recepción, estado y magnitudes.
 */
public final class NormalizedBleMessage {

    public enum MessageType {
        STARTUP,    // 0: Arranque del dispositivo
        EVENT,      // 1: Transición de estado o acontecimiento
        SAMPLE,     // 2: Muestra periódica de telemetría
        HEARTBEAT,  // 3: Latido de presencia sin cambios
        UNKNOWN
    }

    public final String deviceId;
    public final String mac;
    public final int protocolVersion;
    public final MessageType messageType;

    // Secuenciación y detección de reinicios
    public final int sessionId;         // -1 si el protocolo no lo soporta
    public final int sequence;          // -1 si el protocolo no lo soporta

    // Tiempos diferenciados
    public final long sourceTimestampSec; // Unix timestamp de origen en segundos (0 si no disponible)
    public final long receivedWallMs;     // Reloj de pared en Android (System.currentTimeMillis)
    public final long receivedMonoNanos;  // Reloj monotónico en Android (ScanResult.getTimestampNanos)

    // Estado del dispositivo / carga
    public final int stateCode;         // -1 si no aplica
    public final String stateKey;       // Firma única de estado para agrupar tramos (ej. "SHELLY_ST_5")
    public final String stateLabel;     // Texto legible para el usuario
    public final Boolean relayOn;       // null si no aplica

    // Calidad y magnitudes
    public final int flags;
    public final int rssi;
    public final Map<String, Double> measurements; // Claves: "power_w", "voltage_v", "current_a", "temp_c", "battery_pct"
    public final String rawDetail;      // Detalle técnico para LogStore

    private NormalizedBleMessage(Builder b) {
        this.deviceId = b.deviceId;
        this.mac = b.mac;
        this.protocolVersion = b.protocolVersion;
        this.messageType = b.messageType;
        this.sessionId = b.sessionId;
        this.sequence = b.sequence;
        this.sourceTimestampSec = b.sourceTimestampSec;
        this.receivedWallMs = b.receivedWallMs;
        this.receivedMonoNanos = b.receivedMonoNanos;
        this.stateCode = b.stateCode;
        this.stateKey = b.stateKey;
        this.stateLabel = b.stateLabel;
        this.relayOn = b.relayOn;
        this.flags = b.flags;
        this.rssi = b.rssi;
        this.measurements = Collections.unmodifiableMap(new LinkedHashMap<String, Double>(b.measurements));
        this.rawDetail = b.rawDetail;
    }

    public Double getMeasurement(String key) {
        return measurements.get(key);
    }

    public boolean hasSessionAndSequence() {
        return sessionId >= 0 && sequence >= 0;
    }

    public boolean isStateTransition() {
        return messageType == MessageType.STARTUP || messageType == MessageType.EVENT;
    }

    public static final class Builder {
        private String deviceId = "";
        private String mac = "";
        private int protocolVersion = 1;
        private MessageType messageType = MessageType.UNKNOWN;
        private int sessionId = -1;
        private int sequence = -1;
        private long sourceTimestampSec = 0L;
        private long receivedWallMs = System.currentTimeMillis();
        private long receivedMonoNanos = 0L;
        private int stateCode = -1;
        private String stateKey = "";
        private String stateLabel = "";
        private Boolean relayOn = null;
        private int flags = 0;
        private int rssi = 0;
        private final Map<String, Double> measurements = new LinkedHashMap<String, Double>();
        private String rawDetail = "";

        public Builder device(String deviceId, String mac) {
            this.deviceId = (deviceId != null && deviceId.length() > 0) ? deviceId : mac;
            this.mac = mac != null ? mac : "";
            return this;
        }

        public Builder protocol(int version, MessageType type) {
            this.protocolVersion = version;
            this.messageType = type;
            return this;
        }

        public Builder sequenceInfo(int sessionId, int sequence) {
            this.sessionId = sessionId;
            this.sequence = sequence;
            return this;
        }

        public Builder timestamps(long sourceUnixSec, long wallMs, long monoNanos) {
            this.sourceTimestampSec = sourceUnixSec;
            this.receivedWallMs = wallMs;
            this.receivedMonoNanos = monoNanos;
            return this;
        }

        public Builder state(int code, String key, String label, Boolean relayOn) {
            this.stateCode = code;
            this.stateKey = key != null ? key : "";
            this.stateLabel = label != null ? label : "";
            this.relayOn = relayOn;
            return this;
        }

        public Builder radio(int flags, int rssi) {
            this.flags = flags;
            this.rssi = rssi;
            return this;
        }

        public Builder addMeasurement(String key, double value) {
            this.measurements.put(key, value);
            return this;
        }

        public Builder rawDetail(String detail) {
            this.rawDetail = detail != null ? detail : "";
            return this;
        }

        public NormalizedBleMessage build() {
            return new NormalizedBleMessage(this);
        }
    }
}
