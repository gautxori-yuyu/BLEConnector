package com.automagic.bleconnector;

import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothProfile;
import android.os.Build;

import java.lang.reflect.Method;

/**
 * Capa generica de transporte BLE sobre Android GATT.
 * Gestiona ciclo de vida de conexion, negociacion de MTU, emparejamiento,
 * temporizadores centralizados y escritura de bytes (incluyendo Android 13+).
 * Delega la logica especifica de cada protocolo a ShellyGattSession o GenericGattProtocol.
 */
public final class BleGattTransport {

    private BleGattTransport() {}

    // =========================================================================
    // GESTION CENTRALIZADA DE TEMPORIZADORES
    // =========================================================================

    static void programarTarea(final BleReceiver.Sesion s, long retrasoMs, final Runnable accion) {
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

    static void cancelarTareaPendiente(BleReceiver.Sesion s) {
        if (s != null && s.tareaReintento != null) {
            BleReceiver.main().removeCallbacks(s.tareaReintento);
            s.tareaReintento = null;
        }
    }

    // =========================================================================
    // CALLBACK UNICO DEL SISTEMA BLUETOOTH GATT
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
                                ? "El dispositivo ha cortado la conexion. Si acabas de actualizarlo, olvida el emparejamiento en Ajustes > Bluetooth y pulsa otra vez."
                                : "Se ha perdido la conexion BLE. Pulsa otra vez.");
                    }
                } else {
                    s.ocupada = false;
                }
            } else if (status != BluetoothGatt.GATT_SUCCESS) {
                BleReceiver.trazar(s.ctx, "Error de conexion GATT status=" + status, false);
                BleReceiver.fallarTodo(s, "No he podido conectar con el dispositivo BLE (status " + status + ").");
            }
        }

        @Override
        public void onServicesDiscovered(final BluetoothGatt gatt, int status) {
            final BleReceiver.Sesion s = BleReceiver.sesion;
            if (s == null || s.gatt != gatt) return;

            BleReceiver.trazar(s.ctx, "onServicesDiscovered: status=" + status, false);

            if (status != BluetoothGatt.GATT_SUCCESS) {
                BleReceiver.fallarTodo(s, "El dispositivo no ha respondido al descubrir servicios.");
                return;
            }

            if (esModoShelly(s) && gatt.getService(BleReceiver.SHELLY_SERVICE) == null) {
                BleReceiver.fallarTodo(s, "No se encuentra el servicio RPC de Shelly en este dispositivo.");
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

                if (esModoShelly(s) && BleReceiver.FORZAR_EMPAREJAMIENTO && bond != BluetoothDevice.BOND_BONDED) {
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

            int esperaEstabilizacion = esModoShelly(s) ? 500 : 150;
            programarTarea(s, esperaEstabilizacion, pasoPedirMtu);
        }

        @Override
        public void onMtuChanged(BluetoothGatt gatt, int mtu, int status) {
            BleReceiver.Sesion s = BleReceiver.sesion;
            if (s == null || s.gatt != gatt || !s.esperandoMtu) return;

            s.esperandoMtu = false;
            s.mtu = (status == BluetoothGatt.GATT_SUCCESS && mtu >= 23) ? mtu : 23;
            BleReceiver.trazar(s.ctx, "MTU=" + s.mtu + " status=" + status, false);
            despacharInicioProtocolo(gatt, s);
        }

        @Override
        public void onDescriptorWrite(BluetoothGatt gatt, BluetoothGattDescriptor descriptor, int status) {
            BleReceiver.Sesion s = BleReceiver.sesion;
            if (s == null || s.gatt != gatt) return;
            if (esModoShelly(s)) {
                ShellyGattSession.onDescriptorWrite(gatt, s, status);
            }
        }

        @Override
        public void onCharacteristicWrite(BluetoothGatt gatt, BluetoothGattCharacteristic characteristic, int status) {
            BleReceiver.Sesion s = BleReceiver.sesion;
            if (s == null || s.gatt != gatt) return;
            if (esModoShelly(s)) {
                ShellyGattSession.onCharacteristicWrite(gatt, s, characteristic, status);
            } else {
                GenericGattProtocol.onCharacteristicWrite(gatt, s, characteristic, status);
            }
        }

        @Override
        public void onCharacteristicChanged(BluetoothGatt gatt, BluetoothGattCharacteristic characteristic) {
            BleReceiver.Sesion s = BleReceiver.sesion;
            if (s == null || s.gatt != gatt || s.respuestaLista) return;
            if (esModoShelly(s)) {
                ShellyGattSession.onCharacteristicChanged(s, characteristic);
            } else {
                GenericGattProtocol.onCharacteristicChanged(s, characteristic);
            }
        }

        @Override
        public void onCharacteristicRead(BluetoothGatt gatt, BluetoothGattCharacteristic characteristic, int status) {
            BleReceiver.Sesion s = BleReceiver.sesion;
            if (s == null || s.gatt != gatt || s.respuestaLista) return;
            if (esModoShelly(s)) {
                ShellyGattSession.onCharacteristicRead(gatt, s, characteristic, status);
            } else {
                GenericGattProtocol.onCharacteristicRead(s, characteristic, status);
            }
        }
    };

    // =========================================================================
    // NEGOCIACION MTU Y ENRUTAMIENTO DE PROTOCOLO
    // =========================================================================

    private static void pedirMtu(final BluetoothGatt gatt, final BleReceiver.Sesion s) {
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
                    despacharInicioProtocolo(gatt, s);
                }
            });
            return;
        }
        despacharInicioProtocolo(gatt, s);
    }

    private static void despacharInicioProtocolo(BluetoothGatt gatt, BleReceiver.Sesion s) {
        if (BleReceiver.sesion != s || !s.conectada) return;
        if (esModoShelly(s)) {
            ShellyGattSession.iniciarProtocolo(gatt, s);
        } else {
            GenericGattProtocol.iniciarProtocolo(gatt, s);
        }
    }

    static boolean esModoShelly(BleReceiver.Sesion s) {
        return s != null && (s.mode == null || "shelly".equalsIgnoreCase(s.mode));
    }

    // =========================================================================
    // UTILIDADES DE ESCRITURA GATT REUTILIZABLES
	// =========================================================================
	static boolean escribirBytes(BluetoothGatt gatt, BluetoothGattCharacteristic ch, byte[] value, int tipoForzado) {
		byte[] copia = new byte[value.length];
		System.arraycopy(value, 0, copia, 0, value.length);
		int tipo = (tipoForzado != 0) ? tipoForzado : detectarTipoEscritura(ch);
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
	static int detectarTipoEscritura(BluetoothGattCharacteristic ch) {
		int p = ch.getProperties();
		boolean conRespuesta = (p & BluetoothGattCharacteristic.PROPERTY_WRITE) != 0;
		boolean sinRespuesta = (p & BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0;
		if (sinRespuesta && !conRespuesta) {
			return BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE;
		}
		return BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT;
	}
}