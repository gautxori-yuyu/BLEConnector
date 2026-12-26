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

public final class ShellyDevice implements BleDevice {

    private static final Set<Capability> CAPS = Collections.unmodifiableSet(
            EnumSet.allOf(Capability.class)
    );

    private final DeviceStore.BleDeviceConfig cfg;

    public ShellyDevice(DeviceStore.BleDeviceConfig cfg) {
        this.cfg = cfg;
    }

    @Override public String getId() { return cfg.id; }
    @Override public String getMac() { return cfg.mac; }

    @Override
    public String getSummaryInfo(Context ctx) {
        boolean tieneClave = cfg.pass != null && cfg.pass.length() > 0;
        String estadoClave = ctx.getString(tieneClave ? R.string.info_con_clave : R.string.info_sin_clave);
        return ctx.getString(R.string.info_resumen_shelly, cfg.mac, cfg.user, estadoClave);
    }

    @Override public Set<Capability> getCapabilities() { return CAPS; }
    @Override public boolean hasCapability(Capability cap) { return CAPS.contains(cap); }

    @Override public List<DeviceProfiles.AccionUi> getControlActions(Context ctx) {
        return DeviceProfiles.accionesControlShelly(ctx);
    }

    @Override public List<DeviceProfiles.AccionUi> getPropertyActions(Context ctx) {
        return DeviceProfiles.propiedadesShelly(ctx);
    }

    @Override public List<DeviceProfiles.AccionUi> getStateActions(Context ctx) {
        return DeviceProfiles.estadoShelly(ctx);
    }

    @Override public List<DeviceProfiles.AccionUi> getConfigurationActions(Context ctx) {
        return DeviceProfiles.configuracionShelly(ctx);
    }

    @Override
    public void sendCommand(Context ctx, String cmd, Bundle extras) {
        Intent intent = new Intent(ctx, BleReceiver.class);
        intent.setAction(BleReceiver.ACTION_SEND);
        intent.putExtra("id", cfg.id);
        intent.putExtra("mac", cfg.mac);
        intent.putExtra("mode", DeviceStore.TYPE_SHELLY);
        intent.putExtra("cmd", cmd);
        if (extras != null) intent.putExtras(extras);
        BleReceiver.ejecutarOrden(ctx, intent);
    }

    @Override
    public void onMonitorStarted(Context ctx) {
        ProfileCache.get().loadFromPrefs(ctx);
        BleReceiver.sincronizarYLeerLog(ctx, cfg.mac);
        BleReceiver.sincronizarPerfilesKvs(ctx, cfg.mac);
    }

    @Override
    public GattProtocolHandler createGattHandler() {
        return new GattProtocolHandler() {
            @Override public boolean requiresBonding() { return BleReceiver.FORZAR_EMPAREJAMIENTO; }
            @Override public int getStabilizationDelayMs() { return 500; }

            @Override
            public boolean validateServices(BluetoothGatt gatt, BleReceiver.Sesion s) {
                if (gatt.getService(BleReceiver.SHELLY_SERVICE) == null) {
                    BleReceiver.fallarTodo(s, "No se encuentra el servicio RPC de Shelly en este dispositivo.");
                    return false;
                }
                return true;
            }

            @Override public void onTransportReady(BluetoothGatt gatt, BleReceiver.Sesion s) {
                ShellyGattSession.iniciarProtocolo(gatt, s);
            }

            @Override public void onDescriptorWrite(BluetoothGatt gatt, BleReceiver.Sesion s, int status) {
                ShellyGattSession.onDescriptorWrite(gatt, s, status);
            }

            @Override public void onCharacteristicWrite(BluetoothGatt gatt, BleReceiver.Sesion s, BluetoothGattCharacteristic ch, int status) {
                ShellyGattSession.onCharacteristicWrite(gatt, s, ch, status);
            }

            @Override public void onCharacteristicChanged(BleReceiver.Sesion s, BluetoothGattCharacteristic ch) {
                ShellyGattSession.onCharacteristicChanged(s, ch);
            }

            @Override public void onCharacteristicRead(BluetoothGatt gatt, BleReceiver.Sesion s, BluetoothGattCharacteristic ch, int status) {
                ShellyGattSession.onCharacteristicRead(gatt, s, ch, status);
            }

            @Override
            public void startCommand(BluetoothGatt gatt, BleReceiver.Sesion s) {
                ShellyGattSession.prepararEnvio(s);
                ShellyGattSession.escribirLongitudShelly();
            }
        };
    }
}
