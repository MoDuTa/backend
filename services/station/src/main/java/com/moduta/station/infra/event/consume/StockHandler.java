package com.moduta.station.infra.event.consume;

import com.moduta.station.application.stock.ReceiveStock;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** F-STN-06 재고 이벤트 수신 */
@Component
@Profile("!test")
@RequiredArgsConstructor
public class StockHandler {
    private final ReceiveStock receive;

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
}
