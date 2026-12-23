package com.moduta.common.tenant;

import org.jspecify.annotations.Nullable;

/**
 * 받은 상태 변경 한 건(EV-TNT-02). 각 서비스가 이벤트 내용에서 필요한 값만 옮겨 만든다.
 *
 * <p>하루 한 번 대조(API-TNT-29)로 받은 최신 상태도 {@link Type#APPLY}로 만들어 같은 규칙으로 반영한다.
 *
 * @param changeNo 이 변경의 번호. 지자체마다 1부터 커진다
 * @param applied 현재 상태. {@code APPLY}가 아니면 바뀌지 않은 값이 온다
 * @param reservation 이 변경 뒤에 남은 예정 전체. 없으면 null
 */
public record TenantStatusChange<F>(
        Type type,
        long changeNo,
        AppliedTenantStatus<F> applied,
        @Nullable TenantReservation<F> reservation) {

    /** 변경 종류 */
    public enum Type {
        /** 예정 등록 */
        SCHEDULE,
        /** 예정 교체 */
        REPLACE,
        /** 예정 취소 */
        CANCEL,
        /** 적용 확정 */
        APPLY
    }

    /** 예정을 바꿔도 되는지. 사본의 최신 변경 번호보다 커야 한다. */
    public boolean isNewerThan(long latestChangeNo) {
        return changeNo > latestChangeNo;
    }

    /** 현재 상태를 바꾸고 후속 처리를 해도 되는지. 적용 확정이고 사본의 현재 적용 번호보다 커야 한다. */
    public boolean isAppliedAfter(long currentAppliedNo) {
        return type == Type.APPLY && applied.appliedNo() > currentAppliedNo;
    }
}
