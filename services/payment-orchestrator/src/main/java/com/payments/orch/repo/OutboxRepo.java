package com.payments.orch.repo;

import com.payments.orch.domain.Outbox;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import java.util.List;

@Repository
public interface OutboxRepo extends JpaRepository<Outbox, Long> {
  @org.springframework.data.jpa.repository.Query(value = """
      select o.* from outbox o
      where o.state in ('PENDING','FAILED')
        and (o.next_attempt_at is null or o.next_attempt_at <= current_timestamp)
        and not exists (select 1 from payments p where p.payment_id = o.key
                        and p.execution_date > (current_timestamp at time zone 'UTC')::date)
      order by o.id limit 200 for update of o skip locked
      """, nativeQuery = true)
  List<Outbox> lockDue();
}
