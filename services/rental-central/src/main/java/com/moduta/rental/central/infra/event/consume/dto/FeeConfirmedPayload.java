package com.moduta.rental.central.infra.event.consume.dto;

import com.moduta.rental.central.domain.history.EndReason;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** EV-RNT-02 요금 확정·정정. 쓰는 필드만 둔다. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class FeeConfirmedPayload {
    private @Nullable String rentalId;
    /** 탈퇴 확정으로 회원 번호를 지운 대여면 없다 */
    private @Nullable String userId;

    private @Nullable Integer feeRevision;
    private @Nullable Integer amount;
    private @Nullable EndReason endReason;
    private @Nullable OffsetDateTime endedAt;
    private @Nullable String returnStationId;
}
