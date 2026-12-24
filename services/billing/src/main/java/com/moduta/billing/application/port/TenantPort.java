package com.moduta.billing.application.port;

import com.moduta.billing.domain.copy.ListedTenant;
import com.moduta.billing.domain.copy.TenantStatusUpdate;
import java.util.List;
import java.util.Optional;

/** 지자체 상태와 이름의 원본(tenant). 응답하지 않거나 계약과 다르게 답하면 예외를 던진다. */
public interface TenantPort {

    /** 모든 지자체와 이름(API-TNT-30). 운영을 끝낸 지자체도 있다. */
    List<ListedTenant> listTenants();

    /** 한 지자체의 현재 상태와 예정(API-TNT-29). 없는 지자체면 비어 있다. */
    Optional<TenantStatusUpdate> findStatus(String tenantId);
}
