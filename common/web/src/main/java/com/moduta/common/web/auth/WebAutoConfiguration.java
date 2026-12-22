package com.moduta.common.web.auth;

import com.moduta.common.core.deployment.DeploymentAutoConfiguration;
import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.deployment.ModutaProperties;
import com.moduta.common.core.error.CommonErrorCodes;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.web.error.CommonExceptionHandler;
import com.moduta.common.web.error.ErrorResponseWriter;
import com.moduta.common.web.page.CursorCodec;
import com.moduta.common.web.user.CurrentUserArgumentResolver;
import java.util.List;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import tools.jackson.databind.json.JsonMapper;

@AutoConfiguration(after = {DeploymentAutoConfiguration.class, JacksonAutoConfiguration.class})
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnBean(DeploymentNames.class)
@EnableConfigurationProperties(InternalAuthProperties.class)
public class WebAutoConfiguration {

    @Bean
    ErrorResponseWriter errorResponseWriter(CommonErrorCodes codes, JsonMapper json) {
        return new ErrorResponseWriter(codes, json);
    }

    @Bean
    CommonExceptionHandler commonExceptionHandler(CommonErrorCodes codes, BusinessNumbers numbers) {
        return new CommonExceptionHandler(codes, numbers);
    }

    @Bean
    CursorCodec cursorCodec(JsonMapper json, CommonErrorCodes codes) {
        return new CursorCodec(json, codes);
    }

    @Bean
    InternalTokenVerifier internalTokenVerifier(InternalAuthProperties properties) {
        return new InternalTokenVerifier(properties);
    }

    @Bean
    FilterRegistrationBean<TrustedRequestFilter> trustedRequestFilter(
            ModutaProperties properties,
            DeploymentNames names,
            ServiceModule module,
            InternalTokenVerifier tokens,
            BusinessNumbers numbers,
            ErrorResponseWriter errors) {
        FilterRegistrationBean<TrustedRequestFilter> registration = new FilterRegistrationBean<>(
                new TrustedRequestFilter(names, module, tokens, numbers, errors, properties.local() != null));
        // 문자 인코딩 필터 바로 뒤, 다른 필터보다 앞
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 1);
        return registration;
    }

    @Bean
    TenantScopedRequestAdvice tenantScopedRequestAdvice(CommonErrorCodes codes) {
        return new TenantScopedRequestAdvice(codes);
    }

    @Bean
    WebMvcConfigurer modutaWebMvcConfigurer(CommonErrorCodes codes) {
        return new WebMvcConfigurer() {
            @Override
            public void addInterceptors(InterceptorRegistry registry) {
                registry.addInterceptor(new InternalCallInterceptor(codes)).addPathPatterns(InternalPaths.PATTERN);
            }

            @Override
            public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
                resolvers.add(new CurrentUserArgumentResolver(codes));
                resolvers.add(new IdempotencyKeyArgumentResolver(codes));
            }
        };
    }
}
