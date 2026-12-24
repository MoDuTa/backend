package com.moduta.rental.regional.application.copy;

import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.rental.regional.application.port.BikePort;
import com.moduta.rental.regional.application.port.PolicyPort;
import com.moduta.rental.regional.application.port.StationPort;
import com.moduta.rental.regional.application.port.TenantPort;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** 사본 기능의 시험. 원본 서비스만 가짜로 바꾸고 DB와 아웃박스는 진짜를 쓴다. 시계는 시험마다 처음 시각으로 되돌린다. */
@IntegrationTest
@SpringBootTest
@Import(CopyTestConfig.class)
@ExtendWith(CopyTestConfig.ClockReset.class)
@MockitoBean(types = {BikePort.class, StationPort.class, PolicyPort.class, TenantPort.class})
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface CopyTest {}
