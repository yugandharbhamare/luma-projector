package dev.luma.probe;

import android.app.ActivityManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.wifi.WifiManager;
import android.os.Debug;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.Objects;

import dev.luma.core.NameResponder;

/** Keeps the test connection open. The journal shows any gap when Android stops it. */
public final class ReceiverService extends Service {
    private static final long HEARTBEAT_MS = 60_000;
    private static final String NAME = "luma";
    static volatile boolean running;
    static volatile String nameStatus = "off";
    static volatile boolean fastWifi;
    private static ReceiverService current;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private TestServer server;
    private ConnectivityManager.NetworkCallback networkCallback;
    private WifiManager.MulticastLock multicast;
    private WifiManager.WifiLock fast;
    private NameResponder responder;
    private LinkProperties link;
    private Inet4Address namedAddress;

    static void start(Context context) {
        Projector.get(context).prefs().edit().putBoolean("receiver", true).apply();
        context.startForegroundService(new Intent(context, ReceiverService.class));
    }

    static void stop(Context context) {
        Projector.get(context).prefs().edit().putBoolean("receiver", false).apply();
        context.stopService(new Intent(context, ReceiverService.class));
    }

    /** Starts the receiver again after a restart or an update, if it was on before. */
    static void restore(Context context, String startedBy) {
        if (running || !Projector.get(context).prefs().getBoolean("receiver", false)) {
            return;
        }
        try {
            context.startForegroundService(new Intent(context, ReceiverService.class));
            Journal.add(context, "receiver_restore", "started_by", startedBy);
        } catch (IllegalStateException e) {
            // Android 12 and later refuse most starts from the background.
            Journal.add(context, "receiver_restore", "started_by", startedBy, "error", e.getClass().getSimpleName());
        }
    }

    /** Needs the receiver to be on, and goes back to off with it. */
    static void toggleFastWifi(Context context) {
        if (current == null) {
            Journal.add(context, "fast_wifi", "error", "receiver is off");
            return;
        }
        if (fastWifi) {
            current.fast.release();
        } else {
            current.fast.acquire();
        }
        fastWifi = current.fast.isHeld();
        Journal.add(context, "fast_wifi", "on", fastWifi);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        NotificationManager notifications = getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(
                new NotificationChannel("receiver", "Test receiver", NotificationManager.IMPORTANCE_LOW));
        startForeground(1, new Notification.Builder(this, "receiver")
                .setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
                .setContentTitle("Luma Probe test receiver is on")
                .build());
        try {
            server = new TestServer(getApplicationContext());
            server.start();
        } catch (IOException e) {
            Log.e("LumaProbe", "Could not open the test port", e);
            Journal.add(this, "receiver_failed", "error", e.getClass().getSimpleName());
            stopSelf();
            return;
        }
        running = true;
        current = this;
        Journal.add(this, "receiver_started",
                "process_age_ms", SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime());
        networkCallback = new ConnectivityManager.NetworkCallback() {
            @Override
            public void onAvailable(Network network) {
                Journal.add(ReceiverService.this, "network_available");
            }

            @Override
            public void onLinkPropertiesChanged(Network network, LinkProperties properties) {
                link = properties;
                if (!Objects.equals(localAddress(properties), namedAddress)) {
                    announceName();
                }
            }

            @Override
            public void onLost(Network network) {
                Journal.add(ReceiverService.this, "network_lost");
                link = null;
                stopName("no network");
            }
        };
        // Without this, Wi-Fi drops the multicast packets that ask for luma.local.
        multicast = getApplicationContext().getSystemService(WifiManager.class).createMulticastLock("luma-name");
        multicast.setReferenceCounted(false);
        multicast.acquire();
        // Asks the Wi-Fi chip for low delay. Off until button 21, to compare. FULL_HIGH_PERF, tried in 0.4, did nothing.
        fast = getApplicationContext().getSystemService(WifiManager.class)
                .createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "luma-fast");
        fast.setReferenceCounted(false);
        getSystemService(ConnectivityManager.class).registerDefaultNetworkCallback(networkCallback, handler);
        handler.postDelayed(this::heartbeat, HEARTBEAT_MS);
    }

    private static Inet4Address localAddress(LinkProperties properties) {
        for (LinkAddress address : properties.getLinkAddresses()) {
            if (address.getAddress() instanceof Inet4Address && address.getAddress().isSiteLocalAddress()) {
                return (Inet4Address) address.getAddress();
            }
        }
        return null;
    }

    /** Runs on the main thread, as does everything else that touches the responder. */
    private void announceName() {
        stopName("starting");
        Inet4Address address = link == null ? null : localAddress(link);
        if (address == null) {
            nameStatus = "no network";
            return;
        }
        try {
            NetworkInterface network = NetworkInterface.getByName(link.getInterfaceName());
            if (network == null) {
                nameStatus = "failed";
                return;
            }
            namedAddress = address;
            responder = new NameResponder(NAME, address, network, new NameListener());
            responder.start();
        } catch (SocketException e) {
            nameStatus = "failed";
            Journal.add(this, "name_failed", "error", String.valueOf(e));
        }
    }

    private void stopName(String status) {
        nameStatus = status;
        namedAddress = null;
        if (responder != null) {
            responder.close();
            responder = null;
        }
    }

    /** Called from the responder's thread. A replaced responder must not overwrite the newer status. */
    private final class NameListener implements NameResponder.Listener {
        private void report(String status, String event, Object error) {
            Thread from = Thread.currentThread();
            handler.post(() -> {
                if (from == responder) {
                    nameStatus = status;
                    Journal.add(ReceiverService.this, event, "error", error);
                }
            });
        }

        @Override
        public void onNameReady() {
            report(NAME + ".local", "name_ready", null);
        }

        @Override
        public void onNameTaken() {
            report("another device already uses " + NAME + ".local", "name_taken", null);
        }

        @Override
        public void onNameFailed(IOException error) {
            report("failed", "name_failed", String.valueOf(error));
        }
    }

    private void heartbeat() {
        if (responder == null || !responder.isAlive()) {
            announceName();
        }
        ActivityManager.MemoryInfo memory = new ActivityManager.MemoryInfo();
        getSystemService(ActivityManager.class).getMemoryInfo(memory);
        Journal.add(this, "receiver_alive", "ram_available_mb", memory.availMem >> 20, "low_memory", memory.lowMemory,
                "own_pss_kb", Debug.getPss());
        handler.postDelayed(this::heartbeat, HEARTBEAT_MS);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (networkCallback != null) {
            getSystemService(ConnectivityManager.class).unregisterNetworkCallback(networkCallback);
        }
        stopName("off");
        if (multicast != null) {
            multicast.release();
            fast.release();
        }
        fastWifi = false;
        current = null;
        if (server != null) {
            server.close();
        }
        if (running) {
            Journal.add(this, "receiver_stopped");
        }
        running = false;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
