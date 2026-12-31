package com.moduta.settlement.application.port;

import com.moduta.settlement.application.collection.dto.ReflectCollectionCommand;
import com.moduta.settlement.application.refund.dto.ReflectRefundCommand;
import com.moduta.settlement.domain.monthly.MonthlyTotals;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** payment가 가진 한 달의 거래(API-PAY-10~12). 답을 받지 못하면 {@link PaymentUnansweredException}을 던진다. */
public interface PaymentPort {

    /** 그 달에 성공한 결제나 완료된 환불이 있는 지자체 */
    List<String> listTenants(LocalDate month);

    /** 그 지자체의 월 합계. 거래가 없으면 모두 0이다. */
    MonthlyTotals getTotals(String tenantId, LocalDate month);

    /**
     * 그 지자체의 그 달 수납 항목 한 묶음
     *
     * @param cursor 앞 묶음의 다음 자리. 처음이면 null
     */
    RecordPage<CollectionRecord> listCollections(String tenantId, LocalDate month, @Nullable String cursor);

    /** 그 지자체의 그 달 환불 한 묶음. 자리는 수납과 같게 쓴다. */
    RecordPage<ReflectRefundCommand> listRefunds(String tenantId, LocalDate month, @Nullable String cursor);

    /**
     * 목록의 한 묶음
     *
     * @param nextCursor 다음 묶음의 자리. 마지막이면 null
     */
    record RecordPage<T>(List<T> records, @Nullable String nextCursor) {}

    /** 성공한 결제의 항목 하나. 금액은 받은 그대로다. */
    record CollectionRecord(
            String paymentId, String tenantId, OffsetDateTime closedAt, ReflectCollectionCommand.Item item) {}
}
