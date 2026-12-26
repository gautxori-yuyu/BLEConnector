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
 * Capa genérica de transporte BLE sobre Android GATT.
 * Gestiona ciclo de vida de conexión, negociación de MTU, emparejamiento,
 * temporizadores centralizados y escritura de bytes.
 * Delega la lógica específica de protocolo en GattProtocolHandler.
 */
public final class BleGattTransport {

    private BleGattTransport() {}

    // =========================================================================
    // GESTIÓN CENTRALIZADA DE TEMPORIZADORES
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
    // CALLBACK ÚNICO DEL SISTEMA BLUETOOTH GATT
    // =========================================================================

    static final BluetoothGattCallback CALLBACK = new BluetoothGattCallback() {

        @Override
        public void onConnectionStateChange(BluetoothGatt gatt, int status, int newState) {
            BleReceiver.Sesion s = BleReceiver.sesion;
            if (s == null || (s.gatt != null && s.gatt != gatt)) return;

            BleReceiver.trazar(s.ctx, "Conexión status=" + status + " estado=" + newState, false);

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
                        BleReceiver.trazar(s.ctx, "Conexión cerrada status=" + status + " estado=" + newState, false);
                        BleReceiver.fallarTodo(s, status == 19
                                ? "El dispositivo ha cortado la conexión. Si acabas de actualizarlo, olvida el emparejamiento en Ajustes > Bluetooth y pulsa otra vez."
                                : "Se ha perdido la conexión BLE. Pulsa otra vez.");
                    }
                } else {
                    s.ocupada = false;
                }
            } else if (status != BluetoothGatt.GATT_SUCCESS) {
                BleReceiver.trazar(s.ctx, "Error de conexión GATT status=" + status, false);
                BleReceiver.fallarTodo(s, "No he podido conectar con el dispositivo BLE (status " + status + ").");
            }
        }

        @Override
        public void onServicesDiscovered(final BluetoothGatt gatt, int status) {
            final BleReceiver.Sesion s = BleReceiver.sesion;
            if (s == null || s.gatt != gatt || s.handler == null) return;

            BleReceiver.trazar(s.ctx, "onServicesDiscovered: status=" + status, false);

            if (status != BluetoothGatt.GATT_SUCCESS) {
                BleReceiver.fallarTodo(s, "El dispositivo no ha respondido al descubrir servicios.");
                return;
            }

            if (!s.handler.validateServices(gatt, s)) {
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
                BleReceiver.trazar(s.ctx, "Vínculo=" + bond + " (12=vinculado)", false);

                if (s.handler.requiresBonding() && bond != BluetoothDevice.BOND_BONDED) {
                    BleReceiver.emparejar(s.ctx, gatt.getDevice(), new Runnable() {
                        @Override
                        public void run() {
                            programarTarea(s, s.handler.getStabilizationDelayMs(), pasoPedirMtu);
                        }
                    });
                    return;
                }
            } catch (SecurityException se) {
                BleReceiver.fallarTodo(s, "Falta permiso Bluetooth: " + se.getMessage());
                return;
            }

            programarTarea(s, s.handler.getStabilizationDelayMs(), pasoPedirMtu);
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
            if (s == null || s.gatt != gatt || s.handler == null) return;
            s.handler.onDescriptorWrite(gatt, s, status);
        }

        @Override
        public void onCharacteristicWrite(BluetoothGatt gatt, BluetoothGattCharacteristic characteristic, int status) {
            BleReceiver.Sesion s = BleReceiver.sesion;
            if (s == null || s.gatt != gatt || s.handler == null) return;
            s.handler.onCharacteristicWrite(gatt, s, characteristic, status);
        }

        @Override
        public void onCharacteristicChanged(BluetoothGatt gatt, BluetoothGattCharacteristic characteristic) {
            BleReceiver.Sesion s = BleReceiver.sesion;
            if (s == null || s.gatt != gatt || s.respuestaLista || s.handler == null) return;
            s.handler.onCharacteristicChanged(s, characteristic);
        }

        @Override
        public void onCharacteristicRead(BluetoothGatt gatt, BluetoothGattCharacteristic characteristic, int status) {
            BleReceiver.Sesion s = BleReceiver.sesion;
            if (s == null || s.gatt != gatt || s.respuestaLista || s.handler == null) return;
            s.handler.onCharacteristicRead(gatt, s, characteristic, status);
        }
    };

    // =========================================================================
    // NEGOCIACIÓN MTU Y ENRUTAMIENTO DE PROTOCOLO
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
        if (BleReceiver.sesion != s || !s.conectada || s.handler == null) return;
        s.handler.onTransportReady(gatt, s);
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