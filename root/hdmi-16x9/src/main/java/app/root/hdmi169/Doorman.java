package app.root.hdmi169;

import java.io.Closeable;
import java.io.IOException;
import java.net.BindException;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;

// Lets the display in, and only it. Runs in system_server: System UI may not open connections, only use them.
final class Doorman implements Closeable {
    private static final int CONNECT_MS = 30_000;

    interface Guest {
        void arrived(Socket conversation, DatagramSocket packets) throws IOException;
    }

    private final InetAddress address;
    private final ServerSocket door;
    private int ourPort = -1;

    // Only on the address shared with the display, so nothing else on the network can ask for the picture.
    Doorman(InetAddress address, int port) throws IOException {
        this.address = address;
        door = new ServerSocket(port, 1, address);
    }

    Socket call() throws IOException {
        Socket ourselves = new Socket(address, door.getLocalPort());
        ourselves.setTcpNoDelay(true);
        ourPort = ourselves.getLocalPort();
        return ourselves;
    }

    void await(Guest guest) throws IOException {
        long end = System.nanoTime() + CONNECT_MS * 1_000_000L;
        try {
            while (true) {
                int left = (int) ((end - System.nanoTime()) / 1_000_000);
                if (left <= 0) throw new SocketTimeoutException();
                door.setSoTimeout(left);
                try (Socket client = door.accept()) {
                    if (!trusts(client)) continue;
                    client.setTcpNoDelay(true);
                    try (DatagramSocket packets = new DatagramSocket(0, address)) {
                        // Small, so a slow connection shows at once instead of as a growing delay.
                        packets.setSendBufferSize(1 << 18);
                        guest.arrived(client, packets);
                    }
                    return;
                }
            }
        } finally {
            close();
        }
    }

    private boolean trusts(Socket client) throws IOException {
        return ourPort >= 0 ? client.getPort() == ourPort : !isThisPhone(client.getInetAddress());
    }

    // An app on this phone can reach the port too, from any of the phone's addresses; only those can be bound.
    static boolean isThisPhone(InetAddress address) throws IOException {
        try (ServerSocket mine = new ServerSocket(0, 1, address)) {
            return true;
        } catch (BindException e) {
            return false;
        }
    }

    @Override
    public void close() throws IOException {
        door.close();
    }
}
