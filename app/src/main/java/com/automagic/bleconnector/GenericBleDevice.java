package com.automagic.bleconnector;

import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCharacteristic;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

public final class GenericBleDevice implements BleDevice {

    private static final Set<Capability> CAPS = Collections.unmodifiableSet(EnumSet.of(
            Capability.CONTROL_SWITCH,
            Capability.READ_PROPERTIES,
            Capability.READ_SYSTEM_STATE,
            Capability.CONFIGURE_SETTINGS
    ));

    private final DeviceStore.BleDeviceConfig cfg;

    public GenericBleDevice(DeviceStore.BleDeviceConfig cfg) {
        this.cfg = cfg;
    }

    @Override public String getId() { return cfg.id; }
    @Override public String getMac() { return cfg.mac; }

    @Override
    public String getSummaryInfo(Context ctx) {
        return ctx.getString(R.string.info_resumen_generico, cfg.mac);
    }

    @Override public Set<Capability> getCapabilities() { return CAPS; }
    @Override public boolean hasCapability(Capability cap) { return CAPS.contains(cap); }

    @Override public List<DeviceProfiles.AccionUi> getControlActions(Context ctx) {
        return DeviceProfiles.accionesControlGenerico(ctx);
    }

    @Override public List<DeviceProfiles.AccionUi> getPropertyActions(Context ctx) {
        return DeviceProfiles.propiedadesGenerico(ctx);
    }

    @Override public List<DeviceProfiles.AccionUi> getStateActions(Context ctx) {
        return DeviceProfiles.estadoGenerico(ctx);
    }

    @Override public List<DeviceProfiles.AccionUi> getConfigurationActions(Context ctx) {
        return DeviceProfiles.configuracionGenerico(ctx);
    }

    @Override
    public void sendCommand(Context ctx, String cmd, Bundle extras) {
        Intent intent = new Intent(ctx, BleReceiver.class);
        intent.setAction(BleReceiver.ACTION_SEND);
        intent.putExtra("id", cfg.id);
        intent.putExtra("mac", cfg.mac);
        intent.putExtra("mode", DeviceStore.TYPE_GENERIC);
        intent.putExtra("cmd", cmd);
        if (extras != null) intent.putExtras(extras);
        BleReceiver.ejecutarOrden(ctx, intent);
    }

    @Override public void onMonitorStarted(Context ctx) {}

    @Override
    public GattProtocolHandler createGattHandler() {
        return new GattProtocolHandler() {
            @Override public boolean requiresBonding() { return false; }
            @Override public int getStabilizationDelayMs() { return 200; }

            @Override
            public boolean validateServices(BluetoothGatt gatt, BleReceiver.Sesion s) {
                return true;
            }

            @Override public void onTransportReady(BluetoothGatt gatt, BleReceiver.Sesion s) {
                GenericGattProtocol.iniciarProtocolo(gatt, s);
            }

            @Override public void onDescriptorWrite(BluetoothGatt gatt, BleReceiver.Sesion s, int status) {}

            @Override public void onCharacteristicWrite(BluetoothGatt gatt, BleReceiver.Sesion s, BluetoothGattCharacteristic ch, int status) {
                GenericGattProtocol.onCharacteristicWrite(gatt, s, ch, status);
            }

            @Override public void onCharacteristicChanged(BleReceiver.Sesion s, BluetoothGattCharacteristic ch) {
                GenericGattProtocol.onCharacteristicChanged(s, ch);
            }

            @Override public void onCharacteristicRead(BluetoothGatt gatt, BleReceiver.Sesion s, BluetoothGattCharacteristic ch, int status) {
                GenericGattProtocol.onCharacteristicRead(s, ch, status);
            }

            @Override
            public void startCommand(BluetoothGatt gatt, BleReceiver.Sesion s) {
                GenericGattProtocol.iniciarProtocolo(gatt, s);
            }
        };
    }
}
