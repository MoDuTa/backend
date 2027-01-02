package com.moduta.rental.regional.domain.device;

/** 단말 사건 하나를 가리키는 값. 단말을 교체하면 순번이 다시 시작하므로 단말과 함께 쓴다. */
public record EventRef(DeviceKey key, long eventSeq) {}
