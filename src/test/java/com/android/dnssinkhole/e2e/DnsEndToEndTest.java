package com.android.dnssinkhole.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.awaitility.Awaitility.await;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.xbill.DNS.Message;
import org.xbill.DNS.Rcode;

/**
 * Starts the whole app with a real UDP listener and HTTP server, then drives it the way a user would: DNS queries
 * over UDP, rule changes over REST. Upstream resolution goes to {@link FakeUpstreamDns}, so no internet is needed.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
class DnsEndToEndTest {

    private static final FakeUpstreamDns UPSTREAM = new FakeUpstreamDns();
    private static final int DNS_PORT = DnsTestClient.freeUdpPort();
    private static final Path BLOCKLIST_DIR = createBlocklistDir();

    @Autowired
    private RestTestClient rest;

    private final DnsTestClient dns = new DnsTestClient(DNS_PORT);

    @DynamicPropertySource
    static void sinkholeProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> "jdbc:h2:mem:dns-e2e;DB_CLOSE_DELAY=-1");
        registry.add("sinkhole.listen-port", () -> DNS_PORT);
        registry.add("sinkhole.upstream-dns", () -> "127.0.0.1");
        registry.add("sinkhole.upstream-port", UPSTREAM::port);
        registry.add("sinkhole.upstream-timeout", () -> "500ms");
        registry.add("sinkhole.blocklist.dir", BLOCKLIST_DIR::toString);
        registry.add("sinkhole.query-log.flush-interval-ms", () -> 100);
    }

    @AfterAll
    static void stopUpstream() {
        UPSTREAM.close();
    }

    @BeforeEach
    void waitForDnsListener() {
        UPSTREAM.setSilent(false);
        // The UDP listener starts on its own thread after the context is up.
        await().atMost(Duration.ofSeconds(10)).ignoreExceptions().until(() -> dns.query("warmup.example.com") != null);
    }

    @Test
    void domainFromStaticBlocklistGetsNxdomain() {
        Message response = dns.query("static-ads.example.com");

        assertThat(response.getRcode()).isEqualTo(Rcode.NXDOMAIN);
        assertThat(UPSTREAM.receivedQueries()).doesNotContain("static-ads.example.com");
    }

    @Test
    void unlistedDomainIsForwardedAndAnswerReturned() {
        Message response = dns.query("news.example.com");

        assertThat(response.getRcode()).isEqualTo(Rcode.NOERROR);
        assertThat(DnsTestClient.addresses(response)).containsExactly(FakeUpstreamDns.ANSWER);
        assertThat(UPSTREAM.receivedQueries()).contains("news.example.com");
    }

    @Test
    void lookupIsCaseInsensitive() {
        assertThat(dns.query("Static-ADS.Example.com").getRcode()).isEqualTo(Rcode.NXDOMAIN);
    }

    @Test
    void blockRuleAddedOverRestTakesEffectImmediatelyAndDeleteUndoesIt() {
        assertThat(dns.query("shop.example.com").getRcode()).isEqualTo(Rcode.NOERROR);

        Map<String, Object> rule = postRule("block", "shop.example.com");
        assertThat(dns.query("shop.example.com").getRcode()).isEqualTo(Rcode.NXDOMAIN);

        rest.delete()
                .uri("/api/rules/{id}", rule.get("id"))
                .exchange()
                .expectStatus()
                .isNoContent();
        assertThat(dns.query("shop.example.com").getRcode()).isEqualTo(Rcode.NOERROR);
    }

    @Test
    void allowRuleOverridesStaticBlocklist() {
        assertThat(dns.query("static-cdn.example.com").getRcode()).isEqualTo(Rcode.NXDOMAIN);

        postRule("allow", "static-cdn.example.com");

        Message response = dns.query("static-cdn.example.com");
        assertThat(response.getRcode()).isEqualTo(Rcode.NOERROR);
        assertThat(DnsTestClient.addresses(response)).containsExactly(FakeUpstreamDns.ANSWER);
    }

    @Test
    void upstreamTimeoutReturnsServfailInsteadOfHanging() {
        UPSTREAM.setSilent(true);

        Message response = dns.query("slow.example.com");

        assertThat(response.getRcode()).isEqualTo(Rcode.SERVFAIL);
    }

    @Test
    void queriesShowUpInLogsAndStats() {
        long blockedBefore = stats().get("totalBlocked").longValue();

        dns.query("logged-ads.example.com");
        postRule("block", "logged-ads.example.com");
        dns.query("logged-ads.example.com");

        // The query log is written in batches, so wait for the next flush.
        await().atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(logs())
                        .filteredOn(entry -> "logged-ads.example.com".equals(entry.get("domain")))
                        .extracting(entry -> entry.get("blocked"), entry -> entry.get("clientIp"))
                        .containsExactlyInAnyOrder(tuple(true, "127.0.0.1"), tuple(false, "127.0.0.1")));
        assertThat(stats().get("totalBlocked").longValue()).isGreaterThanOrEqualTo(blockedBefore + 1);
    }

    @Test
    void reloadPicksUpNewBlocklistFileWithoutRestart() throws IOException {
        assertThat(dns.query("late-ads.example.com").getRcode()).isEqualTo(Rcode.NOERROR);
        Files.writeString(BLOCKLIST_DIR.resolve("extra.txt"), "0.0.0.0 late-ads.example.com\n");

        rest.post()
                .uri("/api/blocklist/reload")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.staticBlocklistSize")
                .isEqualTo(3);

        assertThat(dns.query("late-ads.example.com").getRcode()).isEqualTo(Rcode.NXDOMAIN);
        Files.delete(BLOCKLIST_DIR.resolve("extra.txt"));
        rest.post().uri("/api/blocklist/reload").exchange().expectStatus().isOk();
    }

    private Map<String, Object> postRule(String type, String domain) {
        return rest.post()
                .uri("/api/rules/" + type)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("domain", domain))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(new ParameterizedTypeReference<Map<String, Object>>() {})
                .returnResult()
                .getResponseBody();
    }

    private List<Map<String, Object>> logs() {
        return rest.get()
                .uri("/api/logs")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(new ParameterizedTypeReference<List<Map<String, Object>>>() {})
                .returnResult()
                .getResponseBody();
    }

    private Map<String, Number> stats() {
        return rest.get()
                .uri("/api/stats")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(new ParameterizedTypeReference<Map<String, Number>>() {})
                .returnResult()
                .getResponseBody();
    }

    private static Path createBlocklistDir() {
        try {
            Path dir = Files.createTempDirectory("sinkhole-e2e-blocklist");
            Files.writeString(dir.resolve("hosts.txt"), """
                    # test list
                    0.0.0.0 static-ads.example.com
                    0.0.0.0 static-cdn.example.com
                    """);
            dir.toFile().deleteOnExit();
            return dir;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
