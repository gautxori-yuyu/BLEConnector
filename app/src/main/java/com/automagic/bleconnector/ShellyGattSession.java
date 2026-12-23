package com.automagic.bleconnector;

import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothProfile;
import android.os.Build;

import org.json.JSONObject;

import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.Charset;

/**
 * Transporte GATT del RPC Shelly (extraido de BleReceiver, misma logica).
 * Conexion, MTU, escritura por trozos, reintentos y lectura de la respuesta.
 * La cola de ordenes sigue en BleReceiver. La firma del 401, en ShellyRpcAuth.
 */
public final class ShellyGattSession {

	private ShellyGattSession() {}

	// =========================================================================
	// GESTION CENTRALIZADA DE TEMPORIZADORES (Unifica todos los postDelayed)
	// =========================================================================

	/**
	 * Programa una tarea retardada en el hilo principal asociada a la sesion.
	 * Cancela cualquier temporizador previo pendiente para evitar solapamientos.
	 */
	private static void programarTarea(final BleReceiver.Sesion s, long retrasoMs, final Runnable accion) {
		if (s == null) return;
		cancelarTareaPendiente(s);

		s.tareaReintento = new Runnable() {
			@Override
			public void run() {
				s.tareaReintento = null;
				if (BleReceiver.sesion == s && s.conectada) {
					accion.run();
				}
			}
		};
		BleReceiver.main().postDelayed(s.tareaReintento, retrasoMs);
	}

	/** Cancela cualquier temporizador pendiente de la sesion. */
	static void cancelarTareaPendiente(BleReceiver.Sesion s) {
		if (s != null && s.tareaReintento != null) {
			BleReceiver.main().removeCallbacks(s.tareaReintento);
			s.tareaReintento = null;
		}
	}
	// =========================================================================
	// CALLBACKS DEL SISTEMA BLUETOOTH GATT
	// =========================================================================

	static final BluetoothGattCallback CALLBACK = new BluetoothGattCallback() {

		@Override
		public void onConnectionStateChange(BluetoothGatt gatt, int status, int newState) {
			BleReceiver.Sesion s = BleReceiver.sesion;
			if (s == null || (s.gatt != null && s.gatt != gatt)) return;

			BleReceiver.trazar(s.ctx, "Conexion status=" + status + " estado=" + newState, false);

			if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
				s.conectada = true;
				s.gatt = gatt;
				BleReceiver.trazar(s.ctx, "Conectado. Descubriendo servicios...", false);
				gatt.discoverServices();
			} else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
				boolean pendientes = s.ocupada || s.actual != null || !s.cola.isEmpty();
				s.conectada = false;
				cancelarTareaPendiente(s);

				if (s.gatt == gatt) {
					s.gatt = null;
					try { gatt.close(); } catch (Throwable ignored) {}
				}

				if (pendientes) {
					if (s.avisoVinculo) {
						BleReceiver.trazar(s.ctx, "Cierre al renovar el emparejamiento (status=" + status + ")", false);
					} else {
						BleReceiver.trazar(s.ctx, "Conexion cerrada status=" + status + " estado=" + newState, false);
						BleReceiver.fallarTodo(s, status == 19
								? "El Shelly ha cortado la conexion. Si acabas de actualizarlo, olvida el emparejamiento en Ajustes, Bluetooth, y pulsa otra vez."
								: "Se ha perdido la conexion con el Shelly. Pulsa otra vez.");
					}
				} else {
					s.ocupada = false;
				}
			} else if (status != BluetoothGatt.GATT_SUCCESS) {
				BleReceiver.trazar(s.ctx, "Error de conexion GATT status=" + status, false);
				BleReceiver.fallarTodo(s, "No he podido conectar con el Shelly. Acercate al enchufe y pulsa otra vez.");
			}
		}

		@Override
		public void onServicesDiscovered(final BluetoothGatt gatt, int status) {
			final BleReceiver.Sesion s = BleReceiver.sesion;
			if (s == null || s.gatt != gatt) return;

			BleReceiver.trazar(s.ctx, "onServicesDiscovered: status=" + status, false);

			if (status != BluetoothGatt.GATT_SUCCESS) {
				BleReceiver.fallarTodo(s, "El Shelly no ha respondido al conectar. Pulsa otra vez.");
				return;
			}
			if (!"shelly".equalsIgnoreCase(s.mode)) {
				BleReceiver.fallarTodo(s, "Modo no soportado: " + s.mode);
				return;
			}
			if (gatt.getService(BleReceiver.SHELLY_SERVICE) == null) {
				BleReceiver.fallarTodo(s, "No esta el servicio RPC del Shelly");
				return;
			}

			final Runnable pasoPedirMtu = new Runnable() {
				@Override
				public void run() {
					pedirMtu(gatt, s);
				}
			};

			try {
				int bond = gatt.getDevice().getBondState();
				BleReceiver.trazar(s.ctx, "Vinculo=" + bond + " (12=vinculado)", false);

				if (BleReceiver.FORZAR_EMPAREJAMIENTO && bond != BluetoothDevice.BOND_BONDED) {
					BleReceiver.emparejar(s.ctx, gatt.getDevice(), new Runnable() {
						@Override
						public void run() {
							programarTarea(s, 500, pasoPedirMtu);
						}
					});
					return;
				}
			} catch (SecurityException se) {
				BleReceiver.fallarTodo(s, "Falta permiso Bluetooth: " + se.getMessage());
				return;
			}

			BleReceiver.trazar(s.ctx, "Esperando 500ms estabilizacion enlace cifrado...", false);
			programarTarea(s, 500, pasoPedirMtu);
		}

		@Override
		public void onMtuChanged(BluetoothGatt gatt, int mtu, int status) {
			BleReceiver.Sesion s = BleReceiver.sesion;
			if (s == null || s.gatt != gatt || !s.esperandoMtu) return;

			s.esperandoMtu = false;
			s.mtu = (status == BluetoothGatt.GATT_SUCCESS && mtu >= 23) ? mtu : 23;
			BleReceiver.trazar(s.ctx, "MTU=" + s.mtu + " status=" + status, false);
			habilitarNotificacionesYArrancar(gatt, s);
		}

		@Override
		public void onDescriptorWrite(BluetoothGatt gatt, BluetoothGattDescriptor descriptor, int status) {
			BleReceiver.Sesion s = BleReceiver.sesion;
			if (s == null || s.gatt != gatt) return;

			BleReceiver.trazar(s.ctx, "Descriptor RX_CTL escrito (status=" + status + ")", false);

			if (status != BluetoothGatt.GATT_SUCCESS) {
				// 3 con el telefono ya "vinculado" es el emparejamiento viejo, no un fallo del comando.
				if (status == 3 || status == 5 || status == 8 || status == 15) {
					BleReceiver.renovarVinculo(s, gatt);
					return;
				}
				BleReceiver.fallarTodo(s, "No he podido preparar la conexion con el Shelly. Pulsa otra vez.");
				return;
			}

			empezarEnvio(s);
		}

		@Override
		public void onCharacteristicWrite(BluetoothGatt gatt, BluetoothGattCharacteristic characteristic, int status) {
			final BleReceiver.Sesion s = BleReceiver.sesion;
			if (s == null || s.gatt != gatt) return;

			if (status != BluetoothGatt.GATT_SUCCESS) {
				manejarFalloEscritura(gatt, s, characteristic, status);
				return;
			}

			if (!s.ctlEnviado) {
				s.ctlEnviado = true;
				BleReceiver.trazar(s.ctx, "TX_CTL escrito OK. Enviando JSON en bloques...", false);
				enviarSiguienteTrozoShelly(gatt);
			} else if (s.datos != null && s.offset < s.datos.length) {
				enviarSiguienteTrozoShelly(gatt);
			} else {
				BleReceiver.trazar(s.ctx, "JSON enviado. Leo la respuesta del Shelly", false);
				s.lecturasVacias = 0;
				s.respuestaLista = false;
				pedirRespuesta(s, 0);
			}
		}

		@Override
		public void onCharacteristicChanged(BluetoothGatt gatt, BluetoothGattCharacteristic characteristic) {
			BleReceiver.Sesion s = BleReceiver.sesion;
			if (s == null || s.gatt != gatt || s.respuestaLista) return;

			// La respuesta se lee por sondeo de RX_CTL: leer tambien aqui provocaria
			// dos lecturas GATT simultaneas, que Android no admite.
			if (BleReceiver.SHELLY_RX_CTL.equals(characteristic.getUuid())) {
				BleReceiver.trazar(s.ctx, "Notificacion RX_CTL (la respuesta se lee por sondeo)", false);
			}
		}

		@Override
		public void onCharacteristicRead(BluetoothGatt gatt, BluetoothGattCharacteristic characteristic, int status) {
			BleReceiver.Sesion s = BleReceiver.sesion;
			if (s == null || s.gatt != gatt || s.respuestaLista) return;

			if (status != BluetoothGatt.GATT_SUCCESS) {
				s.lecturasVacias++;
				BleReceiver.trazar(s.ctx, "Lectura status=" + status + " (intento " + s.lecturasVacias + ")", false);
				if (s.lecturasVacias < 20) {
					pedirRespuesta(s, s.lecturasVacias);
				} else {
					BleReceiver.fin(s, "Sin respuesta del Shelly (lectura status=" + status + ")");
				}
				return;
			}

			if (BleReceiver.SHELLY_RX_CTL.equals(characteristic.getUuid())) {
				procesarLongitudRx(gatt, s, characteristic.getValue());
			} else if (BleReceiver.SHELLY_DATA.equals(characteristic.getUuid())) {
				procesarTrozoRx(gatt, s, characteristic);
			}
		}
	};
	// =========================================================================
	// FASES DE CONEXION, MTU Y NOTIFICACIONES
	// =========================================================================

	static void pedirMtu(final BluetoothGatt gatt, final BleReceiver.Sesion s) {
		s.mtu = 23;

		if (Build.VERSION.SDK_INT >= 21 && gatt.requestMtu(185)) {
			s.esperandoMtu = true;
			BleReceiver.trazar(s.ctx, "Pido MTU 185", false);
			programarTarea(s, 800, new Runnable() {
				@Override
				public void run() {
					if (BleReceiver.sesion != s || !s.esperandoMtu) return;
					s.esperandoMtu = false;
					BleReceiver.trazar(s.ctx, "MTU sin cambio, uso 23", false);
					habilitarNotificacionesYArrancar(gatt, s);
				}
			});
			return;
		}

		habilitarNotificacionesYArrancar(gatt, s);
	}

	static void habilitarNotificacionesYArrancar(BluetoothGatt gatt, BleReceiver.Sesion s) {
		if (BleReceiver.sesion != s || !s.conectada) return;

		BluetoothGattService srv = gatt.getService(BleReceiver.SHELLY_SERVICE);
		if (srv == null) {
			empezarEnvio(s);
			return;
		}

		BluetoothGattCharacteristic rxCtl = srv.getCharacteristic(BleReceiver.SHELLY_RX_CTL);
		if (rxCtl != null) {
			try {
				gatt.setCharacteristicNotification(rxCtl, true);
				BluetoothGattDescriptor desc = rxCtl.getDescriptor(BleReceiver.CCCD_UUID);
				if (desc != null) {
					desc.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
					if (gatt.writeDescriptor(desc)) {
						BleReceiver.trazar(s.ctx, "Habilitando notificaciones RX_CTL", false);
						return;
					}
				}
			} catch (Throwable t) {
				BleReceiver.trazar(s.ctx, "No pude habilitar notificaciones: " + t.getMessage(), false);
			}
		}

		empezarEnvio(s);
	}

	// =========================================================================
	// ENVIO DE PETICION RPC (LONGITUD + TROZOS JSON)
	// =========================================================================

	static void empezarEnvio(BleReceiver.Sesion s) {
		synchronized (BleReceiver.LOCK) {
			if (s.envioArrancado || BleReceiver.sesion != s || !s.conectada) return;
			s.envioArrancado = true;
			s.esperandoMtu = false;
		}
		prepararEnvio(s);
		escribirLongitudShelly();
	}

	static void prepararEnvio(BleReceiver.Sesion s) {
		s.offset = 0;
		s.ctlEnviado = false;
		s.reintentos = 0;
		s.ocupada = true;
		s.respuestaLista = false;
		s.lecturasVacias = 0;
		s.expectedRxLen = 0;
		s.rxBuffer.reset();
		s.inicio = System.currentTimeMillis();
	}

	static void escribirLongitudShelly() {
		BleReceiver.Sesion s = BleReceiver.sesion;
		if (s == null || s.gatt == null || s.datos == null) return;

		BluetoothGattService service = s.gatt.getService(BleReceiver.SHELLY_SERVICE);
		BluetoothGattCharacteristic txCtl = service != null ? service.getCharacteristic(BleReceiver.SHELLY_TX_CTL) : null;
		if (txCtl == null) {
			BleReceiver.fin(s, "No esta TX_CTL");
			return;
		}

		byte[] lenBytes = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(s.datos.length).array();
		BleReceiver.trazar(s.ctx, "Escribo longitud " + s.datos.length + " (MTU " + s.mtu
				+ ", props TX=" + txCtl.getProperties() + ")", false);

		if (!escribir(s.gatt, txCtl, lenBytes)) {
			reintentarEscritura(s, "No acepto la longitud");
		}
	}

	static void enviarSiguienteTrozoShelly(BluetoothGatt gatt) {
		BleReceiver.Sesion s = BleReceiver.sesion;
		if (s == null || s.datos == null) return;

		BluetoothGattService service = gatt.getService(BleReceiver.SHELLY_SERVICE);
		BluetoothGattCharacteristic dataChar = service != null ? service.getCharacteristic(BleReceiver.SHELLY_DATA) : null;
		if (dataChar == null) {
			BleReceiver.fin(s, "No esta DATA");
			return;
		}

		int max = Math.max(20, s.mtu > 23 ? s.mtu - 3 : 20);
		int chunkSize = Math.min(max, s.datos.length - s.offset);
		if (chunkSize <= 0) return;

		byte[] chunk = new byte[chunkSize];
		System.arraycopy(s.datos, s.offset, chunk, 0, chunkSize);
		s.offset += chunkSize;
		BleReceiver.trazar(s.ctx, "Trozo " + chunkSize + " bytes, van " + s.offset + "/" + s.datos.length, false);

		if (!escribir(gatt, dataChar, chunk)) {
			s.offset = 0;
			s.ctlEnviado = false;
			reintentarEscritura(s, "No acepto el JSON");
		}
	}

	private static void manejarFalloEscritura(BluetoothGatt gatt, BleReceiver.Sesion s,
											  BluetoothGattCharacteristic characteristic, int status) {
		String cual = nombreCaracteristica(characteristic);
		int props = characteristic.getProperties();
		boolean admiteConRespuesta = (props & BluetoothGattCharacteristic.PROPERTY_WRITE) != 0;
		boolean admiteSinRespuesta = (props & BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0;
		// 5/15: hace falta cifrado. 3 con propiedad WRITE (props 8) es vinculo caducado, no el tipo de escritura.
		if ((status == 5 || status == 8 || status == 15 || (status == 3 && admiteConRespuesta)) && s.reintentos < 1) {
			BleReceiver.trazar(s.ctx, "Escritura " + cual + " rechazada status=" + status + " props=" + props, false);
			BleReceiver.renovarVinculo(s, gatt);
			return;
		}

		if (status == 3 && admiteSinRespuesta && !admiteConRespuesta && s.reintentos < 2) {
			s.tipoEscritura = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE;
			reintentarEscritura(s, "Status 3 en " + cual + " sin propiedad WRITE (cambio a NO_RESPONSE)");
			return;
		}

		if (status == 14 && s.reintentos < 5) {
			reintentarEscritura(s, "Status 14 en " + cual);
			return;
		}

		BleReceiver.trazar(s.ctx, "Error escribiendo " + cual + " status=" + status + " props=" + props, false);
		BleReceiver.fallarTodo(s, "El Shelly ha rechazado el envio. Si se repite, olvida el emparejamiento en Ajustes, Bluetooth, y pulsa otra vez.");
	}

	/**
	 * Programa un reintento de escritura guardando la referencia en la sesion.
	 * Si ya habia uno pendiente, lo cancela primero para evitar solapamientos.
	 */
	static void reintentarEscritura(final BleReceiver.Sesion s, String motivo) {
		if (s == null) return;

		if (s.reintentos < 5) {
			s.reintentos++;
			s.offset = 0;
			s.ctlEnviado = false;
			BleReceiver.trazar(s.ctx, motivo + ". Reintento " + s.reintentos + "/5", false);

			programarTarea(s, 400, new Runnable() {
				@Override
				public void run() {
					escribirLongitudShelly();
				}
			});
		} else {
			BleReceiver.fin(s, "Error escribiendo caracteristica tras 5 intentos");
		}
	}

	// =========================================================================
	// LECTURA Y PROCESAMIENTO DE RESPUESTA RPC
	// =========================================================================

	static void pedirRespuesta(final BleReceiver.Sesion s, final int intento) {
		long esperaMs = (intento == 0) ? 250 : 150;
		programarTarea(s, esperaMs, new Runnable() {
			@Override
			public void run() {
				if (!s.ocupada || s.respuestaLista || s.gatt == null) return;
				BluetoothGattService service = s.gatt.getService(BleReceiver.SHELLY_SERVICE);
				BluetoothGattCharacteristic rx = service != null ? service.getCharacteristic(BleReceiver.SHELLY_RX_CTL) : null;
				if (rx != null && s.gatt.readCharacteristic(rx)) return;

				if (intento < 20) {
					pedirRespuesta(s, intento + 1);
				} else {
					BleReceiver.fin(s, "Sin respuesta del Shelly");
				}
			}
		});
	}

	private static void procesarLongitudRx(BluetoothGatt gatt, BleReceiver.Sesion s, byte[] val) {
		int len = (val != null && val.length >= 4) ? ByteBuffer.wrap(val).order(ByteOrder.BIG_ENDIAN).getInt() : 0;

		if (len <= 0) {
			s.lecturasVacias++;
			if (s.lecturasVacias > 20) {
				BleReceiver.fin(s, "Sin respuesta del Shelly");
			} else {
				pedirRespuesta(s, s.lecturasVacias);
			}
			return;
		}

		s.expectedRxLen = len;
		s.rxBuffer.reset();
		s.lecturasVacias = 0;
		BleReceiver.trazar(s.ctx, "Respuesta de " + len + " bytes", false);

		BluetoothGattService service = gatt.getService(BleReceiver.SHELLY_SERVICE);
		BluetoothGattCharacteristic data = service != null ? service.getCharacteristic(BleReceiver.SHELLY_DATA) : null;
		if (data == null || !gatt.readCharacteristic(data)) {
			BleReceiver.fin(s, "No pude leer DATA");
		}
	}

	private static void procesarTrozoRx(BluetoothGatt gatt, BleReceiver.Sesion s, BluetoothGattCharacteristic characteristic) {
		byte[] chunk = characteristic.getValue();

		if (chunk != null && chunk.length > 0) {
			s.rxBuffer.write(chunk, 0, chunk.length);
			s.lecturasVacias = 0;
		} else {
			s.lecturasVacias++;
			if (s.lecturasVacias > 20) {
				BleReceiver.fin(s, "Respuesta incompleta (" + s.rxBuffer.size() + "/" + s.expectedRxLen + " bytes)");
				return;
			}
		}

		if (s.rxBuffer.size() < s.expectedRxLen) {
			if (!gatt.readCharacteristic(characteristic)) {
				BleReceiver.fin(s, "Lectura DATA incompleta");
			}
		} else {
			s.respuestaLista = true;
			procesarRespuestaShelly(gatt, s, new String(s.rxBuffer.toByteArray(), Charset.forName("UTF-8")));
		}
	}

	static void procesarRespuestaShelly(BluetoothGatt gatt, BleReceiver.Sesion s, String respJson) {
		BleReceiver.trazar(s.ctx, "Respuesta: " + BleReceiver.abreviar(respJson, 600), false);

		try {
			JSONObject resp = new JSONObject(respJson);

			if (resp.has("error")) {
				JSONObject err = resp.getJSONObject("error");
				int code = err.optInt("code", 0);
				String msg = err.optString("message", "");

				if (code == 401 && !s.authIntentada && s.pass != null && s.pass.length() > 0) {
					s.authIntentada = true;
					BleReceiver.trazar(s.ctx, "401. Firmo con la clave guardada", false);
					JSONObject authChallenge = new JSONObject(msg);
					String realm = authChallenge.getString("realm");
					Object nonce = authChallenge.get("nonce");
					String signed = ShellyRpcAuth.firmarPeticionShelly(s.originalPayload, s.user, s.pass, realm, nonce, 1);
					s.datos = signed.getBytes(Charset.forName("UTF-8"));
					prepararEnvio(s);
					escribirLongitudShelly();
					return;
				}

				BleReceiver.terminarOrden(s, false, code, "Shelly error " + code + ": " + BleReceiver.abreviar(msg, 300), null);
				return;
			}

			BleReceiver.terminarOrden(s, true, 0, null, resp.opt("result"));
		} catch (Exception e) {
			BleReceiver.fin(s, "Respuesta no valida (" + e + "): " + BleReceiver.abreviar(respJson, 300));
		}
	}

	// =========================================================================
	// UTILIDADES DE ESCRITURA GATT
	// =========================================================================

	static boolean escribir(BluetoothGatt gatt, BluetoothGattCharacteristic ch, byte[] value) {
		byte[] copia = new byte[value.length];
		System.arraycopy(value, 0, copia, 0, value.length);
		int tipo = tipoEscritura(ch);
		ch.setWriteType(tipo);

		if (Build.VERSION.SDK_INT >= 33) {
			try {
				Method m = BluetoothGatt.class.getMethod("writeCharacteristic",
						BluetoothGattCharacteristic.class, byte[].class, int.class);
				Object r = m.invoke(gatt, ch, copia, Integer.valueOf(tipo));
				if (r instanceof Integer) {
					return ((Integer) r).intValue() == 0;
				}
			} catch (Throwable ignored) {}
		}

		ch.setValue(copia);
		try {
			return gatt.writeCharacteristic(ch);
		} catch (SecurityException se) {
			return false;
		}
	}

	/** Firmware antiguo: write con respuesta. El nuevo a veces solo anuncia write-no-response; el otro da status 3. */
	static int tipoEscritura(BluetoothGattCharacteristic ch) {
		BleReceiver.Sesion s = BleReceiver.sesion;
		if (s != null && s.tipoEscritura != 0) return s.tipoEscritura;

		int p = ch.getProperties();
		boolean conRespuesta = (p & BluetoothGattCharacteristic.PROPERTY_WRITE) != 0;
		boolean sinRespuesta = (p & BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0;
		if (sinRespuesta && !conRespuesta) {
			return BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE;
		}
		return BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT;
	}

	static String nombreCaracteristica(BluetoothGattCharacteristic ch) {
		if (ch == null || ch.getUuid() == null) return "?";
		if (ch.getUuid().equals(BleReceiver.SHELLY_TX_CTL)) return "TX_CTL";
		if (ch.getUuid().equals(BleReceiver.SHELLY_DATA)) return "DATA";
		if (ch.getUuid().equals(BleReceiver.SHELLY_RX_CTL)) return "RX_CTL";
		return ch.getUuid().toString();
	}
}
