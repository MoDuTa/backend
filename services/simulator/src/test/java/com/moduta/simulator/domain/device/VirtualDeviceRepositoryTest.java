package com.moduta.simulator.domain.device;

import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.testsupport.IntegrationTest;
import java.time.Duration;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

@IntegrationTest
@SpringBootTest
class VirtualDeviceRepositoryTest {

    @Autowired
    VirtualDeviceRepository devices;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate transaction;

    @Test
    @DisplayName("F-SIM-01 E2 테이블이 비었을 때 쓰던 연결로 많은 단말을 적재한 뒤 조회해도 느려지지 않는다")
    void doesNotReusePlanOfEmptyTable() {
        List<String> prints =
                IntStream.range(0, 40_000).mapToObj("%064x"::formatted).toList();

        // 트랜잭션 하나로 묶어 같은 연결을 쓴다
        long started = transaction.execute(status -> {
            for (int i = 0; i < 20; i++) {
                assertThat(devices.findLoaded(prints.subList(0, 10))).isEmpty();
            }
            jdbc.sql("""
                    INSERT INTO virtual_device
                        (device_id, public_key, key_fingerprint, private_key_enc, enc_key_id, booted_at)
                    SELECT 'D' || n, decode(lpad(to_hex(n), 64, '0'), 'hex'), lpad(to_hex(n), 64, '0'),
                           decode(repeat('00', 60), 'hex'), 'v1', now()
                    FROM generate_series(0, 39999) AS n
                    """).update();
            long start = System.nanoTime();
            assertThat(devices.findLoaded(prints)).hasSize(40_000);
            return start;
        });

        // 계획을 재사용하면 1분을 넘고, 새로 세우면 1초가 걸리지 않는다
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(10));
    }
}
