package com.moduta.settlement.application.anomaly;

import com.moduta.common.core.response.PageSlice;
import com.moduta.common.web.page.CursorCodec;
import com.moduta.settlement.application.anomaly.dto.AnomalyResult;
import com.moduta.settlement.application.anomaly.dto.ListAnomaliesCommand;
import com.moduta.settlement.application.anomaly.mapper.AnomalyResultMapper;
import com.moduta.settlement.domain.anomaly.AnomalyCaseRepository;
import com.moduta.settlement.domain.anomaly.AnomalyFilter;
import com.moduta.settlement.domain.anomaly.AnomalyPosition;
import com.moduta.settlement.domain.anomaly.SavedAnomaly;
import java.time.YearMonth;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-SET-06 이상 건 조회. ROOT가 격리한 수납과 환불을 확인한다. payment를 부르지 않는다. */
@Service
@RequiredArgsConstructor
public class ListAnomalies {

    private final AnomalyCaseRepository anomalies;
    private final CursorCodec cursors;
    private final AnomalyResultMapper mapper;

    /** 다음 쪽 키는 이미 커서로 바꾼 값이다. */
    @Transactional(readOnly = true)
    public PageSlice<AnomalyResult, String> execute(ListAnomaliesCommand command) {
        String month = command.getSettlementMonth();
        @Nullable
        Object[] conditions = {
            "API-SET-04",
            command.getTenantId(),
            month,
            command.getTargetType(),
            command.getReason(),
            command.getTargetId(),
            command.getSize()
        };
        AnomalyPosition after = cursors.decode(command.getCursor(), AnomalyPosition.class, conditions);
        AnomalyFilter filter = new AnomalyFilter(
                command.getTenantId(),
                month == null ? null : YearMonth.parse(month).atDay(1),
                command.getTargetType(),
                command.getReason(),
                command.getTargetId());
        PageSlice<SavedAnomaly, AnomalyPosition> page = PageSlice.of(
                anomalies.findPage(filter, after, command.getSize() + 1),
                command.getSize(),
                anomaly -> new AnomalyPosition(anomaly.firstSeenAt(), anomaly.anomalyId()));
        return new PageSlice<>(
                page.items().stream().map(mapper::toResult).toList(),
                cursors.encode(page.nextKey(), conditions),
                page.size());
    }
}
