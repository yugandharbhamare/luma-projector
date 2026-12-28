package dev.luma.core;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Random;

/** Packet checks. With an interface name as argument, it answers for luma-test.local until stopped. */
public final class NameResponderTest {
    private static final String NAME = "luma.local";
    private static int checks;
    private static int failed;

    public static void main(String[] args) throws Exception {
        if (args.length == 1) {
            serve(args[0]);
            return;
        }
        Inet4Address mine = (Inet4Address) InetAddress.getByName("192.168.1.20");
        Inet4Address other = (Inet4Address) InetAddress.getByName("192.168.1.21");

        NameResponder.Reply reply = ask(mine, "luma.local", 1, 1, false);
        check("address query is answered to everyone", reply != null && !reply.direct);
        check("answer has an answer and an extra record", reply.bytes[7] == 1 && reply.bytes[11] == 1);
        check("own answer is not a conflict", !conflict(mine, reply.bytes));
        check("same name at another address is a conflict", conflict(other, reply.bytes));
        check("other names are not a conflict",
                !NameResponder.claimedByAnother("other.local", other, reply.bytes, reply.bytes.length));

        check("name ignores case", ask(mine, "LUMA.Local", 1, 1, false) != null);
        check("direct reply when asked for", ask(mine, NAME, 1, 0x8001, false).direct);
        check("legacy askers get a direct reply", ask(mine, NAME, 1, 1, true).direct);
        check("legacy reply keeps the ID", ask(mine, NAME, 1, 1, true).bytes[1] == 7);
        check("multicast reply has no ID", reply.bytes[0] == 0 && reply.bytes[1] == 0);
        // Header, the 12-byte name, then the type of the first record.
        check("IPv6 query is told there is none", ask(mine, NAME, 28, 1, false).bytes[12 + 12 + 1] == 47);
        check("other names are ignored", ask(mine, "printer.local", 1, 1, false) == null);
        check("subdomains are ignored", ask(mine, "a.luma.local", 1, 1, false) == null);
        check("other classes are ignored", ask(mine, NAME, 1, 3, false) == null);
        check("responses are not answered", answer(mine, reply.bytes) == null);
        check("a probe is answered once claimed", answer(mine, NameResponder.probe(NAME, other)) != null);
        check("a probe is not a claim", !conflict(mine, NameResponder.probe(NAME, other)));
        check("an announcement is a claim", conflict(mine, NameResponder.announcement(NAME, other)));

        byte[] loop = query(NAME, 1, 1);
        loop[12] = (byte) 0xC0;
        loop[13] = 12;
        check("a pointer loop is dropped", answer(mine, loop) == null);
        byte[] good = query(NAME, 1, 1);
        boolean safe = true;
        for (int length = 0; length < good.length; length++) {
            safe &= NameResponder.answer(NAME, mine, good, length, false) == null;
        }
        check("cut-off packets are dropped", safe);
        Random random = new Random(1);
        for (int i = 0; i < 200_000; i++) {
            byte[] noise = random.nextBoolean() ? good.clone() : reply.bytes.clone();
            for (int n = 0; n < 3; n++) {
                noise[random.nextInt(noise.length)] = (byte) random.nextInt();
            }
            NameResponder.answer(NAME, mine, noise, noise.length, random.nextBoolean());
            NameResponder.claimedByAnother(NAME, mine, noise, noise.length);
        }
        check("damaged packets never crash it", true);
        System.out.println(checks + " name checks, " + failed + " failed");
        System.exit(failed == 0 ? 0 : 1);
    }

    private static void serve(String interfaceName) throws Exception {
        NetworkInterface network = NetworkInterface.getByName(interfaceName);
        Inet4Address address = (Inet4Address) network.inetAddresses()
                .filter(a -> a instanceof Inet4Address).findFirst().orElseThrow();
        new NameResponder("luma-test", address, network, new NameResponder.Listener() {
            @Override
            public void onNameReady() {
                System.out.println("ready");
            }

            @Override
            public void onNameTaken() {
                System.out.println("taken");
            }

            @Override
            public void onNameFailed(java.io.IOException error) {
                System.out.println("failed " + error);
            }
        }).start();
    }

    private static NameResponder.Reply ask(Inet4Address mine, String name, int type, int askedClass, boolean legacy) {
        byte[] query = query(name, type, askedClass);
        return NameResponder.answer(NAME, mine, query, query.length, legacy);
    }

    private static NameResponder.Reply answer(Inet4Address mine, byte[] packet) {
        return NameResponder.answer(NAME, mine, packet, packet.length, false);
    }

    private static boolean conflict(Inet4Address mine, byte[] packet) {
        return NameResponder.claimedByAnother(NAME, mine, packet, packet.length);
    }

    private static byte[] query(String name, int type, int askedClass) {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        out.writeBytes(new byte[] {0, 7, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0});
        for (String label : name.split("\\.")) {
            out.write(label.length());
            out.writeBytes(label.getBytes());
        }
        out.writeBytes(new byte[] {0, 0, (byte) type, (byte) (askedClass >> 8), (byte) askedClass});
        return out.toByteArray();
    }

    private static void check(String what, boolean ok) {
        checks++;
        if (!ok) {
            failed++;
            System.out.println("FAILED " + what);
        }
    }
}
