package com.moduta.rental.regional.domain.copy;

import org.jspecify.annotations.Nullable;

/**
 * 받은 정책 변경 한 건.
 *
 * @param changeNo 지자체마다 1부터 하나씩 커지는 변경 순서
 * @param version 새로 넣거나 바꿀 버전. 예약 취소면 null
 * @param policyVersion 넣거나 뺄 버전의 번호
 */
public record PolicyChange(long changeNo, @Nullable PolicyVersion version, String policyVersion) {

    /** EV-POL-01 */
    public static PolicyChange deliver(PolicyVersion version) {
        return new PolicyChange(version.changeSeq(), version, version.policyVersion());
    }

    /** EV-POL-03 */
    public static PolicyChange cancel(@Nullable Long changeNo, @Nullable String versionId) {
        if (changeNo == null || changeNo < 1) {
            throw new IllegalArgumentException("정책 취소의 변경 순서가 맞지 않습니다: " + changeNo);
        }
        return new PolicyChange(changeNo, null, PolicyVersion.requireVersionId(versionId));
    }
}
