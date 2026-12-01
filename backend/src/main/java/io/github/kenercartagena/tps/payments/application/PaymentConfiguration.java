package io.github.kenercartagena.tps.payments.application;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Beans of the payments module built from its configuration. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(PaymentProperties.class)
class PaymentConfiguration {

    @Bean
    RetryPolicy paymentRetryPolicy(PaymentProperties properties) {
        return RetryPolicy.of(properties.retry());
    }
}
