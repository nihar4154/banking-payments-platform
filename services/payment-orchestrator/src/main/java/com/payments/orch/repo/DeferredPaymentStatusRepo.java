package com.payments.orch.repo;

import com.events.billpay.BillpayStatusEvent;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class DeferredPaymentStatusRepo {
  private final JdbcTemplate jdbc;

  public void record(BillpayStatusEvent event, String payload) {
    jdbc.update("""
        insert into deferred_payment_status (event_id, payment_id, batch_id, payload)
        values (?, ?, ?, ?) on conflict (event_id) do nothing
        """, event.eventId(), event.paymentId(), event.batchId(), payload);
  }

  public List<DueStatus> findDue() {
    // Keep outcomes for a payment in arrival order across retries.
    return jdbc.query("""
        select d.id, d.payment_id from deferred_payment_status d
        join payments p on p.payment_id = d.payment_id and p.batch_id = d.batch_id
        where d.next_attempt_at <= current_timestamp and not exists (
            select 1 from deferred_payment_status prior
            where prior.payment_id = d.payment_id and prior.batch_id = d.batch_id and prior.id < d.id
        )
        order by d.id limit 100
        """, (row, index) -> new DueStatus(row.getLong("id"), row.getObject("payment_id", UUID.class)));
  }

  public Optional<String> findDuePayload(long id) {
    return jdbc.queryForList("""
        select payload from deferred_payment_status where id = ? and next_attempt_at <= current_timestamp
        """, String.class, id).stream().findFirst();
  }

  public void reschedule(long id) {
    jdbc.update("""
        update deferred_payment_status set next_attempt_at = clock_timestamp() + interval '30 seconds' where id = ?
        """, id);
  }

  public void deleteByPayment(UUID paymentId) {
    jdbc.update("delete from deferred_payment_status where payment_id = ?", paymentId);
  }

  public void discardOtherBatches(UUID paymentId, UUID batchId) {
    jdbc.update("delete from deferred_payment_status where payment_id = ? and batch_id <> ?", paymentId, batchId);
  }

  public record DueStatus(long id, UUID paymentId) {}
}
