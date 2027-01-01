package com.moduta.billing.application.port;

import com.moduta.billing.domain.opscase.ListedOperator;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** 청구 담당 계정 상태의 원본(account). 응답하지 않거나 계약과 다르게 답하면 예외를 던진다. */
public interface AccountPort {

    /**
     * 모든 청구 담당 계정의 상태를 계정 번호 순서로 한 쪽씩 읽는다(API-ACC-64).
     *
     * @param cursor 앞 쪽이 준 커서. 첫 쪽이면 null
     */
    OperatorPage listBillingOperators(@Nullable String cursor);

    /**
     * 목록의 한 쪽.
     *
     * @param nextCursor 마지막 쪽이면 null
     */
    record OperatorPage(
            List<ListedOperator> operators, @Nullable String nextCursor) {}
}
