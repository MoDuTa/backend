package com.moduta.simulator.application.device.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** F-SIM-01 단말 키 적재. 올린 파일. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class LoadDeviceKeysCommand {
    private final String operatorId;
    private final byte[] file;
}
