package com.moduta.rental.central.application.slot;

import com.moduta.rental.central.domain.slot.SlotAvailability;
import com.moduta.rental.central.domain.slot.UserSlotRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-RNT-33 이용자 선점 자리와 반영 대기 요금 제공(쓰임 1 대여 가능 조회). 아무것도 바꾸지 않는다. */
@Service
@RequiredArgsConstructor
public class GetSlot {

    private final UserSlotRepository slots;

    @Transactional(readOnly = true)
    public SlotAvailability execute(String userId) {
        return slots.getAvailability(userId);
    }
}
