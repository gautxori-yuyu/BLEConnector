package com.automagic.bleconnector;

import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCharacteristic;

/**
 * Contrato de protocolo sobre el transporte GATT común.
 * BleGattTransport y BleReceiver delegan aquí sin conocer el fabricante ni el modo.
 */
public interface GattProtocolHandler {
    boolean requiresBonding();
    int getStabilizationDelayMs();
    boolean validateServices(BluetoothGatt gatt, BleReceiver.Sesion s);
    void onTransportReady(BluetoothGatt gatt, BleReceiver.Sesion s);
    void startCommand(BluetoothGatt gatt, BleReceiver.Sesion s);
    void onDescriptorWrite(BluetoothGatt gatt, BleReceiver.Sesion s, int status);
    void onCharacteristicWrite(BluetoothGatt gatt, BleReceiver.Sesion s, BluetoothGattCharacteristic ch, int status);
    void onCharacteristicChanged(BleReceiver.Sesion s, BluetoothGattCharacteristic ch);
    void onCharacteristicRead(BluetoothGatt gatt, BleReceiver.Sesion s, BluetoothGattCharacteristic ch, int status);
}
