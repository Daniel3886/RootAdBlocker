package com.android.dnssinkhole.e2e;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.SocketException;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.xbill.DNS.ARecord;
import org.xbill.DNS.DClass;
import org.xbill.DNS.Flags;
import org.xbill.DNS.Message;
import org.xbill.DNS.Record;
import org.xbill.DNS.Section;

/**
 * A tiny upstream resolver on a random loopback port, so end-to-end tests exercise real forwarding without
 * depending on the internet. It answers every A query with {@link #ANSWER}, or stays silent when told to.
 */
final class FakeUpstreamDns implements AutoCloseable {

    static final String ANSWER = "10.1.2.3";

    private final DatagramSocket socket;
    private final List<String> receivedQueries = new CopyOnWriteArrayList<>();
    private volatile boolean silent;

    FakeUpstreamDns() {
        try {
            socket = new DatagramSocket(0, InetAddress.getLoopbackAddress());
        } catch (SocketException e) {
            throw new IllegalStateException("Could not open fake upstream DNS socket", e);
        }
        Thread thread = new Thread(this::serve, "fake-upstream-dns");
        thread.setDaemon(true);
        thread.start();
    }

    int port() {
        return socket.getLocalPort();
    }

    /** Domains this server was asked about, without the trailing dot. */
    List<String> receivedQueries() {
        return receivedQueries;
    }

    /** When silent, queries are swallowed, so the sinkhole's upstream lookup times out. */
    void setSilent(boolean silent) {
        this.silent = silent;
    }

    private void serve() {
        byte[] buffer = new byte[4096];
        while (!socket.isClosed()) {
            try {
                DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                socket.receive(packet);
                Message query = new Message(packet.getData());
                Record question = query.getQuestion();
                String name = question.getName().toString(true);
                receivedQueries.add(name);
                if (silent) {
                    continue;
                }
                byte[] response = answer(query, question).toWire();
                socket.send(new DatagramPacket(response, response.length, packet.getAddress(), packet.getPort()));
            } catch (IOException e) {
                if (!socket.isClosed()) {
                    throw new IllegalStateException("Fake upstream DNS failed", e);
                }
            }
        }
    }

    private static Message answer(Message query, Record question) throws IOException {
        Message response = new Message(query.getHeader().getID());
        response.getHeader().setFlag(Flags.QR);
        response.getHeader().setFlag(Flags.RD);
        response.getHeader().setFlag(Flags.RA);
        response.addRecord(question, Section.QUESTION);
        response.addRecord(
                new ARecord(question.getName(), DClass.IN, 60, InetAddress.getByName(ANSWER)), Section.ANSWER);
        return response;
    }

    @Override
    public void close() {
        socket.close();
    }
}
