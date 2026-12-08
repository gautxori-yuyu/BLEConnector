package com.automagic.bleconnector;

import android.app.Application;

import java.io.File;
import java.io.FileWriter;
import java.io.PrintWriter;

public class BleApp extends Application {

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

    public static void guardar(android.content.Context c, Throwable e) {
        try {
            FileWriter w = new FileWriter(new File(c.getFilesDir(), "crash.txt"), false);
            e.printStackTrace(new PrintWriter(w));
            w.close();
        } catch (Throwable ignored) {
        }
    }

    public static String leer(android.content.Context c) {
        try {
            File f = new File(c.getFilesDir(), "crash.txt");
            if (!f.exists()) return null;
            java.io.FileInputStream in = new java.io.FileInputStream(f);
            byte[] buf = new byte[(int) f.length()];
            int n = in.read(buf);
            in.close();
            if (n <= 0) return null;
            return new String(buf, 0, n);
        } catch (Throwable t) {
            return null;
        }
    }

    public static void borrar(android.content.Context c) {
        try {
            new File(c.getFilesDir(), "crash.txt").delete();
        } catch (Throwable ignored) {
        }
    }
}
