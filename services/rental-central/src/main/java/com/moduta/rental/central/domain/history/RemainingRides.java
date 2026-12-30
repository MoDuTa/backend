package com.moduta.rental.central.domain.history;

/**
 * 그 지자체에 지금 남아 있는 이용 내역(D-RNT-212)
 *
 * @param hasLinkedRides 회원과 연결된 건이 있는지
 * @param hasViewableRides 시민이 상세를 볼 수 있는 건이 있는지. 조회를 전환했는지는 보지 않는다
 */
public record RemainingRides(boolean hasLinkedRides, boolean hasViewableRides) {}
