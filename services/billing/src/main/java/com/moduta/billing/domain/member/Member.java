package com.moduta.billing.domain.member;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 회원의 청구 상태를 바꾸는 처리를 한 줄로 세우는 행과 미납 건수(ERD 3.1). */
@Getter
@Entity
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Member {

    @Id
    private String userId;

    private int unpaidCount;

    /** 어느 지자체든 미납이 있으면 전국에서 대여가 막힌다(R-BIL-01). */
    public boolean hasUnpaid() {
        return unpaidCount > 0;
    }
}
