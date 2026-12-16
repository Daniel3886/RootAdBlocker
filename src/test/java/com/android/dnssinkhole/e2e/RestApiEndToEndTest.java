package com.android.dnssinkhole.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * Exercises the REST API over real HTTP against the running app, with the real database, Flyway schema,
 * validation and error handling. Nothing is mocked.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
class RestApiEndToEndTest {

    @Autowired
    private RestTestClient rest;

    @DynamicPropertySource
    static void sinkholeProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> "jdbc:h2:mem:rest-e2e;DB_CLOSE_DELAY=-1");
        registry.add("sinkhole.listen-port", DnsTestClient::freeUdpPort);
        registry.add("sinkhole.blocklist.dir", () -> "target/no-blocklist");
    }

    @Test
    void ruleLifecycle() {
        Map<String, Object> created = postRule("block", "  Lifecycle.Example.COM. ")
                .expectStatus()
                .isOk()
                .expectBody(new ParameterizedTypeReference<Map<String, Object>>() {})
                .returnResult()
                .getResponseBody();
        assertThat(created).containsEntry("domain", "lifecycle.example.com").containsEntry("type", "BLOCK");
        Object id = created.get("id");

        rest.get()
                .uri("/api/blocklist/check?domain=lifecycle.example.com")
                .exchange()
                .expectBody()
                .jsonPath("$.blocked")
                .isEqualTo(true);

        // Saving the same domain again switches its type instead of creating a duplicate.
        postRule("allow", "lifecycle.example.com")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.id")
                .isEqualTo(id)
                .jsonPath("$.type")
                .isEqualTo("ALLOW");
        rest.get()
                .uri("/api/rules")
                .exchange()
                .expectBody()
                .jsonPath("$[?(@.domain == 'lifecycle.example.com')].type")
                .isEqualTo("ALLOW");

        rest.delete().uri("/api/rules/{id}", id).exchange().expectStatus().isNoContent();
        rest.get()
                .uri("/api/rules")
                .exchange()
                .expectBody()
                .jsonPath("$[?(@.domain == 'lifecycle.example.com')]")
                .isEmpty();
        rest.get()
                .uri("/api/blocklist/check?domain=lifecycle.example.com")
                .exchange()
                .expectBody()
                .jsonPath("$.blocked")
                .isEqualTo(false);
    }

    @Test
    void invalidDomainReturnsProblemDetail() {
        postRule("block", "not a domain")
                .expectStatus()
                .isBadRequest()
                .expectHeader()
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody()
                .jsonPath("$.status")
                .isEqualTo(400)
                .jsonPath("$.detail")
                .isEqualTo("Not a valid domain name: not a domain");
    }

    @Test
    void blankDomainIsRejected() {
        postRule("block", "").expectStatus().isBadRequest();
    }

    @Test
    void malformedJsonIsRejected() {
        rest.post()
                .uri("/api/rules/block")
                .contentType(MediaType.APPLICATION_JSON)
                .body("{not json")
                .exchange()
                .expectStatus()
                .isBadRequest();
    }

    @Test
    void deletingUnknownRuleIsNotFound() {
        rest.delete()
                .uri("/api/rules/999999")
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody()
                .jsonPath("$.detail")
                .isEqualTo("No rule with id 999999");
    }

    @Test
    void unknownPathIsNotFound() {
        rest.get().uri("/api/nope").exchange().expectStatus().isNotFound();
    }

    @Test
    void statsAndLogsAreServed() {
        rest.get()
                .uri("/api/stats")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                // The blocklist folder doesn't exist, so the built-in sample list is loaded.
                .jsonPath("$.staticBlocklistSize")
                .isEqualTo(4)
                .jsonPath("$.totalQueriesLogged")
                .isNumber()
                .jsonPath("$.totalBlocked")
                .isNumber();
        rest.get()
                .uri("/api/logs")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$")
                .isArray();
    }

    private RestTestClient.ResponseSpec postRule(String type, String domain) {
        return rest.post()
                .uri("/api/rules/" + type)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("domain", domain))
                .exchange();
    }
}
