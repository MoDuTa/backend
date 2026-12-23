package com.moduta.common.testsupport;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.context.annotation.Import;

/**
 * 실제 Kafka까지 가는 시험에 {@link IntegrationTest}와 함께 붙인다. 이벤트를 받고 아웃박스를 보내는 일이 켜진다.
 *
 * <p>서비스의 이벤트 시험은 처리기를 직접 부르고 아웃박스의 줄을 보므로 붙이지 않는다(디렉터리 설계 4.7).
 */
@Documented
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Import(KafkaTestContainer.class)
public @interface WithKafka {}
