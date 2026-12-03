package com.appine.adb;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.net.wifi.WifiManager;
import android.util.Log;

import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Finds this phone's own adb pairing / connect ports over mDNS (AntiGem-style). */
public final class MdnsScanner {
    public static final String SERVICE_PAIRING = "_adb-tls-pairing._tcp.";
    public static final String SERVICE_CONNECT = "_adb-tls-connect._tcp.";
    private static final String TAG = "AppineMdns";

    public interface Listener {
        void onService(String serviceType, int port);
        void onError(String message);
    }

    private final Context context;
    private final Map<String, NsdManager.DiscoveryListener> discoveries = new LinkedHashMap<>();
    private final ArrayDeque<NsdServiceInfo> queue = new ArrayDeque<>();
    private NsdManager nsd;
    private WifiManager.MulticastLock multicastLock;
    private Listener listener;
    private boolean resolving;
    private boolean running;

    public MdnsScanner(Context context) {
        this.context = context.getApplicationContext();
    }

    public synchronized void start(Listener listener) {
        stop();
        this.listener = listener;
        nsd = (NsdManager) context.getSystemService(Context.NSD_SERVICE);
        if (nsd == null) {
            notifyError("系统没有 mDNS 服务");
            return;
        }
        acquireLock();
        running = true;
        discover(SERVICE_PAIRING);
        discover(SERVICE_CONNECT);
    }

    /** Watches only [serviceType] (pairing while the dialog is open, connect for auto-connect). */
    public synchronized void startService(String serviceType, Listener listener) {
        stop();
        this.listener = listener;
        nsd = (NsdManager) context.getSystemService(Context.NSD_SERVICE);
        if (nsd == null) {
            notifyError("系统没有 mDNS 服务");
            return;
        }
        acquireLock();
        running = true;
        discover(serviceType);
    }

    private void acquireLock() {
        try {
            WifiManager wifi = (WifiManager) context.getApplicationContext()
                    .getSystemService(Context.WIFI_SERVICE);
            if (wifi != null) {
                multicastLock = wifi.createMulticastLock("appine-adb-mdns");
                multicastLock.setReferenceCounted(true);
                multicastLock.acquire();
            }
        } catch (Throwable failure) {
            Log.w(TAG, "MulticastLock failed", failure);
        }
    }

    private void discover(String type) {
        NsdManager.DiscoveryListener discovery = new NsdManager.DiscoveryListener() {
            @Override
            public void onServiceFound(NsdServiceInfo info) {
                Log.d(TAG, "found " + info.getServiceType() + " " + info.getServiceName());
                synchronized (MdnsScanner.this) {
                    queue.add(info);
                }
                resolveNext();
            }

            @Override
            public void onServiceLost(NsdServiceInfo info) {}

            @Override
            public void onDiscoveryStarted(String serviceType) {}

            @Override
            public void onDiscoveryStopped(String serviceType) {}

            @Override
            public void onStartDiscoveryFailed(String serviceType, int errorCode) {
                notifyError("mDNS 扫描失败：" + errorCode);
            }

            @Override
            public void onStopDiscoveryFailed(String serviceType, int errorCode) {}
        };
        discoveries.put(type, discovery);
        try {
            nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, discovery);
        } catch (Throwable failure) {
            Log.w(TAG, "discover failed " + type, failure);
        }
    }

    private void resolveNext() {
        NsdServiceInfo info;
        synchronized (this) {
            if (!running || resolving || queue.isEmpty()) return;
            info = queue.poll();
            resolving = true;
        }
        final NsdServiceInfo target = info;
        try {
            nsd.resolveService(target, new NsdManager.ResolveListener() {
                @Override
                public void onResolveFailed(NsdServiceInfo serviceInfo, int errorCode) {
                    Log.d(TAG, "resolve failed " + serviceInfo.getServiceType() + " " + errorCode);
                    synchronized (MdnsScanner.this) { resolving = false; }
                    resolveNext();
                }

                @Override
                public void onServiceResolved(NsdServiceInfo serviceInfo) {
                    synchronized (MdnsScanner.this) { resolving = false; }
                    InetAddress address = serviceInfo.getHost();
                    boolean local = isLocalAddress(address);
                    Log.d(TAG, "resolved " + serviceInfo.getServiceType() + " " + address + ":"
                            + serviceInfo.getPort() + " local=" + local);
                    // Only this phone: other phones on the Wi-Fi advertise the same services.
                    if (local && serviceInfo.getPort() > 0) {
                        Listener current = listener;
                        if (current != null) {
                            current.onService(serviceInfo.getServiceType(), serviceInfo.getPort());
                        }
                    }
                    resolveNext();
                }
            });
        } catch (Throwable failure) {
            synchronized (this) { resolving = false; }
            Log.w(TAG, "resolve failed", failure);
            resolveNext();
        }
    }

    private boolean isLocalAddress(InetAddress address) {
        if (address == null) return false;
        if (address.isLoopbackAddress()) return true;
        try {
            return NetworkInterface.getByInetAddress(address) != null;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private void notifyError(String message) {
        Listener current = listener;
        if (current != null) current.onError(message);
    }

    public synchronized void stop() {
        running = false;
        listener = null;
        resolving = false;
        queue.clear();
        for (Map.Entry<String, NsdManager.DiscoveryListener> entry : discoveries.entrySet()) {
            try {
                if (nsd != null) nsd.stopServiceDiscovery(entry.getValue());
            } catch (Throwable ignored) {}
        }
        discoveries.clear();
        if (multicastLock != null) {
            try {
                if (multicastLock.isHeld()) multicastLock.release();
            } catch (Throwable ignored) {}
            multicastLock = null;
        }
    }

    /** First locally advertised port for [serviceType], or -1 after [timeoutMs]. */
    public static int findPort(Context context, String serviceType, long timeoutMs) {
        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicInteger found = new AtomicInteger(-1);
        MdnsScanner scanner = new MdnsScanner(context);
        scanner.startService(serviceType, new Listener() {
            @Override
            public void onService(String type, int port) {
                if (found.compareAndSet(-1, port)) latch.countDown();
            }

            @Override
            public void onError(String message) {
                Log.w(TAG, message);
            }
        });
        try {
            latch.await(Math.max(1000L, timeoutMs), TimeUnit.MILLISECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } finally {
            scanner.stop();
        }
        return found.get();
    }
}
