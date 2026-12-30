package com.moduta.billing.domain.charge;

import com.moduta.billing.domain.arrears.Arrears;
import org.jspecify.annotations.Nullable;

/**
 * 요금이 확정된 대여와 그 미납.
 *
 * @param arrears 0원으로 확정됐으면 null
 */
public record ChargedRental(RentalCharge charge, @Nullable Arrears arrears) {}
