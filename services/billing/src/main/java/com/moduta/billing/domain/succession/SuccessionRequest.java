package com.moduta.billing.domain.succession;

import com.moduta.billing.domain.ContentHash;
import com.moduta.billing.domain.pass.SuccessionTerms;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * integration이 보낸 기존 이용권 한 장(ERD 3.7).
 *
 * @param requestId 반영 요청 번호
 * @param sourceSystemId 원천 시스템 식별값. 지자체, 원 이용권 번호와 함께 원본을 가리킨다(D-BIL-41)
 * @param isUsed 기존 서비스에서 이미 쓰기 시작했는지. 참일 때만 원래 시작·만료 시각이 있다
 * @param unsupportedConditions billing에 없는 조건의 이름
 */
public record SuccessionRequest(
        String requestId,
        String userId,
        String tenantId,
        String sourceSystemId,
        String sourcePassId,
        String productName,
        boolean isUsed,
        @Nullable Integer rideMinutes,
        @Nullable Integer validDays,
        @Nullable OffsetDateTime sourceStartedAt,
        @Nullable OffsetDateTime sourceExpiresAt,
        SourcePassStatus sourceStatus,
        List<String> unsupportedConditions) {

    /** 받는 유효기간의 상한(일). 이보다 길면 잘못 옮겨진 값으로 본다(D-BIL-66). */
    private static final int MAX_VALID_DAYS = 36_500;

    /** 번호가 달라도 같은 원본의 내용이 같은지 비교하므로 반영 요청 번호는 넣지 않는다. 값의 순서는 ERD 3.7에 있다. */
    public String contentHash() {
        List<@Nullable Object> contents = new ArrayList<>(Arrays.asList(
                userId,
                tenantId,
                sourceSystemId,
                sourcePassId,
                productName,
                isUsed,
                rideMinutes,
                validDays,
                sourceStartedAt,
                sourceExpiresAt,
                sourceStatus));
        contents.addAll(unsupportedConditions.stream().sorted().toList());
        return ContentHash.of(contents.toArray());
    }

    /** 저장할 수 없는 조건 값인지. 탈퇴가 취소돼도 결과가 같아 가장 먼저 본다. */
    public boolean hasInvalidTerms() {
        return rideMinutes == null
                || rideMinutes <= 0
                || validDays == null
                || validDays <= 0
                || validDays > MAX_VALID_DAYS;
    }

    /** 기존 서비스에서 이미 만료·취소·환불돼 발급할 것이 없는지 */
    public boolean isFinished(Instant now) {
        return sourceStatus != SourcePassStatus.ACTIVE
                || (sourceExpiresAt != null && !sourceExpiresAt.toInstant().isAfter(now));
    }

    public boolean hasUnsupportedCondition() {
        return !unsupportedConditions.isEmpty();
    }

    public SuccessionTerms terms() {
        if (rideMinutes == null || validDays == null) {
            throw new IllegalStateException("이용 시간이나 유효기간이 없는 이용권은 발급하지 않습니다: " + requestId);
        }
        return new SuccessionTerms(productName, rideMinutes, validDays, sourceStartedAt, sourceExpiresAt);
    }
}
