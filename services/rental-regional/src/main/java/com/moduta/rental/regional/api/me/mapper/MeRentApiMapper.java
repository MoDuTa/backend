package com.moduta.rental.regional.api.me.mapper;

import com.moduta.rental.regional.api.me.dto.ApproveRentRequest;
import com.moduta.rental.regional.api.me.dto.ApproveRentResponse;
import com.moduta.rental.regional.api.me.dto.DeliverDeviceEvidenceRequest;
import com.moduta.rental.regional.api.me.dto.DeliverDeviceEvidenceResponse;
import com.moduta.rental.regional.api.me.dto.IssueRentTicketResponse;
import com.moduta.rental.regional.api.me.dto.ReadRentRequestResponse;
import com.moduta.rental.regional.api.me.dto.ReissuePermitTokenResponse;
import com.moduta.rental.regional.api.me.dto.SignedTextRequest;
import com.moduta.rental.regional.application.device.dto.DeliverDeviceEvidenceCommand;
import com.moduta.rental.regional.application.device.dto.DeliverDeviceEvidenceResult;
import com.moduta.rental.regional.application.rent.dto.ApproveRentCommand;
import com.moduta.rental.regional.application.rent.dto.ApproveRentResult;
import com.moduta.rental.regional.application.rent.dto.IssueRentTicketResult;
import com.moduta.rental.regional.application.rent.dto.ReadRentRequestResult;
import com.moduta.rental.regional.application.rent.dto.ReissuePermitTokenResult;
import com.moduta.rental.regional.domain.permit.SignedText;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Objects;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** API-RNT-01~04·06의 요청과 응답 */
@Mapper(
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface MeRentApiMapper {

    IssueRentTicketResponse toResponse(IssueRentTicketResult result);

    ReissuePermitTokenResponse toResponse(ReissuePermitTokenResult result);

    ApproveRentCommand toCommand(String userId, String rentRequestId, ApproveRentRequest request);

    ApproveRentResponse toResponse(ApproveRentResult result);

    DeliverDeviceEvidenceCommand toCommand(String userId, String bikeNo, DeliverDeviceEvidenceRequest request);

    @Mapping(target = "rental", ignore = true)
    @Mapping(target = "returnDenyReason", ignore = true)
    @Mapping(target = "lockIncomplete", constant = "false")
    DeliverDeviceEvidenceResponse toResponse(DeliverDeviceEvidenceResult result);

    ReadRentRequestResponse toResponse(ReadRentRequestResult result);

    default SignedText toSignedText(SignedTextRequest request) {
        return new SignedText(
                Objects.requireNonNull(request.getSignedPayload()), Objects.requireNonNull(request.getSignature()));
    }

    /** DB에서 읽은 시각을 한국 시간대로 적는다(API 명세서 1.2). */
    default OffsetDateTime toKoreanTime(OffsetDateTime time) {
        return time.atZoneSameInstant(ZoneId.of("Asia/Seoul")).toOffsetDateTime();
    }
}
