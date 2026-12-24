package com.moduta.report.domain.closure;

import static com.moduta.report.domain.report.ReportErrorCode.RPT_INVALID_INPUT;

import com.moduta.common.core.error.BusinessException;
import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** F-RPT-07 자전거의 장기 미회수 표시 변경 이력(unrecovered_change 테이블). */
@Getter
@Entity
@Table(name = "unrecovered_change")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class UnrecoveredChange {

    private static final String BIKE_NO_PATTERN = "^[0-9]{3}-[0-9]{6}$";

    @EmbeddedId
    private UnrecoveredChangeId id;

    @Column(name = "is_unrecovered", nullable = false)
    private boolean unrecovered;

    @Column(name = "changed_at", nullable = false)
    private Instant changedAt;

    @Column(name = "created_at", insertable = false, updatable = false)
    private @Nullable Instant createdAt;

    @Column(name = "updated_at", insertable = false, updatable = false)
    private @Nullable Instant updatedAt;

    private UnrecoveredChange(UnrecoveredChangeId id, boolean unrecovered, Instant changedAt) {
        this.id = Objects.requireNonNull(id);
        this.unrecovered = unrecovered;
        this.changedAt = Objects.requireNonNull(changedAt);
    }

    public static UnrecoveredChange create(String bikeNo, long changeSeq, boolean unrecovered, Instant changedAt) {
        if (bikeNo == null || !bikeNo.matches(BIKE_NO_PATTERN) || changeSeq < 0) {
            throw new BusinessException(RPT_INVALID_INPUT);
        }
        return new UnrecoveredChange(new UnrecoveredChangeId(bikeNo, changeSeq), unrecovered, changedAt);
    }
}
