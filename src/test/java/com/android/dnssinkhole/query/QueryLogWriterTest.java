package com.android.dnssinkhole.query;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.android.dnssinkhole.config.TestProperties;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class QueryLogWriterTest {

    @Mock
    private QueryLogRepository queryLogRepository;

    private QueryLogWriter queryLogWriter;

    @BeforeEach
    void setUp() {
        queryLogWriter = new QueryLogWriter(queryLogRepository, TestProperties.defaults());
    }

    @Test
    void recordedEntriesAreWrittenOnFlush() {
        // given
        List<List<QueryLog>> savedBatches = new ArrayList<>();
        when(queryLogRepository.saveAll(anyList())).thenAnswer(invocation -> {
            List<QueryLog> batch = invocation.getArgument(0);
            savedBatches.add(List.copyOf(batch)); // snapshot NOW, before flush() clears it
            return batch;
        });
        queryLogWriter.record("ads.example.com", "192.168.1.20", true);
        queryLogWriter.record("news.example.com", "192.168.1.21", false);

        // when
        queryLogWriter.flush();

        // then
        assertThat(savedBatches).hasSize(1);
        assertThat(savedBatches.get(0))
                .extracting(QueryLog::getDomain, QueryLog::getClientIp, QueryLog::isBlocked)
                .containsExactly(
                        tuple("ads.example.com", "192.168.1.20", true),
                        tuple("news.example.com", "192.168.1.21", false));
        verify(queryLogRepository).saveAll(anyList());
    }

    @Test
    void flushOnEmptyBufferDoesNotCallRepository() {
        // given
        queryLogWriter.flush();

        // then
        verify(queryLogRepository, never()).saveAll(anyList());
    }

    @Test
    void flushWritesMultipleBatches() {
        // given
        List<List<QueryLog>> savedBatches = new ArrayList<>();
        when(queryLogRepository.saveAll(anyList())).thenAnswer(invocation -> {
            List<QueryLog> batch = invocation.getArgument(0);
            savedBatches.add(List.copyOf(batch));
            return batch;
        });
        QueryLogWriter largeBufferWriter =
                new QueryLogWriter(queryLogRepository, TestProperties.withBufferCapacity(2000));

        for (int i = 0; i < 1200; i++) {
            largeBufferWriter.record("d" + i + ".example.com", "10.0.0.1", false);
        }

        // when
        largeBufferWriter.flush();

        // then
        assertThat(savedBatches).hasSize(3);
        assertThat(savedBatches.get(0)).hasSize(500);
        assertThat(savedBatches.get(1)).hasSize(500);
        assertThat(savedBatches.get(2)).hasSize(200);
        verify(queryLogRepository, times(3)).saveAll(anyList());
    }

    @Test
    void entriesBeyondBufferCapacityAreDropped() {
        // given
        List<List<QueryLog>> savedBatches = new ArrayList<>();
        when(queryLogRepository.saveAll(anyList())).thenAnswer(invocation -> {
            List<QueryLog> batch = invocation.getArgument(0);
            savedBatches.add(List.copyOf(batch));
            return batch;
        });
        QueryLogWriter smallBufferWriter =
                new QueryLogWriter(queryLogRepository, TestProperties.withBufferCapacity(10));

        for (int i = 0; i < 15; i++) {
            smallBufferWriter.record("d" + i + ".example.com", "10.0.0.1", false);
        }

        // when
        smallBufferWriter.flush();
        smallBufferWriter.flush(); // if d10-d14 were only delayed, they would be written here

        // then
        assertThat(savedBatches).hasSize(1);
        assertThat(savedBatches.get(0))
                .extracting(QueryLog::getDomain)
                .containsExactly(
                        "d0.example.com",
                        "d1.example.com",
                        "d2.example.com",
                        "d3.example.com",
                        "d4.example.com",
                        "d5.example.com",
                        "d6.example.com",
                        "d7.example.com",
                        "d8.example.com",
                        "d9.example.com");
        verify(queryLogRepository, times(1)).saveAll(anyList());
    }

    @Test
    void recordedEntriesAreNotWrittenBeforeFlush() {
        // given / when
        queryLogWriter.record("ads.example.com", "192.168.1.20", true);
        queryLogWriter.record("news.example.com", "192.168.1.21", false);

        // then: record() only buffers, the database is untouched
        verifyNoInteractions(queryLogRepository);
    }

    @Test
    void failedWriteLosesThatBatchButKeepsTheRestForNextFlush() {
        // given: 600 entries = one full batch of 500 + 100 still queued behind it
        List<List<QueryLog>> savedBatches = new ArrayList<>();
        when(queryLogRepository.saveAll(anyList()))
                .thenThrow(new RuntimeException("database unavailable"))
                .thenAnswer(invocation -> {
                    List<QueryLog> batch = invocation.getArgument(0);
                    savedBatches.add(List.copyOf(batch));
                    return batch;
                });
        QueryLogWriter writer = new QueryLogWriter(queryLogRepository, TestProperties.withBufferCapacity(1000));
        for (int i = 0; i < 600; i++) {
            writer.record("d" + i + ".example.com", "10.0.0.1", false);
        }

        // when: the first flush hits the failure
        assertThatCode(writer::flush).doesNotThrowAnyException();

        // then: nothing was saved, and flush stopped after the failed batch
        assertThat(savedBatches).isEmpty();
        verify(queryLogRepository, times(1)).saveAll(anyList());

        // when: the database is back
        writer.flush();

        // then: the 100 queued entries are written. The failed batch (d0..d499) is lost for good.
        assertThat(savedBatches).hasSize(1);
        assertThat(savedBatches.get(0)).hasSize(100);
        assertThat(savedBatches.get(0))
                .extracting(QueryLog::getDomain)
                .startsWith("d500.example.com")
                .endsWith("d599.example.com");
        verify(queryLogRepository, times(2)).saveAll(anyList());
    }

    @Test
    void shutdownFlushesPendingEntries() {
        // given
        List<List<QueryLog>> savedBatches = new ArrayList<>();
        when(queryLogRepository.saveAll(anyList())).thenAnswer(invocation -> {
            List<QueryLog> batch = invocation.getArgument(0);
            savedBatches.add(List.copyOf(batch));
            return batch;
        });
        queryLogWriter.record("ads.example.com", "192.168.1.20", true);
        queryLogWriter.record("news.example.com", "192.168.1.21", false);

        // when: Spring calls the @PreDestroy method on shutdown
        queryLogWriter.shutdown();

        // then
        assertThat(savedBatches).hasSize(1);
        assertThat(savedBatches.get(0))
                .extracting(QueryLog::getDomain)
                .containsExactly("ads.example.com", "news.example.com");
    }

    @Test
    void purgeDeletesEntriesOlderThanRetentionPeriod() {
        // given
        QueryLogWriter writer = new QueryLogWriter(queryLogRepository, TestProperties.withRetentionDays(7));
        ArgumentCaptor<Instant> cutoff = ArgumentCaptor.forClass(Instant.class);

        // when: the cutoff is computed from Instant.now() somewhere between these two readings
        Instant before = Instant.now();
        writer.purgeOldEntries();
        Instant after = Instant.now();

        // then
        verify(queryLogRepository).deleteOlderThan(cutoff.capture());
        assertThat(cutoff.getValue()).isBetween(before.minus(Duration.ofDays(7)), after.minus(Duration.ofDays(7)));
    }

    @Test
    void purgeWithZeroRetentionDeletesNothing() {
        // given
        QueryLogWriter writer = new QueryLogWriter(queryLogRepository, TestProperties.withRetentionDays(0));

        // when
        writer.purgeOldEntries();

        // then
        verify(queryLogRepository, never()).deleteOlderThan(any());
    }
}
