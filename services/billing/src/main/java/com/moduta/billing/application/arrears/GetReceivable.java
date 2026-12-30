package com.moduta.billing.application.arrears;

import com.moduta.billing.application.arrears.dto.ReceivableResult;
import com.moduta.billing.domain.arrears.ArrearsRepository;
import com.moduta.billing.domain.arrears.UnpaidTotal;
import com.moduta.common.persistence.DatabaseTime;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-BIL-09 지자체 이용자 미납 현황과 미수금 조회(API-BIL-13). 지자체 정산 화면에 함께 보일 현재 미수금만 준다. */
@Service
@RequiredArgsConstructor
public class GetReceivable {

    private final ArrearsRepository arrears;
    private final DatabaseTime databaseTime;

    @Transactional(readOnly = true)
    public ReceivableResult execute(String tenantId) {
        UnpaidTotal total = arrears.sumUnpaidOfTenant(tenantId);
        return ReceivableResult.builder()
                .tenantId(tenantId)
                .totalAmount(total.amount())
                .count(total.count())
                .asOf(databaseTime.now().atOffset(ZoneOffset.UTC))
                .build();
    }
}
