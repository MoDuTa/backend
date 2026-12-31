package com.moduta.rental.central.domain.history;

/**
 * 상세를 넘겨받아 저장한 이용 내역 한 건
 *
 * @param isCreated 새로 넣었는지. 거짓이면 이미 있던 행에 합쳤다
 * @param isUnlinked 회원 연결 없이 남았는지. 전에 끊은 것도 참이다
 */
public record PreservedRow(String rideId, boolean isCreated, boolean isUnlinked) {}
