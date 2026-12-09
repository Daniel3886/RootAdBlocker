package com.android.dnssinkhole.query;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.test.util.ReflectionTestUtils;

@DataJpaTest
class QueryLogRepositoryTest {

    @Autowired
    private QueryLogRepository repository;

    @Test
    void recentReturnsNewest100FirstSkippingOlderOnes() {
        Instant now = Instant.now();
        IntStream.range(0, 105)
                .forEach(i -> repository.save(entry("d" + i + ".example.com", false, now.minusSeconds(i))));

        var recent = repository.findTop100ByOrderByTimestampDesc();

        assertThat(recent).hasSize(100);
        assertThat(recent.get(0).getDomain()).isEqualTo("d0.example.com");
        assertThat(recent.get(99).getDomain()).isEqualTo("d99.example.com");
    }

    @Test
    void countsOnlyBlockedQueries() {
        repository.save(entry("ads.example.com", true, Instant.now()));
        repository.save(entry("tracker.example.com", true, Instant.now()));
        repository.save(entry("example.com", false, Instant.now()));

        assertThat(repository.countByBlockedTrue()).isEqualTo(2);
        assertThat(repository.count()).isEqualTo(3);
    }

    @Test
    void deleteOlderThanRemovesOnlyEntriesBeforeTheCutoff() {
        Instant now = Instant.now();
        repository.save(entry("old.example.com", false, now.minus(Duration.ofDays(10))));
        repository.save(entry("new.example.com", false, now.minus(Duration.ofDays(1))));

        int deleted = repository.deleteOlderThan(now.minus(Duration.ofDays(7)));

        assertThat(deleted).isEqualTo(1);
        assertThat(repository.findAll()).extracting(QueryLog::getDomain).containsExactly("new.example.com");
    }

    private static QueryLog entry(String domain, boolean blocked, Instant timestamp) {
        QueryLog log = new QueryLog(domain, "10.0.0.1", blocked);
        // The constructor stamps Instant.now(); tests need control over age and order.
        ReflectionTestUtils.setField(log, "timestamp", timestamp);
        return log;
    }
}
