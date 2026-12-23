package com.automagic.bleconnector;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.bluetooth.BluetoothAdapter;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.List;
import android.net.Uri;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

public class MainActivity extends Activity {

	private TextView txtDispositivo, txtDispositivoInfo, lblResultado, txtResultado, txtLog, txtPush;
	private LinearLayout listaDispositivos;
	private View vistaPrincipal, vistaLog, vistaPush;
	private ScrollView scrollLog, scrollPush;

	private static final int REQ_EXPORTAR = 201;
	private static final int REQ_IMPORTAR = 202;
	private static final int REQ_BT = 203;

	private String cmdPendiente;
	private String[] paresPendientes;
	private boolean modoLogActivo = false;
	private boolean modoPushActivo = false;
	private boolean resultadoVisible = true;

	/** Recibe el aviso interno de la app cada vez que cambia el log, el resultado o el historial push. */
	private final BroadcastReceiver logReceiver = new BroadcastReceiver() {
		@Override
		public void onReceive(Context context, Intent intent) {
			refrescarResultado();
			if (modoLogActivo)
				refrescarLog(true);
			// El monitor avisa con LOG tambien cuando entra un anuncio push.
			if (modoPushActivo)
				refrescarPush(true);
		}
	};

	private interface AlTexto {
		void ok(String valor);
	}

	// ------------------------------------------------------------------
	// Ciclo de vida
	// ------------------------------------------------------------------

	@Override
	protected void onCreate(Bundle savedInstanceState) {
		try {
			setTheme(android.R.style.Theme_DeviceDefault_Light);
		} catch (Throwable ignored) {
		}
		try {
			super.onCreate(savedInstanceState);
		} catch (Throwable e) {
			BleApp.guardar(this, e);
			mostrarError(e);
			return;
		}

		try {
			setContentView(R.layout.main);

			txtDispositivo = (TextView) findViewById(R.id.txtDispositivo);
			txtDispositivoInfo = (TextView) findViewById(R.id.txtDispositivoInfo);
			lblResultado = (TextView) findViewById(R.id.lblResultado);
			txtResultado = (TextView) findViewById(R.id.txtResultado);
			txtLog = (TextView) findViewById(R.id.txtLog);
			txtPush = (TextView) findViewById(R.id.txtPush);
			listaDispositivos = (LinearLayout) findViewById(R.id.listaDispositivos);
			vistaPrincipal = findViewById(R.id.vistaPrincipal);
			vistaLog = findViewById(R.id.vistaLog);
			vistaPush = findViewById(R.id.vistaPush);
			scrollLog = (ScrollView) vistaLog;
			scrollPush = (ScrollView) vistaPush;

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
			mostrarError(e);
		}
	}

	@Override
	protected void onResume() {
		super.onResume();
		try {
			IntentFilter filter = new IntentFilter("com.automagic.bleconnector.LOG");
			if (Build.VERSION.SDK_INT >= 33) {
				registerReceiver(logReceiver, filter, 4);
			} else {
				registerReceiver(logReceiver, filter);
			}
		} catch (Throwable ignored) {
		}
		refrescarResultado();
		actualizarTextoBotonServicio();
		if (modoLogActivo)
			refrescarLog(true);
		if (modoPushActivo)
			refrescarPush(true);
	}

	@Override
	protected void onPause() {
		super.onPause();
		try {
			unregisterReceiver(logReceiver);
		} catch (Throwable ignored) {
		}
	}

	@Override
	public void onBackPressed() {
		if (modoLogActivo) {
			mostrarLog(false);
		} else if (modoPushActivo) {
			mostrarPush(false);
		} else {
			super.onBackPressed();
		}
	}

	private void enlazar(int id, View.OnClickListener l) {
		findViewById(id).setOnClickListener(l);
	}

	/**
	 * Enciende o apaga el servicio en segundo plano usando el metodo seguro de BleReceiver.
	 */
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
		// Actualizamos el texto del boton tras 350ms para dar tiempo a que el servicio arranque/pare
		findViewById(R.id.btnToggleService).postDelayed(new Runnable() {
			@Override
			public void run() {
				actualizarTextoBotonServicio();
			}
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
		if (txtResultado != null) {
			txtResultado.setVisibility(visible ? View.VISIBLE : View.GONE);
		}
		if (lblResultado != null) {
			lblResultado.setText(visible ? "RESULTADO ▼" : "RESULTADO ▶ (pulsar para desplegar)");
		}
	}

	private void solicitarLogRemoto() {
		// Pull explicito del KVS (reloj + text:200 + log_xiaomi). El monitor push no lo hace solo.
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

	// ------------------------------------------------------------------
	// Menu superior
	// ------------------------------------------------------------------

	@Override
	public boolean onCreateOptionsMenu(Menu menu) {
		menu.add(0, 1, 0, "Registro (log)");
		menu.add(0, 6, 1, "Historial Push BLE");
		menu.add(0, 2, 2, "Permisos Bluetooth");
		menu.add(0, 3, 2, "Ayuda: intents para Automagic");
		menu.add(0, 4, 3, "Exportar dispositivos");
		menu.add(0, 5, 4, "Importar dispositivos");
		return true;
	}

	@Override
	public boolean onOptionsItemSelected(MenuItem item) {
		switch (item.getItemId()) {
			case 1:
				mostrarLog(true);
				return true;
			case 6:
				mostrarPush(true);
				return true;
			case 2:
				pedirPermisos();
				return true;
			case 3:
				mostrarAyuda();
				return true;
			case 4:
				exportarDispositivos();
				return true;
			case 5:
				importarDispositivos();
				return true;				
		}
		return super.onOptionsItemSelected(item);
	}

	// ------------------------------------------------------------------
	// Vistas
	// ------------------------------------------------------------------

	private void mostrarLog(boolean activar) {
		modoLogActivo = activar;
		if (activar)
			modoPushActivo = false;
		aplicarVisibilidadVistas();
		if (activar)
			refrescarLog(true);
		else if (!modoPushActivo)
			refrescarTodo();
	}

	/** Historial local de anuncios push. No sustituye al log de ejecucion ni al pull KVS. */
	private void mostrarPush(boolean activar) {
		modoPushActivo = activar;
		if (activar)
			modoLogActivo = false;
		aplicarVisibilidadVistas();
		if (activar)
			refrescarPush(true);
		else if (!modoLogActivo)
			refrescarTodo();
	}

	private void aplicarVisibilidadVistas() {
		if (vistaLog != null)
			vistaLog.setVisibility(modoLogActivo ? View.VISIBLE : View.GONE);
		if (vistaPush != null)
			vistaPush.setVisibility(modoPushActivo ? View.VISIBLE : View.GONE);
		if (vistaPrincipal != null)
			vistaPrincipal.setVisibility((modoLogActivo || modoPushActivo) ? View.GONE : View.VISIBLE);
	}

	private void refrescarTodo() {
		refrescarDispositivoSeleccionado();
		refrescarListaDispositivos();
		refrescarResultado();
	}

	private void refrescarLog(boolean alFinal) {
		if (txtLog == null)
			return;
		txtLog.setText(LogStore.snapshot());
		if (alFinal && scrollLog != null) {
			scrollLog.post(new Runnable() {
				@Override
				public void run() {
					scrollLog.fullScroll(View.FOCUS_DOWN);
				}
			});
		}
	}

	private void refrescarPush(boolean alFinal) {
		if (txtPush == null)
			return;
		txtPush.setText(PushStore.obtenerTextoCompleto(this));
		if (alFinal && scrollPush != null) {
			scrollPush.post(new Runnable() {
				@Override
				public void run() {
					scrollPush.fullScroll(View.FOCUS_DOWN);
				}
			});
		}
	}

	private void refrescarResultado() {
		if (txtResultado == null)
			return;
		String r = LogStore.getResultado();
		txtResultado.setText(r.length() == 0 ? "Sin resultados todavia." : r);
		if (r.length() > 0 && !resultadoVisible) {
			alternarVisibilidadResultado(true);
		}
	}

	private void refrescarDispositivoSeleccionado() {
		DeviceStore.BleDeviceConfig d = DeviceStore.getSelected(this);
		if (d == null) {
			txtDispositivo.setText("Ninguno");
			txtDispositivoInfo.setText("Anade un dispositivo al final de la pantalla.");
		} else {
			txtDispositivo.setText(d.id);
			String clave = (d.pass != null && d.pass.length() > 0) ? "con clave" : "sin clave";
			txtDispositivoInfo.setText(d.mac + "  -  usuario " + d.user + "  -  " + clave);
		}
	}

	private void refrescarListaDispositivos() {
		listaDispositivos.removeAllViews();
		List<DeviceStore.BleDeviceConfig> devices = DeviceStore.getAllDevices(this);
		DeviceStore.BleDeviceConfig sel = DeviceStore.getSelected(this);
		if (devices.isEmpty()) {
			TextView vacio = new TextView(this);
			vacio.setText("(Ningun dispositivo guardado todavia)");
			vacio.setPadding(0, 8, 0, 8);
			listaDispositivos.addView(vacio);
			return;
		}
		for (final DeviceStore.BleDeviceConfig dev : devices) {
			boolean seleccionado = sel != null && sel.id.equalsIgnoreCase(dev.id);

			LinearLayout fila = new LinearLayout(this);
			fila.setOrientation(LinearLayout.HORIZONTAL);
			fila.setPadding(0, 2, 0, 2);
			if (seleccionado)
				fila.setBackgroundColor(Color.parseColor("#E3F2FD"));

			Button btn = new Button(this);
			String clave = (dev.pass != null && dev.pass.length() > 0) ? "  [con clave]" : "";
			btn.setText((seleccionado ? "\u25B6 " : "") + dev.id + "\n" + dev.mac + clave);
			btn.setTransformationMethod(null);
			btn.setTypeface(null, seleccionado ? Typeface.BOLD : Typeface.NORMAL);
			btn.setOnClickListener(new View.OnClickListener() {
				@Override
				public void onClick(View v) {
					DeviceStore.setSelectedId(MainActivity.this, dev.id);
					refrescarDispositivoSeleccionado();
					refrescarListaDispositivos();
				}
			});
			fila.addView(btn, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

			Button editar = new Button(this);
			editar.setText("Editar");
			editar.setOnClickListener(new View.OnClickListener() {
				@Override
				public void onClick(View v) {
					mostrarDialogoDispositivo(dev);
				}
			});
			fila.addView(editar, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
					LinearLayout.LayoutParams.WRAP_CONTENT));

			listaDispositivos.addView(fila);
		}
	}

	// ------------------------------------------------------------------
	// Alta, edicion y baja de dispositivos
	// ------------------------------------------------------------------

	private void mostrarDialogoDispositivo(final DeviceStore.BleDeviceConfig existente) {
		View v = getLayoutInflater().inflate(R.layout.dialog_dispositivo, null);
		final EditText eId = (EditText) v.findViewById(R.id.dlgId);
		final EditText eMac = (EditText) v.findViewById(R.id.dlgMac);
		final EditText eUser = (EditText) v.findViewById(R.id.dlgUser);
		final EditText ePass = (EditText) v.findViewById(R.id.dlgPass);
		if (existente != null) {
			eId.setText(existente.id);
			eMac.setText(existente.mac);
			eUser.setText(existente.user);
			ePass.setText(existente.pass);
		}

		AlertDialog.Builder b = new AlertDialog.Builder(this)
				.setTitle(existente == null ? "Anadir dispositivo" : "Editar dispositivo")
				.setView(v)
				.setPositiveButton("Guardar", null)
				.setNegativeButton("Cancelar", null);
		if (existente != null)
			b.setNeutralButton("Eliminar", null);
		final AlertDialog d = b.create();
		d.setOnShowListener(new DialogInterface.OnShowListener() {
			@Override
			public void onShow(DialogInterface dialog) {
				d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(new View.OnClickListener() {
					@Override
					public void onClick(View view) {
						String id = eId.getText().toString().trim();
						String mac = eMac.getText().toString().trim().toUpperCase();
						if (id.length() == 0 || mac.length() == 0) {
							Toast.makeText(MainActivity.this, "El ID y la MAC son obligatorios", Toast.LENGTH_SHORT).show();
							return;
						}
						if (existente != null && !existente.id.equalsIgnoreCase(id)) {
							DeviceStore.deleteDevice(MainActivity.this, existente.id);
						}
						DeviceStore.saveDevice(MainActivity.this, new DeviceStore.BleDeviceConfig(id, mac,
								eUser.getText().toString().trim(), ePass.getText().toString()));
						DeviceStore.setSelectedId(MainActivity.this, id);
						LogStore.anotar("Guardado ID=" + id + " MAC=" + mac);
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

	// ------------------------------------------------------------------
	// Envio de ordenes (por el mismo camino que usa Automagic)
	// ------------------------------------------------------------------

	private DeviceStore.BleDeviceConfig dispositivoActual() {
		DeviceStore.BleDeviceConfig d = DeviceStore.getSelected(this);
		if (d == null) {
			Toast.makeText(this, "Selecciona o anade un dispositivo", Toast.LENGTH_SHORT).show();
		}
		return d;
	}

	/** 
	 * Envia una orden al Shelly seleccionado y muestra feedback visual inmediato
	 * para que el usuario sepa que la conexion BLE esta en marcha.
	 */
	/** pares = clave1, valor1, clave2, valor2... */
	private void enviarComando(String cmd, String... pares) {
		try {
			DeviceStore.BleDeviceConfig d = dispositivoActual();
			if (d == null)
				return;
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
			
			// Feedback visual inmediato antes de abrir la conexion GATT (que tarda ~2 segundos)
			LogStore.setResultado("Conectando por BLE con " + d.id + " (" + cmd + ")...");
			refrescarResultado();

			Intent intent = new Intent(this, BleReceiver.class);
			intent.setAction(BleReceiver.ACTION_SEND);
			intent.putExtra("id", d.id);
			intent.putExtra("mac", d.mac);
			intent.putExtra("cmd", cmd);
			for (int i = 0; i + 1 < pares.length; i += 2) {
				intent.putExtra(pares[i], pares[i + 1]);
			}
			BleReceiver.ejecutarOrden(this, intent);
		} catch (Throwable e) {
			mostrarError(e);
		}
	}

	/**
	 * Comprueba si tenemos los permisos necesarios segun la version de Android del telefono.
	 * En versiones antiguas (Android 4.3 a 5.1) los permisos se conceden al instalar la app.
	 */
	private boolean permisosConcedidos() {
		// En Android 12 (API 31) o superior es obligatorio tener BLUETOOTH_CONNECT
		if (Build.VERSION.SDK_INT >= 31) {
			boolean btOk = checkSelfPermission("android.permission.BLUETOOTH_CONNECT") == PackageManager.PERMISSION_GRANTED;
			if (!btOk) return false;
		}
		// En Android 13 (API 33) o superior, las notificaciones del monitor requieren permiso explicito.
		// En Android 12 o inferior este permiso no existe y las notificaciones funcionan por defecto.
		if (Build.VERSION.SDK_INT >= 33) {
			boolean notifOk = checkSelfPermission("android.permission.POST_NOTIFICATIONS") == PackageManager.PERMISSION_GRANTED;
			if (!notifOk) return false;
		}
		return true;
	}

	/**
	 * Pide en tiempo de ejecucion solo los permisos que soporta la version actual de Android,
	 * evitando errores en dispositivos antiguos.
	 */
	private void pedirPermisos() {
		try {
			if (Build.VERSION.SDK_INT >= 33) {
				// Android 13+: Bluetooth moderno + Ubicacion + Notificaciones
				requestPermissions(new String[]{
						"android.permission.BLUETOOTH_CONNECT",
						"android.permission.BLUETOOTH_SCAN",
						"android.permission.ACCESS_FINE_LOCATION",
						"android.permission.POST_NOTIFICATIONS"
				}, 100);
				Toast.makeText(this, "Solicitando permisos (Bluetooth y Notificaciones)...", Toast.LENGTH_SHORT).show();
			} else if (Build.VERSION.SDK_INT >= 31) {
				// Android 12: Bluetooth moderno + Ubicacion
				requestPermissions(new String[]{
						"android.permission.BLUETOOTH_CONNECT",
						"android.permission.BLUETOOTH_SCAN",
						"android.permission.ACCESS_FINE_LOCATION"
				}, 100);
				Toast.makeText(this, "Solicitando permisos de Bluetooth...", Toast.LENGTH_SHORT).show();
			} else if (Build.VERSION.SDK_INT >= 23) {
				// Android 6 a 11: Solo necesitan Ubicacion para el escaneo BLE
				requestPermissions(new String[]{
						"android.permission.ACCESS_FINE_LOCATION"
				}, 100);
				Toast.makeText(this, "Solicitando permiso de ubicacion para BLE...", Toast.LENGTH_SHORT).show();
			} else {
				// Android 4.3 a 5.1: Permisos activos desde la instalacion
				Toast.makeText(this, "Permisos activos por defecto en esta version", Toast.LENGTH_SHORT).show();
			}
		} catch (Throwable e) {
			mostrarError(e);
		}
	}

	// ------------------------------------------------------------------
	// Ajustes del dispositivo
	// ------------------------------------------------------------------

	private void mostrarMenuAjustes() {
		if (dispositivoActual() == null)
			return;
		final String[] items = {
				"Ver ajustes del rele",
				"Ver ajustes de LEDs y boton",
				"Nombre del dispositivo...",
				"LEDs: modo...",
				"LEDs: brillo...",
				"LEDs: modo noche...",
				"Boton fisico...",
				"Apagado automatico...",
				"Encendido automatico...",
				"Estado al arrancar...",
				"Limite de potencia...",
				"Estado del Wi-Fi",
				"Estado del sistema",
				"Buscar actualizaciones",
				"Reiniciar contadores de energia",
				"Reiniciar el dispositivo"
		};
		new AlertDialog.Builder(this)
				.setTitle("Ajustes del dispositivo")
				.setItems(items, new DialogInterface.OnClickListener() {
					@Override
					public void onClick(DialogInterface dialog, int which) {
						accionAjuste(which);
					}
				})
				.setNegativeButton("Cerrar", null)
				.show();
	}

	private void accionAjuste(int which) {
		switch (which) {
			case 0:
				enviarComando("switch_config");
				break;
			case 1:
				enviarComando("leds_config");
				break;
			case 2:
				pedirTexto("Nombre del dispositivo", "Nombre", InputType.TYPE_CLASS_TEXT, "", new AlTexto() {
					@Override
					public void ok(String v) {
						enviarComando("set_name", "value", v);
					}
				});
				break;
			case 3:
				pedirOpcion("LEDs: modo",
						new String[]{"Segun consumo (power)", "Segun estado del rele (switch)", "Apagados (off)"},
						new String[]{"power", "switch", "off"}, "led_mode");
				break;
			case 4:
				pedirTexto("LEDs: brillo (0-100)", "0 a 100", InputType.TYPE_CLASS_NUMBER, "100", new AlTexto() {
					@Override
					public void ok(String v) {
						enviarComando("led_brightness", "value", v);
					}
				});
				break;
			case 5:
				pedirOpcion("LEDs: modo noche",
						new String[]{"Activar", "Desactivar"},
						new String[]{"true", "false"}, "night_mode");
				break;
			case 6:
				pedirOpcion("Boton fisico",
						new String[]{"Enciende/apaga el rele (momentary)", "Desconectado del rele (detached)"},
						new String[]{"momentary", "detached"}, "button_mode");
				break;
			case 7:
				pedirTexto("Apagado automatico", "Segundos (0 = desactivar)", InputType.TYPE_CLASS_NUMBER, "0", new AlTexto() {
					@Override
					public void ok(String v) {
						enviarComando("auto_off", "seconds", v);
					}
				});
				break;
			case 8:
				pedirTexto("Encendido automatico", "Segundos (0 = desactivar)", InputType.TYPE_CLASS_NUMBER, "0", new AlTexto() {
					@Override
					public void ok(String v) {
						enviarComando("auto_on", "seconds", v);
					}
				});
				break;
			case 9:
				pedirOpcion("Estado al arrancar",
						new String[]{"Apagado (off)", "Encendido (on)", "Recordar el ultimo (restore_last)", "Segun el boton (match_input)"},
						new String[]{"off", "on", "restore_last", "match_input"}, "initial_state");
				break;
			case 10:
				pedirTexto("Limite de potencia", "Vatios", InputType.TYPE_CLASS_NUMBER, "", new AlTexto() {
					@Override
					public void ok(String v) {
						enviarComando("power_limit", "value", v);
					}
				});
				break;
			case 11:
				enviarComando("wifi_status");
				break;
			case 12:
				enviarComando("sys_status");
				break;
			case 13:
				enviarComando("check_update");
				break;
			case 14:
				confirmar("Poner a cero los contadores de energia?", new Runnable() {
					@Override
					public void run() {
						enviarComando("reset_counters");
					}
				});
				break;
			case 15:
				confirmar("Reiniciar el dispositivo? Se perdera la conexion unos segundos.", new Runnable() {
					@Override
					public void run() {
						enviarComando("reboot");
					}
				});
				break;
		}
	}

	private void pedirOpcion(String titulo, String[] etiquetas, final String[] valores, final String cmd) {
		new AlertDialog.Builder(this)
				.setTitle(titulo)
				.setItems(etiquetas, new DialogInterface.OnClickListener() {
					@Override
					public void onClick(DialogInterface dialog, int which) {
						enviarComando(cmd, "value", valores[which]);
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
					@Override
					public void onClick(DialogInterface dialog, int which) {
						alAceptar.run();
					}
				})
				.setNegativeButton("No", null)
				.show();
	}

	private void exportarDispositivos() {
		try {
			Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
			i.addCategory(Intent.CATEGORY_OPENABLE);
			i.setType("application/json");
			i.putExtra(Intent.EXTRA_TITLE, "bleconnector_dispositivos.json");
			startActivityForResult(i, REQ_EXPORTAR);
		} catch (Throwable e) {
			mostrarError(e);
		}
	}

	private void importarDispositivos() {
		try {
			Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
			i.addCategory(Intent.CATEGORY_OPENABLE);
			i.setType("*/*");
			startActivityForResult(i, REQ_IMPORTAR);
		} catch (Throwable e) {
			mostrarError(e);
		}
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
				// la pila BLE tarda un poco en estar lista
				txtResultado.postDelayed(new Runnable() {
					@Override
					public void run() {
						enviarComando(c, p);
					}
				}, 1500);
			} else {
				Toast.makeText(this, "Bluetooth sin activar: orden cancelada", Toast.LENGTH_LONG).show();
			}
			return;
		}
		
		if (resultCode != RESULT_OK || data == null || data.getData() == null)
			return;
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
				while ((leidos = is.read(buf)) > 0) {
					bos.write(buf, 0, leidos);
				}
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
	// Ayuda, portapapeles y errores
	// ------------------------------------------------------------------

	private void mostrarAyuda() {
		ScrollView sv = new ScrollView(this);
		TextView tv = new TextView(this);
		tv.setText(ShellyCommands.AYUDA + "\nPaquete de esta app: " + getPackageName());
		tv.setTypeface(Typeface.MONOSPACE);
		tv.setTextSize(12);
		tv.setPadding(24, 16, 24, 16);
		tv.setTextIsSelectable(true);
		sv.addView(tv);
		new AlertDialog.Builder(this)
				.setTitle("Intents para Automagic")
				.setView(sv)
				.setPositiveButton("Cerrar", null)
				.setNeutralButton("Copiar", new DialogInterface.OnClickListener() {
					@Override
					public void onClick(DialogInterface dialog, int which) {
						copiarAlPortapapeles("ayuda", ShellyCommands.AYUDA, "Ayuda copiada");
					}
				})
				.show();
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
		} catch (Throwable ignored) {
		}
	}
}
