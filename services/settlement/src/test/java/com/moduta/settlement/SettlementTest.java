package com.moduta.settlement;

import com.moduta.common.testsupport.IntegrationTest;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/** 정산 기능의 시험. DB는 진짜를 쓴다. payment는 가짜를 쓴다. 시계와 payment는 시험마다 처음으로 되돌리고, 끝날 때마다 합계가 원장과 맞는지 확인한다. */
@IntegrationTest
@SpringBootTest(properties = "moduta.settlement.retry-interval=1ms")
@Import(SettlementTestConfig.class)
@ExtendWith({SettlementTestConfig.SharedStateReset.class, SettlementTestConfig.LedgerCheck.class})
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface SettlementTest {}
