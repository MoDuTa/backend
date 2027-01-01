package com.moduta.billing.infra.client.account;

import com.moduta.billing.application.port.AccountPort;
import com.moduta.billing.domain.opscase.ListedOperator;
import com.moduta.billing.domain.opscase.OperatorState;
import com.moduta.billing.infra.client.account.dto.BillingOperatorClientResponse;
import com.moduta.common.core.response.PageResponse;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** account의 청구 담당자 상태 목록 조회(API-ACC-64). */
@Slf4j
@Component
@RequiredArgsConstructor
class AccountClientAdapter implements AccountPort {

    private final AccountClient client;

    @Override
    public OperatorPage listBillingOperators(@Nullable String cursor) {
        PageResponse<BillingOperatorClientResponse> response = client.listBillingOperators(cursor);
        @Nullable List<BillingOperatorClientResponse> operators = response.data();
        PageResponse.@Nullable Page page = response.page();
        // 다음 쪽이 있는지 모르면 마지막 쪽으로 보지 않는다. 받지 못한 계정을 없어진 계정으로 볼 수 있다
        if (operators == null || page == null) {
            throw new IllegalArgumentException("청구 담당 계정 목록의 쪽 정보가 없습니다");
        }
        return new OperatorPage(
                operators.stream().map(AccountClientAdapter::toListed).toList(), page.nextCursor());
    }

    private static ListedOperator toListed(BillingOperatorClientResponse operator) {
        @Nullable String accountId = operator.getAccountId();
        if (accountId == null || accountId.isBlank()) {
            throw new IllegalArgumentException("계정 번호가 없는 청구 담당 계정이 왔습니다");
        }
        try {
            return new ListedOperator(
                    accountId, OperatorState.of(accountId, operator.getStatus(), operator.getStateVersion()));
        } catch (IllegalArgumentException e) {
            log.warn("상태를 읽을 수 없는 청구 담당 계정은 지금 사본을 두고 나머지를 맞춥니다: {}", accountId, e);
            return new ListedOperator(accountId, null);
        }
    }
}
