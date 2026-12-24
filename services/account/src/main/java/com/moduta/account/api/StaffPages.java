package com.moduta.account.api;

import static com.moduta.account.domain.AccountError.ACC_INVALID_REQUEST;

import com.moduta.account.application.staff.*;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.PageResponse;
import com.moduta.common.web.page.CursorCodec;
import java.util.Map;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** F-ACC-12 관리자 계정 조회, F-ACC-15 배송기사 계정 조회. 발급일과 계정 번호로 다음 쪽을 잇는다. */
@Component
@RequiredArgsConstructor
public class StaffPages {
    private final ListStaff list;
    private final CursorCodec cursors;

    public <T> PageResponse<T> page(
            StaffActor actor, StaffScope scope, Map<String, String> query, Function<StaffRow, T> mapper) {
        String status = query.get("status");
        String name = query.get("name");
        String login = query.get("loginId");
        String role = scope == StaffScope.CENTRAL ? query.get("roleCode") : null;
        String tenant = scope == StaffScope.CENTRAL ? query.get("tenantId") : null;
        Object[] conditions = {scope, actor.id(), actor.tenantId(), status, name, login, role, tenant};
        ListStaff.Key after;
        int size;
        try {
            after = cursors.decode(query.get("cursor"), ListStaff.Key.class, conditions);
            size = Integer.parseInt(query.getOrDefault("size", "20"));
        } catch (BusinessException | NumberFormatException e) {
            throw ACC_INVALID_REQUEST.failure();
        }
        var search = new ListStaff.Search(status, name, login, role, tenant, size, after);
        var page = list.execute(actor, scope, search).map(mapper);
        return PageResponse.of(page.items(), cursors.encode(page.nextKey(), conditions), size);
    }
}
