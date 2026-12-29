package com.moduta.rental.central;

import com.moduta.common.testsupport.IntegrationTest;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/** 중앙 rental 기능의 시험. DB는 진짜를 쓴다. */
@IntegrationTest
@SpringBootTest
@Import(CentralFixture.class)
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface CentralTest {}
