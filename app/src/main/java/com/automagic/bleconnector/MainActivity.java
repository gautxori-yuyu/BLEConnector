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
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Color;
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
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class MainActivity extends Activity {

<<<<<<< HEAD
	private Spinner spnDispositivos;
	private TextView txtDispositivoInfo, lblResultado, txtResultado, txtLog, txtPush;
	private LinearLayout layoutControlBotones;
=======
	/** La notificacion abre esta pantalla ya en el historial push (uno solo, de todos los dispositivos). */
	public static final String EXTRA_ABRIR_PUSH = "abrir_push";

	private TextView txtDispositivo, txtDispositivoInfo, lblResultado, txtResultado, txtLog, txtPush;
	private LinearLayout listaDispositivos;
>>>>>>> 8b3ece2fc7295cc86c58f1e40b3aa69e713f5210
	private View vistaPrincipal, vistaLog, vistaPush;
	private ScrollView scrollLog, scrollPush, scrollResultado;

	private static final int REQ_EXPORTAR = 201;
	private static final int REQ_IMPORTAR = 202;
	private static final int REQ_BT = 203;

	private List<DeviceStore.BleDeviceConfig> listaDispositivos = new ArrayList<DeviceStore.BleDeviceConfig>();
	private boolean ignorarSeleccionSpinner = false;

	private String cmdPendiente;
	private String[] paresPendientes;
	private boolean modoLogActivo = false;
	private boolean modoPushActivo = false;
	private boolean resultadoVisible = true;

	// Cache en memoria de la ultima configuracion leida del Shelly para pre-rellenar dialogos
	private JSONObject ultimaConfigShelly = null;
	private String ultimaConfigDeviceId = "";
	private boolean esperandoConfigParaMenu = false;

	private final BroadcastReceiver logReceiver = new BroadcastReceiver() {
		@Override
		public void onReceive(Context context, Intent intent) {
			refrescarResultado();
			if (modoLogActivo) refrescarLog(true);
			if (modoPushActivo) refrescarPush(true);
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
				abrirMenuAcciones("Configuracion", DeviceProfiles.obtenerConfiguracion(d));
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
			mostrarError(e);
			return;
		}

		try {
			setContentView(R.layout.main);

			spnDispositivos = (Spinner) findViewById(R.id.spnDispositivos);
			txtDispositivoInfo = (TextView) findViewById(R.id.txtDispositivoInfo);
			layoutControlBotones = (LinearLayout) findViewById(R.id.layoutControlBotones);
			lblResultado = (TextView) findViewById(R.id.lblResultado);
			txtResultado = (TextView) findViewById(R.id.txtResultado);
			txtLog = (TextView) findViewById(R.id.txtLog);
			txtPush = (TextView) findViewById(R.id.txtPush);
			vistaPrincipal = findViewById(R.id.vistaPrincipal);
			vistaLog = findViewById(R.id.vistaLog);
			vistaPush = findViewById(R.id.vistaPush);
			scrollLog = (ScrollView) vistaLog;
			scrollPush = (ScrollView) vistaPush;
			scrollResultado = (ScrollView) findViewById(R.id.scrollResultado);

<<<<<<< HEAD
			configurarEventos();
=======
			enlazar(R.id.btnOn, new View.OnClickListener() {
				@Override
				public void onClick(View v) {
					enviarComando("on");
				}
			});
			enlazar(R.id.btnOff, new View.OnClickListener() {
				@Override
				public void onClick(View v) {
					enviarComando("off");
				}
			});
			enlazar(R.id.btnToggle, new View.OnClickListener() {
				@Override
				public void onClick(View v) {
					enviarComando("toggle");
				}
			});
			enlazar(R.id.btnPower, new View.OnClickListener() {
				@Override
				public void onClick(View v) {
					enviarComando("power");
				}
			});
			enlazar(R.id.btnLogRemoto, new View.OnClickListener() {
				@Override
				public void onClick(View v) {
					solicitarLogRemoto();
				}
			});
			enlazar(R.id.btnToggleService, new View.OnClickListener() {
				@Override
				public void onClick(View v) {
					alternarServicioMonitor();
				}
			});
			enlazar(R.id.btnHistorialPush, new View.OnClickListener() {
				@Override
				public void onClick(View v) {
					mostrarPush(true);
				}
			});
			enlazar(R.id.btnInfo, new View.OnClickListener() {
				@Override
				public void onClick(View v) {
					enviarComando("info");
				}
			});
			enlazar(R.id.btnStatus, new View.OnClickListener() {
				@Override
				public void onClick(View v) {
					enviarComando("status");
				}
			});
			enlazar(R.id.btnConfig, new View.OnClickListener() {
				@Override
				public void onClick(View v) {
					enviarComando("config");
				}
			});
			enlazar(R.id.btnAjustes, new View.OnClickListener() {
				@Override
				public void onClick(View v) {
					mostrarMenuAjustes();
				}
			});
			enlazar(R.id.btnCopiarResultado, new View.OnClickListener() {
				@Override
				public void onClick(View v) {
					copiarAlPortapapeles("resultado", txtResultado.getText().toString(), "Resultado copiado");
				}
			});
			enlazar(R.id.btnAnadir, new View.OnClickListener() {
				@Override
				public void onClick(View v) {
					mostrarDialogoDispositivo(null);
				}
			});
			enlazar(R.id.btnLimpiar, new View.OnClickListener() {
				@Override
				public void onClick(View v) {
					LogStore.limpiar();
					BleApp.borrar(MainActivity.this);
					refrescarLog(false);
				}
			});
			enlazar(R.id.btnCopiar, new View.OnClickListener() {
				@Override
				public void onClick(View v) {
					copiarAlPortapapeles("log", txtLog.getText().toString(), "Log copiado");
				}
			});
			enlazar(R.id.btnVolver, new View.OnClickListener() {
				@Override
				public void onClick(View v) {
					mostrarLog(false);
				}
			});
			enlazar(R.id.btnLimpiarPush, new View.OnClickListener() {
				@Override
				public void onClick(View v) {
					PushStore.limpiar(MainActivity.this);
					refrescarPush(false);
					if (ShellyMonitorService.isRunning) {
						Intent refresco = new Intent(MainActivity.this, ShellyMonitorService.class);
						refresco.setAction(ShellyMonitorService.ACTION_REFRESCAR_NOTIF);
						startService(refresco);
					}
				}
			});
			enlazar(R.id.btnCopiarPush, new View.OnClickListener() {
				@Override
				public void onClick(View v) {
					copiarAlPortapapeles("push", txtPush.getText().toString(), "Historial push copiado");
				}
			});
			enlazar(R.id.btnVolverPush, new View.OnClickListener() {
				@Override
				public void onClick(View v) {
					mostrarPush(false);
				}
			});

			View.OnClickListener toggleResultado = new View.OnClickListener() {
				@Override
				public void onClick(View v) {
					alternarVisibilidadResultado(!resultadoVisible);
				}
			};
			lblResultado.setOnClickListener(toggleResultado);
			txtResultado.setOnClickListener(toggleResultado);
>>>>>>> 8b3ece2fc7295cc86c58f1e40b3aa69e713f5210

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
			abrirPushSiPide(getIntent());
		} catch (Throwable e) {
			BleApp.guardar(this, e);
			mostrarError(e);
		}
	}

	private void configurarEventos() {
		enlazar(R.id.btnToggleService, new View.OnClickListener() {
			@Override public void onClick(View v) { alternarServicioMonitor(); }
		});
		enlazar(R.id.btnHistorialPush, new View.OnClickListener() {
			@Override public void onClick(View v) { mostrarPush(true); }
		});
		enlazar(R.id.btnGestionarDispositivo, new View.OnClickListener() {
			@Override public void onClick(View v) { mostrarMenuGestionDispositivo(); }
		});
		enlazar(R.id.btnInfoPropiedades, new View.OnClickListener() {
			@Override public void onClick(View v) {
				DeviceStore.BleDeviceConfig d = dispositivoActual();
				if (d != null) abrirMenuAcciones("Informacion - Propiedades", DeviceProfiles.obtenerPropiedades(d));
			}
		});
		enlazar(R.id.btnInfoEstado, new View.OnClickListener() {
			@Override public void onClick(View v) {
				DeviceStore.BleDeviceConfig d = dispositivoActual();
				if (d != null) abrirMenuAcciones("Informacion - Estado", DeviceProfiles.obtenerEstado(d));
			}
		});
		enlazar(R.id.btnConfiguracion, new View.OnClickListener() {
			@Override public void onClick(View v) { abrirConfiguracionConLecturaPrevia(); }
		});
		enlazar(R.id.btnCopiarResultado, new View.OnClickListener() {
			@Override public void onClick(View v) {
				copiarAlPortapapeles("resultado", txtResultado.getText().toString(), "Resultado copiado");
			}
		});
		enlazar(R.id.btnLimpiarResultado, new View.OnClickListener() {
			@Override public void onClick(View v) {
				LogStore.setResultado("");
				refrescarResultado();
			}
		});
		enlazar(R.id.btnLimpiar, new View.OnClickListener() {
			@Override public void onClick(View v) {
				LogStore.limpiar();
				BleApp.borrar(MainActivity.this);
				refrescarLog(false);
			}
		});
		enlazar(R.id.btnCopiar, new View.OnClickListener() {
			@Override public void onClick(View v) {
				copiarAlPortapapeles("log", txtLog.getText().toString(), "Log copiado");
			}
		});
		enlazar(R.id.btnVolver, new View.OnClickListener() {
			@Override public void onClick(View v) { mostrarLog(false); }
		});
		enlazar(R.id.btnLimpiarPush, new View.OnClickListener() {
			@Override public void onClick(View v) {
				PushStore.limpiar(MainActivity.this);
				refrescarPush(false);
			}
		});
		enlazar(R.id.btnCopiarPush, new View.OnClickListener() {
			@Override public void onClick(View v) {
				copiarAlPortapapeles("push", txtPush.getText().toString(), "Historial copiado");
			}
		});
		enlazar(R.id.btnVolverPush, new View.OnClickListener() {
			@Override public void onClick(View v) { mostrarPush(false); }
		});

		lblResultado.setOnClickListener(new View.OnClickListener() {
			@Override public void onClick(View v) { alternarVisibilidadResultado(!resultadoVisible); }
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
	protected void onNewIntent(Intent intent) {
		super.onNewIntent(intent);
		setIntent(intent);
		abrirPushSiPide(intent);
	}

	private void abrirPushSiPide(Intent intent) {
		if (intent != null && intent.getBooleanExtra(EXTRA_ABRIR_PUSH, false))
			mostrarPush(true);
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
		refrescarResultado();
		actualizarTextoBotonServicio();
		if (modoLogActivo) refrescarLog(true);
		if (modoPushActivo) refrescarPush(true);
	}

	@Override
	protected void onPause() {
		super.onPause();
		try { unregisterReceiver(logReceiver); } catch (Throwable ignored) {}
		try { unregisterReceiver(configPreviaReceiver); } catch (Throwable ignored) {}
	}

	@Override
	public void onBackPressed() {
		if (modoLogActivo) mostrarLog(false);
		else if (modoPushActivo) mostrarPush(false);
		else super.onBackPressed();
	}

	private void enlazar(int id, View.OnClickListener l) {
		View v = findViewById(id);
		if (v != null) v.setOnClickListener(l);
	}

	@Override
	public boolean onCreateOptionsMenu(Menu menu) {
		menu.add(0, 1, 0, "Registro (log)");
		menu.add(0, 2, 1, "Permisos Bluetooth");
		menu.add(0, 3, 2, "Ayuda: intents para Automagic");
		return true;
	}

	@Override
	public boolean onOptionsItemSelected(MenuItem item) {
		switch (item.getItemId()) {
			case 1: mostrarLog(true); return true;
            case 2: pedirPermisos(); return true;
            case 3: mostrarAyudaEstructurada(); return true;
        }
        return super.onOptionsItemSelected(item);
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
				Toast.makeText(this, "Concede los permisos y vuelve a activar el monitor", Toast.LENGTH_LONG).show();
				return;
			}
			BleReceiver.controlarServicioMonitor(this, true);
		}
		findViewById(R.id.btnToggleService).postDelayed(new Runnable() {
			@Override public void run() { actualizarTextoBotonServicio(); }
		}, 350);
	}

	private void actualizarTextoBotonServicio() {
		Button btn = (Button) findViewById(R.id.btnToggleService);
		if (btn == null) return;
		btn.setText(ShellyMonitorService.isRunning
				? "Detener monitor BLE (activo)"
				: "Activar monitor BLE (2º plano)");
	}

	private void alternarVisibilidadResultado(boolean visible) {
		resultadoVisible = visible;
		if (scrollResultado != null) {
			scrollResultado.setVisibility(visible ? View.VISIBLE : View.GONE);
		}
		if (lblResultado != null) {
			lblResultado.setText(visible ? "RESULTADO \u25bc" : "RESULTADO \u25b6 (pulsar para desplegar)");
		}
	}

	private void solicitarLogRemoto() {
		DeviceStore.BleDeviceConfig d = dispositivoActual();
		if (d == null) return;
		if (!permisosConcedidos()) {
			pedirPermisos();
			Toast.makeText(this, "Concede el permiso y repite la orden", Toast.LENGTH_LONG).show();
			return;
		}
		LogStore.setResultado("Sincronizando reloj y leyendo log remoto de " + d.id + "...");
		refrescarResultado();
		BleReceiver.sincronizarYLeerLog(this, d.mac);
	}

	private void mostrarLog(boolean activar) {
		modoLogActivo = activar;
		if (activar) modoPushActivo = false;
		aplicarVisibilidadVistas();
		if (activar) refrescarLog(true);
		else if (!modoPushActivo) refrescarTodo();
	}

	private void mostrarPush(boolean activar) {
		modoPushActivo = activar;
		if (activar) modoLogActivo = false;
		aplicarVisibilidadVistas();
		if (activar) refrescarPush(true);
		else if (!modoLogActivo) refrescarTodo();
	}

	private void aplicarVisibilidadVistas() {
		if (vistaLog != null) vistaLog.setVisibility(modoLogActivo ? View.VISIBLE : View.GONE);
		if (vistaPush != null) vistaPush.setVisibility(modoPushActivo ? View.VISIBLE : View.GONE);
		if (vistaPrincipal != null) vistaPrincipal.setVisibility((modoLogActivo || modoPushActivo) ? View.GONE : View.VISIBLE);
	}

	private void refrescarTodo() {
		refrescarSelectorDispositivos();
		refrescarResultado();
	}

	private void refrescarLog(boolean alFinal) {
		if (txtLog == null) return;
		txtLog.setText(LogStore.snapshot());
		if (alFinal && scrollLog != null) {
			scrollLog.post(new Runnable() {
				@Override public void run() { scrollLog.fullScroll(View.FOCUS_DOWN); }
			});
		}
	}

	private void refrescarPush(boolean alFinal) {
		if (txtPush == null) return;
		txtPush.setText(PushStore.obtenerTextoCompleto(this));
		if (alFinal && scrollPush != null) {
			scrollPush.post(new Runnable() {
				@Override public void run() { scrollPush.fullScroll(View.FOCUS_DOWN); }
			});
		}
	}

	private void refrescarResultado() {
		if (txtResultado == null) return;
		String r = LogStore.getResultado();
		txtResultado.setText(r.length() == 0 ? "Sin resultados todavia." : r);
		if (r.length() > 0 && !resultadoVisible) {
			alternarVisibilidadResultado(true);
		}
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
			etiquetas.add("Sin dispositivos (pulsa Gestionar)");
		}

		ignorarSeleccionSpinner = true;
		ArrayAdapter<String> adapter = new ArrayAdapter<String>(this,
				android.R.layout.simple_spinner_item, etiquetas) {
			@Override
			public View getView(int position, View convertView, ViewGroup parent) {
				TextView tv = (TextView) super.getView(position, convertView, parent);
				tv.setTextSize(19f);
				tv.setTypeface(null, Typeface.BOLD);
				tv.setTextColor(Color.parseColor("#212121"));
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
		layoutControlBotones.removeAllViews();

		if (d == null) {
			txtDispositivoInfo.setText("Pulsa 'Gestionar' para anadir un dispositivo BLE.");
			return;
		}

		String extraCreds = d.isShelly()
				? ("  |  usuario " + d.user + ((d.pass != null && d.pass.length() > 0) ? " (con clave)" : " (sin clave)"))
				: "  |  BLE estandar";
		txtDispositivoInfo.setText(d.mac + extraCreds);

		List<DeviceProfiles.AccionUi> controles = DeviceProfiles.obtenerAccionesControl(d);
		for (int i = 0; i < controles.size(); i++) {
			final DeviceProfiles.AccionUi acc = controles.get(i);
			Button btn = new Button(this);
			btn.setText(acc.etiqueta);
			LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
					0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
			if (i > 0) lp.leftMargin = 6;
			btn.setLayoutParams(lp);
			btn.setOnClickListener(new View.OnClickListener() {
				@Override public void onClick(View v) { ejecutarAccionPerfil(acc); }
			});
			layoutControlBotones.addView(btn);
		}
	}

	// ------------------------------------------------------------------
	// Lectura previa de configuracion actual antes de editar
	// ------------------------------------------------------------------

	private void abrirConfiguracionConLecturaPrevia() {
		final DeviceStore.BleDeviceConfig d = dispositivoActual();
		if (d == null) return;

		if (!d.isShelly()) {
			abrirMenuAcciones("Configuracion", DeviceProfiles.obtenerConfiguracion(d));
			return;
		}

		if (!permisosConcedidos()) {
			pedirPermisos();
			return;
		}

		esperandoConfigParaMenu = true;
		LogStore.setResultado("Leyendo ajustes actuales de " + d.id + "...");
		refrescarResultado();

		Intent intent = new Intent(this, BleReceiver.class);
		intent.setAction(BleReceiver.ACTION_SEND);
		intent.putExtra("id", d.id);
		intent.putExtra("mac", d.mac);
		intent.putExtra("mode", d.type);
		intent.putExtra("cmd", "config");
		intent.putExtra("reply", true);
		intent.putExtra("reply_package", getPackageName());
		BleReceiver.ejecutarOrden(this, intent);

		// Salvaguarda: si en 3.5s no responde (por ej. fuera de alcance), abrimos el menu igualmente
		new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
			@Override
			public void run() {
				if (esperandoConfigParaMenu) {
					esperandoConfigParaMenu = false;
					abrirMenuAcciones("Configuracion", DeviceProfiles.obtenerConfiguracion(d));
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
				JSONObject ui = ultimaConfigShelly.optJSONObject("plugs_ui");
				JSONObject leds = (ui != null) ? ui.optJSONObject("leds") : null;
				return (leds != null) ? leds.optString("mode", "") : "";
			}
			if ("led_brightness".equals(cmd)) {
				JSONObject ui = ultimaConfigShelly.optJSONObject("plugs_ui");
				JSONObject leds = (ui != null) ? ui.optJSONObject("leds") : null;
				JSONObject colors = (leds != null) ? leds.optJSONObject("colors") : null;
				JSONObject pwr = (colors != null) ? colors.optJSONObject("power") : null;
				return (pwr != null && pwr.has("brightness")) ? String.valueOf(pwr.optInt("brightness")) : "";
			}
			if ("night_mode".equals(cmd)) {
				JSONObject ui = ultimaConfigShelly.optJSONObject("plugs_ui");
				JSONObject leds = (ui != null) ? ui.optJSONObject("leds") : null;
				JSONObject nm = (leds != null) ? leds.optJSONObject("night_mode") : null;
				return (nm != null) ? (nm.optBoolean("enable") ? "Activado" : "Desactivado") : "";
			}
			if ("button_mode".equals(cmd)) {
				JSONObject ui = ultimaConfigShelly.optJSONObject("plugs_ui");
				JSONObject ctrls = (ui != null) ? ui.optJSONObject("controls") : null;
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
			Toast.makeText(this, "No hay acciones disponibles para este perfil", Toast.LENGTH_SHORT).show();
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
			etiquetas[i] = (actual.length() > 0)
					? (a.etiqueta.replace("...", "") + "  [Actual: " + actual + "]")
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
				.setNegativeButton("Cerrar", null)
				.show();
	}

	private void ejecutarAccionPerfil(final DeviceProfiles.AccionUi acc) {
		if (dispositivoActual() == null) return;

		if (acc.tipoDialogo == null) {
			enviarComando(acc.cmd);
			return;
		}

		String valorActual = obtenerValorActualConfig(acc.cmd);

		if ("confirmar".equals(acc.tipoDialogo)) {
			confirmar(acc.hintOInicial, new Runnable() {
				@Override public void run() { enviarComando(acc.cmd); }
			});
		} else if ("texto".equals(acc.tipoDialogo) || "texto_num".equals(acc.tipoDialogo)) {
			int tipoInput = "texto_num".equals(acc.tipoDialogo)
					? InputType.TYPE_CLASS_NUMBER
					: InputType.TYPE_CLASS_TEXT;
			String tituloConActual = (valorActual.length() > 0)
					? (acc.etiqueta.replace("...", "") + " (actual: " + valorActual + ")")
					: acc.etiqueta;
			pedirTexto(tituloConActual, acc.hintOInicial, tipoInput, valorActual, new AlTexto() {
				@Override public void ok(String v) { enviarComando(acc.cmd, acc.paramClave, v); }
			});
		} else if ("opcion".equals(acc.tipoDialogo)) {
			String tituloConActual = (valorActual.length() > 0)
					? (acc.etiqueta.replace("...", "") + " (actual: " + valorActual + ")")
					: acc.etiqueta;
			pedirOpcion(tituloConActual, acc.opcionesEtiquetas, acc.opcionesValores, acc.cmd, acc.paramClave);
		} else if ("log_remoto".equals(acc.tipoDialogo)) {
			solicitarLogRemoto();
		} else if ("generic_read".equals(acc.tipoDialogo)) {
			pedirTexto("Leer caracteristica GATT",
					"UUID (ej. 00002a19-0000-1000-8000-00805f9b34fb)",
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
		edtUuid.setHint("UUID de caracteristica GATT");
		edtUuid.setSingleLine(true);
		caja.addView(edtUuid);

		final EditText edtDatos = new EditText(this);
		edtDatos.setHint("HEX:0102FF  o  TXT:hola");
		edtDatos.setSingleLine(true);
		caja.addView(edtDatos);

		new AlertDialog.Builder(this)
				.setTitle("Escribir en caracteristica GATT")
				.setView(caja)
				.setPositiveButton("Enviar", new DialogInterface.OnClickListener() {
					@Override
					public void onClick(DialogInterface dialog, int which) {
						String uuid = edtUuid.getText().toString().trim();
						String datos = edtDatos.getText().toString().trim();
						if (uuid.length() == 0 || datos.length() == 0) {
							Toast.makeText(MainActivity.this, "UUID y datos son obligatorios", Toast.LENGTH_SHORT).show();
							return;
						}
						enviarComando("write", "params", uuid + "|" + datos);
					}
				})
				.setNegativeButton("Cancelar", null)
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
				.setNegativeButton("Cancelar", null)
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
				.setPositiveButton("Enviar", new DialogInterface.OnClickListener() {
					@Override
					public void onClick(DialogInterface dialog, int which) {
						String v = e.getText().toString().trim();
						if (v.length() == 0) {
							Toast.makeText(MainActivity.this, "Valor vacio", Toast.LENGTH_SHORT).show();
							return;
						}
						cb.ok(v);
					}
				})
				.setNegativeButton("Cancelar", null)
				.show();
	}

	private void confirmar(String mensaje, final Runnable alAceptar) {
		new AlertDialog.Builder(this)
				.setMessage(mensaje)
				.setPositiveButton("Si", new DialogInterface.OnClickListener() {
					@Override public void onClick(DialogInterface dialog, int which) { alAceptar.run(); }
				})
				.setNegativeButton("No", null)
				.show();
	}

	private DeviceStore.BleDeviceConfig dispositivoActual() {
		DeviceStore.BleDeviceConfig d = DeviceStore.getSelected(this);
		if (d == null) {
			Toast.makeText(this, "Pulsa 'Gestionar' para anadir un dispositivo", Toast.LENGTH_SHORT).show();
		}
		return d;
	}

	private void enviarComando(String cmd, String... pares) {
		try {
			DeviceStore.BleDeviceConfig d = dispositivoActual();
			if (d == null) return;
			if (!permisosConcedidos()) {
				pedirPermisos();
				Toast.makeText(this, "Concede el permiso y repite la orden", Toast.LENGTH_LONG).show();
				return;
			}
			BluetoothAdapter ad = BluetoothAdapter.getDefaultAdapter();
			if (ad != null && !ad.isEnabled()) {
				cmdPendiente = cmd;
				paresPendientes = pares;
				startActivityForResult(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), REQ_BT);
				return;
			}

			LogStore.setResultado("Conectando por BLE con " + d.id + " (" + cmd + ")...");
			refrescarResultado();

			Intent intent = new Intent(this, BleReceiver.class);
			intent.setAction(BleReceiver.ACTION_SEND);
			intent.putExtra("id", d.id);
			intent.putExtra("mac", d.mac);
			intent.putExtra("mode", d.type);
			intent.putExtra("cmd", cmd);
			for (int i = 0; i + 1 < pares.length; i += 2) {
				intent.putExtra(pares[i], pares[i + 1]);
			}
			BleReceiver.ejecutarOrden(this, intent);
		} catch (Throwable e) {
			mostrarError(e);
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
				Toast.makeText(this, "Permisos activos por defecto en esta version", Toast.LENGTH_SHORT).show();
			}
		} catch (Throwable e) {
			mostrarError(e);
		}
	}

	// ------------------------------------------------------------------
	// Alta, edicion, escaneo y baja de dispositivos
	// ------------------------------------------------------------------

	private void mostrarMenuGestionDispositivo() {
		final DeviceStore.BleDeviceConfig actual = DeviceStore.getSelected(this);
		String[] opciones = new String[]{
				"+ Anadir nuevo dispositivo",
				"Editar dispositivo actual",
				"Eliminar dispositivo actual",
				"Exportar dispositivos (archivo JSON)",
				"Importar dispositivos (archivo JSON)"
		};
		new AlertDialog.Builder(this)
				.setTitle("Gestion de dispositivos")
				.setItems(opciones, new DialogInterface.OnClickListener() {
					@Override
					public void onClick(DialogInterface dialog, int which) {
						if (which == 0) {
							mostrarDialogoDispositivo(null);
						} else if (which == 1) {
							if (actual != null) mostrarDialogoDispositivo(actual);
							else Toast.makeText(MainActivity.this, "No hay dispositivo seleccionado", Toast.LENGTH_SHORT).show();
						} else if (which == 2) {
							if (actual != null) {
								confirmar("Eliminar el dispositivo '" + actual.id + "'?", new Runnable() {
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
				.setNegativeButton("Cerrar", null)
				.show();
	}

	private void mostrarDialogoDispositivo(final DeviceStore.BleDeviceConfig existente) {
		View v = getLayoutInflater().inflate(R.layout.dialog_dispositivo, null);
		final Spinner spnTipo = (Spinner) v.findViewById(R.id.spnTipoDispositivo);
		final EditText eId = (EditText) v.findViewById(R.id.dlgId);
		final EditText eMac = (EditText) v.findViewById(R.id.dlgMac);
		final EditText eUser = (EditText) v.findViewById(R.id.dlgUser);
		final EditText ePass = (EditText) v.findViewById(R.id.dlgPass);
		final View layoutCreds = v.findViewById(R.id.layoutCredencialesShelly);

		ArrayAdapter<String> adapterTipo = new ArrayAdapter<String>(this,
				android.R.layout.simple_spinner_item,
				new String[]{"Shelly (RPC sobre BLE)", "Generico BLE (GATT estandar)"});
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
				.setTitle(existente == null ? "Anadir dispositivo" : "Editar dispositivo")
				.setView(v)
				.setPositiveButton("Guardar", null)
				.setNegativeButton("Cancelar", null);
		if (existente != null) b.setNeutralButton("Eliminar", null);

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
							Toast.makeText(MainActivity.this, "El ID y la MAC son obligatorios", Toast.LENGTH_SHORT).show();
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
							confirmar("Eliminar el dispositivo '" + existente.id + "'?", new Runnable() {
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
			Toast.makeText(this, "Activa el Bluetooth primero", Toast.LENGTH_SHORT).show();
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
				String nombre = "Sin nombre";
				try {
					if (dev.getName() != null && dev.getName().length() > 0) nombre = dev.getName();
				} catch (SecurityException ignored) {}
				encontrados.put(dev.getAddress(),
						nombre + " (" + dev.getAddress() + ") [" + result.getRssi() + " dBm]");
			}
		};

		try {
			scanner.startScan(cb);
			Toast.makeText(this, "Escaneando BLE (3 seg)...", Toast.LENGTH_SHORT).show();
		} catch (SecurityException se) {
			Toast.makeText(this, "Sin permiso de escaneo BLE", Toast.LENGTH_SHORT).show();
			return;
		}

		new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
			@Override
			public void run() {
				try { scanner.stopScan(cb); } catch (Throwable ignored) {}
				if (encontrados.isEmpty()) {
					Toast.makeText(MainActivity.this, "No se encontraron dispositivos BLE", Toast.LENGTH_SHORT).show();
					return;
				}
				final List<String> macs = new ArrayList<String>(encontrados.keySet());
				final String[] items = encontrados.values().toArray(new String[encontrados.size()]);
				new AlertDialog.Builder(MainActivity.this)
						.setTitle("Dispositivos encontrados")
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
						.setNegativeButton("Cancelar", null)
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
		} catch (Throwable e) { mostrarError(e); }
	}

	private void importarDispositivos() {
		try {
			Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
			i.addCategory(Intent.CATEGORY_OPENABLE);
			i.setType("*/*");
			startActivityForResult(i, REQ_IMPORTAR);
		} catch (Throwable e) { mostrarError(e); }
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
				txtResultado.postDelayed(new Runnable() {
					@Override public void run() { enviarComando(c, p); }
				}, 1500);
			} else {
				Toast.makeText(this, "Bluetooth sin activar: orden cancelada", Toast.LENGTH_LONG).show();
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
				Toast.makeText(this, n + " dispositivos exportados", Toast.LENGTH_LONG).show();
			} else if (requestCode == REQ_IMPORTAR) {
				InputStream is = getContentResolver().openInputStream(uri);
				ByteArrayOutputStream bos = new ByteArrayOutputStream();
				byte[] buf = new byte[4096];
				int leidos;
				while ((leidos = is.read(buf)) > 0) bos.write(buf, 0, leidos);
				is.close();
				int n = DeviceStore.importarJson(this, new String(bos.toByteArray(), "UTF-8"));
				LogStore.anotar("Importados " + n + " dispositivos");
				Toast.makeText(this, n + " dispositivos importados", Toast.LENGTH_LONG).show();
				refrescarTodo();
			}
		} catch (Throwable e) {
			LogStore.anotar("Error en exportar/importar: " + e);
			Toast.makeText(this, "No se pudo completar: " + e.getMessage(), Toast.LENGTH_LONG).show();
		}
	}

	// ------------------------------------------------------------------
	// Ventana de Ayuda estructurada por tarjetas visuales
	// ------------------------------------------------------------------

	private void mostrarAyudaEstructurada() {
		ScrollView sv = new ScrollView(this);
		LinearLayout root = new LinearLayout(this);
		root.setOrientation(LinearLayout.VERTICAL);
		root.setPadding(24, 16, 24, 16);

		agregarTarjetaAyuda(root, "1. Destino del Broadcast (Automagic)",
				"\u00b7 Accion:  com.automagic.bleconnector.SEND\n"
				+ "\u00b7 Paquete: " + getPackageName() + "\n"
				+ "\u00b7 Clase:   com.automagic.bleconnector.BleReceiver");

		agregarTarjetaAyuda(root, "2. Extras principales (tipo texto)",
				"\u00b7 id / mac: identificador o MAC del dispositivo\n"
				+ "\u00b7 mode:     shelly (por defecto) o generic\n"
				+ "\u00b7 cmd:      orden a ejecutar (ver lista)\n"
				+ "\u00b7 reply:    true para recibir respuesta en Automagic\n"
				+ "\u00b7 reply_package: paquete de Automagic");

		agregarTarjetaAyuda(root, "3. Ordenes Shelly y Generico BLE",
				"\u00b7 Control: on, off, toggle (opcional seconds=N)\n"
				+ "\u00b7 Propiedades: power (consumo), kvs_get\n"
				+ "\u00b7 Estado: status, info, wifi_status, sys_status, config\n"
				+ "\u00b7 Ajustes: set_name, led_mode, led_brightness, auto_off, auto_on, initial_state, power_limit\n"
				+ "\u00b7 Generico BLE: explore, read (params=UUID), write (params=UUID|HEX:0102 o TXT:hola)");

		agregarTarjetaAyuda(root, "4. Monitor en segundo plano",
				"\u00b7 Iniciar: com.automagic.bleconnector.START_MONITOR\n"
				+ "\u00b7 Detener: com.automagic.bleconnector.STOP_MONITOR");

		agregarTarjetaAyuda(root, "5. Respuesta (com.automagic.bleconnector.RESULT)",
				"\u00b7 Devuelve: ok (boolean), text (legible), result (JSON)\n"
				+ "\u00b7 Variables directas: r_apower, r_voltage, r_current, r_output, r_energy_wh, r_temp_c");

		sv.addView(root);
		new AlertDialog.Builder(this)
				.setTitle("Guia de Integracion (Automagic)")
				.setView(sv)
				.setPositiveButton("Cerrar", null)
				.setNeutralButton("Copiar texto completo", new DialogInterface.OnClickListener() {
					@Override
					public void onClick(DialogInterface dialog, int which) {
						copiarAlPortapapeles("ayuda", ShellyCommands.AYUDA, "Guia copiada al portapapeles");
					}
				})
				.show();
	}

	private void agregarTarjetaAyuda(LinearLayout parent, String titulo, String cuerpo) {
		LinearLayout card = new LinearLayout(this);
		card.setOrientation(LinearLayout.VERTICAL);
		card.setBackgroundColor(Color.parseColor("#F5F7F9"));
		card.setPadding(20, 14, 20, 14);
		LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
				LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
		lp.bottomMargin = 14;
		card.setLayoutParams(lp);

		TextView tvTit = new TextView(this);
		tvTit.setText(titulo);
		tvTit.setTextSize(14f);
		tvTit.setTypeface(null, Typeface.BOLD);
		tvTit.setTextColor(Color.parseColor("#1565C0"));
		card.addView(tvTit);

		TextView tvCuerpo = new TextView(this);
		tvCuerpo.setText(cuerpo);
		tvCuerpo.setTextSize(12.5f);
		tvCuerpo.setTextColor(Color.parseColor("#263238"));
		tvCuerpo.setPadding(0, 6, 0, 0);
		tvCuerpo.setTextIsSelectable(true);
		card.addView(tvCuerpo);

		parent.addView(card);
	}

	private void copiarAlPortapapeles(String etiqueta, String texto, String aviso) {
		try {
			ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
			cm.setPrimaryClip(ClipData.newPlainText(etiqueta, texto));
			Toast.makeText(this, aviso, Toast.LENGTH_SHORT).show();
		} catch (Throwable e) {
			mostrarError(e);
		}
	}

	private void mostrarError(Throwable e) {
		try {
			StringWriter sw = new StringWriter();
			e.printStackTrace(new PrintWriter(sw));
			ScrollView scroll = new ScrollView(this);
			TextView tv = new TextView(this);
			tv.setText("La app ha fallado:\n\n" + sw.toString());
			tv.setTextColor(Color.RED);
			tv.setPadding(24, 24, 24, 24);
			scroll.addView(tv);
			setContentView(scroll);
		} catch (Throwable ignored) {}
	}
}
