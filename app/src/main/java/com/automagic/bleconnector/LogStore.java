package com.automagic.bleconnector;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public final class LogStore {

    private static final int MAX_LEN = 50000;
    private static final StringBuilder LOG = new StringBuilder();
    private static String resultado = "";

    private LogStore() {}

    public static synchronized void anotar(String texto) {
        if (texto == null) return;
        String hora = new SimpleDateFormat("HH:mm:ss.SSS", Locale.getDefault())
                .format(new Date());
        LOG.append("[").append(hora).append("] ").append(texto).append('\n');
        if (LOG.length() > MAX_LEN) {
            LOG.delete(0, LOG.length() - (MAX_LEN * 4 / 5));
        }
    }

    public static synchronized String snapshot() {
        return LOG.toString();
    }

    public static synchronized void limpiar() {
        LOG.setLength(0);
    }

    public static synchronized void setResultado(String texto) {
        resultado = (texto == null) ? "" : texto;
    }

    public static synchronized String getResultado() {
        return resultado;
    }
}
