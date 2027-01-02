package com.moduta.prediction.api.admin;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.web.user.CurrentUser;
import com.moduta.prediction.api.admin.dto.ListStationPredictionsResponse;
import com.moduta.prediction.api.admin.mapper.AdminStationPredictionApiMapper;
import com.moduta.prediction.api.dto.IdFormats;
import com.moduta.prediction.api.dto.PagedDataResponse;
import com.moduta.prediction.application.query.ListStationPredictions;
import com.moduta.prediction.domain.PredictionErrorCode;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** F-PRD-01 예측 현황 조회. 지자체 관리자는 자기 지자체만 본다(R-PRD-04). */
@RestController
@RequestMapping("/admin/prediction/stations")
@RequiredArgsConstructor
public class AdminStationPredictionController {

    private final ListStationPredictions listStationPredictions;
    private final AdminStationPredictionApiMapper mapper;
    private final DeploymentNames names;

    /** API-PRD-02 관리자 재고·예측 현황 조회(지자체 관리자) */
    @GetMapping
    public PagedDataResponse<ListStationPredictionsResponse> listStationPredictions(
            @RequestParam(defaultValue = "") @Size(max = 50)
                    List<@NotNull @Pattern(regexp = IdFormats.ID) String> stationIds,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "100") @Min(1) @Max(500) int size,
            CurrentUser user) {
        if (!names.tenantId().orElseThrow().equals(user.tenantId())) {
            throw new BusinessException(PredictionErrorCode.PRD_TENANT_MISMATCH);
        }
        return mapper.toPage(listStationPredictions.execute(stationIds, cursor, size));
    }
}
