package com.moduta.rental.regional.domain.device;

/**
 * 메시지를 받으며 잠근 단말의 행(ERD 3.16).
 *
 * @param ackSeq 지금 확인 순번
 * @param isLatestBoot 지금까지 받은 가장 큰 부팅 번호로 보낸 메시지인지. 재부팅 전 메시지가 늦게 왔으면 거짓이다
 */
public record DeviceCursor(long ackSeq, boolean isLatestBoot) {}
