package io.github.kenercartagena.tps.payments.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The background worker is scheduled by default, and not when it is turned off (as every
 * other test does, to run it by hand). Without a database: only the wiring is checked.
 */
class PaymentSchedulingTests {

    private final ApplicationContextRunner contexts = new ApplicationContextRunner()
            .withUserConfiguration(Beans.class, PaymentScheduling.class)
            .withPropertyValues("tps.payments.provider.api-key=test-key");

    @Test
    void theWorkerIsScheduledByDefault() {
        contexts.run(context -> assertThat(context).hasSingleBean(PaymentScheduling.class));
    }

    @Test
    void theWorkerCanBeTurnedOff() {
        contexts.withPropertyValues("tps.payments.worker.enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(PaymentScheduling.class));
    }

    @Test
    void theProviderKeyIsRequired() {
        new ApplicationContextRunner()
                .withUserConfiguration(Beans.class)
                .run(context -> assertThat(context).hasFailed()
                        .getFailure().rootCause().hasMessageContaining("tps.payments.provider.api-key"));
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(PaymentProperties.class)
    static class Beans {

        @Bean
        PaymentWorker paymentWorker() {
            return mock(PaymentWorker.class);
        }
    }
}
