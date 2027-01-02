package com.moduta.rental.regional.application.rent;

import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.rental.regional.application.copy.CopyTestConfig;
import com.moduta.rental.regional.application.port.BikePort;
import com.moduta.rental.regional.application.port.CentralSlotPort;
import com.moduta.rental.regional.application.port.PassPort;
import com.moduta.rental.regional.application.port.PolicyPort;
import com.moduta.rental.regional.application.port.StationPort;
import com.moduta.rental.regional.application.port.TenantPort;
import com.moduta.rental.regional.application.ride.RideScenario;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** 대여 기능의 시험. 다른 서비스만 가짜로 바꾸고 DB와 아웃박스, 서명과 암호화는 진짜를 쓴다. */
@IntegrationTest
@SpringBootTest
@Import({CopyTestConfig.class, RentScenario.class, RideScenario.class})
@ExtendWith(CopyTestConfig.ClockReset.class)
@MockitoBean(
        types = {
            BikePort.class,
            StationPort.class,
            PolicyPort.class,
            TenantPort.class,
            CentralSlotPort.class,
            PassPort.class
        })
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface RentTest {}
