package com.moduta.rental.regional.api.me;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.web.user.CurrentUser;
import com.moduta.rental.regional.api.me.dto.ApproveRentRequest;
import com.moduta.rental.regional.api.me.dto.ApproveRentResponse;
import com.moduta.rental.regional.api.me.dto.DeliverDeviceEvidenceRequest;
import com.moduta.rental.regional.api.me.dto.DeliverDeviceEvidenceResponse;
import com.moduta.rental.regional.api.me.dto.DeviceEvidenceRequest;
import com.moduta.rental.regional.api.me.dto.IssueRentTicketRequest;
import com.moduta.rental.regional.api.me.dto.IssueRentTicketResponse;
import com.moduta.rental.regional.api.me.dto.ReadRentRequestResponse;
import com.moduta.rental.regional.api.me.dto.ReissuePermitTokenResponse;
import com.moduta.rental.regional.api.me.mapper.MeRentApiMapper;
import com.moduta.rental.regional.application.device.DeliverDeviceEvidence;
import com.moduta.rental.regional.application.rent.ApproveRent;
import com.moduta.rental.regional.application.rent.IssueRentTicket;
import com.moduta.rental.regional.application.rent.ReadRentRequest;
import com.moduta.rental.regional.application.rent.ReissuePermitToken;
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

/** F-RNT-01 자전거 대여, F-RNT-02 대여 결과 확인. 시민 본인의 대여 요청만 다룬다. */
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
    private final ReadRentRequest readRentRequest;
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

    /** API-RNT-06 대여 결과 확인. 본인의 대여 요청이 없으면 {@code data}가 null이다. */
    @GetMapping("/rent-requests/{rentRequestId}")
    public ApiResponse<Optional<ReadRentRequestResponse>> readRentRequest(
            @PathVariable @Pattern(regexp = REQUEST_ID) String rentRequestId, CurrentUser user) {
        return ApiResponse.of(
                readRentRequest.execute(user.userId(), rentRequestId).map(mapper::toResponse));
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
