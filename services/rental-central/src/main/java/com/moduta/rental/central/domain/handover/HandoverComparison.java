package com.moduta.rental.central.domain.handover;

import java.util.List;

/**
 * 원본의 요약과 중앙 이용 내역을 대조한 결과(ERD 3.43).
 *
 * @param receivedCount 상세를 넘겨받았는지와 상관없이 그 지자체의 이용 내역을 모두 센 값
 * @param missingIds 누락 번호. 최대 {@link HandoverDigestRepository#MAX_IDS}개다
 * @param mismatchIds 불일치 번호. 위와 같다
 */
public record HandoverComparison(
        int receivedCount, int missingCount, int mismatchCount, List<String> missingIds, List<String> mismatchIds) {

    /** 원본과 중앙이 같은지 */
    public boolean matches(int sourceCount) {
        return receivedCount == sourceCount && missingCount == 0 && mismatchCount == 0;
    }
}
