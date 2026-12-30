package com.moduta.rental.regional.application.rent.evidence;

import com.moduta.rental.regional.domain.rent.SlotAnswer;
import org.jspecify.annotations.Nullable;

/**
 * 자리 다시 잡기의 답.
 *
 * @param answer 중앙 rental이 응답하지 않았으면 null
 */
record SlotReply(SlotAsk ask, @Nullable SlotAnswer answer) {}
