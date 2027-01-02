package com.moduta.billing;

import com.moduta.billing.application.port.AccountPort;
import com.moduta.billing.application.port.PaymentPort;
import com.moduta.billing.application.port.PolicyPort;
import com.moduta.billing.application.port.TenantPort;
import com.moduta.common.testsupport.IntegrationTest;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** 청구 기능의 시험. DB는 진짜를 쓰고 다른 서비스는 가짜로 바꾼다. 시계는 시험마다 처음 시각으로 되돌린다. */
@IntegrationTest
@SpringBootTest
@Import(BillingTestConfig.class)
@ExtendWith(BillingTestConfig.ClockReset.class)
@MockitoBean(types = {AccountPort.class, PaymentPort.class, PolicyPort.class, TenantPort.class})
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface BillingTest {}
