package com.payments.orch.repo;

import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class BatchSubmissionRepo {
  private final JdbcTemplate jdbc;

  // Both listeners take the batch lock before touching payment rows.
  public boolean record(UUID batchId, boolean submitted) {
    return Boolean.TRUE.equals(jdbc.queryForObject("""
        insert into payment_batch_status (batch_id, submitted) values (?, ?)
        on conflict (batch_id) do update set submitted = payment_batch_status.submitted or excluded.submitted
        returning submitted
        """, Boolean.class, batchId, submitted));
  }
}
