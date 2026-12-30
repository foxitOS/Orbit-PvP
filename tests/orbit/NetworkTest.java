package orbit;

import java.util.List;

/** Offline checks. Transport tests use only loopback sockets. */
public final class NetworkTest {
    public static void main(String[] args) throws Exception {
        for (String invalid : List.of(
                "", "hostname", "1.2.3", "0.0.0.0", "1.2.03.4", "256.0.0.1",
                "1.2.3.4:", "1.2.3.4:55:4", "1.2.3.4:0", "1.2.3.4:65536")) {
            try {
                OrbitNetwork.parse(invalid);
                throw new AssertionError("Unexpectedly accepted " + invalid);
            } catch (IllegalArgumentException expected) {
                // Invalid input should stop at the form.
            }
        }
        for (String input : List.of(
                " 127.0.0.1 ", "192.168.1.12:65535", "10.1.1.1:6567",
                "172.16.0.1:1", "203.0.113.1:7070")) {
            String expected = input.contains(":") ? input : input.trim() + ":6567";
            if (!expected.equals(OrbitNetwork.parse(input).text())) throw new AssertionError(input);
        }
        if (!BuildCompatibility.acceptsTag(true, 160, "desktop", 160, "official", 160, "desktop"))
            throw new AssertionError("Expected the matching host build");
        if (BuildCompatibility.acceptsTag(false, 160, "other", 160, "official", 160, "desktop"))
            throw new AssertionError("Accepted an unrelated distribution");
        if (BuildCompatibility.acceptsTag(false, -1, "official", 160, "official", 160, "official"))
            throw new AssertionError("Accepted an unnumbered remote client");
        // A platform linkage failure during the first frame must stay local
        // to the optional integration. Later frames should not retry it.
        final int[] calls=new int[2];
        SteamPlay broken=new SteamPlay(){
            public void pump(){calls[0]++;throw new IllegalAccessError("test-only Steam API mismatch");}
            public void close(){calls[1]++;}
            public void connecting(String ip,int port){}
            public boolean hop(int dest){return true;}
            public void stopHost(){}
            public void invite(){}
        };
        SteamPlay optional=new OptionalSteam(broken);
        optional.pump();optional.pump();optional.close();
        if(calls[0]!=1||calls[1]!=1||optional.hop(2))throw new AssertionError("Steam fallback");
        LinkCheck.test();
        PortTest.test();
        System.out.println("Passed 15 address checks and 3 build tag checks.");
    }
}
