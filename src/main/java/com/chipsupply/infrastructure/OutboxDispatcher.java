package com.chipsupply.infrastructure;

import com.chipsupply.service.OutboxDeliveryService;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import java.util.Map;

/** Claim just before publishing; never queue expiring leases behind a slow broker. */
@Component @RequiredArgsConstructor
public class OutboxDispatcher {
    private static final Logger log=LoggerFactory.getLogger(OutboxDispatcher.class);
    private final OutboxDeliveryService delivery;
    private final RabbitEventPublisher publisher;
    private final MeterRegistry metrics;
    private volatile boolean applicationReady;
    @org.springframework.context.event.EventListener(org.springframework.boot.context.event.ApplicationReadyEvent.class)
    public void onApplicationReady(){applicationReady=true;}
    @Scheduled(fixedDelayString="${chipsupply.events.dispatch-delay-ms:1000}",initialDelayString="${chipsupply.events.dispatch-initial-delay-ms:10000}")
    public void scheduledDispatch(){if(applicationReady)dispatch();}
    public void dispatch() {
        for(int i=0;i<50;i++) {
            Map<String,Object> row=delivery.claimNext();if(row==null)return;
            long id=((Number)row.get("id")).longValue();String token=String.valueOf(row.get("lease_token"));
            try {
                publisher.publish(Map.of("eventId",String.valueOf(row.get("event_id")),"eventType",String.valueOf(row.get("event_type")),
                        "aggregateType",String.valueOf(row.get("aggregate_type")),"aggregateId",String.valueOf(row.get("aggregate_id")),
                        "traceId",String.valueOf(row.get("trace_id")),"payload",String.valueOf(row.get("payload_json"))));
                if(delivery.published(id,token))metrics.counter("chipsupply.outbox.published").increment();
            }catch(Exception error) {
                if(delivery.failed(id,token,error.getClass().getSimpleName(),((Number)row.get("retry_count")).intValue()))
                    metrics.counter("chipsupply.outbox.publish.failures").increment();
                log.warn("Outbox delivery {} failed: {}",id,error.getClass().getSimpleName());
                return; // Broker outage: do not fan failure into the whole pending batch.
            }
        }
    }
}
