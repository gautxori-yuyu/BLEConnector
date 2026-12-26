package com.automagic.bleconnector;

import android.app.Application;
import android.content.Context;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileWriter;
import java.io.PrintWriter;

public class BleApp extends Application {

    private static final String CRASH_FILE = "crash.txt";

    @Override
    public void onCreate() {
        super.onCreate();
        final Thread.UncaughtExceptionHandler previo = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override
            public void uncaughtException(Thread t, Throwable e) {
                guardar(BleApp.this, e);
                if (previo != null) {
                    previo.uncaughtException(t, e);
                }
            }
        });
    }

    public static void guardar(Context c, Throwable e) {
        if (c == null || e == null) return;
        escribirEnArchivo(new File(c.getFilesDir(), CRASH_FILE), e);
        File extDir = c.getExternalFilesDir(null);
        if (extDir != null) {
            escribirEnArchivo(new File(extDir, CRASH_FILE), e);
        }
    }

    private static void escribirEnArchivo(File f, Throwable e) {
        try {
            FileWriter w = new FileWriter(f, false);
            e.printStackTrace(new PrintWriter(w));
            w.flush();
            w.close();
        } catch (Throwable ignored) {}
    }

    public static String leer(Context c) {
        if (c == null) return null;
        String contenido = leerDeArchivo(new File(c.getFilesDir(), CRASH_FILE));
        if (contenido != null) return contenido;

        File extDir = c.getExternalFilesDir(null);
        if (extDir != null) {
            return leerDeArchivo(new File(extDir, CRASH_FILE));
        }
        return null;
    }

    private static String leerDeArchivo(File f) {
        try {
            if (!f.exists() || f.length() == 0) return null;
            FileInputStream in = new FileInputStream(f);
            byte[] buf = new byte[(int) f.length()];
            int n = in.read(buf);
            in.close();
            if (n <= 0) return null;
            return new String(buf, 0, n);
        } catch (Throwable t) {
            return null;
        }
    }

    public static void borrar(Context c) {
        if (c == null) return;
        try { new File(c.getFilesDir(), CRASH_FILE).delete(); } catch (Throwable ignored) {}
        try {
            File extDir = c.getExternalFilesDir(null);
            if (extDir != null) new File(extDir, CRASH_FILE).delete();
        } catch (Throwable ignored) {}
    }
}
