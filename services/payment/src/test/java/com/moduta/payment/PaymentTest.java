package com.moduta.payment;

import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.payment.application.port.MileagePort;
import com.moduta.payment.application.port.SimulatorPort;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** 결제 기능의 시험. DB는 진짜를 쓰고 다른 서비스는 가짜로 바꾼다. 시계는 시험마다 처음 시각으로 되돌린다. */
@IntegrationTest
@SpringBootTest
@Import(PaymentTestConfig.class)
@ExtendWith(PaymentTestConfig.ClockReset.class)
@MockitoBean(types = {MileagePort.class, SimulatorPort.class})
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface PaymentTest {}
