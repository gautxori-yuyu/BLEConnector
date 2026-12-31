package com.automagic.bleconnector;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Modelo de dominio de una carga eléctrica gestionada por un dispositivo Shelly (claves KVS `dev_<ID>`).
 * Formato compacto legible: nombre|tipo|minW|maxW|picoMinW|ciclo(0/1)|n1,n2,n3...
 */
public final class ShellyLoadProfile {

    public static final int ESTADO_BASE_PERFILES = 5;

    public String id;
    public String nombre;
    public String tipo; // "PULSANTE", "VARIABLE", "CONTINUO"
    public double minW;
    public double maxW;
    public double picoMinW;
    public boolean cicloNocturno;
    public final List<Double> niveles = new ArrayList<Double>();

    public ShellyLoadProfile(String id, String nombre, String tipo,
                             double minW, double maxW, double picoMinW,
                             boolean cicloNocturno, List<Double> niveles) {
        this.id = id;
        this.nombre = (nombre != null && nombre.trim().length() > 0) ? nombre.trim() : id;
        this.tipo = (tipo != null && tipo.trim().length() > 0) ? tipo.trim().toUpperCase(Locale.US) : "CONTINUO";
        this.minW = minW;
        this.maxW = maxW;
        this.picoMinW = picoMinW;
        this.cicloNocturno = cicloNocturno;
        if (niveles != null) {
            this.niveles.addAll(niveles);
        }
    }

    public boolean esAutoAprendida() {
        return id != null && id.toUpperCase(Locale.US).matches("^DEV_\\d+$");
    }

    public String getNivelesTexto() {
        if (niveles.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < niveles.size(); i++) {
            if (i > 0) sb.append(",");
            double v = niveles.get(i);
            if (v == Math.floor(v)) sb.append((long) v);
            else sb.append(v);
        }
        return sb.toString();
    }

    /** Serializa al formato compacto de KVS del Shelly. */
    public String toKvsValue() {
        return nombre.replace("|", "/") + "|" + tipo + "|" + formatNum(minW) + "|"
                + formatNum(maxW) + "|" + formatNum(picoMinW) + "|"
                + (cicloNocturno ? "1" : "0") + "|" + getNivelesTexto();
    }

    private static String formatNum(double v) {
        if (v == Math.floor(v)) return String.valueOf((long) v);
        return String.format(Locale.US, "%.1f", v);
    }

    /** Réplica exacta de `calcularCodigoId` del script mJS del Shelly. */
    public static int calcularCodigoId(String id, Set<Integer> usados) {
        int h = 0x5A;
        for (int i = 0; i < id.length(); i++) {
            h = ((h << 5) - h + id.charAt(i)) & 0xFF;
        }
        if (h < ESTADO_BASE_PERFILES) h += ESTADO_BASE_PERFILES;
        if (usados != null) {
            while (usados.contains(h)) {
                h = (h + 1) & 0xFF;
                if (h < ESTADO_BASE_PERFILES) h = ESTADO_BASE_PERFILES;
            }
            usados.add(h);
        }
        return h;
    }

    public static ShellyLoadProfile fromKvsEntry(String kvsKey, String rawVal) {
        if (kvsKey == null || !kvsKey.startsWith("dev_") || rawVal == null) return null;
        String id = kvsKey.substring(4).trim();
        String s = rawVal.trim();
        if (id.length() == 0 || s.length() == 0) return null;

        // Formato compacto: nombre|tipo|minW|maxW|picoMinW|ciclo|niveles
        if (s.indexOf('|') != -1) {
            String[] c = s.split("\\|", -1);
            if (c.length < 6) return null;
            try {
                String nombre = c[0].trim();
                String tipo = c[1].trim();
                double minW = Double.parseDouble(c[2].trim().replace(',', '.'));
                double maxW = Double.parseDouble(c[3].trim().replace(',', '.'));
                double picoMinW = Double.parseDouble(c[4].trim().replace(',', '.'));
                boolean ciclo = "1".equals(c[5].trim());
                List<Double> nivs = new ArrayList<Double>();
                if (c.length >= 7 && c[6].trim().length() > 0) {
                    for (String p : c[6].split(",")) {
                        String pt = p.trim();
                        if (pt.length() > 0) nivs.add(Double.parseDouble(pt.replace(',', '.')));
                    }
                }
                return new ShellyLoadProfile(id, nombre, tipo, minW, maxW, picoMinW, ciclo, nivs);
            } catch (Exception ignored) {
                return null;
            }
        }

        // Respaldo JSON antiguo
        if (s.startsWith("{")) {
            try {
                JSONObject j = new JSONObject(s);
                String nombre = j.optString("nombre", j.optString("name", id));
                String tipo = j.optString("tipo", "CONTINUO");
                double minW = j.optDouble("minW", 3.0);
                double maxW = j.optDouble("maxW", 100.0);
                double picoMinW = j.optDouble("picoMinW", minW);
                boolean ciclo = j.optInt("ciclo", 0) == 1;
                List<Double> nivs = new ArrayList<Double>();
                JSONArray arr = j.optJSONArray("niveles");
                if (arr != null) {
                    for (int i = 0; i < arr.length(); i++) nivs.add(arr.optDouble(i));
                }
                return new ShellyLoadProfile(id, nombre, tipo, minW, maxW, picoMinW, ciclo, nivs);
            } catch (Exception ignored) {}
        }
        return null;
    }
}
