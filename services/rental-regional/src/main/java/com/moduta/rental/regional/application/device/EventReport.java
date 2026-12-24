package com.moduta.rental.regional.application.device;

import com.moduta.rental.regional.domain.device.DeviceTime;
import java.util.List;

/** 사건 메시지(API-RNT-11)를 푼 값. {@code eventSeqs}는 실은 사건과 순서가 같다. */
record EventReport(DeviceTime sentAt, List<Long> eventSeqs) {}
