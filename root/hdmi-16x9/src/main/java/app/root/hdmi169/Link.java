package app.root.hdmi169;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;

interface Link extends Closeable {
    InputStream in();

    void write(byte[] message) throws IOException;

    void readTimeout(int ms);

    void send(byte[] packet, int length, int port) throws IOException;

    int receive(byte[] packet) throws IOException;

    int packetPort();

    String address();
}
