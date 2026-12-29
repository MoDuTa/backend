package com.moduta.prediction.application.port;

import com.moduta.common.tenant.TenantStatusChange;

/** tenant의 지자체 최신 상태 확인(API-TNT-29). */
public interface TenantPort {

    /** 자기 지자체의 현재 상태와 예정 */
    TenantStatusChange<Boolean> getStatus();
}
