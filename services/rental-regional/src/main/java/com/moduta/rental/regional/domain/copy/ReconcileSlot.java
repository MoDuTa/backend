package com.moduta.rental.regional.domain.copy;

import java.time.LocalDate;

/**
 * 대조 한 번의 자리. 같은 자리의 대조는 한 pod만 한다.
 *
 * @param slotNo 그날의 몇 번째 대조인지. 하루 한 번이면 0, 정책은 시(0~23)
 */
public record ReconcileSlot(CopyTarget target, LocalDate reconcileDate, int slotNo) {}
