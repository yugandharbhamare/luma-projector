package dev.luma.home;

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
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.Objects;

import dev.luma.core.NameResponder;

/** Listens for paired phones and answers for luma.local. It runs only once a phone has been added, or while adding one. */
public final class Receiver extends Service {
    static final String NAME = "luma";
    private static final long RETRY_MS = 60_000;
    static volatile boolean portBusy;
    private static volatile RelayLink away;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable retry = this::announceName;
    private PhoneServer server;
    private ConnectivityManager.NetworkCallback networkCallback;
    private WifiManager.MulticastLock multicast;
    private NameResponder responder;
    private LinkProperties link;
    private Inet4Address namedAddress;

    static void startIfPaired(Context context) {
        if (!Phones.get(context).list().isEmpty()) {
            start(context);
        }
    }

    static void start(Context context) {
        try {
            context.startForegroundService(new Intent(context, Receiver.class));
        } catch (IllegalStateException e) {
            // Android may refuse a start from the background. Opening Luma tries again.
            Log.w("Luma", "Receiver not started", e);
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel("receiver", getString(R.string.phones), NotificationManager.IMPORTANCE_LOW));
        startForeground(1, new Notification.Builder(this, "receiver")
                .setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
                .setContentTitle(getString(R.string.receiver_on))
                .build());
        try {
            server = new PhoneServer(getApplicationContext(), PhoneServer.PORT);
            server.start();
            portBusy = false;
        } catch (IOException e) {
            Log.e("Luma", "Could not open the phone port", e);
            portBusy = true;
            stopSelf();
            return;
        }
        networkCallback = new ConnectivityManager.NetworkCallback() {
            @Override
            public void onAvailable(Network network) {
                RelayLink current = away;
                if (current != null) {
                    current.hurry();
                }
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
                link = null;
                stopName();
            }
        };
        // Without this, Wi-Fi drops the multicast packets that ask for luma.local.
        multicast = getApplicationContext().getSystemService(WifiManager.class).createMulticastLock("luma-name");
        multicast.setReferenceCounted(false);
        multicast.acquire();
        getSystemService(ConnectivityManager.class).registerDefaultNetworkCallback(networkCallback, handler);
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
        stopName();
        Inet4Address address = link == null ? null : localAddress(link);
        if (address == null) {
            return;
        }
        try {
            NetworkInterface network = NetworkInterface.getByName(link.getInterfaceName());
            if (network != null) {
                namedAddress = address;
                responder = new NameResponder(NAME, address, network, new NameListener());
                responder.start();
            }
        } catch (SocketException e) {
            retryName();
        }
    }

    /** Only after a failure, so nothing runs while all is well. */
    private void retryName() {
        handler.removeCallbacks(retry);
        handler.postDelayed(retry, RETRY_MS);
    }

    private void stopName() {
        namedAddress = null;
        if (responder != null) {
            responder.close();
            responder = null;
        }
    }

    /** Called from the responder's thread. A replaced responder must not restart the newer one. */
    private final class NameListener implements NameResponder.Listener {
        @Override
        public void onNameReady() { }

        @Override
        public void onNameTaken() {
            again();
        }

        @Override
        public void onNameFailed(IOException error) {
            again();
        }

        private void again() {
            Thread from = Thread.currentThread();
            handler.post(() -> {
                if (from == responder) {
                    retryName();
                }
            });
        }
    }

    /** Whether Claude and ChatGPT can reach the projector from outside right now. */
    static boolean awayConnected() {
        RelayLink current = away;
        return current != null && current.connected();
    }

    private void followAwaySwitch() {
        boolean wanted = server != null && Away.on(this);
        if (wanted && away == null) {
            away = new RelayLink(Away.relay(this), Away.key(this), server::answerAway);
            away.start();
        } else if (!wanted) {
            stopAway();
        }
    }

    private static void stopAway() {
        if (away != null) {
            away.close();
            away = null;
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        followAwaySwitch();
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (networkCallback != null) {
            getSystemService(ConnectivityManager.class).unregisterNetworkCallback(networkCallback);
        }
        stopName();
        stopAway();
        if (multicast != null) {
            multicast.release();
        }
        if (server != null) {
            server.close();
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
