package io.github.kenercartagena.tps.payments.application;

import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;

/**
 * Runs the {@link PaymentWorker} in the background, with a fixed pause between rounds
 * ({@code tps.payments.worker.interval}): a round never overlaps the previous one. Off when
 * {@code tps.payments.worker.enabled} is {@code false} (in tests, which run it by hand).
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnBooleanProperty(name = "tps.payments.worker.enabled", matchIfMissing = true)
class PaymentScheduling implements SchedulingConfigurer {

    private final PaymentWorker worker;
    private final PaymentProperties properties;

    PaymentScheduling(PaymentWorker worker, PaymentProperties properties) {
        this.worker = worker;
        this.properties = properties;
    }

    @Override
    public void configureTasks(ScheduledTaskRegistrar registrar) {
        registrar.addFixedDelayTask(worker::runOnce, properties.worker().interval());
    }
}
