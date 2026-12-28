package dev.luma.core;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.MulticastSocket;
import java.net.NetworkInterface;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;

/**
 * Answers for one name, such as luma.local, on the home network (multicast DNS, RFC 6762). The projector's
 * hardware address changes when it restarts, so its IP address can't be reserved in the router.
 *
 * <p>Handles one IPv4 address on one network. Create a new one when either changes. It does not suppress
 * answers that the asker already knows, which costs a few extra small packets.
 */
public final class NameResponder extends Thread implements Closeable {
    public interface Listener {
        void onNameReady();

        /** Another device already answers for the name. */
        void onNameTaken();

        void onNameFailed(IOException error);
    }

    static final int PORT = 5353;
    static final int TYPE_A = 1;
    static final int TYPE_NSEC = 47;
    static final int TYPE_ANY = 255;
    private static final int CLASS_IN = 1;
    /** In a question it asks for a direct reply. In a record it replaces what others have cached. */
    private static final int TOP_BIT = 0x8000;
    private static final int TTL_SECONDS = 120;
    private static final int LEGACY_TTL_SECONDS = 10;
    private static final int PROBE_WAIT_MS = 250;

    private final String name;
    private final Inet4Address address;
    private final NetworkInterface network;
    private final Listener listener;
    private volatile boolean closed;
    private volatile MulticastSocket socket;

    public NameResponder(String label, Inet4Address address, NetworkInterface network, Listener listener) {
        super("luma-name");
        this.name = label + ".local";
        this.address = address;
        this.network = network;
        this.listener = listener;
    }

    @Override
    public void run() {
        try (MulticastSocket open = new MulticastSocket(null)) {
            socket = open;
            // Android's own service discovery may hold the same port.
            open.setReuseAddress(true);
            open.bind(new InetSocketAddress(PORT));
            InetSocketAddress group = new InetSocketAddress(InetAddress.getByName("224.0.0.251"), PORT);
            open.setNetworkInterface(network);
            open.setTimeToLive(255);
            open.joinGroup(group, network);
            for (int i = 0; i < 3 && !closed; i++) {
                send(open, probe(name, address), group);
                if (takenWithin(open, PROBE_WAIT_MS)) {
                    listener.onNameTaken();
                    return;
                }
            }
            if (closed) {
                return;
            }
            listener.onNameReady();
            send(open, announcement(name, address), group);
            open.setSoTimeout(1000);
            boolean announcedTwice = false;
            byte[] buffer = new byte[9000];
            while (!closed) {
                DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                try {
                    open.receive(packet);
                } catch (SocketTimeoutException e) {
                    if (!announcedTwice) {
                        send(open, announcement(name, address), group);
                        announcedTwice = true;
                        open.setSoTimeout(0);
                    }
                    continue;
                }
                InetAddress from = packet.getAddress();
                if (!from.isSiteLocalAddress() && !from.isLinkLocalAddress()) {
                    continue;
                }
                boolean legacy = packet.getPort() != PORT;
                Reply reply = answer(name, address, packet.getData(), packet.getLength(), legacy);
                if (reply != null) {
                    send(open, reply.bytes, reply.direct ? (InetSocketAddress) packet.getSocketAddress() : group);
                }
            }
        } catch (IOException e) {
            if (!closed) {
                listener.onNameFailed(e);
            }
        }
    }

    @Override
    public void close() {
        closed = true;
        MulticastSocket open = socket;
        if (open != null) {
            open.close();
        }
    }

    private static void send(MulticastSocket socket, byte[] bytes, InetSocketAddress to) throws IOException {
        socket.send(new DatagramPacket(bytes, bytes.length, to));
    }

    private boolean takenWithin(MulticastSocket open, int millis) throws IOException {
        long end = System.nanoTime() + millis * 1_000_000L;
        byte[] buffer = new byte[9000];
        for (long left; (left = (end - System.nanoTime()) / 1_000_000L) > 0; ) {
            open.setSoTimeout((int) left);
            DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
            try {
                open.receive(packet);
            } catch (SocketTimeoutException e) {
                return false;
            }
            if (claimedByAnother(name, address, packet.getData(), packet.getLength())) {
                return true;
            }
        }
        return false;
    }

    static final class Reply {
        final byte[] bytes;
        final boolean direct;

        Reply(byte[] bytes, boolean direct) {
            this.bytes = bytes;
            this.direct = direct;
        }
    }

    /** Returns null when the packet doesn't ask about the name. Legacy askers are ordinary DNS tools. */
    static Reply answer(String name, Inet4Address address, byte[] packet, int length, boolean legacy) {
        try {
            Reader in = new Reader(packet, length);
            int id = in.u16();
            int flags = in.u16();
            int questions = in.u16();
            in.skip(6);
            if ((flags & 0xF800) != 0) {
                return null; // A response, or not a standard query.
            }
            boolean asked = false;
            boolean wantsAddress = false;
            boolean direct = true;
            int legacyType = 0;
            for (int i = 0; i < questions; i++) {
                String about = in.name();
                int type = in.u16();
                int askedClass = in.u16();
                if (!about.equalsIgnoreCase(name) || (askedClass & ~TOP_BIT) != CLASS_IN) {
                    continue;
                }
                if (!asked) {
                    legacyType = type;
                }
                asked = true;
                wantsAddress |= type == TYPE_A || type == TYPE_ANY;
                direct &= (askedClass & TOP_BIT) != 0;
            }
            if (!asked) {
                return null;
            }
            int ttl = legacy ? LEGACY_TTL_SECONDS : TTL_SECONDS;
            Writer out = new Writer().header(legacy ? id : 0, 0x8400, legacy ? 1 : 0, 1, 0, 1);
            if (legacy) {
                out.name(name).u16(legacyType).u16(CLASS_IN);
            }
            // Saying that no IPv6 address exists stops phones from waiting for one.
            if (wantsAddress) {
                out.address(name, address, ttl, !legacy).onlyAddress(name, ttl, !legacy);
            } else {
                out.onlyAddress(name, ttl, !legacy).address(name, address, ttl, !legacy);
            }
            return new Reply(out.bytes(), legacy || direct);
        } catch (IOException e) {
            return null; // Malformed. Anyone on the network can send one.
        }
    }

    static boolean claimedByAnother(String name, Inet4Address address, byte[] packet, int length) {
        try {
            Reader in = new Reader(packet, length);
            in.skip(2);
            if ((in.u16() & 0x8000) == 0) {
                return false;
            }
            int questions = in.u16();
            int records = in.u16() + in.u16() + in.u16();
            for (int i = 0; i < questions; i++) {
                in.name();
                in.skip(4);
            }
            for (int i = 0; i < records; i++) {
                String about = in.name();
                int type = in.u16();
                in.skip(2);
                long ttl = ((long) in.u16() << 16) | in.u16();
                byte[] data = in.bytes(in.u16());
                boolean same = type == TYPE_A && java.util.Arrays.equals(data, address.getAddress());
                if (about.equalsIgnoreCase(name) && ttl > 0 && type != TYPE_NSEC && !same) {
                    return true;
                }
            }
        } catch (IOException e) {
            return false;
        }
        return false;
    }

    /** Asks for a reply to everyone. A direct one could go to another program that shares the port. */
    static byte[] probe(String name, Inet4Address address) throws IOException {
        return new Writer().header(0, 0, 1, 0, 1, 0).name(name).u16(TYPE_ANY).u16(CLASS_IN)
                .address(name, address, TTL_SECONDS, false).bytes();
    }

    static byte[] announcement(String name, Inet4Address address) throws IOException {
        return new Writer().header(0, 0x8400, 0, 1, 0, 1)
                .address(name, address, TTL_SECONDS, true).onlyAddress(name, TTL_SECONDS, true).bytes();
    }

    private static final class Writer {
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        private final DataOutputStream out = new DataOutputStream(bytes);

        Writer header(int id, int flags, int questions, int answers, int authorities, int extras) throws IOException {
            return u16(id).u16(flags).u16(questions).u16(answers).u16(authorities).u16(extras);
        }

        Writer u16(int value) throws IOException {
            out.writeShort(value);
            return this;
        }

        Writer name(String name) throws IOException {
            for (String label : name.split("\\.")) {
                byte[] text = label.getBytes(StandardCharsets.UTF_8);
                out.writeByte(text.length);
                out.write(text);
            }
            out.writeByte(0);
            return this;
        }

        Writer address(String name, Inet4Address address, int ttl, boolean replace) throws IOException {
            name(name).u16(TYPE_A).u16(replace ? CLASS_IN | TOP_BIT : CLASS_IN);
            out.writeInt(ttl);
            u16(4);
            out.write(address.getAddress());
            return this;
        }

        /** An NSEC record that lists type A as the only record the name has. */
        Writer onlyAddress(String name, int ttl, boolean replace) throws IOException {
            byte[] next = new Writer().name(name).bytes();
            name(name).u16(TYPE_NSEC).u16(replace ? CLASS_IN | TOP_BIT : CLASS_IN);
            out.writeInt(ttl);
            u16(next.length + 3);
            out.write(next);
            out.write(new byte[] {0, 1, 0x40});
            return this;
        }

        byte[] bytes() {
            return bytes.toByteArray();
        }
    }

    private static final class Reader {
        private final byte[] data;
        private final int length;
        private int at;

        Reader(byte[] data, int length) {
            this.data = data;
            this.length = length;
        }

        private int u8(int index) throws IOException {
            if (index >= length) {
                throw new IOException("Packet ends early");
            }
            return data[index] & 0xFF;
        }

        int u16() throws IOException {
            int value = u8(at) << 8 | u8(at + 1);
            at += 2;
            return value;
        }

        void skip(int count) throws IOException {
            if (at + count > length) {
                throw new IOException("Packet ends early");
            }
            at += count;
        }

        byte[] bytes(int count) throws IOException {
            skip(count);
            return java.util.Arrays.copyOfRange(data, at - count, at);
        }

        /** Follows compression pointers, which may only point backwards, so a loop is impossible. */
        String name() throws IOException {
            StringBuilder name = new StringBuilder();
            int from = at;
            int limit = at;
            boolean jumped = false;
            while (true) {
                int size = u8(from);
                if ((size & 0xC0) == 0xC0) {
                    int target = (size & 0x3F) << 8 | u8(from + 1);
                    if (!jumped) {
                        at = from + 2;
                    }
                    if (target >= limit) {
                        throw new IOException("Pointer does not go backwards");
                    }
                    jumped = true;
                    limit = target;
                    from = target;
                } else if (size > 63) {
                    throw new IOException("Unknown label type");
                } else if (size == 0) {
                    if (!jumped) {
                        at = from + 1;
                    }
                    return name.toString();
                } else {
                    u8(from + size);
                    if (name.length() > 0) {
                        name.append('.');
                    }
                    name.append(new String(data, from + 1, size, StandardCharsets.UTF_8));
                    if (name.length() > 255) {
                        throw new IOException("Name too long");
                    }
                    from += size + 1;
                }
            }
        }
    }
}
