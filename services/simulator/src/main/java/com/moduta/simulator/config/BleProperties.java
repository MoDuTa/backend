package com.moduta.simulator.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 앱에 보여 주는 모의 BLE 값(API-SIM-12).
 *
 * @param rssi 모든 후보에 주는 신호 세기(dBm)
 */
@ConfigurationProperties("moduta.simulator.ble")
public record BleProperties(@DefaultValue("-60") int rssi) {}
