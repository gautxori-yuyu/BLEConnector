package com.automagic.bleconnector;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.Color;
import android.graphics.Typeface;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.PrintWriter;
import java.io.StringWriter;

/**
 * Controlador de vistas y paneles de salida de MainActivity (SRP).
 * Gestiona la conmutación entre vista principal, consola de log, historial push,
 * panel desplegable de resultados y tarjetas de ayuda.
 */
public final class MainUiController {

    private final Activity activity;
    private final View vistaPrincipal;
    private final View vistaLog;
    private final View vistaPush;
    private final ScrollView scrollLog;
    private final ScrollView scrollPush;
    private final ScrollView scrollResultado;
    private final TextView lblResultado;
    private final TextView txtResultado;
    private final TextView txtLog;
    private final TextView txtPush;

    private boolean modoLogActivo = false;
    private boolean modoPushActivo = false;
    private boolean resultadoVisible = true;

    public MainUiController(Activity activity) {
        this.activity = activity;
        this.vistaPrincipal = activity.findViewById(R.id.vistaPrincipal);
        this.vistaLog = activity.findViewById(R.id.vistaLog);
        this.vistaPush = activity.findViewById(R.id.vistaPush);
        this.scrollLog = (ScrollView) vistaLog;
        this.scrollPush = (ScrollView) vistaPush;
        this.scrollResultado = activity.findViewById(R.id.scrollResultado);
        this.lblResultado = activity.findViewById(R.id.lblResultado);
        this.txtResultado = activity.findViewById(R.id.txtResultado);
        this.txtLog = activity.findViewById(R.id.txtLog);
        this.txtPush = activity.findViewById(R.id.txtPush);

        if (this.lblResultado != null) {
            this.lblResultado.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    alternarVisibilidadResultado(!resultadoVisible);
                }
            });
        }
    }

    public boolean isModoLogActivo() { return modoLogActivo; }
    public boolean isModoPushActivo() { return modoPushActivo; }
    public String getTextoResultado() { return txtResultado != null ? txtResultado.getText().toString() : ""; }
    public String getTextoLog() { return txtLog != null ? txtLog.getText().toString() : ""; }
    public String getTextoPush() { return txtPush != null ? txtPush.getText().toString() : ""; }

    public void postDelayedEnResultado(Runnable r, long delayMs) {
        if (txtResultado != null) txtResultado.postDelayed(r, delayMs);
    }

    public void mostrarLog(boolean activar, Runnable alVolverPrincipal) {
        modoLogActivo = activar;
        if (activar) modoPushActivo = false;
        aplicarVisibilidadVistas();
        if (activar) refrescarLog(true);
        else if (!modoPushActivo && alVolverPrincipal != null) alVolverPrincipal.run();
    }

    public void mostrarPush(boolean activar, Runnable alVolverPrincipal) {
        modoPushActivo = activar;
        if (activar) modoLogActivo = false;
        aplicarVisibilidadVistas();
        if (activar) refrescarPush(true);
        else if (!modoLogActivo && alVolverPrincipal != null) alVolverPrincipal.run();
    }

    private void aplicarVisibilidadVistas() {
        if (vistaLog != null) vistaLog.setVisibility(modoLogActivo ? View.VISIBLE : View.GONE);
        if (vistaPush != null) vistaPush.setVisibility(modoPushActivo ? View.VISIBLE : View.GONE);
        if (vistaPrincipal != null) vistaPrincipal.setVisibility((modoLogActivo || modoPushActivo) ? View.GONE : View.VISIBLE);
    }

    public void alternarVisibilidadResultado(boolean visible) {
        resultadoVisible = visible;
        if (scrollResultado != null) {
            scrollResultado.setVisibility(visible ? View.VISIBLE : View.GONE);
        }
        if (lblResultado != null) {
            lblResultado.setText(visible ? R.string.sec_resultado_abierto : R.string.sec_resultado_cerrado);
        }
    }

    public void refrescarLog(boolean alFinal) {
        if (txtLog == null) return;
        txtLog.setText(LogStore.snapshot());
        if (alFinal && scrollLog != null) {
            scrollLog.post(new Runnable() {
                @Override public void run() { scrollLog.fullScroll(View.FOCUS_DOWN); }
            });
        }
    }

    public void refrescarPush(boolean alFinal) {
        if (txtPush == null) return;
        txtPush.setText(PushStore.obtenerTextoCompleto(activity));
        if (alFinal && scrollPush != null) {
            scrollPush.post(new Runnable() {
                @Override public void run() { scrollPush.fullScroll(View.FOCUS_DOWN); }
            });
        }
    }

    public void refrescarResultado() {
        if (txtResultado == null) return;
        String r = LogStore.getResultado();
        txtResultado.setText(r.length() == 0 ? activity.getString(R.string.txt_sin_resultados) : r);
        if (r.length() > 0 && !resultadoVisible) {
            alternarVisibilidadResultado(true);
        }
    }

    public void copiarAlPortapapeles(String etiqueta, String texto, String aviso) {
        try {
            ClipboardManager cm = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText(etiqueta, texto));
            Toast.makeText(activity, aviso, Toast.LENGTH_SHORT).show();
        } catch (Throwable e) {
            mostrarError(e);
        }
    }

	// ------------------------------------------------------------------
	// Ventana de Ayuda estructurada por tarjetas visuales
	// ------------------------------------------------------------------
    public void mostrarAyudaEstructurada() {
        ScrollView sv = new ScrollView(activity);
        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(24, 16, 24, 16);

        agregarTarjetaAyuda(root, activity.getString(R.string.ayuda_card1_tit),
                activity.getString(R.string.ayuda_card1_txt, activity.getPackageName()));
        agregarTarjetaAyuda(root, activity.getString(R.string.ayuda_card2_tit),
                activity.getString(R.string.ayuda_card2_txt));
        agregarTarjetaAyuda(root, activity.getString(R.string.ayuda_card3_tit),
                activity.getString(R.string.ayuda_card3_txt));
        agregarTarjetaAyuda(root, activity.getString(R.string.ayuda_card4_tit),
                activity.getString(R.string.ayuda_card4_txt));
        agregarTarjetaAyuda(root, activity.getString(R.string.ayuda_card5_tit),
                activity.getString(R.string.ayuda_card5_txt));

        sv.addView(root);
        new AlertDialog.Builder(activity)
                .setTitle(R.string.titulo_guia_integracion)
                .setView(sv)
                .setPositiveButton(R.string.btn_cerrar, null)
                .setNeutralButton(R.string.btn_copiar_guia, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        copiarAlPortapapeles("ayuda", ShellyCommands.AYUDA, activity.getString(R.string.msg_guia_copiada));
                    }
                })
                .show();
    }

    private void agregarTarjetaAyuda(LinearLayout parent, String titulo, String cuerpo) {
        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundColor(activity.getResources().getColor(R.color.fondo_tarjeta));
        card.setPadding(20, 14, 20, 14);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = 14;
        card.setLayoutParams(lp);

        TextView tvTit = new TextView(activity);
        tvTit.setText(titulo);
        tvTit.setTextSize(14f);
        tvTit.setTypeface(null, Typeface.BOLD);
        tvTit.setTextColor(activity.getResources().getColor(R.color.color_primario));
        card.addView(tvTit);

        TextView tvCuerpo = new TextView(activity);
        tvCuerpo.setText(cuerpo);
        tvCuerpo.setTextSize(12.5f);
        tvCuerpo.setTextColor(activity.getResources().getColor(R.color.texto_tarjeta));
        tvCuerpo.setPadding(0, 6, 0, 0);
        tvCuerpo.setTextIsSelectable(true);
        card.addView(tvCuerpo);

        parent.addView(card);
    }

    public void mostrarError(Throwable e) {
        try {
            StringWriter sw = new StringWriter();
            e.printStackTrace(new PrintWriter(sw));
            ScrollView scroll = new ScrollView(activity);
            TextView tv = new TextView(activity);
            tv.setText("La app ha fallado:\n\n" + sw.toString());
            tv.setTextColor(Color.RED);
            tv.setPadding(24, 24, 24, 24);
            scroll.addView(tv);
            activity.setContentView(scroll);
        } catch (Throwable ignored) {}
    }
}