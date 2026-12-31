package com.moduta.settlement.api.ops;

import com.moduta.common.core.response.PageResponse;
import com.moduta.common.core.response.PageSlice;
import com.moduta.settlement.api.ops.dto.AnomalyResponse;
import com.moduta.settlement.api.ops.mapper.OpsSettlementApiMapper;
import com.moduta.settlement.application.anomaly.ListAnomalies;
import com.moduta.settlement.application.anomaly.dto.AnomalyResult;
import com.moduta.settlement.application.anomaly.dto.ListAnomaliesCommand;
import com.moduta.settlement.domain.anomaly.AnomalyReason;
import com.moduta.settlement.domain.anomaly.AnomalyTarget;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** F-SET-06 이상 건 조회. ROOT만 쓰고, 역할은 Gateway가 확인한다. */
@RestController
@RequestMapping("/ops/settlement/anomalies")
@RequiredArgsConstructor
public class OpsAnomalyController {

    private static final int MAX_SIZE = 200;
    private static final String DEFAULT_SIZE = "50";
    private static final int MAX_TARGET_ID = 40;

    private final ListAnomalies listAnomalies;
    private final OpsSettlementApiMapper mapper;

    /** API-SET-04 이상 건 목록 조회 */
    @GetMapping
    public PageResponse<AnomalyResponse> listAnomalies(
            @RequestParam(required = false) @Nullable @Pattern(regexp = "[0-9]{3}") String tenantId,
            @RequestParam(required = false) @Nullable @Pattern(regexp = "[0-9]{4}-(0[1-9]|1[0-2])")
                    String settlementMonth,
            @RequestParam(required = false) @Nullable AnomalyTarget targetType,
            @RequestParam(required = false) @Nullable AnomalyReason reason,
            @RequestParam(required = false) @Nullable @Size(max = MAX_TARGET_ID) String targetId,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = DEFAULT_SIZE) @Min(1) @Max(MAX_SIZE) int size) {
        PageSlice<AnomalyResult, String> page = listAnomalies.execute(ListAnomaliesCommand.builder()
                .tenantId(tenantId)
                .settlementMonth(settlementMonth)
                .targetType(targetType)
                .reason(reason)
                .targetId(targetId)
                .cursor(cursor)
                .size(size)
                .build());
        return PageResponse.of(page.map(mapper::toResponse).items(), page.nextKey(), page.size());
    }
}
