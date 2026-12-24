package com.moduta.billing.domain.arrears;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 대여 하나의 미납. */
@Getter
@Entity
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Arrears {

    @Id
    private String arrearsId;

    private String userId;

    /** 정정까지 반영한 현재 확정액(원) */
    private int amount;

    @Enumerated(EnumType.STRING)
    private ArrearsStatus status;
}
