package com.moduta.station.infra.event.consume;

import com.moduta.station.application.stock.ReceiveStock;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@Profile("!test")
@RequiredArgsConstructor
public class StockHandler {
    private final ReceiveStock receive;
    private final JdbcClient jdbc;

    @KafkaListener(
            topics = "#{@regionTopics.of('rental','station-stock-changed')}",
            groupId = "#{@deploymentNames.consumerGroup()}")
    public void consume(String message) {
        try {
            receive.execute(message);
        } catch (org.springframework.messaging.converter.MessageConversionException e) {
            receive.defer(message, true);
        } catch (org.springframework.dao.DataAccessException | org.springframework.transaction.TransactionException e) {
            receive.defer(message, false);
            throw e;
        }
    }

    @Scheduled(fixedDelay = 30000)
    public void recover() {
        jdbc.sql("""
 select event_body::text from deferred_event d join station_inventory i on d.reported_station_id=i.station_id
 where d.event_type='EV-RNT-05' and d.status='PENDING' and d.failure_reason in ('MISSING','WRITE_FAILED')
 order by d.stock_revision desc limit 100
 """).query(String.class).list().forEach(receive::execute);
    }
}
