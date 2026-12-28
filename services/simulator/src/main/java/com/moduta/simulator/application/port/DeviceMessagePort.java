package com.moduta.simulator.application.port;

import com.moduta.simulator.domain.device.SignedValue;
import java.util.List;

/** 지역 rental의 단말 메시지 수신(API-RNT-11·12). 실물 단말의 LTE 통신을 대신한다. */
public interface DeviceMessagePort {

    /**
     * 사건 기록을 보낸다.
     *
     * @param deviceKey 단말 공개키(Base64)
     * @param message 단말이 서명한 메시지
     * @param events 저장한 원문과 서명 그대로
     * @return rental이 확인한 순번. 이 순번까지는 다시 보내지 않는다
     * @throws com.moduta.common.core.error.RemoteCallException 확인 순번을 받지 못했을 때
     */
    long sendEvents(String bikeNo, String deviceKey, SignedValue message, List<SignedValue> events);

    /**
     * 상태 보고를 보낸다. 값의 뜻은 {@link #sendEvents}와 같다.
     *
     * @param events 함께 싣는 미전송 사건. 없으면 빈 목록
     */
    long sendStatusReport(String bikeNo, String deviceKey, SignedValue message, List<SignedValue> events);
}
