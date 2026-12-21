package com.cookinventions.zetaframe;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.BluetoothStatusCodes;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Connects to the frame over the Nordic UART Service and sends one image using
 * {@link FrameProtocol}. All callbacks are delivered on the main thread.
 *
 * Writes are paced about 16 ms apart (one per connection interval); sending faster
 * overflows the frame and it rejects the transfer.
 */
@SuppressLint("MissingPermission")
public class FrameBle {

    public static final UUID NUS      = UUID.fromString("6E400001-B5A3-F393-E0A9-E50E24DCCA9E");
    public static final UUID NUS_RX   = UUID.fromString("6E400002-B5A3-F393-E0A9-E50E24DCCA9E"); // write
    public static final UUID NUS_TX   = UUID.fromString("6E400003-B5A3-F393-E0A9-E50E24DCCA9E"); // notify
    public static final UUID CCCD     = UUID.fromString("00002902-0000-1000-8000-00805F9B34FB");

    public static final int RESULT_ACCEPTED = 1;
    public static final int RESULT_REJECTED = 0;
    public static final int RESULT_NO_CONNECTION = -1;

    private static final int WRITE_GAP_MS = 12;   // pacing between writes (+callback ≈ 15-16 ms)

    public interface Listener {
        void onStatus(String msg);
        void onProgress(int sent, int total);
        void onResult(int code, String detail);
    }
    public interface ScanListener {
        void onDevice(BluetoothDevice dev, String name, int rssi);
        void onScanDone(int count);
    }

    private final Context ctx;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final BluetoothAdapter adapter;

    private BluetoothGatt gatt;
    private BluetoothGattCharacteristic rx, tx;
    private List<byte[]> queue;
    private int index, totalWrites;
    private Listener listener;
    private boolean finished;
    private int writeRetries;

    public FrameBle(Context c) {
        ctx = c.getApplicationContext();
        BluetoothManager bm = (BluetoothManager) ctx.getSystemService(Context.BLUETOOTH_SERVICE);
        adapter = bm != null ? bm.getAdapter() : null;
    }

    public boolean btReady() { return adapter != null && adapter.isEnabled(); }

    // ---- Scanning -------------------------------------------------------

    private BluetoothLeScanner scanner;
    private ScanCallback scanCb;
    private final List<String> seen = new ArrayList<>();

    public void scan(long timeoutMs, ScanListener sl) {
        if (!btReady()) { sl.onScanDone(0); return; }
        scanner = adapter.getBluetoothLeScanner();
        seen.clear();
        final int[] count = {0};
        // No service filter: this frame does not advertise the UART service UUID.
        // Keep every device that advertises a name.
        ScanSettings settings = new ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build();
        scanCb = new ScanCallback() {
            @Override public void onScanResult(int type, ScanResult r) {
                BluetoothDevice d = r.getDevice();
                if (d == null || seen.contains(d.getAddress())) return;
                String name = d.getName();
                if (name == null && r.getScanRecord() != null) name = r.getScanRecord().getDeviceName();
                if (name == null || name.trim().isEmpty()) return;  // ignore unnamed devices
                seen.add(d.getAddress());
                count[0]++;
                final String nm = name;
                main.post(() -> sl.onDevice(d, nm, r.getRssi()));
            }
        };
        try {
            scanner.startScan(null, settings, scanCb);
        } catch (Exception e) { sl.onScanDone(0); return; }
        main.postDelayed(() -> { stopScan(); sl.onScanDone(count[0]); }, timeoutMs);
    }

    public void stopScan() {
        try { if (scanner != null && scanCb != null) scanner.stopScan(scanCb); } catch (Exception ignore) {}
        scanCb = null;
    }

    public BluetoothDevice deviceFor(String mac) {
        try { return adapter != null ? adapter.getRemoteDevice(mac) : null; }
        catch (Exception e) { return null; }
    }

    // ---- Send -----------------------------------------------------------

    public void sendImage(BluetoothDevice dev, byte[] image, int type, Listener l) {
        this.listener = l;
        this.finished = false;
        this.queue = FrameProtocol.buildWrites(image, type);
        this.index = 0;
        this.totalWrites = queue.size();
        status("Connecting to " + safeName(dev) + "…");
        gatt = dev.connectGatt(ctx, false, cb, BluetoothDevice.TRANSPORT_LE);
        armConnectTimeout();
    }

    private final BluetoothGattCallback cb = new BluetoothGattCallback() {
        @Override public void onConnectionStateChange(BluetoothGatt g, int st, int newState) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                status("Connected. Finding service…");
                main.post(g::discoverServices);
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                if (!finished) end(RESULT_NO_CONNECTION, "Disconnected before the image finished.");
            }
        }

        @Override public void onServicesDiscovered(BluetoothGatt g, int st) {
            if (g.getService(NUS) != null) {
                rx = g.getService(NUS).getCharacteristic(NUS_RX);
                tx = g.getService(NUS).getCharacteristic(NUS_TX);
            }
            if (rx == null || tx == null) { end(RESULT_NO_CONNECTION, "Frame UART service not found."); return; }
            status("Negotiating link…");
            g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH);
            if (!g.requestMtu(247)) onMtuChanged(g, 23, st);
        }

        @Override public void onMtuChanged(BluetoothGatt g, int mtu, int st) {
            g.setCharacteristicNotification(tx, true);
            BluetoothGattDescriptor cccd = tx.getDescriptor(CCCD);
            if (cccd == null) { end(RESULT_NO_CONNECTION, "Cannot subscribe to frame notifications."); return; }
            if (Build.VERSION.SDK_INT >= 33) {
                g.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
            } else {
                cccd.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                g.writeDescriptor(cccd);
            }
        }

        @Override public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int st) {
            cancelConnectTimeout();
            status("Sending image…");
            writeRetries = 0;
            writeNext();
        }

        @Override public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic c, int st) {
            if (finished) return;
            if (st != BluetoothGatt.GATT_SUCCESS) { end(RESULT_NO_CONNECTION, "Write failed (status " + st + ")."); return; }
            writeRetries = 0;
            if (index < totalWrites) {
                progress(index, totalWrites);
                main.postDelayed(FrameBle.this::writeNext, WRITE_GAP_MS);   // paced: see class comment
            } else {
                status("Waiting for the frame to confirm…");
                armAckTimeout();
            }
        }

        @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c, byte[] value) {
            handleNotify(value);
        }
        @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c) {
            handleNotify(c.getValue());
        }
    };

    private void handleNotify(byte[] value) {
        if (finished) return;
        if (FrameProtocol.isAccepted(value)) {
            end(RESULT_ACCEPTED, "The frame accepted the image and is refreshing.");
        } else if (FrameProtocol.isRejected(value)) {
            end(RESULT_REJECTED, "The frame rejected the image (it received nothing valid).");
        }
    }

    private void writeNext() {
        if (finished || index >= totalWrites) return;
        byte[] v = queue.get(index);
        rx.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE);
        boolean ok;
        if (Build.VERSION.SDK_INT >= 33) {
            ok = gatt.writeCharacteristic(rx, v, BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE)
                    == BluetoothStatusCodes.SUCCESS;
        } else {
            rx.setValue(v);
            ok = gatt.writeCharacteristic(rx);
        }
        if (ok) {
            index++;                                   // advance only once accepted by the stack
        } else if (writeRetries++ < 40) {
            main.postDelayed(this::writeNext, WRITE_GAP_MS);   // stack busy: retry same packet
        } else {
            end(RESULT_NO_CONNECTION, "The link stalled during the transfer. Try again.");
        }
    }

    private Runnable connectTimeout, ackTimeout;
    private void armConnectTimeout() {
        cancelConnectTimeout();
        connectTimeout = () -> { if (!finished) end(RESULT_NO_CONNECTION,
                "Couldn't reach the frame. Move closer and Send again."); };
        main.postDelayed(connectTimeout, 15000);
    }
    private void cancelConnectTimeout() { if (connectTimeout != null) main.removeCallbacks(connectTimeout); connectTimeout = null; }
    private void armAckTimeout() {
        cancelAckTimeout();
        ackTimeout = () -> { if (!finished) end(RESULT_REJECTED,
                "No confirmation from the frame. Move the phone closer and try again."); };
        main.postDelayed(ackTimeout, 8000);
    }
    private void cancelAckTimeout() { if (ackTimeout != null) main.removeCallbacks(ackTimeout); ackTimeout = null; }

    private void end(int code, String detail) {
        finished = true;
        cancelAckTimeout();
        cancelConnectTimeout();
        final Listener l = listener;
        main.postDelayed(this::close, 400);
        if (l != null) main.post(() -> l.onResult(code, detail));
    }

    public void close() {
        try { if (gatt != null) { gatt.disconnect(); gatt.close(); } } catch (Exception ignore) {}
        gatt = null;
    }

    private String safeName(BluetoothDevice d) {
        try { String n = d.getName(); return n != null ? n : "frame"; } catch (Exception e) { return "frame"; }
    }
    private void status(String m)    { if (listener != null) main.post(() -> listener.onStatus(m)); }
    private void progress(int s,int t){ if (listener != null) main.post(() -> listener.onProgress(s, t)); }
}
