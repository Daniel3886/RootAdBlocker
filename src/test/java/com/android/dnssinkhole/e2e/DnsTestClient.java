package com.android.dnssinkhole.e2e;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.DatagramSocket;
import java.net.SocketException;
import java.time.Duration;
import java.util.List;
import org.xbill.DNS.ARecord;
import org.xbill.DNS.DClass;
import org.xbill.DNS.Message;
import org.xbill.DNS.Name;
import org.xbill.DNS.Record;
import org.xbill.DNS.Section;
import org.xbill.DNS.SimpleResolver;
import org.xbill.DNS.Type;

/** Sends real DNS queries over UDP to the sinkhole, the way a phone or laptop on the network would. */
final class DnsTestClient {

    private final SimpleResolver resolver;

    DnsTestClient(int port) {
        try {
            resolver = new SimpleResolver("127.0.0.1");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        resolver.setPort(port);
        resolver.setTimeout(Duration.ofSeconds(3));
    }

    Message query(String domain) {
        try {
            Record question = Record.newRecord(Name.fromString(domain + "."), Type.A, DClass.IN);
            return resolver.send(Message.newQuery(question));
        } catch (IOException e) {
            throw new UncheckedIOException("DNS query for " + domain + " failed", e);
        }
    }

    static List<String> addresses(Message response) {
        return response.getSection(Section.ANSWER).stream()
                .filter(ARecord.class::isInstance)
                .map(r -> ((ARecord) r).getAddress().getHostAddress())
                .toList();
    }

    /** Picks a UDP port that is free right now, for the sinkhole to listen on. */
    static int freeUdpPort() {
        try (DatagramSocket socket = new DatagramSocket(0)) {
            return socket.getLocalPort();
        } catch (SocketException e) {
            throw new IllegalStateException(e);
        }
    }
}
