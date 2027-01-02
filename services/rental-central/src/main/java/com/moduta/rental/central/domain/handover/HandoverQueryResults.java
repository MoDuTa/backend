package com.moduta.rental.central.domain.handover;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.Objects;

/** 인수 검증 때 중앙이 실행한 권한별 조회 결과. {@code handover_verification.query_results}에 이 모양으로 저장한다(ERD 3.43). */
public record HandoverQueryResults(RoleResult citizen, RoleResult tenantAdmin, RoleResult centralAdmin) {

    public HandoverQueryResults {
        Objects.requireNonNull(citizen, "citizen");
        Objects.requireNonNull(tenantAdmin, "tenantAdmin");
        Objects.requireNonNull(centralAdmin, "centralAdmin");
    }

    /** 저장하는 모양에는 넣지 않는다. */
    @JsonIgnore
    public boolean isAllSuccess() {
        return citizen.isSuccess() && tenantAdmin.isSuccess() && centralAdmin.isSuccess();
    }

    /**
     * 한 권한의 결과
     *
     * @param checkedCount 조회해 본 건수. 볼 수 있는 전체 건수가 아니다
     */
    public record RoleResult(
            @JsonProperty(required = true) int checkedCount,
            @JsonProperty(required = true) boolean isSuccess) {}
}
