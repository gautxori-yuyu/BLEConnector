package com.automagic.bleconnector;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;

/**
 * Controlador de interfaz dedicado exclusivamente a la gestión de cargas del Shelly
 * (perfiles conocidos y dispositivos auto-aprendidos en KVS `dev_*`).
 */
public final class ShellyLoadsUi {

    private final Activity activity;
    private final BleDevice shellyDevice;
    private BroadcastReceiver activeReceiver;

    public ShellyLoadsUi(Activity activity, BleDevice shellyDevice) {
        this.activity = activity;
        this.shellyDevice = shellyDevice;
    }

    /** Inicia la sincronización con KVS (`kvs_get_many`) y abre el gestor de cargas al recibir respuesta. */
    public void abrirGestorCargas() {
        if (shellyDevice == null || !shellyDevice.hasCapability(BleDevice.Capability.SHELLY_RPC)) return;

        LogStore.setResultado(activity.getString(R.string.msg_leyendo_cargas, shellyDevice.getId()));
        notificarPantalla();

        registrarReceptorTemporal(new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                String cmd = intent.getStringExtra("cmd");
                if (!"kvs_get_many".equals(cmd)) return;
                desregistrarReceptor();

                boolean ok = intent.getBooleanExtra("ok", false);
                String resStr = intent.getStringExtra("result");
                if (!ok || resStr == null || resStr.length() == 0) {
                    Toast.makeText(activity, R.string.msg_error_leer_cargas, Toast.LENGTH_LONG).show();
                    return;
                }
                List<ShellyLoadProfile> cargas = parsearListaCargas(resStr);
                mostrarListaCargas(cargas);
            }
        });

        Bundle extras = new Bundle();
        extras.putString("match", "dev_*");
        extras.putBoolean("reply", true);
        extras.putString("reply_package", activity.getPackageName());
        shellyDevice.sendCommand(activity, "kvs_get_many", extras);
    }

    private List<ShellyLoadProfile> parsearListaCargas(String jsonResult) {
        List<ShellyLoadProfile> lista = new ArrayList<ShellyLoadProfile>();
        try {
            JSONObject root = new JSONObject(jsonResult);

            // Formato Shelly Gen3: "items" es un JSONArray [ {"key": "dev_...", "value": "..."}, ... ]
            org.json.JSONArray itemsArray = root.optJSONArray("items");
            if (itemsArray != null) {
                for (int i = 0; i < itemsArray.length(); i++) {
                    JSONObject entry = itemsArray.optJSONObject(i);
                    if (entry == null) continue;
                    String key = entry.optString("key", "");
                    if (!key.startsWith("dev_") || "dev_index".equalsIgnoreCase(key)) continue;
                    if (!entry.has("value")) continue;
                    ShellyLoadProfile p = ShellyLoadProfile.fromKvsEntry(key, entry.optString("value", ""));
                    if (p != null) lista.add(p);
                }
            } else {
                // Respaldo: "items" como JSONObject { "dev_...": {"value": "..."} }
                JSONObject itemsObj = root.optJSONObject("items");
                if (itemsObj != null) {
                    Iterator<String> it = itemsObj.keys();
                    while (it.hasNext()) {
                        String key = it.next();
                        if (!key.startsWith("dev_") || "dev_index".equalsIgnoreCase(key)) continue;
                        JSONObject entry = itemsObj.optJSONObject(key);
                        if (entry == null || !entry.has("value")) continue;
                        ShellyLoadProfile p = ShellyLoadProfile.fromKvsEntry(key, entry.optString("value", ""));
                        if (p != null) lista.add(p);
                    }
                }
            }

            // Primero los auto-aprendidos (DEV_*) para revisarlos rápido, luego orden alfabético
            Collections.sort(lista, new Comparator<ShellyLoadProfile>() {
                @Override
                public int compare(ShellyLoadProfile a, ShellyLoadProfile b) {
                    if (a.esAutoAprendida() != b.esAutoAprendida()) {
                        return a.esAutoAprendida() ? -1 : 1;
                    }
                    return a.nombre.compareToIgnoreCase(b.nombre);
                }
            });
        } catch (Exception ignored) {}
        return lista;
    }

    private void mostrarListaCargas(final List<ShellyLoadProfile> cargas) {
        AlertDialog.Builder builder = new AlertDialog.Builder(activity)
                .setTitle(activity.getString(R.string.titulo_gestion_cargas) + " (" + shellyDevice.getId() + ")")
                .setPositiveButton(R.string.btn_nueva_carga, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        mostrarDialogoEdicionCarga(null);
                    }
                })
                .setNeutralButton("Refrescar", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        Toast.makeText(activity, "Actualizando lista desde Shelly...", Toast.LENGTH_SHORT).show();
                        abrirGestorCargas();
                    }
                })
                .setNegativeButton(R.string.btn_cerrar, null);

        if (cargas.isEmpty()) {
            builder.setMessage(R.string.msg_sin_cargas_kvs);
        } else {
            String[] etiquetas = new String[cargas.size()];
            for (int i = 0; i < cargas.size(); i++) {
                ShellyLoadProfile p = cargas.get(i);
                String prefijo = p.esAutoAprendida() ? "[NUEVA] " : "";
                etiquetas[i] = String.format(Locale.getDefault(), "%s%s (%s · %.0f–%.0fW)",
                        prefijo, p.nombre, p.tipo, p.minW, p.maxW);
            }
            builder.setItems(etiquetas, new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    mostrarDialogoEdicionCarga(cargas.get(which));
                }
            });
        }

        builder.show();
    }

    private void mostrarDialogoEdicionCarga(final ShellyLoadProfile existente) {
        ScrollView sv = new ScrollView(activity);
        LinearLayout caja = new LinearLayout(activity);
        caja.setOrientation(LinearLayout.VERTICAL);
        caja.setPadding(40, 20, 40, 10);

        final EditText edtId = agregarCampo(caja, activity.getString(R.string.lbl_carga_id),
                existente != null ? existente.id : "CARGA_" + (System.currentTimeMillis() % 1000),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        if (existente != null && !existente.esAutoAprendida()) {
            edtId.setEnabled(false);
        }

        final EditText edtNombre = agregarCampo(caja, activity.getString(R.string.lbl_carga_nombre),
                existente != null ? existente.nombre : "", InputType.TYPE_CLASS_TEXT);

        TextView tvTipo = new TextView(activity);
        tvTipo.setText(R.string.lbl_carga_tipo);
        caja.addView(tvTipo);

        final Spinner spnTipo = new Spinner(activity);
        final String[] tipos = new String[]{"CONTINUO", "PULSANTE", "VARIABLE"};
        ArrayAdapter<String> ad = new ArrayAdapter<String>(activity, android.R.layout.simple_spinner_item, tipos);
        ad.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spnTipo.setAdapter(ad);
        if (existente != null) {
            for (int i = 0; i < tipos.length; i++) {
                if (tipos[i].equalsIgnoreCase(existente.tipo)) spnTipo.setSelection(i);
            }
        }
        caja.addView(spnTipo);

        final EditText edtMinW = agregarCampo(caja, activity.getString(R.string.lbl_carga_min_w),
                existente != null ? String.valueOf(existente.minW) : "3.0",
                InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);

        final EditText edtMaxW = agregarCampo(caja, activity.getString(R.string.lbl_carga_max_w),
                existente != null ? String.valueOf(existente.maxW) : "100.0",
                InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);

        final EditText edtPicoW = agregarCampo(caja, activity.getString(R.string.lbl_carga_pico_w),
                existente != null ? String.valueOf(existente.picoMinW) : "3.0",
                InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);

        final EditText edtNiveles = agregarCampo(caja, activity.getString(R.string.lbl_carga_niveles),
                existente != null ? existente.getNivelesTexto() : "",
                InputType.TYPE_CLASS_TEXT);

        final CheckBox chkNocturno = new CheckBox(activity);
        chkNocturno.setText(R.string.lbl_carga_ciclo_nocturno);
        chkNocturno.setChecked(existente != null && existente.cicloNocturno);
        caja.addView(chkNocturno);

        sv.addView(caja);

        AlertDialog.Builder b = new AlertDialog.Builder(activity)
                .setTitle(existente == null ? R.string.titulo_nueva_carga : R.string.titulo_editar_carga)
                .setView(sv)
                .setPositiveButton(R.string.btn_guardar, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        guardarCargaEnShelly(existente, edtId, edtNombre, spnTipo,
                                edtMinW, edtMaxW, edtPicoW, edtNiveles, chkNocturno);
                    }
                })
                .setNegativeButton(R.string.btn_cancelar, null);

        if (existente != null) {
            b.setNeutralButton(R.string.btn_eliminar, new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    eliminarCargaEnShelly(existente);
                }
            });
        }
        b.show();
    }

    private void guardarCargaEnShelly(ShellyLoadProfile anterior, EditText edtId, EditText edtNombre,
                                      Spinner spnTipo, EditText edtMinW, EditText edtMaxW,
                                      EditText edtPicoW, EditText edtNiveles, CheckBox chkNocturno) {
        try {
            String idLimpio = edtId.getText().toString().trim().toUpperCase(Locale.US).replaceAll("[^A-Z0-9_]", "_");
            String nombre = edtNombre.getText().toString().trim();
            if (idLimpio.length() == 0 || nombre.length() == 0) {
                Toast.makeText(activity, R.string.msg_carga_datos_obligatorios, Toast.LENGTH_SHORT).show();
                return;
            }
            double minW = Double.parseDouble(edtMinW.getText().toString().trim().replace(',', '.'));
            double maxW = Double.parseDouble(edtMaxW.getText().toString().trim().replace(',', '.'));
            double picoW = Double.parseDouble(edtPicoW.getText().toString().trim().replace(',', '.'));
            String tipo = (String) spnTipo.getSelectedItem();

            List<Double> nivs = new ArrayList<Double>();
            String rawNivs = edtNiveles.getText().toString().trim();
            if (rawNivs.length() > 0) {
                for (String p : rawNivs.split(",")) {
                    if (p.trim().length() > 0) nivs.add(Double.parseDouble(p.trim().replace(',', '.')));
                }
            }

            final ShellyLoadProfile nuevo = new ShellyLoadProfile(
                    idLimpio, nombre, tipo, minW, maxW, picoW, chkNocturno.isChecked(), nivs);

            registrarReceptorTemporal(new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    if (!"kvs_set".equals(intent.getStringExtra("cmd"))) return;
                    desregistrarReceptor();
                    boolean ok = intent.getBooleanExtra("ok", false);
                    if (ok) {
                        Toast.makeText(activity, "✔ Carga «" + nuevo.nombre + "» guardada correctamente", Toast.LENGTH_LONG).show();
                        notificarRecargaScriptShelly(true);
                    } else {
                        Toast.makeText(activity, "✖ Error al guardar «" + nuevo.nombre + "»", Toast.LENGTH_LONG).show();
                    }
                }
            });

            if (anterior != null && !anterior.id.equalsIgnoreCase(idLimpio)) {
                Bundle delExtras = new Bundle();
                delExtras.putString("key", "dev_" + anterior.id);
                shellyDevice.sendCommand(activity, "kvs_delete", delExtras);
            }

            Bundle setExtras = new Bundle();
            setExtras.putString("key", "dev_" + nuevo.id);
            setExtras.putString("value", nuevo.toKvsValue());
            setExtras.putBoolean("reply", true);
            setExtras.putString("reply_package", activity.getPackageName());
            shellyDevice.sendCommand(activity, "kvs_set", setExtras);

            LogStore.setResultado(activity.getString(R.string.msg_carga_guardada, nuevo.nombre));
            notificarPantalla();
        } catch (Exception e) {
            Toast.makeText(activity, R.string.msg_carga_valores_invalidos, Toast.LENGTH_SHORT).show();
        }
    }

    private void eliminarCargaEnShelly(final ShellyLoadProfile p) {
        new AlertDialog.Builder(activity)
                .setMessage(activity.getString(R.string.msg_confirmar_eliminar_carga, p.nombre))
                .setPositiveButton(R.string.btn_si, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        registrarReceptorTemporal(new BroadcastReceiver() {
                            @Override
                            public void onReceive(Context context, Intent intent) {
                                if (!"kvs_delete".equals(intent.getStringExtra("cmd"))) return;
                                desregistrarReceptor();
                                boolean ok = intent.getBooleanExtra("ok", false);
                                if (ok) {
                                    Toast.makeText(activity, "✔ Carga «" + p.nombre + "» eliminada", Toast.LENGTH_LONG).show();
                                    notificarRecargaScriptShelly(true);
                                } else {
                                    Toast.makeText(activity, "✖ Error al eliminar «" + p.nombre + "»", Toast.LENGTH_LONG).show();
                                }
                            }
                        });

                        Bundle delExtras = new Bundle();
                        delExtras.putString("key", "dev_" + p.id);
                        delExtras.putBoolean("reply", true);
                        delExtras.putString("reply_package", activity.getPackageName());
                        shellyDevice.sendCommand(activity, "kvs_delete", delExtras);

                        LogStore.setResultado(activity.getString(R.string.msg_carga_eliminada, p.nombre));
                        notificarPantalla();
                    }
                })
                .setNegativeButton(R.string.btn_no, null)
                .show();
    }

    private void notificarRecargaScriptShelly(final boolean reabrirListaDespues) {
        int scriptId = AppConfig.getShellyScriptId(activity, shellyDevice.getMac());
        if (scriptId > 0) {
            enviarEvalScript(scriptId);
            if (reabrirListaDespues) abrirGestorCargas();
            return;
        }

        // Si aún no conocemos el ID del script "BLEConnector" en este Shelly, lo buscamos con Script.List
        registrarReceptorTemporal(new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (!"rpc".equals(intent.getStringExtra("cmd"))) return;
                desregistrarReceptor();
                String resStr = intent.getStringExtra("result");
                String nombreApp = activity.getString(R.string.app_name);
                int detectado = AppConfig.extraerScriptIdPorNombre(resStr, nombreApp);
                if (detectado > 0) {
                    AppConfig.setShellyScriptId(activity, shellyDevice.getMac(), detectado);
                    LogStore.anotar("Script '" + nombreApp + "' detectado con ID=" + detectado + " en " + shellyDevice.getId());
                    enviarEvalScript(detectado);
                } else {
                    LogStore.anotar("Aviso: no se encontró ningún script llamado '" + nombreApp + "' en " + shellyDevice.getId());
                }
                if (reabrirListaDespues) abrirGestorCargas();
            }
        });

        Bundle listExtras = new Bundle();
        listExtras.putString("method", "Script.List");
        listExtras.putBoolean("reply", true);
        listExtras.putString("reply_package", activity.getPackageName());
        shellyDevice.sendCommand(activity, "rpc", listExtras);
    }

    private void enviarEvalScript(int scriptId) {
        Bundle evExtras = new Bundle();
        evExtras.putString("method", "Script.Eval");
        evExtras.putString("params", "{\"id\":" + scriptId + ",\"code\":\"cargarPerfilesDesdeKVS(onPerfilesRecargados)\"}");
        shellyDevice.sendCommand(activity, "rpc", evExtras);
    }

    private EditText agregarCampo(LinearLayout parent, String etiqueta, String valorInicial, int inputType) {
        TextView tv = new TextView(activity);
        tv.setText(etiqueta);
        parent.addView(tv);

        EditText edt = new EditText(activity);
        edt.setInputType(inputType);
        edt.setText(valorInicial);
        edt.setSingleLine(true);
        parent.addView(edt);
        return edt;
    }

    private void registrarReceptorTemporal(BroadcastReceiver r) {
        desregistrarReceptor();
        activeReceiver = r;
        IntentFilter f = new IntentFilter(BleReceiver.ACTION_RESULT);
        if (Build.VERSION.SDK_INT >= 33) {
            activity.registerReceiver(r, f, 4);
        } else {
            activity.registerReceiver(r, f);
        }
    }

    public void desregistrarReceptor() {
        if (activeReceiver != null) {
            try { activity.unregisterReceiver(activeReceiver); } catch (Throwable ignored) {}
            activeReceiver = null;
        }
    }

    private void notificarPantalla() {
        try {
            Intent tick = new Intent("com.automagic.bleconnector.LOG");
            tick.setPackage(activity.getPackageName());
            activity.sendBroadcast(tick);
        } catch (Throwable ignored) {}
    }
}
