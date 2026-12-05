package com.billpay.worker.service;

import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

@Component
@RequiredArgsConstructor
@Slf4j
class BatchEventOutbox {
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final KafkaTemplate<String, String> kafka;
    private final TransactionTemplate transactions;

    void enqueue(String topic, UUID key, Object event) {
        jdbc.update("""
                insert into batch_event_outbox (topic, message_key, payload) values (?, ?, ?)
                """, topic, key, mapper.writeValueAsString(event));
    }

    @Scheduled(fixedDelayString = "${outbox.publish.fixedDelayMs:5000}")
    void publishDue() {
        for (int sent = 0; sent < 200; sent++) {
            if (!Boolean.TRUE.equals(transactions.execute(status -> publishNext()))) {
                return;
            }
        }
    }

    private boolean publishNext() {
        var events = jdbc.query("""
                select id, topic, message_key, payload from batch_event_outbox
                where next_attempt_at <= current_timestamp
                order by next_attempt_at, id limit 1 for update skip locked
                """, (row, index) -> new Event(row.getLong("id"), row.getString("topic"),
                row.getString("message_key"), row.getString("payload")));
        if (events.isEmpty()) {
            return false;
        }

        var event = events.getFirst();
        try {
            kafka.send(event.topic(), event.key(), event.payload()).get(10, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Batch event publication interrupted", interrupted);
        } catch (ExecutionException | TimeoutException | RuntimeException failure) {
            jdbc.update("""
                    update batch_event_outbox set next_attempt_at = clock_timestamp() + interval '30 seconds'
                    where id = ?
                    """, event.id());
            log.warn("Will retry batch event id={} topic={}", event.id(), event.topic(), failure);
            return false;
        }
        jdbc.update("delete from batch_event_outbox where id = ?", event.id());
        return true;
    }

    private record Event(long id, String topic, String key, String payload) {}
}
