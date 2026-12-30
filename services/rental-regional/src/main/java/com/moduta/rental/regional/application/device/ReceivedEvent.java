package com.moduta.rental.regional.application.device;

import com.moduta.rental.regional.domain.device.DeviceEvent;
import com.moduta.rental.regional.domain.device.ReceivedVia;
import org.jspecify.annotations.Nullable;

/**
 * 받은 사건 하나.
 *
 * @param event 사건 자체의 서명이 틀리면 null. 순번은 메시지의 서명이 지켜 준다
 */
record ReceivedEvent(long eventSeq, @Nullable DeviceEvent event, ReceivedVia via) {

    static ReceivedEvent of(DeviceEvent event, ReceivedVia via) {
        return new ReceivedEvent(event.eventSeq(), event, via);
    }
}
