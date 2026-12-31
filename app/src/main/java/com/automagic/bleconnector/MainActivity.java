package com.automagic.bleconnector;

import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanResult;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class MainActivity extends Activity {

	private MainUiController ui;
	private ShellyLoadsUi loadsUi;

	private Spinner spnDispositivos;
	private TextView txtDispositivoInfo;
	private LinearLayout layoutControlBotones;

	private static final int REQ_EXPORTAR = 201;
	private static final int REQ_IMPORTAR = 202;
	private static final int REQ_BT = 203;

	private List<DeviceStore.BleDeviceConfig> listaDispositivos = new ArrayList<DeviceStore.BleDeviceConfig>();
	private boolean ignorarSeleccionSpinner = false;

	private String cmdPendiente;
	private String[] paresPendientes;

	// Cache en memoria de la ultima configuracion leida del Shelly para pre-rellenar dialogos
	private JSONObject ultimaConfigShelly = null;
	private String ultimaConfigDeviceId = "";
	private boolean esperandoConfigParaMenu = false;

	private final BroadcastReceiver logReceiver = new BroadcastReceiver() {
		@Override
		public void onReceive(Context context, Intent intent) {
			if (ui == null) return;
			ui.refrescarResultado();
			if (ui.isModoLogActivo()) ui.refrescarLog(true);
			if (ui.isModoPushActivo()) ui.refrescarPush(true);
		}
	};

	private final BroadcastReceiver configPreviaReceiver = new BroadcastReceiver() {
		@Override
		public void onReceive(Context context, Intent intent) {
			if (!esperandoConfigParaMenu) return;
			esperandoConfigParaMenu = false;
			boolean ok = intent.getBooleanExtra("ok", false);
			String resStr = intent.getStringExtra("result");
			DeviceStore.BleDeviceConfig d = DeviceStore.getSelected(MainActivity.this);
			if (ok && resStr != null && resStr.length() > 0 && d != null) {
				try {
					ultimaConfigShelly = new JSONObject(resStr);
					ultimaConfigDeviceId = d.id;
				} catch (Exception ignored) {}
			}
			if (d != null) {
				BleDevice dev = BleDevice.Factory.create(d);
				if (dev != null) {
					abrirMenuAcciones(getString(R.string.titulo_configuracion), dev.getConfigurationActions(MainActivity.this));
				}
			}
		}
	};

	@Override
	protected void onCreate(Bundle savedInstanceState) {
		try {
			setTheme(android.R.style.Theme_DeviceDefault_Light);
		} catch (Throwable ignored) {}
		try {
			super.onCreate(savedInstanceState);
		} catch (Throwable e) {
			BleApp.guardar(this, e);
			if (ui != null) ui.mostrarError(e);
			return;
		}

		try {
			setContentView(R.layout.main);

			ui = new MainUiController(this);
			spnDispositivos = findViewById(R.id.spnDispositivos);
			txtDispositivoInfo = findViewById(R.id.txtDispositivoInfo);
			layoutControlBotones = findViewById(R.id.layoutControlBotones);

			configurarEventos();

			String crash = BleApp.leer(this);
			if (crash != null && crash.length() > 0) {
				LogStore.anotar("==== CRASH DEL ARRANQUE ANTERIOR ====");
				LogStore.anotar(crash);
				LogStore.anotar("==== FIN DEL CRASH ====");
				BleApp.borrar(this);
			}
			if (LogStore.snapshot().length() == 0) {
				LogStore.anotar("App iniciada");
			}

			refrescarTodo();
		} catch (Throwable e) {
			BleApp.guardar(this, e);
			if (ui != null) ui.mostrarError(e);
		}
	}

	private void configurarEventos() {
		enlazar(R.id.btnToggleService, new View.OnClickListener() {
			@Override public void onClick(View v) { alternarServicioMonitor(); }
		});
		enlazar(R.id.btnHistorialPush, new View.OnClickListener() {
			@Override public void onClick(View v) {
				ui.mostrarPush(true, new Runnable() { @Override public void run() { refrescarTodo(); } });
			}
		});
		enlazar(R.id.btnGestionarDispositivo, new View.OnClickListener() {
			@Override public void onClick(View v) { mostrarMenuGestionDispositivo(); }
		});
		enlazar(R.id.btnInfoPropiedades, new View.OnClickListener() {
			@Override
			public void onClick(View v) {
				DeviceStore.BleDeviceConfig d = dispositivoActual();
				if (d == null) return;
				BleDevice device = BleDevice.Factory.create(d);
				if (device != null) {
					abrirMenuAcciones(getString(R.string.titulo_info_propiedades), device.getPropertyActions(MainActivity.this));
				}
			}
		});
		enlazar(R.id.btnInfoEstado, new View.OnClickListener() {
			@Override
			public void onClick(View v) {
				DeviceStore.BleDeviceConfig d = dispositivoActual();
				if (d == null) return;
				BleDevice device = BleDevice.Factory.create(d);
				if (device != null) {
					abrirMenuAcciones(getString(R.string.titulo_info_estado), device.getStateActions(MainActivity.this));
				}
			}
		});
		enlazar(R.id.btnConfiguracion, new View.OnClickListener() {
			@Override
			public void onClick(View v) {
				abrirConfiguracionConLecturaPrevia();
			}
		});
		enlazar(R.id.btnCopiarResultado, new View.OnClickListener() {
			@Override public void onClick(View v) {
				ui.copiarAlPortapapeles("resultado", ui.getTextoResultado(), getString(R.string.msg_resultado_copiado));
			}
		});
		enlazar(R.id.btnLimpiarResultado, new View.OnClickListener() {
			@Override public void onClick(View v) {
				LogStore.setResultado("");
				ui.refrescarResultado();
			}
		});
		enlazar(R.id.btnLimpiar, new View.OnClickListener() {
			@Override public void onClick(View v) {
				LogStore.limpiar();
				BleApp.borrar(MainActivity.this);
				ui.refrescarLog(false);
			}
		});
		enlazar(R.id.btnCopiar, new View.OnClickListener() {
			@Override public void onClick(View v) {
				ui.copiarAlPortapapeles("log", ui.getTextoLog(), getString(R.string.msg_log_copiado));
			}
		});
		enlazar(R.id.btnVolver, new View.OnClickListener() {
			@Override public void onClick(View v) {
				ui.mostrarLog(false, new Runnable() { @Override public void run() { refrescarTodo(); } });
			}
		});
		enlazar(R.id.btnLimpiarPush, new View.OnClickListener() {
			@Override public void onClick(View v) {
				PushStore.limpiar(MainActivity.this);
				ui.refrescarPush(false);
			}
		});
		enlazar(R.id.btnCopiarPush, new View.OnClickListener() {
			@Override public void onClick(View v) {
				ui.copiarAlPortapapeles("push", ui.getTextoPush(), getString(R.string.msg_historial_copiado));
			}
		});
		enlazar(R.id.btnVolverPush, new View.OnClickListener() {
			@Override public void onClick(View v) {
				ui.mostrarPush(false, new Runnable() { @Override public void run() { refrescarTodo(); } });
			}
		});

		spnDispositivos.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
			@Override
			public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
				if (ignorarSeleccionSpinner || pos < 0 || pos >= listaDispositivos.size()) return;
				DeviceStore.BleDeviceConfig sel = listaDispositivos.get(pos);
				DeviceStore.setSelectedId(MainActivity.this, sel.id);
				refrescarPerfilActivo(sel);
			}
			@Override public void onNothingSelected(AdapterView<?> parent) {}
		});
	}

	@Override
	protected void onResume() {
		super.onResume();
		try {
			IntentFilter fLog = new IntentFilter("com.automagic.bleconnector.LOG");
			IntentFilter fRes = new IntentFilter(BleReceiver.ACTION_RESULT);
			if (Build.VERSION.SDK_INT >= 33) {
				registerReceiver(logReceiver, fLog, 4);
				registerReceiver(configPreviaReceiver, fRes, 4);
			} else {
				registerReceiver(logReceiver, fLog);
				registerReceiver(configPreviaReceiver, fRes);
			}
		} catch (Throwable ignored) {}
		ui.refrescarResultado();
		actualizarTextoBotonServicio();
		if (ui.isModoLogActivo()) ui.refrescarLog(true);
		if (ui.isModoPushActivo()) ui.refrescarPush(true);
	}

	@Override
	protected void onPause() {
		super.onPause();
		try { unregisterReceiver(logReceiver); } catch (Throwable ignored) {}
		try { unregisterReceiver(configPreviaReceiver); } catch (Throwable ignored) {}
		if (loadsUi != null) loadsUi.desregistrarReceptor();
	}

	@Override
	public void onBackPressed() {
		if (ui.isModoLogActivo()) {
			ui.mostrarLog(false, new Runnable() { @Override public void run() { refrescarTodo(); } });
		} else if (ui.isModoPushActivo()) {
			ui.mostrarPush(false, new Runnable() { @Override public void run() { refrescarTodo(); } });
		} else {
			super.onBackPressed();
		}
	}

	private void enlazar(int id, View.OnClickListener l) {
		View v = findViewById(id);
		if (v != null) v.setOnClickListener(l);
	}

	@Override
	public boolean onCreateOptionsMenu(Menu menu) {
		getMenuInflater().inflate(R.menu.main_menu, menu);
		return true;
	}

	@Override
	public boolean onOptionsItemSelected(MenuItem item) {
		int id = item.getItemId();
		if (id == R.id.menu_log) {
			ui.mostrarLog(true, new Runnable() { @Override public void run() { refrescarTodo(); } });
			return true;
		} else if (id == R.id.menu_permisos) {
			pedirPermisos();
			return true;
		} else if (id == R.id.menu_ayuda) {
			ui.mostrarAyudaEstructurada();
			return true;
		} else if (id == R.id.menu_configurar) {
			mostrarDialogoConfiguracionApp();
			return true;
		}
		return super.onOptionsItemSelected(item);
	}

	private void mostrarDialogoConfiguracionApp() {
		final DeviceStore.BleDeviceConfig d = DeviceStore.getSelected(this);
		final String mac = (d != null) ? d.mac : null;
		int idActual = AppConfig.getShellyScriptId(this, mac);
		String nombreApp = getString(R.string.app_name);

		LinearLayout layout = new LinearLayout(this);
		layout.setOrientation(LinearLayout.VERTICAL);
		layout.setPadding(48, 24, 48, 8);

		TextView tv = new TextView(this);
		if (d != null) {
			tv.setText(idActual > 0
					? getString(R.string.lbl_cfg_script_detectado, nombreApp, d.id, idActual)
					: getString(R.string.lbl_cfg_script_pendiente, nombreApp, d.id));
		} else {
			tv.setText(R.string.lbl_cfg_sin_dispositivo);
		}
		layout.addView(tv);

		final EditText edtScriptId = new EditText(this);
		edtScriptId.setInputType(InputType.TYPE_CLASS_NUMBER);
		edtScriptId.setHint(getString(R.string.hint_cfg_script_auto, nombreApp));
		if (idActual > 0) {
			edtScriptId.setText(String.valueOf(idActual));
			edtScriptId.setSelection(edtScriptId.getText().length());
		}
		layout.addView(edtScriptId);

		AlertDialog.Builder b = new AlertDialog.Builder(this)
				.setTitle(R.string.titulo_configurar_app)
				.setView(layout)
				.setNegativeButton(R.string.btn_cancelar, null);

		if (d != null) {
			b.setPositiveButton(R.string.btn_guardar, new DialogInterface.OnClickListener() {
				@Override
				public void onClick(DialogInterface dialog, int which) {
					String raw = edtScriptId.getText().toString().trim();
					if (raw.isEmpty()) {
						AppConfig.setShellyScriptId(MainActivity.this, mac, -1);
						Toast.makeText(MainActivity.this, R.string.msg_cfg_cache_limpiada, Toast.LENGTH_SHORT).show();
					} else {
						try {
							int val = Integer.parseInt(raw);
							AppConfig.setShellyScriptId(MainActivity.this, mac, val);
							Toast.makeText(MainActivity.this, getString(R.string.msg_cfg_script_guardado, val), Toast.LENGTH_SHORT).show();
						} catch (NumberFormatException ignored) {}
					}
				}
			});
			b.setNeutralButton(R.string.btn_redetectar, new DialogInterface.OnClickListener() {
				@Override
				public void onClick(DialogInterface dialog, int which) {
					AppConfig.setShellyScriptId(MainActivity.this, mac, -1);
					Toast.makeText(MainActivity.this, R.string.msg_cfg_cache_limpiada, Toast.LENGTH_SHORT).show();
				}
			});
		}

		b.show();
	}

	// ------------------------------------------------------------------
	// Monitor en segundo plano y visibilidad de vistas
	// ------------------------------------------------------------------

	private void alternarServicioMonitor() {
		if (ShellyMonitorService.isRunning) {
			BleReceiver.controlarServicioMonitor(this, false);
		} else {
			if (!permisosConcedidos()) {
				pedirPermisos();
				Toast.makeText(this, R.string.msg_concede_permisos_monitor, Toast.LENGTH_LONG).show();
				return;
			}
			BleReceiver.controlarServicioMonitor(this, true);
		}
		findViewById(R.id.btnToggleService).postDelayed(new Runnable() {
			@Override public void run() { actualizarTextoBotonServicio(); }
		}, 350);
	}

	private void actualizarTextoBotonServicio() {
		Button btn = findViewById(R.id.btnToggleService);
		if (btn == null) return;
		btn.setText(ShellyMonitorService.isRunning
				? R.string.btn_monitor_detener
				: R.string.btn_monitor_activar);
	}

	private void solicitarLogRemoto() {
		DeviceStore.BleDeviceConfig d = dispositivoActual();
		if (d == null) return;
		if (!permisosConcedidos()) {
			pedirPermisos();
			Toast.makeText(this, R.string.msg_concede_permiso_orden, Toast.LENGTH_LONG).show();
			return;
		}
		LogStore.setResultado(getString(R.string.msg_sincronizando_log, d.id));
		ui.refrescarResultado();
		BleReceiver.sincronizarYLeerLog(this, d.mac);
	}

	private void refrescarTodo() {
		refrescarSelectorDispositivos();
		ui.refrescarResultado();
	}

	private void refrescarSelectorDispositivos() {
		listaDispositivos = DeviceStore.getAllDevices(this);
		DeviceStore.BleDeviceConfig sel = DeviceStore.getSelected(this);

		List<String> etiquetas = new ArrayList<String>();
		int posSeleccionada = 0;

		for (int i = 0; i < listaDispositivos.size(); i++) {
			DeviceStore.BleDeviceConfig dev = listaDispositivos.get(i);
			etiquetas.add(dev.id);
			if (sel != null && sel.id.equalsIgnoreCase(dev.id)) {
				posSeleccionada = i;
			}
		}

		if (etiquetas.isEmpty()) {
			etiquetas.add(getString(R.string.spn_sin_dispositivos));
		}

		ignorarSeleccionSpinner = true;
		final int colorPrincipal = getResources().getColor(R.color.texto_principal);
		ArrayAdapter<String> adapter = new ArrayAdapter<String>(this,
				android.R.layout.simple_spinner_item, etiquetas) {
			@Override
			public View getView(int position, View convertView, ViewGroup parent) {
				TextView tv = (TextView) super.getView(position, convertView, parent);
				tv.setTextSize(19f);
				tv.setTypeface(null, Typeface.BOLD);
				tv.setTextColor(colorPrincipal);
				return tv;
			}
		};
		adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
		spnDispositivos.setAdapter(adapter);
		if (!listaDispositivos.isEmpty()) {
			spnDispositivos.setSelection(posSeleccionada);
		}
		ignorarSeleccionSpinner = false;

		refrescarPerfilActivo(sel);
	}

	private void refrescarPerfilActivo(DeviceStore.BleDeviceConfig d) {
		if (d == null) {
			txtDispositivoInfo.setText(R.string.info_ningun_dispositivo);
			layoutControlBotones.removeAllViews();
			return;
		}

		BleDevice device = BleDevice.Factory.create(d);
		if (device == null) {
			txtDispositivoInfo.setText(R.string.info_error_dispositivo);
			layoutControlBotones.removeAllViews();
			return;
		}

		txtDispositivoInfo.setText(device.getSummaryInfo(this));

		layoutControlBotones.removeAllViews();
		List<DeviceProfiles.AccionUi> controles = device.getControlActions(this);
		for (int i = 0; i < controles.size(); i++) {
			final DeviceProfiles.AccionUi acc = controles.get(i);
			Button btn = new Button(this);
			btn.setText(acc.etiqueta);
			btn.setOnClickListener(new View.OnClickListener() {
				@Override
				public void onClick(View v) {
					ejecutarAccionPerfil(acc);
				}
			});
			layoutControlBotones.addView(btn, new LinearLayout.LayoutParams(
					0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
		}
	}

	// ------------------------------------------------------------------
	// Lectura previa de configuracion actual antes de editar
	// ------------------------------------------------------------------

	private void abrirConfiguracionConLecturaPrevia() {
		final DeviceStore.BleDeviceConfig d = dispositivoActual();
		if (d == null) return;
		final BleDevice device = BleDevice.Factory.create(d);
		if (device == null) return;

		if (!device.hasCapability(BleDevice.Capability.SHELLY_RPC)) {
			abrirMenuAcciones(getString(R.string.titulo_configuracion), device.getConfigurationActions(this));
			return;
		}

		if (!permisosConcedidos()) {
			pedirPermisos();
			return;
		}

		esperandoConfigParaMenu = true;
		LogStore.setResultado(getString(R.string.msg_leyendo_ajustes, d.id));
		ui.refrescarResultado();

		android.os.Bundle extras = new android.os.Bundle();
		extras.putBoolean("reply", true);
		extras.putString("reply_package", getPackageName());
		device.sendCommand(this, "config", extras);

		// Salvaguarda: si en 3.5s no responde (por ej. fuera de alcance), abrimos el menu igualmente
		new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
			@Override
			public void run() {
				if (esperandoConfigParaMenu) {
					esperandoConfigParaMenu = false;
					abrirMenuAcciones(getString(R.string.titulo_configuracion), device.getConfigurationActions(MainActivity.this));
				}
			}
		}, 3500);
	}

	private String obtenerValorActualConfig(String cmd) {
		DeviceStore.BleDeviceConfig d = DeviceStore.getSelected(this);
		if (d == null || ultimaConfigShelly == null || !d.id.equalsIgnoreCase(ultimaConfigDeviceId)) {
			return "";
		}
		try {
			if ("set_name".equals(cmd)) {
				JSONObject sys = ultimaConfigShelly.optJSONObject("sys");
				JSONObject dev = (sys != null) ? sys.optJSONObject("device") : null;
				return (dev != null && !dev.isNull("name")) ? dev.optString("name", "") : "";
			}
			if ("led_mode".equals(cmd)) {
				JSONObject uiObj = ultimaConfigShelly.optJSONObject("plugs_ui");
				JSONObject leds = (uiObj != null) ? uiObj.optJSONObject("leds") : null;
				return (leds != null) ? leds.optString("mode", "") : "";
			}
			if ("led_brightness".equals(cmd)) {
				JSONObject uiObj = ultimaConfigShelly.optJSONObject("plugs_ui");
				JSONObject leds = (uiObj != null) ? uiObj.optJSONObject("leds") : null;
				JSONObject colors = (leds != null) ? leds.optJSONObject("colors") : null;
				JSONObject pwr = (colors != null) ? colors.optJSONObject("power") : null;
				return (pwr != null && pwr.has("brightness")) ? String.valueOf(pwr.optInt("brightness")) : "";
			}
			if ("night_mode".equals(cmd)) {
				JSONObject uiObj = ultimaConfigShelly.optJSONObject("plugs_ui");
				JSONObject leds = (uiObj != null) ? uiObj.optJSONObject("leds") : null;
				JSONObject nm = (leds != null) ? leds.optJSONObject("night_mode") : null;
				return (nm != null) ? getString(nm.optBoolean("enable") ? R.string.op_activar : R.string.op_desactivar) : "";
			}
			if ("button_mode".equals(cmd)) {
				JSONObject uiObj = ultimaConfigShelly.optJSONObject("plugs_ui");
				JSONObject ctrls = (uiObj != null) ? uiObj.optJSONObject("controls") : null;
				JSONObject sw0 = (ctrls != null) ? ctrls.optJSONObject("switch:0") : null;
				return (sw0 != null) ? sw0.optString("in_mode", "") : "";
			}
			JSONObject sw = ultimaConfigShelly.optJSONObject("switch:0");
			if (sw != null) {
				if ("auto_off".equals(cmd)) {
					return sw.optBoolean("auto_off") ? String.valueOf((int) sw.optDouble("auto_off_delay", 0)) : "0";
				}
				if ("auto_on".equals(cmd)) {
					return sw.optBoolean("auto_on") ? String.valueOf((int) sw.optDouble("auto_on_delay", 0)) : "0";
				}
				if ("initial_state".equals(cmd)) {
					return sw.optString("initial_state", "");
				}
				if ("power_limit".equals(cmd)) {
					return sw.has("power_limit") ? String.valueOf((int) sw.optDouble("power_limit", 0)) : "";
				}
			}
		} catch (Throwable ignored) {}
		return "";
	}

	// ------------------------------------------------------------------
	// Ejecucion de acciones definidas en DeviceProfiles
	// ------------------------------------------------------------------

	private void abrirMenuAcciones(String titulo, final List<DeviceProfiles.AccionUi> acciones) {
		if (acciones == null || acciones.isEmpty()) {
			Toast.makeText(this, R.string.msg_sin_acciones_perfil, Toast.LENGTH_SHORT).show();
			return;
		}
		if (acciones.size() == 1) {
			ejecutarAccionPerfil(acciones.get(0));
			return;
		}

		String[] etiquetas = new String[acciones.size()];
		for (int i = 0; i < acciones.size(); i++) {
			DeviceProfiles.AccionUi a = acciones.get(i);
			String actual = obtenerValorActualConfig(a.cmd);
			String base = a.etiqueta.replace("…", "").replace("...", "");
			etiquetas[i] = (actual.length() > 0)
					? getString(R.string.etiqueta_actual_lista, base, actual)
					: a.etiqueta;
		}

		new AlertDialog.Builder(this)
				.setTitle(titulo)
				.setItems(etiquetas, new DialogInterface.OnClickListener() {
					@Override
					public void onClick(DialogInterface dialog, int which) {
						ejecutarAccionPerfil(acciones.get(which));
					}
				})
				.setNegativeButton(R.string.btn_cerrar, null)
				.show();
	}

	private void ejecutarAccionPerfil(final DeviceProfiles.AccionUi acc) {
		DeviceStore.BleDeviceConfig d = dispositivoActual();
		if (d == null) return;

		if (acc.tipoDialogo == null) {
			enviarComando(acc.cmd);
			return;
		}

		String valorActual = obtenerValorActualConfig(acc.cmd);
		String base = acc.etiqueta.replace("…", "").replace("...", "");

		if ("confirmar".equals(acc.tipoDialogo)) {
			confirmar(acc.hintOInicial, new Runnable() {
				@Override public void run() { enviarComando(acc.cmd); }
			});
		} else if ("texto".equals(acc.tipoDialogo) || "texto_num".equals(acc.tipoDialogo)) {
			int tipoInput = "texto_num".equals(acc.tipoDialogo)
					? InputType.TYPE_CLASS_NUMBER
					: InputType.TYPE_CLASS_TEXT;
			String tituloConActual = (valorActual.length() > 0)
					? getString(R.string.etiqueta_actual_dialogo, base, valorActual)
					: acc.etiqueta;
			pedirTexto(tituloConActual, acc.hintOInicial, tipoInput, valorActual, new AlTexto() {
				@Override public void ok(String v) { enviarComando(acc.cmd, acc.paramClave, v); }
			});
		} else if ("opcion".equals(acc.tipoDialogo)) {
			String tituloConActual = (valorActual.length() > 0)
					? getString(R.string.etiqueta_actual_dialogo, base, valorActual)
					: acc.etiqueta;
			pedirOpcion(tituloConActual, acc.opcionesEtiquetas, acc.opcionesValores, acc.cmd, acc.paramClave);
		} else if ("log_remoto".equals(acc.tipoDialogo)) {
			solicitarLogRemoto();
		} else if ("gestion_cargas".equals(acc.tipoDialogo)) {
			BleDevice dev = BleDevice.Factory.create(d);
			if (dev != null) {
				loadsUi = new ShellyLoadsUi(this, dev);
				loadsUi.abrirGestorCargas();
			}
		} else if ("generic_read".equals(acc.tipoDialogo)) {
			pedirTexto(getString(R.string.titulo_leer_gatt),
					getString(R.string.hint_uuid_ejemplo),
					InputType.TYPE_CLASS_TEXT, "", new AlTexto() {
						@Override public void ok(String uuid) { enviarComando("read", "params", uuid); }
					});
		} else if ("generic_write".equals(acc.tipoDialogo)) {
			mostrarDialogoEscrituraGenerica();
		}
	}

	private void mostrarDialogoEscrituraGenerica() {
		LinearLayout caja = new LinearLayout(this);
		caja.setOrientation(LinearLayout.VERTICAL);
		caja.setPadding(40, 16, 40, 0);

		final EditText edtUuid = new EditText(this);
		edtUuid.setHint(R.string.hint_uuid_gatt);
		edtUuid.setSingleLine(true);
		caja.addView(edtUuid);

		final EditText edtDatos = new EditText(this);
		edtDatos.setHint(R.string.hint_datos_gatt);
		edtDatos.setSingleLine(true);
		caja.addView(edtDatos);

		new AlertDialog.Builder(this)
				.setTitle(R.string.titulo_escribir_gatt)
				.setView(caja)
				.setPositiveButton(R.string.btn_enviar, new DialogInterface.OnClickListener() {
					@Override
					public void onClick(DialogInterface dialog, int which) {
						String uuid = edtUuid.getText().toString().trim();
						String datos = edtDatos.getText().toString().trim();
						if (uuid.length() == 0 || datos.length() == 0) {
							Toast.makeText(MainActivity.this, R.string.msg_uuid_datos_obligatorios, Toast.LENGTH_SHORT).show();
							return;
						}
						enviarComando("write", "params", uuid + "|" + datos);
					}
				})
				.setNegativeButton(R.string.btn_cancelar, null)
				.show();
	}

	private interface AlTexto {
		void ok(String valor);
	}

	private void pedirOpcion(String titulo, String[] etiquetas, final String[] valores,
							 final String cmd, final String claveParam) {
		final String clave = (claveParam != null && claveParam.length() > 0) ? claveParam : "value";
		new AlertDialog.Builder(this)
				.setTitle(titulo)
				.setItems(etiquetas, new DialogInterface.OnClickListener() {
					@Override
					public void onClick(DialogInterface dialog, int which) {
						enviarComando(cmd, clave, valores[which]);
					}
				})
				.setNegativeButton(R.string.btn_cancelar, null)
				.show();
	}

	private void pedirTexto(String titulo, String hint, int tipo, String inicial, final AlTexto cb) {
		final EditText e = new EditText(this);
		e.setInputType(tipo);
		e.setHint(hint);
		e.setText(inicial);
		if (inicial != null && inicial.length() > 0) {
			e.setSelection(inicial.length());
		}
		e.setSingleLine(true);
		LinearLayout caja = new LinearLayout(this);
		caja.setPadding(40, 10, 40, 0);
		caja.addView(e, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
				LinearLayout.LayoutParams.WRAP_CONTENT));
		new AlertDialog.Builder(this)
				.setTitle(titulo)
				.setView(caja)
				.setPositiveButton(R.string.btn_enviar, new DialogInterface.OnClickListener() {
					@Override
					public void onClick(DialogInterface dialog, int which) {
						String v = e.getText().toString().trim();
						if (v.length() == 0) {
							Toast.makeText(MainActivity.this, R.string.msg_valor_vacio, Toast.LENGTH_SHORT).show();
							return;
						}
						cb.ok(v);
					}
				})
				.setNegativeButton(R.string.btn_cancelar, null)
				.show();
	}

	private void confirmar(String mensaje, final Runnable alAceptar) {
		new AlertDialog.Builder(this)
				.setMessage(mensaje)
				.setPositiveButton(R.string.btn_si, new DialogInterface.OnClickListener() {
					@Override public void onClick(DialogInterface dialog, int which) { alAceptar.run(); }
				})
				.setNegativeButton(R.string.btn_no, null)
				.show();
	}

	private DeviceStore.BleDeviceConfig dispositivoActual() {
		DeviceStore.BleDeviceConfig d = DeviceStore.getSelected(this);
		if (d == null) {
			Toast.makeText(this, R.string.msg_pulsa_gestionar, Toast.LENGTH_SHORT).show();
		}
		return d;
	}

	private void enviarComando(String cmd, String... pares) {
		try {
			DeviceStore.BleDeviceConfig d = dispositivoActual();
			if (d == null) return;
			if (!permisosConcedidos()) {
				pedirPermisos();
				Toast.makeText(this, R.string.msg_concede_permiso_orden, Toast.LENGTH_LONG).show();
				return;
			}
			BluetoothAdapter ad = BluetoothAdapter.getDefaultAdapter();
			if (ad != null && !ad.isEnabled()) {
				cmdPendiente = cmd;
				paresPendientes = pares;
				startActivityForResult(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), REQ_BT);
				return;
			}

			LogStore.setResultado(getString(R.string.msg_conectando_ble, d.id, cmd));
			ui.refrescarResultado();

			BleDevice device = BleDevice.Factory.create(d);
			if (device == null) {
				Toast.makeText(this, R.string.info_error_dispositivo, Toast.LENGTH_SHORT).show();
				return;
			}

			android.os.Bundle extras = new android.os.Bundle();
			for (int i = 0; i + 1 < pares.length; i += 2) {
				extras.putString(pares[i], pares[i + 1]);
			}
			device.sendCommand(this, cmd, extras);
		} catch (Throwable e) {
			if (ui != null) ui.mostrarError(e);
		}
	}

	private boolean permisosConcedidos() {
		if (Build.VERSION.SDK_INT >= 31) {
			if (checkSelfPermission("android.permission.BLUETOOTH_CONNECT") != PackageManager.PERMISSION_GRANTED) return false;
		}
		if (Build.VERSION.SDK_INT >= 33) {
			if (checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) return false;
		}
		return true;
	}

	private void pedirPermisos() {
		try {
			if (Build.VERSION.SDK_INT >= 33) {
				requestPermissions(new String[]{
						"android.permission.BLUETOOTH_CONNECT",
						"android.permission.BLUETOOTH_SCAN",
						"android.permission.ACCESS_FINE_LOCATION",
						"android.permission.POST_NOTIFICATIONS"
				}, 100);
			} else if (Build.VERSION.SDK_INT >= 31) {
				requestPermissions(new String[]{
						"android.permission.BLUETOOTH_CONNECT",
						"android.permission.BLUETOOTH_SCAN",
						"android.permission.ACCESS_FINE_LOCATION"
				}, 100);
			} else if (Build.VERSION.SDK_INT >= 23) {
				requestPermissions(new String[]{"android.permission.ACCESS_FINE_LOCATION"}, 100);
			} else {
				Toast.makeText(this, R.string.msg_permisos_activos_defecto, Toast.LENGTH_SHORT).show();
			}
		} catch (Throwable e) {
			if (ui != null) ui.mostrarError(e);
		}
	}

	// ------------------------------------------------------------------
	// Alta, edicion, escaneo y baja de dispositivos
	// ------------------------------------------------------------------

	private void mostrarMenuGestionDispositivo() {
		final DeviceStore.BleDeviceConfig actual = DeviceStore.getSelected(this);
		String[] opciones = new String[]{
				getString(R.string.op_anadir_dispositivo),
				getString(R.string.op_editar_dispositivo),
				getString(R.string.op_eliminar_dispositivo),
				getString(R.string.op_exportar_dispositivos),
				getString(R.string.op_importar_dispositivos)
		};
		new AlertDialog.Builder(this)
				.setTitle(R.string.titulo_gestion_dispositivos)
				.setItems(opciones, new DialogInterface.OnClickListener() {
					@Override
					public void onClick(DialogInterface dialog, int which) {
						if (which == 0) {
							mostrarDialogoDispositivo(null);
						} else if (which == 1) {
							if (actual != null) mostrarDialogoDispositivo(actual);
							else Toast.makeText(MainActivity.this, R.string.msg_no_hay_seleccionado, Toast.LENGTH_SHORT).show();
						} else if (which == 2) {
							if (actual != null) {
								confirmar(getString(R.string.msg_confirmar_eliminar, actual.id), new Runnable() {
									@Override
									public void run() {
										DeviceStore.deleteDevice(MainActivity.this, actual.id);
										LogStore.anotar("Eliminado ID=" + actual.id);
										refrescarTodo();
									}
								});
							}
						} else if (which == 3) {
							exportarDispositivos();
						} else if (which == 4) {
							importarDispositivos();
						}
					}
				})
				.setNegativeButton(R.string.btn_cerrar, null)
				.show();
	}

	private void mostrarDialogoDispositivo(final DeviceStore.BleDeviceConfig existente) {
		View v = getLayoutInflater().inflate(R.layout.dialog_dispositivo, null);
		final Spinner spnTipo = v.findViewById(R.id.spnTipoDispositivo);
		final EditText eId = v.findViewById(R.id.dlgId);
		final EditText eMac = v.findViewById(R.id.dlgMac);
		final EditText eUser = v.findViewById(R.id.dlgUser);
		final EditText ePass = v.findViewById(R.id.dlgPass);
		final View layoutCreds = v.findViewById(R.id.layoutCredencialesShelly);

		ArrayAdapter<String> adapterTipo = new ArrayAdapter<String>(this,
				android.R.layout.simple_spinner_item,
				new String[]{
						getString(R.string.perfil_shelly),
						getString(R.string.perfil_generico)
				});
		adapterTipo.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
		spnTipo.setAdapter(adapterTipo);

		spnTipo.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
			@Override
			public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
				if (layoutCreds != null) {
					layoutCreds.setVisibility(pos == 0 ? View.VISIBLE : View.GONE);
				}
			}
			@Override public void onNothingSelected(AdapterView<?> parent) {}
		});

		if (existente != null) {
			spnTipo.setSelection(existente.isShelly() ? 0 : 1);
			eId.setText(existente.id);
			eMac.setText(existente.mac);
			eUser.setText(existente.user);
			ePass.setText(existente.pass);
		}

		View btnEscanear = v.findViewById(R.id.btnEscanearBle);
		if (btnEscanear != null) {
			btnEscanear.setOnClickListener(new View.OnClickListener() {
				@Override public void onClick(View view) { escanearBleParaDialogo(eMac, eId); }
			});
		}

		AlertDialog.Builder b = new AlertDialog.Builder(this)
				.setTitle(existente == null ? R.string.titulo_anadir_dispositivo : R.string.titulo_editar_dispositivo)
				.setView(v)
				.setPositiveButton(R.string.btn_guardar, null)
				.setNegativeButton(R.string.btn_cancelar, null);
		if (existente != null) b.setNeutralButton(R.string.btn_eliminar, null);

		final AlertDialog d = b.create();
		d.setOnShowListener(new DialogInterface.OnShowListener() {
			@Override
			public void onShow(DialogInterface dialog) {
				d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(new View.OnClickListener() {
					@Override
					public void onClick(View view) {
						String id = eId.getText().toString().trim();
						String mac = eMac.getText().toString().trim().toUpperCase();
						String tipo = (spnTipo.getSelectedItemPosition() == 0)
								? DeviceStore.TYPE_SHELLY : DeviceStore.TYPE_GENERIC;
						if (id.length() == 0 || mac.length() == 0) {
							Toast.makeText(MainActivity.this, R.string.msg_id_mac_obligatorios, Toast.LENGTH_SHORT).show();
							return;
						}
						if (existente != null && !existente.id.equalsIgnoreCase(id)) {
							DeviceStore.deleteDevice(MainActivity.this, existente.id);
						}
						DeviceStore.saveDevice(MainActivity.this, new DeviceStore.BleDeviceConfig(
								id, mac, tipo, eUser.getText().toString().trim(), ePass.getText().toString()));
						DeviceStore.setSelectedId(MainActivity.this, id);
						LogStore.anotar("Guardado ID=" + id + " MAC=" + mac + " tipo=" + tipo);
						d.dismiss();
						refrescarTodo();
					}
				});
				if (existente != null) {
					d.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(new View.OnClickListener() {
						@Override
						public void onClick(View view) {
							d.dismiss();
							confirmar(getString(R.string.msg_confirmar_eliminar, existente.id), new Runnable() {
								@Override
								public void run() {
									DeviceStore.deleteDevice(MainActivity.this, existente.id);
									LogStore.anotar("Eliminado ID=" + existente.id);
									refrescarTodo();
								}
							});
						}
					});
				}
			}
		});
		d.show();
	}

	private void escanearBleParaDialogo(final EditText edtMac, final EditText edtId) {
		if (!permisosConcedidos()) { pedirPermisos(); return; }
		BluetoothManager bm = (BluetoothManager) getSystemService(Context.BLUETOOTH_SERVICE);
		BluetoothAdapter adapter = (bm != null) ? bm.getAdapter() : BluetoothAdapter.getDefaultAdapter();
		if (adapter == null || !adapter.isEnabled()) {
			Toast.makeText(this, R.string.msg_activa_bt_primero, Toast.LENGTH_SHORT).show();
			return;
		}
		if (Build.VERSION.SDK_INT < 21) return;
		final BluetoothLeScanner scanner = adapter.getBluetoothLeScanner();
		if (scanner == null) return;

		final Map<String, String> encontrados = new LinkedHashMap<String, String>();
		final ScanCallback cb = new ScanCallback() {
			@Override
			public void onScanResult(int callbackType, ScanResult result) {
				BluetoothDevice dev = result.getDevice();
				if (dev == null || dev.getAddress() == null) return;
				String nombre = getString(R.string.dispositivo_sin_nombre);
				try {
					if (dev.getName() != null && dev.getName().length() > 0) nombre = dev.getName();
				} catch (SecurityException ignored) {}
				encontrados.put(dev.getAddress(),
						nombre + " (" + dev.getAddress() + ") [" + result.getRssi() + " dBm]");
			}
		};

		try {
			scanner.startScan(cb);
			Toast.makeText(this, R.string.msg_escaneando_ble, Toast.LENGTH_SHORT).show();
		} catch (SecurityException se) {
			Toast.makeText(this, R.string.msg_sin_permiso_escaneo, Toast.LENGTH_SHORT).show();
			return;
		}

		new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
			@Override
			public void run() {
				try { scanner.stopScan(cb); } catch (Throwable ignored) {}
				if (encontrados.isEmpty()) {
					Toast.makeText(MainActivity.this, R.string.msg_no_encontrados_ble, Toast.LENGTH_SHORT).show();
					return;
				}
				final List<String> macs = new ArrayList<String>(encontrados.keySet());
				final String[] items = encontrados.values().toArray(new String[encontrados.size()]);
				new AlertDialog.Builder(MainActivity.this)
						.setTitle(R.string.titulo_dispositivos_encontrados)
						.setItems(items, new DialogInterface.OnClickListener() {
							@Override
							public void onClick(DialogInterface d, int which) {
								String macSel = macs.get(which);
								edtMac.setText(macSel);
								if (edtId.getText().toString().trim().length() == 0) {
									edtId.setText("ble_" + macSel.replace(":", "").substring(6));
								}
							}
						})
						.setNegativeButton(R.string.btn_cancelar, null)
						.show();
			}
		}, 3000);
	}

	private void exportarDispositivos() {
		try {
			Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
			i.addCategory(Intent.CATEGORY_OPENABLE);
			i.setType("application/json");
			i.putExtra(Intent.EXTRA_TITLE, "bleconnector_dispositivos.json");
			startActivityForResult(i, REQ_EXPORTAR);
		} catch (Throwable e) { if (ui != null) ui.mostrarError(e); }
	}

	private void importarDispositivos() {
		try {
			Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
			i.addCategory(Intent.CATEGORY_OPENABLE);
			i.setType("*/*");
			startActivityForResult(i, REQ_IMPORTAR);
		} catch (Throwable e) { if (ui != null) ui.mostrarError(e); }
	}

	@Override
	protected void onActivityResult(int requestCode, int resultCode, Intent data) {
		super.onActivityResult(requestCode, resultCode, data);

		if (requestCode == REQ_BT) {
			final String c = cmdPendiente;
			final String[] p = paresPendientes;
			cmdPendiente = null;
			paresPendientes = null;
			if (resultCode == RESULT_OK && c != null) {
				ui.postDelayedEnResultado(new Runnable() {
					@Override public void run() { enviarComando(c, p); }
				}, 1500);
			} else {
				Toast.makeText(this, R.string.msg_bt_cancelado, Toast.LENGTH_LONG).show();
			}
			return;
		}

		if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
		Uri uri = data.getData();
		try {
			if (requestCode == REQ_EXPORTAR) {
				OutputStream os = getContentResolver().openOutputStream(uri, "wt");
				os.write(DeviceStore.exportarJson(this).getBytes("UTF-8"));
				os.close();
				int n = DeviceStore.getAllDevices(this).size();
				LogStore.anotar("Exportados " + n + " dispositivos");
				Toast.makeText(this, getString(R.string.msg_exportados, n), Toast.LENGTH_LONG).show();
			} else if (requestCode == REQ_IMPORTAR) {
				InputStream is = getContentResolver().openInputStream(uri);
				ByteArrayOutputStream bos = new ByteArrayOutputStream();
				byte[] buf = new byte[4096];
				int leidos;
				while ((leidos = is.read(buf)) > 0) bos.write(buf, 0, leidos);
				is.close();
				int n = DeviceStore.importarJson(this, new String(bos.toByteArray(), "UTF-8"));
				LogStore.anotar("Importados " + n + " dispositivos");
				Toast.makeText(this, getString(R.string.msg_importados, n), Toast.LENGTH_LONG).show();
				refrescarTodo();
			}
		} catch (Throwable e) {
			LogStore.anotar("Error en exportar/importar: " + e);
			Toast.makeText(this, getString(R.string.msg_error_completar, e.getMessage()), Toast.LENGTH_LONG).show();
		}
	}

}
