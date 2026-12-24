package com.moduta.report.domain.closure;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.io.Serializable;

/** unrecovered_change 복합 기본키(bike_no, change_seq). */
@Embeddable
public record UnrecoveredChangeId(
        @Column(name = "bike_no", length = 10, nullable = false)
        String bikeNo,

        @Column(name = "change_seq", nullable = false) long changeSeq)
        implements Serializable {}
