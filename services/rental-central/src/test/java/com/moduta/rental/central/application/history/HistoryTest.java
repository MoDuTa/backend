package com.moduta.rental.central.application.history;

import com.moduta.rental.central.CentralTest;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.context.annotation.Import;

/** 중앙 이용 내역 조회의 시험. 시계를 옮긴다. */
@CentralTest
@Import(HistoryTestConfig.class)
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@interface HistoryTest {}
