package name.krot.adbsshtunnel;

import java.io.IOException;
import java.net.*;

/** CI only. The two source addresses are loopback aliases, not real Android transports. */
public final class HandoffFixture {
    private static HandoffTransport.Path via(String source) {
        return new HandoffTransport.Path() {
            @Override public Socket create() throws IOException {
                Socket result = new Socket();
                result.bind(new InetSocketAddress(source, 0));
                return result;
            }
            @Override public InetAddress resolve(String host) throws IOException {
                if (!"127.0.0.1".equals(host)) throw new IOException("Test connections must be local");
                return InetAddress.getByName(host);
            }
        };
    }
    public static void main(String[] args) throws Exception {
        try (HandoffTransport transport = new HandoffTransport(args[0])) {
            transport.run(via("127.0.0.2"), via("127.0.0.3"), Integer.parseInt(args[1]),
                    () -> System.out.println("keys"), () -> System.out.println("wifi"));
        }
    }
}
