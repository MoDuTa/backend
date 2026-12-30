package com.moduta.rental.regional.application.rent;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.regional.application.bike.BikeLocks;
import com.moduta.rental.regional.application.permit.PermitWriter;
import com.moduta.rental.regional.application.rent.dto.ReissuePermitTokenResult;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.permit.PermitPurpose;
import com.moduta.rental.regional.domain.permit.PermitToken;
import com.moduta.rental.regional.domain.permit.PermitTokenRepository;
import com.moduta.rental.regional.domain.permit.SignedText;
import com.moduta.rental.regional.domain.rent.RentRequest;
import com.moduta.rental.regional.domain.rent.RentRequestRepository;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-RNT-01 자전거 대여(A1-1). 해제 결과를 받지 못한 시민 앱에 같은 대여 요청의 허가 토큰을 다시 준다(R-RNT-03). */
@Service
@RequiredArgsConstructor
public class ReissuePermitToken {

    /** 처음 받은 것까지 세어 다시 받기 3회 */
    private static final int MAX_ISSUE_NO = 4;

    private final BikeLocks bikes;
    private final RentRequestRepository requests;
    private final PermitTokenRepository tokens;
    private final PermitWriter writer;
    private final DatabaseTime databaseTime;

    /** 마감은 요청을 받은 때로 본다. 다른 요청을 기다린 시간 때문에 거절하지 않는다. */
    @Transactional
    public ReissuePermitTokenResult execute(String userId, String rentRequestId) {
        if (!bikes.isLocal(rentRequestId)) {
            throw new BusinessException(RentalErrorCode.RNT_TENANT_MISMATCH);
        }
        OffsetDateTime receivedAt = databaseTime.now().atOffset(ZoneOffset.UTC);
        RentRequest request = requests.findForUpdate(rentRequestId)
                .filter(found -> found.isOwnedBy(userId))
                .orElseThrow(() -> new BusinessException(RentalErrorCode.RNT_RENT_REQUEST_NOT_FOUND));
        // 끝난 요청은 토큰을 이미 지웠을 수 있어 발급 번호를 세기 전에 거절한다
        if (!request.canRetry(receivedAt)) {
            throw new BusinessException(RentalErrorCode.RNT_ATTEMPT_CLOSED);
        }
        // 자리를 아직 기록하지 못한 승인은 같은 토큰으로 다시 승인하면 이어지므로 끝난 요청으로 답하지 않는다
        if (request.isSlotTaken() == null) {
            throw new BusinessException(RentalErrorCode.RNT_TEMPORARILY_UNAVAILABLE);
        }
        int issueNo = tokens.findAll(rentRequestId).getLast().issueNo() + 1;
        if (issueNo > MAX_ISSUE_NO) {
            throw new BusinessException(RentalErrorCode.RNT_ATTEMPT_CLOSED);
        }
        SignedText token = writer.writeToken(PermitPurpose.RENT, request.bikeNo(), rentRequestId, issueNo);
        tokens.insertIfAbsent(new PermitToken(
                rentRequestId, issueNo, PermitPurpose.RENT, request.bikeNo(), writer.serverKeyId(), receivedAt, null));
        return new ReissuePermitTokenResult(rentRequestId, issueNo, token, request.deadline());
    }
}
