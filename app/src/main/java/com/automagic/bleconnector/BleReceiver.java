package com.automagic.bleconnector;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothProfile;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.Charset;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.UUID;

public class BleReceiver extends BroadcastReceiver {

    private static final String TAG = "BLEConnector";

    private static final UUID SHELLY_SERVICE = new UUID(0x5f6d4f535f525043L, 0x5f5356435f49445fL);
    private static final UUID SHELLY_DATA    = new UUID(0x5f6d4f535f525043L, 0x5f646174615f5f5fL);
    private static final UUID SHELLY_TX_CTL  = new UUID(0x5f6d4f535f525043L, 0x5f74785f63746c5fL);
    private static final UUID SHELLY_RX_CTL  = new UUID(0x5f6d4f535f525043L, 0x5f72785f63746c5fL);
    private static final UUID CCCD_UUID      = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    private static final boolean FORZAR_EMPAREJAMIENTO = true;

    public static final String ACTION_SEND = "com.automagic.bleconnector.SEND";
    public static final String ACTION_RESULT = "com.automagic.bleconnector.RESULT";
    public static final String ACTION_SYNC_AND_FETCH = "com.automagic.bleconnector.SYNC_AND_FETCH_LOG";
    private static final String ACTION_LOG = "com.automagic.bleconnector.LOG";
    private static final int MAX_COLA = 20;
    private static final long TIEMPO_MAX_ORDEN_MS = 15000;

    private static final Object LOCK = new Object();
    private static Handler MAIN;
    private static Sesion sesion;
    private static BroadcastReceiver vinculoReceiver;

    /** Una orden pendiente o en curso, con los datos para devolver el resultado. */
    private static class Orden {
        String payload;
        byte[] datos;
        String reqId;
        String cmd;
        String devId;
        String mac;
        boolean reply;
        String replyPkg;
        boolean agruparLog;
    }

    private static class Sesion {
        BluetoothGatt gatt;
        String mac;
        String user;
        String pass;
        Orden actual;
        ArrayDeque<Orden> cola = new ArrayDeque<Orden>();
        String originalPayload;
        byte[] datos;
        int offset;
        boolean ctlEnviado;
        boolean conectada;
        boolean ocupada;
        boolean authIntentada;
        boolean esperandoMtu;
        boolean envioArrancado;
        boolean respuestaLista;
        int mtu = 23;
        int expectedRxLen;
        int lecturasVacias;
        ByteArrayOutputStream rxBuffer = new ByteArrayOutputStream();
        StringBuilder bufferLogRemoto = new StringBuilder();
        int reintentos;
        long inicio;
        Context ctx;
        String mode;
    }

    private static Handler main() {
        if (MAIN == null) {
            MAIN = new Handler(Looper.getMainLooper());
        }
        return MAIN;
    }

    @Override
    public void onReceive(final Context context, Intent intent) {
        if (intent == null) return;
        if (ACTION_SYNC_AND_FETCH.equals(intent.getAction())) {
            sincronizarYLeerLog(context, intent.getStringExtra("mac"));
        } else {
            ejecutarOrden(context, intent);
        }
    }

    /** Encola reloj, componente virtual text:200 y KVS log_xiaomi en la misma sesion GATT. */
    public static void sincronizarYLeerLog(Context context, String mac) {
        if (context == null || mac == null || mac.trim().length() == 0) return;
        encolarRpc(context, mac, "sync_clock", "id_comp", "201");
        encolarRpc(context, mac, "virtual_text", "id_comp", "200");
        encolarRpc(context, mac, "kvs_get", "key", "log_xiaomi");
    }

    private static void encolarRpc(Context context, String mac, String cmd, String extraClave, String extraValor) {
        Intent i = new Intent(context, BleReceiver.class);
        i.setAction(ACTION_SEND);
        i.putExtra("mac", mac);
        i.putExtra("cmd", cmd);
        i.putExtra(extraClave, extraValor);
        i.putExtra("_agrupar_log", true);
        ejecutarOrden(context, i);
    }

    public static void ejecutarOrden(final Context context, Intent intent) {
        if (intent == null || !ACTION_SEND.equals(intent.getAction())) {
            return;
        }
        trazar(context, "onReceive activado", false);

        String idExtra = intent.getStringExtra("id");
        String macExtra = intent.getStringExtra("mac");
        String userExtra = intent.getStringExtra("user");
        String passExtra = intent.getStringExtra("pass");

        DeviceStore.BleDeviceConfig saved = null;
        if (idExtra != null && idExtra.length() > 0) {
            saved = DeviceStore.getDeviceById(context, idExtra);
        } else if (macExtra != null && macExtra.length() > 0) {
            saved = DeviceStore.getDeviceByMac(context, macExtra);
        }

        final String mac = (macExtra != null && macExtra.length() > 0) ? macExtra : (saved != null ? saved.mac : null);
        final String user = (userExtra != null && userExtra.length() > 0) ? userExtra : (saved != null ? saved.user : "admin");
        final String pass = (passExtra != null) ? passExtra : (saved != null ? saved.pass : "");
        String modeExtra = intent.getStringExtra("mode");
        final String mode = (modeExtra != null) ? modeExtra : "shelly";
        final boolean isHex = intent.getBooleanExtra("hex", false);

        final Orden orden = new Orden();
        orden.cmd = ShellyCommands.extra(intent, "cmd");
        orden.reqId = ShellyCommands.extra(intent, "req_id");
        orden.replyPkg = ShellyCommands.extra(intent, "reply_package");
        orden.reply = ShellyCommands.extraBool(intent, "reply", false) || orden.replyPkg != null;
        orden.devId = saved != null ? saved.id : (idExtra != null ? idExtra : "");
        orden.mac = mac;
        orden.agruparLog = intent.getBooleanExtra("_agrupar_log", false);

        String payloadStr = intent.getStringExtra("payload");
        if (payloadStr == null && orden.cmd != null) {
            try {
                payloadStr = ShellyCommands.construir(orden.cmd, intent);
            } catch (Exception e) {
                rechazar(context, orden, "Orden no valida (" + orden.cmd + "): " + e.getMessage());
                return;
            }
        }

        if (mac == null || payloadStr == null) {
            rechazar(context, orden, "Error: dispositivo no encontrado o falta cmd/payload");
            return;
        }
        trazar(context, "Orden " + (orden.cmd != null ? orden.cmd : "payload") + " MAC=" + mac
                + " user=" + user + " clave=" + (pass.length() == 0 ? "no" : "si"), false);

		final BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
		if (adapter == null) {
			rechazar(context, orden, "Error: este dispositivo no tiene Bluetooth");
			return;
		}
		if (!adapter.isEnabled()) {
			if (!intent.getBooleanExtra("_bt_reintento", false) && encenderBluetooth(adapter)) {
				trazar(context, "Bluetooth apagado: lo enciendo y reintento la orden...", false);
				intent.putExtra("_bt_reintento", true);
				esperarBluetooth(context, intent, orden, adapter, 0);
			} else {
				rechazar(context, orden, "Bluetooth apagado y no se ha podido encender");
			}
			return;
		}		
		
        final byte[] dataBytes = isHex ? hexStringToByteArray(payloadStr) : payloadStr.getBytes(Charset.forName("UTF-8"));
        if (dataBytes == null) {
            rechazar(context, orden, "Error: payload hex invalido");
            return;
        }
        orden.payload = payloadStr;
        orden.datos = dataBytes;
        trazar(context, "JSON " + dataBytes.length + " bytes: " + payloadStr, false);

        final BluetoothDevice device;
        try {
            device = adapter.getRemoteDevice(mac.toUpperCase());
        } catch (IllegalArgumentException e) {
            rechazar(context, orden, "MAC invalida (" + mac + ")");
            return;
        }

        synchronized (LOCK) {
            boolean atascada = sesion != null && sesion.ocupada && sesion.inicio > 0
                    && (System.currentTimeMillis() - sesion.inicio) > TIEMPO_MAX_ORDEN_MS;
            if (atascada) {
                trazar(context, "Sesion atascada (>15s). Reiniciando conexion...", false);
            }
            if (!atascada && sesion != null && sesion.gatt != null && mac.equalsIgnoreCase(sesion.mac)) {
                trazar(context, "Reutilizo la sesion con " + mac, false);
                sesion.ctx = context.getApplicationContext();
                sesion.mode = mode;
                sesion.user = user;
                sesion.pass = pass;
                if (sesion.ocupada || !sesion.conectada) {
                    if (sesion.cola.size() >= MAX_COLA) {
                        rechazar(context, orden, "Cola de ordenes llena");
                        return;
                    }
                    sesion.cola.add(orden);
                    trazar(context, "Orden en cola (" + sesion.cola.size() + " pendientes)", false);
                    return;
                }
                iniciarOrden(sesion, orden);
                return;
            }
        }

        final boolean habiaGatt;
        synchronized (LOCK) {
            habiaGatt = sesion != null && sesion.gatt != null;
        }
        cerrarGatt();
        Runnable abrir = new Runnable() {
            @Override
            public void run() {
                abrirConexion(context.getApplicationContext(), device, mac.toUpperCase(), mode, user, pass, orden);
            }
        };
        if (habiaGatt) {
            main().postDelayed(abrir, 600);
        } else {
            abrir.run();
        }
    }

	/** Solo funciona si la app se compila con targetSdk 32 o menos (Android 13+ lo prohibe). */
	@SuppressWarnings("deprecation")
	private static boolean encenderBluetooth(BluetoothAdapter adapter) {
		try {
			return adapter.enable();
		} catch (SecurityException e) {
			return false;
		}
	}

	private static void esperarBluetooth(final Context context, final Intent intent, final Orden orden,
										 final BluetoothAdapter adapter, final int intento) {
		main().postDelayed(new Runnable() {
			@Override
			public void run() {
				if (adapter.isEnabled()) {
					// pausa para que la pila BLE termine de arrancar
					main().postDelayed(new Runnable() {
						@Override
						public void run() {
							ejecutarOrden(context, intent);
						}
					}, 1500);
				} else if (intento < 25) {
					esperarBluetooth(context, intent, orden, adapter, intento + 1);
				} else {
					rechazar(context, orden, "El Bluetooth no se ha encendido (tiempo agotado)");
				}
			}
		}, 400);
	}	
	
    private static void rechazar(Context ctx, Orden o, String mensaje) {
        trazar(ctx, mensaje, true);
        notificarResultado(ctx, o, false, -1, mensaje, null);
    }

    /** Arranca el envio de una orden sobre una conexion ya abierta. */
    private static void iniciarOrden(Sesion s, Orden o) {
        s.actual = o;
        s.originalPayload = o.payload;
        s.datos = o.datos;
        s.authIntentada = false;
        prepararEnvio(s);
        escribirLongitudShelly();
    }

    private static void abrirConexion(Context app, BluetoothDevice device, String mac, String mode, String user, String pass, Orden orden) {
        Sesion nueva;
        synchronized (LOCK) {
            nueva = new Sesion();
            sesion = nueva;
            nueva.mac = mac;
            nueva.user = user;
            nueva.pass = pass;
            nueva.actual = orden;
            nueva.originalPayload = orden.payload;
            nueva.datos = orden.datos;
            nueva.mode = mode;
            nueva.ctx = app;
            nueva.ocupada = true;
            nueva.inicio = System.currentTimeMillis();
        }
        trazar(app, "Abriendo connectGatt hacia " + mac + "...", false);
        try {
            BluetoothGatt gatt;
            if (Build.VERSION.SDK_INT >= 23) {
                gatt = device.connectGatt(app, false, CALLBACK, 2);
            } else {
                gatt = device.connectGatt(app, false, CALLBACK);
            }
            synchronized (LOCK) {
                if (sesion == nueva) nueva.gatt = gatt;
            }
        } catch (SecurityException se) {
            fallarTodo(nueva, "Falta permiso de Bluetooth: " + se.getMessage());
        }
    }

    private static final BluetoothGattCallback CALLBACK = new BluetoothGattCallback() {
        @Override
        public void onConnectionStateChange(BluetoothGatt gatt, int status, int newState) {
            Sesion s = sesion;
            if (s == null || (s.gatt != null && s.gatt != gatt)) return;
            trazar(s.ctx, "Conexion status=" + status + " estado=" + newState, false);
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                s.conectada = true;
                s.gatt = gatt;
                trazar(s.ctx, "Conectado. Descubriendo servicios...", false);
                gatt.discoverServices();
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                boolean pendientes = s.ocupada || s.actual != null || !s.cola.isEmpty();
                s.conectada = false;
                if (s.gatt == gatt) {
                    s.gatt = null;
                    try {
                        gatt.close();
                    } catch (Throwable ignored) {
                    }
                }
                if (pendientes) {
                    fallarTodo(s, "Conexion cerrada antes de terminar (status=" + status + "). Pulsa otra vez.");
                } else {
                    s.ocupada = false;
                }
            } else if (status != BluetoothGatt.GATT_SUCCESS) {
                fallarTodo(s, "Error de conexion GATT: " + status);
            }
        }

        @Override
        public void onServicesDiscovered(final BluetoothGatt gatt, int status) {
            final Sesion s = sesion;
            if (s == null || s.gatt != gatt) return;
            trazar(s.ctx, "onServicesDiscovered: status=" + status, false);
            if (status != BluetoothGatt.GATT_SUCCESS) {
                fallarTodo(s, "Error GATT al descubrir servicios: " + status);
                return;
            }
            if (!"shelly".equalsIgnoreCase(s.mode)) {
                fallarTodo(s, "Modo no soportado: " + s.mode);
                return;
            }
            if (gatt.getService(SHELLY_SERVICE) == null) {
                fallarTodo(s, "No esta el servicio RPC del Shelly");
                return;
            }
            try {
                int bond = gatt.getDevice().getBondState();
                trazar(s.ctx, "Vinculo=" + bond + " (12=vinculado)", false);
                if (FORZAR_EMPAREJAMIENTO && bond != BluetoothDevice.BOND_BONDED) {
                    emparejar(s.ctx, gatt.getDevice(), new Runnable() {
                        @Override
                        public void run() {
                            main().postDelayed(new Runnable() {
                                @Override
                                public void run() {
                                    if (sesion == s && s.conectada) {
                                        pedirMtu(gatt, s);
                                    }
                                }
                            }, 500);
                        }
                    });
                    return;
                }
            } catch (SecurityException se) {
                fallarTodo(s, "Falta permiso Bluetooth: " + se.getMessage());
                return;
            }

            trazar(s.ctx, "Esperando 500ms estabilizacion enlace cifrado...", false);
            main().postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (sesion == s && s.conectada) {
                        pedirMtu(gatt, s);
                    }
                }
            }, 500);
        }

        @Override
        public void onMtuChanged(BluetoothGatt gatt, int mtu, int status) {
            Sesion s = sesion;
            if (s == null || s.gatt != gatt || !s.esperandoMtu) return;
            s.esperandoMtu = false;
            s.mtu = (status == BluetoothGatt.GATT_SUCCESS && mtu >= 23) ? mtu : 23;
            trazar(s.ctx, "MTU=" + s.mtu + " status=" + status, false);
            habilitarNotificacionesYArrancar(gatt, s);
        }

        @Override
        public void onDescriptorWrite(BluetoothGatt gatt, BluetoothGattDescriptor descriptor, int status) {
            Sesion s = sesion;
            if (s == null || s.gatt != gatt) return;
            trazar(s.ctx, "Descriptor RX_CTL escrito (status=" + status + "). Arrancando envio...", false);
            empezarEnvio(s);
        }

        @Override
        public void onCharacteristicWrite(BluetoothGatt gatt, BluetoothGattCharacteristic characteristic, int status) {
            final Sesion s = sesion;
            if (s == null || s.gatt != gatt) return;
            if (status != BluetoothGatt.GATT_SUCCESS) {
                if ((status == 14 || status == 5 || status == 15) && s.reintentos < 5) {
                    s.reintentos++;
                    s.offset = 0;
                    s.ctlEnviado = false;
                    trazar(s.ctx, "Reintento escritura " + s.reintentos + " tras status " + status, false);
                    main().postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            if (sesion == s && s.conectada) escribirLongitudShelly();
                        }
                    }, 400);
                    return;
                }
                fin(s, "Error escribiendo caracteristica: " + status);
                return;
            }
            if (!s.ctlEnviado) {
                s.ctlEnviado = true;
                trazar(s.ctx, "TX_CTL escrito OK. Enviando JSON en bloques...", false);
                enviarSiguienteTrozoShelly(gatt);
            } else if (s.datos != null && s.offset < s.datos.length) {
                enviarSiguienteTrozoShelly(gatt);
            } else {
                trazar(s.ctx, "JSON enviado. Leo la respuesta del Shelly", false);
                s.lecturasVacias = 0;
                s.respuestaLista = false;
                pedirRespuesta(s, 0);
            }
        }

        @Override
        public void onCharacteristicChanged(BluetoothGatt gatt, BluetoothGattCharacteristic characteristic) {
            Sesion s = sesion;
            if (s == null || s.gatt != gatt || s.respuestaLista) return;
            // La respuesta se lee por sondeo de RX_CTL: leer tambien aqui provocaria
            // dos lecturas GATT simultaneas, que Android no admite.
            if (SHELLY_RX_CTL.equals(characteristic.getUuid())) {
                trazar(s.ctx, "Notificacion RX_CTL (la respuesta se lee por sondeo)", false);
            }
        }

        @Override
        public void onCharacteristicRead(BluetoothGatt gatt, BluetoothGattCharacteristic characteristic, int status) {
            Sesion s = sesion;
            if (s == null || s.gatt != gatt || s.respuestaLista) return;
            if (status != BluetoothGatt.GATT_SUCCESS) {
                s.lecturasVacias++;
                trazar(s.ctx, "Lectura status=" + status + " (intento " + s.lecturasVacias + ")", false);
                if (s.lecturasVacias < 20) {
                    pedirRespuesta(s, s.lecturasVacias);
                } else {
                    fin(s, "Sin respuesta del Shelly (lectura status=" + status + ")");
                }
                return;
            }
            if (SHELLY_RX_CTL.equals(characteristic.getUuid())) {
                byte[] val = characteristic.getValue();
                int len = 0;
                if (val != null && val.length >= 4) {
                    len = ByteBuffer.wrap(val).order(ByteOrder.BIG_ENDIAN).getInt();
                }
                if (len <= 0) {
                    s.lecturasVacias++;
                    if (s.lecturasVacias > 20) {
                        fin(s, "Sin respuesta del Shelly");
                    } else {
                        pedirRespuesta(s, s.lecturasVacias);
                    }
                    return;
                }
                s.expectedRxLen = len;
                s.rxBuffer.reset();
                s.lecturasVacias = 0;
                trazar(s.ctx, "Respuesta de " + len + " bytes", false);
                BluetoothGattService service = gatt.getService(SHELLY_SERVICE);
                BluetoothGattCharacteristic data = service != null ? service.getCharacteristic(SHELLY_DATA) : null;
                if (data == null || !gatt.readCharacteristic(data)) {
                    fin(s, "No pude leer DATA");
                }
                return;
            }
            if (SHELLY_DATA.equals(characteristic.getUuid())) {
                byte[] chunk = characteristic.getValue();
                if (chunk != null && chunk.length > 0) {
                    s.rxBuffer.write(chunk, 0, chunk.length);
                    s.lecturasVacias = 0;
                } else {
                    s.lecturasVacias++;
                    if (s.lecturasVacias > 20) {
                        fin(s, "Respuesta incompleta (" + s.rxBuffer.size() + "/" + s.expectedRxLen + " bytes)");
                        return;
                    }
                }
                if (s.rxBuffer.size() < s.expectedRxLen) {
                    if (!gatt.readCharacteristic(characteristic)) {
                        fin(s, "Lectura DATA incompleta");
                    }
                } else {
                    s.respuestaLista = true;
                    procesarRespuestaShelly(gatt, s, new String(s.rxBuffer.toByteArray(), Charset.forName("UTF-8")));
                }
            }
        }
    };

    private static void pedirMtu(final BluetoothGatt gatt, final Sesion s) {
        s.mtu = 23;
        if (Build.VERSION.SDK_INT >= 21 && gatt.requestMtu(185)) {
            s.esperandoMtu = true;
            trazar(s.ctx, "Pido MTU 185", false);
            main().postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (sesion != s || !s.esperandoMtu) return;
                    s.esperandoMtu = false;
                    trazar(s.ctx, "MTU sin cambio, uso 23", false);
                    habilitarNotificacionesYArrancar(gatt, s);
                }
            }, 800);
            return;
        }
        habilitarNotificacionesYArrancar(gatt, s);
    }

    private static void habilitarNotificacionesYArrancar(BluetoothGatt gatt, Sesion s) {
        if (sesion != s || !s.conectada) return;
        BluetoothGattService srv = gatt.getService(SHELLY_SERVICE);
        if (srv == null) {
            empezarEnvio(s);
            return;
        }
        BluetoothGattCharacteristic rxCtl = srv.getCharacteristic(SHELLY_RX_CTL);
        if (rxCtl != null) {
            try {
                gatt.setCharacteristicNotification(rxCtl, true);
                BluetoothGattDescriptor desc = rxCtl.getDescriptor(CCCD_UUID);
                if (desc != null) {
                    desc.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                    if (gatt.writeDescriptor(desc)) {
                        trazar(s.ctx, "Habilitando notificaciones RX_CTL", false);
                        return;
                    }
                }
            } catch (Throwable t) {
                trazar(s.ctx, "No pude habilitar notificaciones: " + t.getMessage(), false);
            }
        }
        empezarEnvio(s);
    }

    private static void empezarEnvio(Sesion s) {
        synchronized (LOCK) {
            if (s.envioArrancado || sesion != s || !s.conectada) return;
            s.envioArrancado = true;
            s.esperandoMtu = false;
        }
        prepararEnvio(s);
        escribirLongitudShelly();
    }

    private static void pedirRespuesta(final Sesion s, final int intento) {
        main().postDelayed(new Runnable() {
            @Override
            public void run() {
                if (sesion != s || !s.ocupada || s.respuestaLista || s.gatt == null) return;
                BluetoothGattService service = s.gatt.getService(SHELLY_SERVICE);
                BluetoothGattCharacteristic rx = service != null ? service.getCharacteristic(SHELLY_RX_CTL) : null;
                if (rx != null && s.gatt.readCharacteristic(rx)) return;
                if (intento < 20) {
                    pedirRespuesta(s, intento + 1);
                } else {
                    fin(s, "Sin respuesta del Shelly");
                }
            }
        }, intento == 0 ? 250 : 150);
    }

    private static void prepararEnvio(Sesion s) {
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

    private static void escribirLongitudShelly() {
        Sesion s = sesion;
        if (s == null || s.gatt == null || s.datos == null) return;
        BluetoothGattService service = s.gatt.getService(SHELLY_SERVICE);
        BluetoothGattCharacteristic txCtl = service != null ? service.getCharacteristic(SHELLY_TX_CTL) : null;
        if (txCtl == null) {
            fin(s, "No esta TX_CTL");
            return;
        }
        byte[] lenBytes = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(s.datos.length).array();
        trazar(s.ctx, "Escribo longitud " + s.datos.length + " (MTU " + s.mtu + ")", false);
        if (!escribir(s.gatt, txCtl, lenBytes)) {
            reintentarEscritura(s, "No acepto la longitud");
        }
    }

    private static void enviarSiguienteTrozoShelly(BluetoothGatt gatt) {
        Sesion s = sesion;
        if (s == null || s.datos == null) return;
        BluetoothGattService service = gatt.getService(SHELLY_SERVICE);
        BluetoothGattCharacteristic dataChar = service != null ? service.getCharacteristic(SHELLY_DATA) : null;
        if (dataChar == null) {
            fin(s, "No esta DATA");
            return;
        }
        int max = s.mtu > 23 ? s.mtu - 3 : 20;
        if (max < 20) max = 20;
        int chunkSize = Math.min(max, s.datos.length - s.offset);
        if (chunkSize <= 0) return;
        byte[] chunk = new byte[chunkSize];
        System.arraycopy(s.datos, s.offset, chunk, 0, chunkSize);
        s.offset += chunkSize;
        trazar(s.ctx, "Trozo " + chunkSize + " bytes, van " + s.offset + "/" + s.datos.length, false);
        if (!escribir(gatt, dataChar, chunk)) {
            s.offset = 0;
            s.ctlEnviado = false;
            reintentarEscritura(s, "No acepto el JSON");
        }
    }

    private static void reintentarEscritura(final Sesion s, String motivo) {
        if (s.reintentos < 5) {
            s.reintentos++;
            trazar(s.ctx, motivo + ". Reintento " + s.reintentos, false);
            main().postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (sesion == s && s.conectada) escribirLongitudShelly();
                }
            }, 400);
        } else {
            fin(s, "Error escribiendo caracteristica");
        }
    }

    private static boolean escribir(BluetoothGatt gatt, BluetoothGattCharacteristic ch, byte[] value) {
        byte[] copia = new byte[value.length];
        System.arraycopy(value, 0, copia, 0, value.length);
        if (Build.VERSION.SDK_INT >= 33) {
            try {
                Method m = BluetoothGatt.class.getMethod("writeCharacteristic",
                        BluetoothGattCharacteristic.class, byte[].class, int.class);
                Object r = m.invoke(gatt, ch, copia, Integer.valueOf(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT));
                if (r instanceof Integer) {
                    return ((Integer) r).intValue() == 0;
                }
            } catch (Throwable ignored) {
            }
        }
        ch.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
        ch.setValue(copia);
        try {
            return gatt.writeCharacteristic(ch);
        } catch (SecurityException se) {
            return false;
        }
    }

    private static void procesarRespuestaShelly(BluetoothGatt gatt, Sesion s, String respJson) {
        trazar(s.ctx, "Respuesta: " + abreviar(respJson, 600), false);
        try {
            JSONObject resp = new JSONObject(respJson);
            if (resp.has("error")) {
                JSONObject err = resp.getJSONObject("error");
                int code = err.optInt("code", 0);
                String msg = err.optString("message", "");
                if (code == 401 && !s.authIntentada && s.pass != null && s.pass.length() > 0) {
                    s.authIntentada = true;
                    trazar(s.ctx, "401. Firmo con la clave guardada", false);
                    JSONObject authChallenge = new JSONObject(msg);
                    String realm = authChallenge.getString("realm");
                    Object nonce = authChallenge.get("nonce");
                    String signed = firmarPeticionShelly(s.originalPayload, s.user, s.pass, realm, nonce, 1);
                    s.datos = signed.getBytes(Charset.forName("UTF-8"));
                    prepararEnvio(s);
                    escribirLongitudShelly();
                    return;
                }
                terminarOrden(s, false, code, "Shelly error " + code + ": " + abreviar(msg, 300), null);
                return;
            }
            terminarOrden(s, true, 0, null, resp.opt("result"));
        } catch (Exception e) {
            fin(s, "Respuesta no valida (" + e + "): " + abreviar(respJson, 300));
        }
    }

    /** La orden actual ha fallado (la conexion sigue, se pasa a la siguiente de la cola). */
    private static void fin(Sesion s, String mensaje) {
        terminarOrden(s, false, -1, mensaje, null);
    }

    private static void terminarOrden(Sesion s, boolean ok, int code, String mensaje, Object result) {
        Orden o = s.actual;
        s.actual = null;
        s.ocupada = false;
        s.respuestaLista = true;
        if (ok) {
            trazar(s.ctx, "Shelly OK: " + abreviar(ShellyCommands.json(result), 300), false);
        } else {
            trazar(s.ctx, mensaje, true);
        }
        if (o != null && o.agruparLog) {
            String parte = ok
                    ? ShellyCommands.formatear(o.cmd, result)
                    : ("ERROR (" + o.cmd + "): " + mensaje);
            if (s.bufferLogRemoto.length() > 0) s.bufferLogRemoto.append("\n\n");
            s.bufferLogRemoto.append(parte);
            boolean quedanDelLote = !s.cola.isEmpty() && s.cola.peek().agruparLog;
            if (!quedanDelLote) {
                String textoAgrupado = s.bufferLogRemoto.toString();
                s.bufferLogRemoto.setLength(0);
                Orden resumen = new Orden();
                resumen.cmd = "log_remoto";
                resumen.devId = o.devId;
                resumen.mac = o.mac;
                resumen.reply = o.reply;
                resumen.replyPkg = o.replyPkg;
                resumen.reqId = o.reqId;
                notificarResultado(s.ctx, resumen, true, 0, null, textoAgrupado);
            }
            procesarColaSiExiste(s);
            return;
        }
        notificarResultado(s.ctx, o, ok, code, mensaje, result);
        procesarColaSiExiste(s);
    }

    /** Falla la orden actual y todas las pendientes (conexion perdida, permisos, etc.). */
    private static void fallarTodo(Sesion s, String mensaje) {
        List<Orden> pendientes = new ArrayList<Orden>();
        if (s.actual != null) pendientes.add(s.actual);
        pendientes.addAll(s.cola);
        s.cola.clear();
        s.actual = null;
        s.ocupada = false;
        s.respuestaLista = true;
        s.bufferLogRemoto.setLength(0);
        trazar(s.ctx, mensaje, true);
        for (Orden o : pendientes) {
            notificarResultado(s.ctx, o, false, -1, mensaje, null);
        }
    }

    private static void procesarColaSiExiste(Sesion s) {
        if (sesion != s || s.ocupada || s.actual != null) return;
        if (!s.conectada || s.gatt == null) return;
        Orden siguiente = s.cola.poll();
        if (siguiente != null) {
            iniciarOrden(s, siguiente);
        }
    }

    /** Guarda el resultado para la pantalla y, si la orden lo pidio, lo envia por broadcast. */
    private static void notificarResultado(Context ctx, Orden o, boolean ok, int code, String mensaje, Object result) {
        try {
            String hora = new SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date());
            String cabecera = "[" + hora + "] " + (o != null && o.cmd != null ? o.cmd : "orden")
                    + (o != null && o.devId != null && o.devId.length() > 0 ? " - " + o.devId : "");
            String cuerpo;
            if (ok && o != null && "log_remoto".equals(o.cmd) && result instanceof String) {
                cuerpo = (String) result;
            } else {
                cuerpo = ok ? ShellyCommands.formatear(o != null ? o.cmd : null, result) : ("ERROR: " + mensaje);
            }
            LogStore.setResultado(cabecera + "\n" + cuerpo);
            avisarPantalla(ctx);

            if (o == null || !o.reply || ctx == null) return;
            Intent r = new Intent(ACTION_RESULT);
            if (o.replyPkg != null && o.replyPkg.length() > 0) r.setPackage(o.replyPkg);
            r.putExtra("req_id", o.reqId == null ? "" : o.reqId);
            r.putExtra("cmd", o.cmd == null ? "" : o.cmd);
            r.putExtra("id", o.devId == null ? "" : o.devId);
            r.putExtra("mac", o.mac == null ? "" : o.mac);
            r.putExtra("ok", ok);
            r.putExtra("code", code);
            r.putExtra("message", mensaje == null ? "" : mensaje);
            r.putExtra("result", ok && result != null ? ShellyCommands.json(result) : "");
            r.putExtra("text", cuerpo);
            if (ok) ShellyCommands.volcarExtras(r, result);
            ctx.sendBroadcast(r);
        } catch (Throwable t) {
            android.util.Log.e(TAG, "No pude notificar el resultado", t);
        }
    }

    private static String abreviar(String t, int max) {
        if (t == null) return "";
        return t.length() <= max ? t : t.substring(0, max) + "... (" + t.length() + " caracteres)";
    }

    private static String firmarPeticionShelly(String originalJson, String user, String pass, String realm, Object nonce, int nc) throws Exception {
        long cnonce = Math.abs(new Random().nextLong()) % 100000000L;
        String ha1 = sha256Hex(user + ":" + realm + ":" + pass);
        String ha2 = sha256Hex("dummy_method:dummy_uri");
        String responseHash = sha256Hex(ha1 + ":" + nonce + ":" + nc + ":" + cnonce + ":auth:" + ha2);
        JSONObject req = new JSONObject(originalJson);
        JSONObject auth = new JSONObject();
        auth.put("realm", realm);
        auth.put("username", user);
        auth.put("nonce", nonce);
        auth.put("cnonce", cnonce);
        auth.put("response", responseHash);
        auth.put("algorithm", "SHA-256");
        req.put("auth", auth);
        // org.json escapa "/" como "\/" y el Shelly no lo interpreta: se deshace
        return req.toString().replace("\\/", "/");
    }

    private static String sha256Hex(String input) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] digest = md.digest(input.getBytes(Charset.forName("UTF-8")));
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < digest.length; i++) {
            sb.append(String.format("%02x", digest[i] & 0xff));
        }
        return sb.toString();
    }

    private static void cerrarGatt() {
        synchronized (LOCK) {
            if (sesion != null && (sesion.actual != null || !sesion.cola.isEmpty())) {
                fallarTodo(sesion, "Orden cancelada: se reinicia la conexion");
            }
            if (sesion == null || sesion.gatt == null) {
                sesion = null;
                return;
            }
            BluetoothGatt g = sesion.gatt;
            sesion.gatt = null;
            sesion.conectada = false;
            sesion.ocupada = false;
            sesion = null;
            try {
                g.disconnect();
            } catch (Throwable ignored) {
            }
            try {
                g.close();
            } catch (Throwable ignored) {
            }
        }
    }

    private static void emparejar(final Context context, final BluetoothDevice device, final Runnable alTerminar) {
        final Context app = context.getApplicationContext();
        if (vinculoReceiver != null) {
            try {
                app.unregisterReceiver(vinculoReceiver);
            } catch (Throwable ignored) {
            }
            vinculoReceiver = null;
        }
        vinculoReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent intent) {
                BluetoothDevice d = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                if (d == null || !device.getAddress().equals(d.getAddress())) return;
                int state = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.BOND_NONE);
                if (state == BluetoothDevice.BOND_BONDED) {
                    try {
                        c.unregisterReceiver(this);
                    } catch (Throwable ignored) {
                    }
                    vinculoReceiver = null;
                    trazar(context, "Emparejamiento BLE completado.", false);
                    alTerminar.run();
                } else if (state == BluetoothDevice.BOND_NONE
                        && intent.getIntExtra(BluetoothDevice.EXTRA_PREVIOUS_BOND_STATE, BluetoothDevice.BOND_NONE) == BluetoothDevice.BOND_BONDING) {
                    try {
                        c.unregisterReceiver(this);
                    } catch (Throwable ignored) {
                    }
                    vinculoReceiver = null;
                    if (sesion != null) fallarTodo(sesion, "Emparejamiento fallido. Activa pairing en Shelly.");
                }
            }
        };
        try {
            app.registerReceiver(vinculoReceiver, new IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED));
        } catch (Throwable t) {
            vinculoReceiver = null;
            trazar(context, "No pude escuchar el emparejamiento: " + t.getMessage(), true);
            return;
        }
        trazar(context, "Emparejando. Acepta el aviso del movil", true);
        if (!createBondLe(device)) {
            try {
                app.unregisterReceiver(vinculoReceiver);
            } catch (Throwable ignored) {
            }
            vinculoReceiver = null;
            try {
                if (device.getBondState() == BluetoothDevice.BOND_BONDED) {
                    alTerminar.run();
                    return;
                }
            } catch (Throwable ignored) {
            }
            if (sesion != null) fallarTodo(sesion, "Emparejamiento fallido");
        }
    }

    private static boolean createBondLe(BluetoothDevice device) {
        try {
            Method m = device.getClass().getMethod("createBond", int.class);
            Object r = m.invoke(device, Integer.valueOf(2));
            if (r instanceof Boolean) return ((Boolean) r).booleanValue();
        } catch (Throwable ignored) {
        }
        try {
            return device.createBond();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void avisarPantalla(Context context) {
        if (context == null) return;
        try {
            Intent tick = new Intent(ACTION_LOG);
            tick.setPackage(context.getPackageName());
            context.sendBroadcast(tick);
        } catch (Throwable ignored) {
        }
    }

    private static void trazar(final Context context, final String mensaje, final boolean mostrarToast) {
        android.util.Log.d(TAG, mensaje);
        LogStore.anotar(mensaje);
        avisarPantalla(context);
        if (mostrarToast && context != null) {
            main().post(new Runnable() {
                @Override
                public void run() {
                    Toast.makeText(context.getApplicationContext(), mensaje, Toast.LENGTH_LONG).show();
                }
            });
        }
    }

    private static byte[] hexStringToByteArray(String s) {
        if (s == null) return null;
        s = s.replace(" ", "");
        if ((s.length() % 2) != 0) return null;
        byte[] data = new byte[s.length() / 2];
        for (int i = 0; i < s.length(); i += 2) {
            int hi = Character.digit(s.charAt(i), 16);
            int lo = Character.digit(s.charAt(i + 1), 16);
            if (hi < 0 || lo < 0) return null;
            data[i / 2] = (byte) ((hi << 4) + lo);
        }
        return data;
    }
}
