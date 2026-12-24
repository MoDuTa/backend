package com.moduta.billing.domain.member;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 탈퇴 요청 하나의 잠금(ERD 3.2). */
@Getter
@Entity
@IdClass(WithdrawalLockId.class)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class WithdrawalLock {

    @Id
    private String userId;

    @Id
    private String withdrawalRequestId;

    @Enumerated(EnumType.STRING)
    private WithdrawalLockStatus status;
}
