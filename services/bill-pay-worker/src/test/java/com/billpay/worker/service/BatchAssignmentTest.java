package com.billpay.worker.service;

import com.billpay.worker.repo.*;
import com.events.billpay.BillPayRequested;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.KafkaTemplate;
import static org.mockito.Mockito.*;

class BatchAssignmentTest {
  @Test void redeliveryReusesTheCommittedAssignment() {
    BatchRepository batches = mock();
    BatchLineRepository lines = mock();
    KafkaTemplate<String,String> kafka = mock();
    var id = UUID.randomUUID();
    when(lines.alreadyAssigned(id)).thenReturn(true);
    new BillPayWorkerService(batches, lines, kafka)
        .handleRequested(BillPayRequested.builder().paymentId(id).build());
    verifyNoInteractions(batches, kafka);
    verify(lines, never()).save(any());
  }
}
