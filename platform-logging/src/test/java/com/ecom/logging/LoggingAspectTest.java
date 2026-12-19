package com.ecom.logging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

import com.ecom.logging.sample.SampleCheckoutService;
import com.ecom.logging.sample.SampleController;
import com.ecom.logging.sample.SampleHelper;
import com.ecom.logging.sample.SampleNotFoundException;
import com.ecom.logging.sample.SampleOrderService;

class LoggingAspectTest {

    /** One aspect for all proxies, as in a real service (it is a singleton bean). */
    private final LoggingAspect aspect = new LoggingAspect(Duration.ofMillis(100), List.of(SampleNotFoundException.class));

    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private final Logger sampleLogger = (Logger) LoggerFactory.getLogger("com.ecom.logging.sample");

    @BeforeEach
    void captureLogs() {
        sampleLogger.setLevel(Level.DEBUG);
        logs.start();
        sampleLogger.addAppender(logs);
    }

    @AfterEach
    void stopCapturing() {
        sampleLogger.detachAppender(logs);
        sampleLogger.setLevel(null);
    }

    @Test
    void logsTheStartAndEndOfACallAtDebug() {
        SampleOrderService orders = withAspect(new SampleOrderService());

        assertThat(orders.placeOrder("s3cr3t-password")).isEqualTo("ORD-1");

        assertThat(logs.list).extracting(ILoggingEvent::getLevel).containsExactly(Level.DEBUG, Level.DEBUG);
        assertThat(messages().get(0)).isEqualTo("SampleOrderService.placeOrder started");
        assertThat(messages().get(1)).matches("SampleOrderService\\.placeOrder completed in \\d+ ms");
        assertThat(logs.list.get(0).getLoggerName()).isEqualTo(SampleOrderService.class.getName());
    }

    @Test
    void neverLogsArgumentsOrReturnValues() {
        withAspect(new SampleOrderService()).placeOrder("s3cr3t-password");

        assertThat(messages()).noneMatch(message -> message.contains("s3cr3t") || message.contains("ORD-1"));
    }

    @Test
    void logsASlowCallAsWarning() throws InterruptedException {
        withAspect(new SampleOrderService()).slowOperation();

        ILoggingEvent last = logs.list.getLast();
        assertThat(last.getLevel()).isEqualTo(Level.WARN);
        assertThat(last.getFormattedMessage())
                .matches("SampleOrderService\\.slowOperation completed in \\d+ ms, slower than 100 ms");
    }

    @Test
    void logsAnExpectedExceptionAtInfoWithoutStackTraceAndThrowsItOn() {
        SampleOrderService orders = withAspect(new SampleOrderService());

        assertThatThrownBy(orders::findMissingOrder).isInstanceOf(SampleNotFoundException.class);

        ILoggingEvent failure = logs.list.getLast();
        assertThat(failure.getLevel()).isEqualTo(Level.INFO);
        assertThat(failure.getFormattedMessage()).matches(
                "SampleOrderService\\.findMissingOrder ended with SampleNotFoundException after \\d+ ms: "
                        + "Order ORD-9 was not found");
        assertThat(failure.getThrowableProxy()).isNull();
    }

    @Test
    void logsAnUnexpectedExceptionAsWarningAndThrowsTheSameExceptionOn() {
        SampleOrderService orders = withAspect(new SampleOrderService());
        IllegalStateException expected = null;
        try {
            orders.brokenOperation();
        } catch (IllegalStateException ex) {
            expected = ex;
        }

        assertThat(expected).hasMessage("Stock is negative");
        ILoggingEvent failure = logs.list.getLast();
        assertThat(failure.getLevel()).isEqualTo(Level.WARN);
        assertThat(failure.getFormattedMessage()).matches(
                "SampleOrderService\\.brokenOperation failed with IllegalStateException after \\d+ ms: Stock is negative");
        assertThat(failure.getThrowableProxy()).isNull();
    }

    @Test
    void logsAnExceptionOnceWhenItPassesThroughSeveralServices() {
        SampleOrderService orders = withAspect(new SampleOrderService());
        SampleCheckoutService checkout = withAspect(new SampleCheckoutService(orders));

        assertThatThrownBy(checkout::checkout).isInstanceOf(IllegalStateException.class);

        List<ILoggingEvent> failures = logs.list.stream().filter(event -> event.getLevel() == Level.WARN).toList();
        assertThat(failures).hasSize(1);
        assertThat(failures.getFirst().getFormattedMessage()).startsWith("SampleOrderService.brokenOperation failed");
    }

    @Test
    void logsRestControllerCalls() {
        withAspect(new SampleController()).getOrder();

        assertThat(messages()).first().isEqualTo("SampleController.getOrder started");
    }

    @Test
    void leavesOtherBeansAlone() {
        withAspect(new SampleHelper()).help();

        assertThat(logs.list).isEmpty();
    }

    @Test
    void writesNothingAtTheDefaultInfoLevelWhenAllGoesWell() {
        sampleLogger.setLevel(Level.INFO);

        withAspect(new SampleOrderService()).placeOrder("x");

        assertThat(logs.list).isEmpty();
    }

    /** Wraps the object in a proxy with the aspect, as Spring does for a bean. */
    private <T> T withAspect(T target) {
        AspectJProxyFactory factory = new AspectJProxyFactory(target);
        factory.setProxyTargetClass(true);
        factory.addAspect(aspect);
        return factory.getProxy();
    }

    private List<String> messages() {
        return logs.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }
}
