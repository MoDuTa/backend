package com.moduta.billing.application.succession.mapper;

import com.moduta.billing.application.succession.dto.SuccessionResult;
import com.moduta.billing.domain.succession.SuccessionDecision;
import com.moduta.billing.domain.succession.SuccessionRecord;
import org.jspecify.annotations.Nullable;
import org.mapstruct.Mapper;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** F-BIL-23의 결과. */
@Mapper(
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface SuccessionResultMapper {

    SuccessionResult toResult(Numbers numbers, SuccessionDecision decision);

    /** 이번 요청을 판정한 결과 */
    default SuccessionResult toResult(String successionRequestId, SuccessionDecision decision) {
        return toResult(new Numbers(successionRequestId, null), decision);
    }

    /** 이미 남긴 기록으로 답한다. 기록의 번호가 물어본 번호와 다르면 처음 건에 연결된 번호다(D-BIL-48). */
    default SuccessionResult toResult(String successionRequestId, SuccessionRecord recorded) {
        boolean isLinked = !recorded.requestId().equals(successionRequestId);
        return toResult(new Numbers(successionRequestId, isLinked ? recorded.requestId() : null), recorded.decision());
    }

    /**
     * 결과에 붙일 번호.
     *
     * @param successionRequestId 물어본 반영 요청 번호
     * @param firstSuccessionRequestId 처음 건에 연결된 번호로 물었을 때만 있다
     */
    record Numbers(String successionRequestId, @Nullable String firstSuccessionRequestId) {}
}
