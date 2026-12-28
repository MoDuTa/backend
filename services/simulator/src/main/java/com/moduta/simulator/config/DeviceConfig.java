package com.moduta.simulator.config;

import com.moduta.simulator.domain.copy.SyncSchedule;
import com.moduta.simulator.domain.device.CandidateIds;
import com.moduta.simulator.domain.device.DeviceSecretCipher;
import com.moduta.simulator.infra.client.bike.BikeClient;
import com.moduta.simulator.infra.client.station.StationClient;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.service.registry.ImportHttpServices;

/** 가상 단말이 쓰는 암호화 키, 사본 대조 시각, 모의 BLE 값, 상대 서비스. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({EncryptionProperties.class, CopySyncProperties.class, BleProperties.class})
@ImportHttpServices(group = "bike", types = BikeClient.class)
@ImportHttpServices(group = "station", types = StationClient.class)
public class DeviceConfig {

    /** 키가 없거나 틀리면 여기서 서비스가 뜨지 않는다. 적재한 뒤에 풀지 못하는 것보다 먼저 드러난다(D-SIM-37). */
    @Bean
    DeviceSecretCipher deviceSecretCipher(EncryptionProperties properties) {
        return new DeviceSecretCipher(properties.currentKeyId(), properties.keys());
    }

    @Bean
    CandidateIds candidateIds(DeviceSecretCipher cipher) {
        return new CandidateIds(cipher);
    }

    @Bean
    SyncSchedule syncSchedule(CopySyncProperties properties) {
        return new SyncSchedule(properties.startTime());
    }
}
