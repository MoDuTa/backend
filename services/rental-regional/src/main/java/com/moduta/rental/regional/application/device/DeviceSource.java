package com.moduta.rental.regional.application.device;

import com.moduta.rental.regional.domain.device.DeviceKey;
import java.time.OffsetDateTime;

/**
 * 증거를 만든 단말과 받은 때.
 *
 * @param bikeNo 증거를 보냈거나 앱이 증거를 받은 자전거
 * @param key 증거에 서명한 단말
 * @param receivedAt 받은 시각(DB 시각)
 */
record DeviceSource(String bikeNo, DeviceKey key, OffsetDateTime receivedAt) {}
