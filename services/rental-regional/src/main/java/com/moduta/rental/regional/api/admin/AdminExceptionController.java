package com.moduta.rental.regional.api.admin;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.response.PageResponse;
import com.moduta.common.web.user.CurrentUser;
import com.moduta.rental.regional.api.admin.dto.CloseAnomalyRequest;
import com.moduta.rental.regional.api.admin.dto.CloseAnomalyResponse;
import com.moduta.rental.regional.api.admin.dto.ConfirmPendingFeeRequest;
import com.moduta.rental.regional.api.admin.dto.ConfirmPendingFeeResponse;
import com.moduta.rental.regional.api.admin.dto.ListExceptionsResponse;
import com.moduta.rental.regional.api.admin.mapper.AdminExceptionApiMapper;
import com.moduta.rental.regional.application.anomaly.CloseAnomaly;
import com.moduta.rental.regional.application.anomaly.ConfirmPendingFee;
import com.moduta.rental.regional.application.anomaly.ListExceptions;
import com.moduta.rental.regional.application.anomaly.dto.ListExceptionsCommand;
import com.moduta.rental.regional.application.anomaly.dto.ListExceptionsResult;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.anomaly.AnomalyType;
import com.moduta.rental.regional.domain.anomaly.ExceptionKind;
import com.moduta.rental.regional.domain.anomaly.ExceptionStatus;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.format.annotation.DateTimeFormat.ISO;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** F-RNT-15 관리자 예외 목록. 지자체 관리자는 자기 지자체만 처리한다(R-RNT-13). */
@RestController
@RequestMapping("/admin/rental")
@RequiredArgsConstructor
public class AdminExceptionController {

    private final ListExceptions listExceptions;
    private final CloseAnomaly closeAnomaly;
    private final ConfirmPendingFee confirmPendingFee;
    private final AdminExceptionApiMapper mapper;
    private final DeploymentNames names;

    /** API-RNT-18 관리자 예외 목록 */
    @GetMapping("/exceptions")
    public PageResponse<ListExceptionsResponse> listExceptions(
            @RequestParam(required = false) @Nullable ExceptionKind kind,
            @RequestParam(required = false) @Nullable AnomalyType anomalyType,
            @RequestParam(defaultValue = "OPEN") ExceptionStatus status,
            @RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) @Nullable LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) @Nullable LocalDate to,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            CurrentUser user) {
        checkAffiliation(user);
        ListExceptionsResult result = listExceptions.execute(ListExceptionsCommand.builder()
                .isCentralMaster(false)
                .kind(kind)
                .anomalyType(anomalyType)
                .status(status)
                .from(from)
                .to(to)
                .cursor(cursor)
                .size(size)
                .build());
        return PageResponse.of(
                result.items().stream().map(mapper::toResponse).toList(), result.nextCursor(), result.size());
    }

    /** API-RNT-19 이상 건 확인 후 닫기 */
    @PostMapping("/anomalies/{anomalyId}/closures")
    public ApiResponse<CloseAnomalyResponse> closeAnomaly(
            @PathVariable String anomalyId, @Valid @RequestBody CloseAnomalyRequest request, CurrentUser user) {
        checkAffiliation(user);
        return ApiResponse.of(
                mapper.toResponse(closeAnomaly.execute(mapper.toCommand(anomalyId, user.userId(), false, request))));
    }

    /** API-RNT-20 요금 항목 없음 건의 정책 버전 지정·확정 */
    @PostMapping("/anomalies/{anomalyId}/fee-confirmations")
    public ApiResponse<ConfirmPendingFeeResponse> confirmPendingFee(
            @PathVariable String anomalyId, @Valid @RequestBody ConfirmPendingFeeRequest request, CurrentUser user) {
        checkAffiliation(user);
        return ApiResponse.of(mapper.toResponse(
                confirmPendingFee.execute(mapper.toCommand(anomalyId, user.userId(), false, request))));
    }

    private void checkAffiliation(CurrentUser user) {
        if (!names.tenantId().orElseThrow().equals(user.tenantId())) {
            throw new BusinessException(RentalErrorCode.RNT_ACCESS_DENIED);
        }
    }
}
