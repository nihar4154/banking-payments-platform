package com.settlement.kafka;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;

import com.billpay.worker.repo.BatchLineRepository;
import com.billpay.worker.repo.BatchRepository;
import com.billpay.worker.service.BillPayWorkerService;
import com.events.billpay.BillPayRequested;
import com.settlement.service.SettlementProcessor;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

@SpringJUnitConfig({
    BillPayWorkerService.class, SettlementKafkaListeners.class, JacksonAutoConfiguration.class
})
@MockitoBean(types = {BatchRepository.class, BatchLineRepository.class})
class BatchReadyContractTest {
    @Autowired BillPayWorkerService worker;
    @Autowired SettlementKafkaListeners listener;
    @MockitoBean KafkaTemplate<String, String> kafka;
    @MockitoBean SettlementProcessor settlement;

    @Test
    void settlementAcceptsTheBatchPublishedByTheWorker() {
        worker.handleRequested(BillPayRequested.builder().paymentId(UUID.randomUUID()).build());

        var key = ArgumentCaptor.forClass(String.class);
        var payload = ArgumentCaptor.forClass(String.class);
        verify(kafka).send(eq("bill.batch.ready"), key.capture(), payload.capture());

        listener.onBatchReady(payload.getValue());

        verify(settlement).processNewBatch(UUID.fromString(key.getValue()));
    }
}
