package com.moduta.common.event;

/**
 * 이벤트 하나의 종류와 내용 형식. 보내는 쪽과 받는 쪽이 자기 모듈에 상수로 둔다.
 *
 * <pre>{@code
 * static final EventType<RideEndedPayload> RIDE_ENDED = new EventType<>("EV-RNT-03", 1, RideEndedPayload.class);
 * }</pre>
 *
 * @param code 이벤트 번호({@code EV-RNT-03})
 * @param schemaVersion API 명세서 이벤트 표의 값
 * @param payloadType 내용을 담는 클래스. 받는 쪽은 필요한 필드만 둔다
 */
public record EventType<T>(String code, int schemaVersion, Class<T> payloadType) {}
