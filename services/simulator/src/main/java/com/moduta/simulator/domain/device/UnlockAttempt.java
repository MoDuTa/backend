package com.moduta.simulator.domain.device;

import java.security.MessageDigest;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** 요청 번호 하나에 낸 단말 난수와 그 해제 실행·결과(ERD 3.4). */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public final class UnlockAttempt {

    private final PermitPurpose purpose;
    /** 해제를 실행했거나 재부팅으로 버렸으면 null */
    private final byte @Nullable [] nonce;

    private final byte @Nullable [] ephemeralPrivateKeyEnc;
    private final OffsetDateTime nonceExpiresAt;
    private final long bootNo;
    private final @Nullable String rentalId;
    private final @Nullable OffsetDateTime executedAt;
    private final @Nullable Long execEventSeq;
    private final @Nullable UnlockResult result;
    private final @Nullable Long resultEventSeq;

    /** 아직 쓰지 않은 이 난수를 이 용도로 냈는지. 기한은 보지 않는다. */
    public boolean hasIssued(PermitPurpose expectedPurpose, byte[] expectedNonce) {
        return nonce != null && purpose == expectedPurpose && MessageDigest.isEqual(nonce, expectedNonce);
    }

    /** 난수는 기한 전까지만 쓴다. 기한과 같은 시각이면 지난 것이다. */
    public boolean isExpiredAt(OffsetDateTime time) {
        return !time.isBefore(nonceExpiresAt);
    }
}
