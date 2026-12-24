package com.moduta.rental.regional.domain.copy;

import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.List;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * bike가 알려 준 자전거의 지금 값(EV-BIK-01, API-BIK-17).
 *
 * @param currentPublicKey 현재 단말 공개키(Base64). 등록된 단말이 없거나 차단했으면 null
 * @param previousPublicKey 교체 중인 직전 단말 공개키(Base64). 만료 시각과 함께만 있다
 * @param reasons 반영 이력이 있는 사유·근거별 마지막 반영 순번 전체
 */
public record BikeSnapshot(
        String bikeNo,
        long version,
        OperationStatus operationStatus,
        @Nullable String currentPublicKey,
        @Nullable String previousPublicKey,
        @Nullable OffsetDateTime previousKeyExpiresAt,
        List<Reason> reasons) {

    private static final Pattern BIKE_NO = Pattern.compile("[0-9]{3}-[0-9]{6}");
    private static final int KEY_LENGTH = 32;

    /**
     * bike가 사유·근거별로 반영한 순번.
     *
     * @param basisId 미회수 전환의 근거 번호. 다른 사유면 null
     * @param isActive 지금도 지정돼 있는지. 거짓이면 풀렸다
     */
    public record Reason(String reasonType, @Nullable String basisId, long appliedSeq, boolean isActive) {

        public static Reason of(
                @Nullable String reasonType,
                @Nullable String basisId,
                @Nullable Long appliedSeq,
                @Nullable Boolean isActive) {
            if (reasonType == null || appliedSeq == null || appliedSeq < 1 || isActive == null) {
                throw new IllegalArgumentException("사용 제한 사유의 값이 계약과 다릅니다: " + reasonType);
            }
            return new Reason(reasonType, basisId, appliedSeq, isActive);
        }
    }

    /**
     * 받은 값으로 만든다.
     *
     * @param tenantId 자기 지자체 번호
     * @throws IllegalArgumentException 계약과 다른 값일 때
     */
    public static BikeSnapshot of(
            String tenantId,
            @Nullable String bikeNo,
            @Nullable Long version,
            @Nullable String operationStatus,
            @Nullable String currentPublicKey,
            @Nullable String previousPublicKey,
            @Nullable OffsetDateTime previousKeyExpiresAt,
            @Nullable List<Reason> reasons) {
        String checkedNo = requireVersioned(tenantId, bikeNo, version);
        if (version == null
                || operationStatus == null
                || reasons == null
                || (previousPublicKey == null) != (previousKeyExpiresAt == null)
                || !isKey(currentPublicKey)
                || !isKey(previousPublicKey)) {
            throw new IllegalArgumentException("자전거 자산의 값이 계약과 다릅니다: " + bikeNo);
        }
        return new BikeSnapshot(
                checkedNo,
                version,
                OperationStatus.valueOf(operationStatus),
                currentPublicKey,
                previousPublicKey,
                previousKeyExpiresAt,
                List.copyOf(reasons));
    }

    /** 자기 지자체의 자전거 번호와 1 이상의 버전인지 확인한다. */
    public static String requireVersioned(String tenantId, @Nullable String bikeNo, @Nullable Long version) {
        if (bikeNo == null
                || !BIKE_NO.matcher(bikeNo).matches()
                || !bikeNo.startsWith(tenantId + "-")
                || version == null
                || version < 1) {
            throw new IllegalArgumentException("자전거의 번호, 소속, 버전이 맞지 않습니다: " + bikeNo);
        }
        return bikeNo;
    }

    /** 요청한 사용 제한을 빼고, 자전거만 봤을 때 빌려줄 수 있는지. 운영 중이고 단말 공개키가 있어야 한다. */
    public boolean isOperable() {
        return operationStatus == OperationStatus.ACTIVE && currentPublicKey != null;
    }

    private static boolean isKey(@Nullable String key) {
        return key == null || Base64.getDecoder().decode(key).length == KEY_LENGTH;
    }
}
