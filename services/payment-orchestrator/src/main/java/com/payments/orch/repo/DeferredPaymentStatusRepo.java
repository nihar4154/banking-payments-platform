package com.payments.orch.repo;

import com.events.billpay.BillpayStatusEvent;
import java.util.List;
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

  public List<String> findForBatch(UUID paymentId, UUID batchId) {
    return jdbc.queryForList("""
        select payload from deferred_payment_status where payment_id = ? and batch_id = ? order by id
        """, String.class, paymentId, batchId);
  }

  public void deleteByPayment(UUID paymentId) {
    jdbc.update("delete from deferred_payment_status where payment_id = ?", paymentId);
  }
}
