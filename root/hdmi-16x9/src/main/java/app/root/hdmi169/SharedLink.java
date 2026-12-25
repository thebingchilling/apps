package app.root.hdmi169;

import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructPollfd;

import java.io.IOException;
import java.io.InputStream;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;

// A connection system_server opened and handed over. Android's rules let System UI read, write and shut it down, no more.
final class SharedLink implements Link {
    private static final int PACKET_WAIT_MS = 1_000;

    private final ParcelFileDescriptor conversation;
    private final ParcelFileDescriptor packets;
    private final InetAddress display;
    private final int packetPort;
    private final String address;
    private volatile int readTimeout;
    private final Object closing = new Object();
    private volatile boolean closed;

    SharedLink(Bundle from) throws IOException {
        conversation = from.getParcelable("conversation");
        packets = from.getParcelable("packets");
        display = InetAddress.getByAddress(from.getByteArray("display"));
        address = InetAddress.getByAddress(from.getByteArray("address")).getHostAddress();
        packetPort = from.getInt("packetPort");
    }

    // The two are copies: the ones given stay the caller's to close.
    static Bundle pack(Socket conversation, DatagramSocket packets) throws IOException {
        Bundle data = new Bundle();
        data.putParcelable("conversation", ParcelFileDescriptor.fromSocket(conversation));
        data.putParcelable("packets", ParcelFileDescriptor.fromDatagramSocket(packets));
        data.putByteArray("display", conversation.getInetAddress().getAddress());
        data.putByteArray("address", conversation.getLocalAddress().getAddress());
        data.putInt("packetPort", packets.getLocalPort());
        return data;
    }

    static void discard(Bundle data) {
        for (String side : new String[] {"display", "test"}) {
            Bundle link = data.getBundle(side);
            if (link == null) continue;
            for (String key : new String[] {"conversation", "packets"}) {
                ParcelFileDescriptor fd = link.getParcelable(key);
                try {
                    if (fd != null) fd.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    private boolean ready(ParcelFileDescriptor from, int ms) throws IOException, ErrnoException {
        if (closed) throw new IOException("closed");
        StructPollfd poll = new StructPollfd();
        poll.fd = from.getFileDescriptor();
        poll.events = (short) OsConstants.POLLIN;
        return Os.poll(new StructPollfd[] {poll}, ms) > 0;
    }

    @Override
    public InputStream in() {
        return new InputStream() {
            @Override
            public int read() throws IOException {
                byte[] one = new byte[1];
                return read(one, 0, 1) < 0 ? -1 : one[0] & 0xff;
            }

            @Override
            public int read(byte[] to, int offset, int length) throws IOException {
                try {
                    if (!ready(conversation, readTimeout == 0 ? -1 : readTimeout)) throw new SocketTimeoutException();
                    synchronized (SharedLink.this) {
                        if (closed) throw new IOException("closed");
                        int n = Os.read(conversation.getFileDescriptor(), to, offset, length);
                        return n == 0 ? -1 : n;
                    }
                } catch (ErrnoException e) {
                    throw new IOException(e);
                }
            }
        };
    }

    @Override
    public synchronized void write(byte[] message) throws IOException {
        if (closed) throw new IOException("closed");
        try {
            for (int done = 0; done < message.length; ) {
                done += Os.write(conversation.getFileDescriptor(), message, done, message.length - done);
            }
        } catch (ErrnoException e) {
            throw new IOException(e);
        }
    }

    @Override
    public void readTimeout(int ms) {
        readTimeout = ms;
    }

    @Override
    public synchronized void send(byte[] packet, int length, int port) throws IOException {
        if (closed) throw new IOException("closed");
        try {
            Os.sendto(packets.getFileDescriptor(), packet, 0, length, 0, display, port);
        } catch (ErrnoException e) {
            throw new IOException(e);
        }
    }

    @Override
    public int receive(byte[] packet) throws IOException {
        try {
            while (true) {
                if (!ready(packets, PACKET_WAIT_MS)) continue;
                synchronized (this) {
                    if (closed) throw new IOException("closed");
                    return Os.read(packets.getFileDescriptor(), packet, 0, packet.length);
                }
            }
        } catch (ErrnoException e) {
            throw new IOException(e);
        }
    }

    @Override
    public int packetPort() {
        return packetPort;
    }

    @Override
    public String address() {
        return address;
    }

    @Override
    public void close() throws IOException {
        // One at a time, or the second could shut down whatever got the first one's number next.
        synchronized (closing) {
            if (closed) return;
            // Wakes a read or write that is waiting; closing alone doesn't.
            try {
                Os.shutdown(conversation.getFileDescriptor(), OsConstants.SHUT_RDWR);
            } catch (ErrnoException ignored) {
            }
            synchronized (this) {
                closed = true;
                conversation.close();
                packets.close();
            }
        }
    }
}
