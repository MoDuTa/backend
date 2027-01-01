package com.moduta.rental.regional.api.me;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.web.user.CurrentUser;
import com.moduta.rental.regional.api.me.dto.ApproveRentRequest;
import com.moduta.rental.regional.api.me.dto.ApproveRentResponse;
import com.moduta.rental.regional.api.me.dto.ApproveTempUnlockRequest;
import com.moduta.rental.regional.api.me.dto.ApproveTempUnlockResponse;
import com.moduta.rental.regional.api.me.dto.DeliverDeviceEvidenceRequest;
import com.moduta.rental.regional.api.me.dto.DeliverDeviceEvidenceResponse;
import com.moduta.rental.regional.api.me.dto.DeviceEvidenceRequest;
import com.moduta.rental.regional.api.me.dto.GetMyActiveRentalResponse;
import com.moduta.rental.regional.api.me.dto.IssueRentTicketRequest;
import com.moduta.rental.regional.api.me.dto.IssueRentTicketResponse;
import com.moduta.rental.regional.api.me.dto.IssueTempUnlockTicketRequest;
import com.moduta.rental.regional.api.me.dto.IssueTempUnlockTicketResponse;
import com.moduta.rental.regional.api.me.dto.ReadRentRequestResponse;
import com.moduta.rental.regional.api.me.dto.ReissuePermitTokenResponse;
import com.moduta.rental.regional.api.me.dto.ReportSignatureMismatchRequest;
import com.moduta.rental.regional.api.me.dto.ReportSignatureMismatchResponse;
import com.moduta.rental.regional.api.me.mapper.MeRentApiMapper;
import com.moduta.rental.regional.application.device.DeliverDeviceEvidence;
import com.moduta.rental.regional.application.device.ReportSignatureMismatch;
import com.moduta.rental.regional.application.rent.ApproveRent;
import com.moduta.rental.regional.application.rent.IssueRentTicket;
import com.moduta.rental.regional.application.rent.ReadRentRequest;
import com.moduta.rental.regional.application.rent.ReissuePermitToken;
import com.moduta.rental.regional.application.ride.ApproveTempUnlock;
import com.moduta.rental.regional.application.ride.GetMyActiveRental;
import com.moduta.rental.regional.application.ride.IssueTempUnlockTicket;
import com.moduta.rental.regional.domain.RentalErrorCode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * F-RNT-01 자전거 대여, F-RNT-02 대여 결과 확인, F-RNT-04 임시잠금 해제, F-RNT-10 진행 중 대여 조회, F-RNT-17 서명 불일치 보고 집계. 시민 본인의 대여만
 * 다룬다.
 */
@RestController
@RequestMapping("/me/rental")
@RequiredArgsConstructor
public class MeRentController {

    private static final String BIKE_NO = "[0-9]{3}-[0-9]{6}";

    /** 지자체 번호 3자리와 UUID */
    private static final String REQUEST_ID = "[0-9]{3}-[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}";

    private final IssueRentTicket issueRentTicket;
    private final ReissuePermitToken reissuePermitToken;
    private final ApproveRent approveRent;
    private final DeliverDeviceEvidence deliverDeviceEvidence;
    private final ReportSignatureMismatch reportSignatureMismatch;
    private final ReadRentRequest readRentRequest;
    private final IssueTempUnlockTicket issueTempUnlockTicket;
    private final ApproveTempUnlock approveTempUnlock;
    private final GetMyActiveRental getMyActiveRental;
    private final MeRentApiMapper mapper;

    /** API-RNT-01 대여 사전 조회 */
    @PostMapping("/rent-tickets")
    public ApiResponse<IssueRentTicketResponse> issueTicket(
            @Valid @RequestBody IssueRentTicketRequest request, CurrentUser user) {
        return ApiResponse.of(
                mapper.toResponse(issueRentTicket.execute(user.userId(), Objects.requireNonNull(request.getBikeNo()))));
    }

    /** API-RNT-02 허가 토큰 다시 받기 */
    @PostMapping("/rent-requests/{rentRequestId}/permit-tokens")
    public ApiResponse<ReissuePermitTokenResponse> reissuePermitToken(
            @PathVariable @Pattern(regexp = REQUEST_ID) String rentRequestId, CurrentUser user) {
        return ApiResponse.of(mapper.toResponse(reissuePermitToken.execute(user.userId(), rentRequestId)));
    }

    /** API-RNT-03 대여 승인 */
    @PostMapping("/rent-requests/{rentRequestId}/approvals")
    public ApiResponse<ApproveRentResponse> approve(
            @PathVariable @Pattern(regexp = REQUEST_ID) String rentRequestId,
            @Valid @RequestBody ApproveRentRequest request,
            CurrentUser user) {
        return ApiResponse.of(
                mapper.toResponse(approveRent.execute(mapper.toCommand(user.userId(), rentRequestId, request))));
    }

    /** API-RNT-04 단말 증거 전달 */
    @PostMapping("/bikes/{bikeNo}/device-evidences")
    public ApiResponse<DeliverDeviceEvidenceResponse> deliverEvidences(
            @PathVariable @Pattern(regexp = BIKE_NO) String bikeNo,
            @Valid @RequestBody DeliverDeviceEvidenceRequest request,
            CurrentUser user) {
        requireDistinctRefs(request);
        return ApiResponse.of(
                mapper.toResponse(deliverDeviceEvidence.execute(mapper.toCommand(user.userId(), bikeNo, request))));
    }

    /** API-RNT-05 서명 불일치 보고 */
    @PostMapping("/bikes/{bikeNo}/signature-mismatch-reports")
    public ApiResponse<ReportSignatureMismatchResponse> reportSignatureMismatch(
            @PathVariable @Pattern(regexp = BIKE_NO) String bikeNo,
            @Valid @RequestBody ReportSignatureMismatchRequest request,
            CurrentUser user) {
        if (Objects.requireNonNull(request.getCandidateCount())
                != request.getCandidates().size()) {
            throw new BusinessException(RentalErrorCode.RNT_INVALID_REQUEST);
        }
        return ApiResponse.of(
                mapper.toResponse(reportSignatureMismatch.execute(mapper.toCommand(user.userId(), bikeNo, request))));
    }

    /** API-RNT-06 대여 결과 확인. 본인의 대여 요청이 없으면 {@code data}가 null이다. */
    @GetMapping("/rent-requests/{rentRequestId}")
    public ApiResponse<Optional<ReadRentRequestResponse>> readRentRequest(
            @PathVariable @Pattern(regexp = REQUEST_ID) String rentRequestId, CurrentUser user) {
        return ApiResponse.of(
                readRentRequest.execute(user.userId(), rentRequestId).map(mapper::toResponse));
    }

    /** API-RNT-07 임시잠금 해제 시도권 발급 */
    @PostMapping("/rentals/{rentalId}/temp-unlock-tickets")
    public ApiResponse<IssueTempUnlockTicketResponse> issueTempUnlockTicket(
            @PathVariable @Pattern(regexp = REQUEST_ID) String rentalId,
            @Valid @RequestBody IssueTempUnlockTicketRequest request,
            CurrentUser user) {
        return ApiResponse.of(mapper.toResponse(
                issueTempUnlockTicket.execute(user.userId(), rentalId, Objects.requireNonNull(request.getReason()))));
    }

    /** API-RNT-08 임시잠금 해제 승인 */
    @PostMapping("/temp-unlock-requests/{unlockRequestId}/approvals")
    public ApiResponse<ApproveTempUnlockResponse> approveTempUnlock(
            @PathVariable @Pattern(regexp = REQUEST_ID) String unlockRequestId,
            @Valid @RequestBody ApproveTempUnlockRequest request,
            CurrentUser user) {
        return ApiResponse.of(mapper.toResponse(
                approveTempUnlock.execute(mapper.toCommand(user.userId(), unlockRequestId, request))));
    }

    /** API-RNT-09 진행 중 대여 조회. 본인의 진행 중 대여가 아니면 {@code data}가 null이다. */
    @GetMapping("/rentals/{rentalId}")
    public ApiResponse<Optional<GetMyActiveRentalResponse>> getActiveRental(
            @PathVariable @Pattern(regexp = REQUEST_ID) String rentalId, CurrentUser user) {
        return ApiResponse.of(getMyActiveRental.execute(user.userId(), rentalId).map(mapper::toResponse));
    }

    /** 결과를 {@code clientRef}로 짝지으므로 겹치면 어느 증거의 결과인지 알 수 없다. */
    private static void requireDistinctRefs(DeliverDeviceEvidenceRequest request) {
        long distinct = request.getEvidences().stream()
                .map(DeviceEvidenceRequest::getClientRef)
                .distinct()
                .count();
        if (distinct != request.getEvidences().size()) {
            throw new BusinessException(RentalErrorCode.RNT_INVALID_REQUEST);
        }
    }
}
