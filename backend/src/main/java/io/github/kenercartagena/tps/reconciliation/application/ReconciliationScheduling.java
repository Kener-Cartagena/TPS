package io.github.kenercartagena.tps.reconciliation.application;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.CronTask;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;
import org.springframework.scheduling.support.CronTrigger;

/**
 * Reconciles the day before, every day ({@code tps.reconciliation.schedule.cron}, in UTC;
 * by default at 00:30, once the provider's statement of the day is complete). Off when
 * {@code tps.reconciliation.schedule.enabled} is {@code false} (in tests).
 *
 * <p>With several instances, each one runs it: only one run of a day can be running at a
 * time, so the others are refused, and a run of an already reconciled day is harmless.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnBooleanProperty(name = "tps.reconciliation.schedule.enabled", matchIfMissing = true)
class ReconciliationScheduling implements SchedulingConfigurer {

    private static final Logger log = LoggerFactory.getLogger(ReconciliationScheduling.class);

    private final ReconciliationService reconciliation;
    private final ReconciliationProperties properties;
    private final Clock clock;

    ReconciliationScheduling(ReconciliationService reconciliation, ReconciliationProperties properties,
            Clock clock) {
        this.reconciliation = reconciliation;
        this.properties = properties;
        this.clock = clock;
    }

    @Override
    public void configureTasks(ScheduledTaskRegistrar registrar) {
        registrar.addCronTask(new CronTask(this::reconcileYesterday,
                new CronTrigger(properties.schedule().cron(), ZoneOffset.UTC)));
    }

    void reconcileYesterday() {
        LocalDate yesterday = LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC).minusDays(1);
        try {
            reconciliation.run(yesterday, null);
        } catch (RuntimeException ex) {
            // Already logged and recorded by the run; the next day's run is not affected.
            log.warn("Scheduled reconciliation of {} did not complete: {}", yesterday, ex.getMessage());
        }
    }
}
