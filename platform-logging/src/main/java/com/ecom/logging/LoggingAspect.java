package com.ecom.logging;

import java.lang.ref.WeakReference;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.annotation.Pointcut;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.util.ClassUtils;

/**
 * Logs calls to business methods, so the business code itself needs no logging statements for them.
 *
 * <p><b>Which methods:</b> every public method of the {@code @Service} and {@code @RestController} classes in the
 * {@code com.ecom} packages. Other beans (configuration, filters, repositories ...) are not touched.
 *
 * <p><b>What is logged.</b> The logger is the class that owns the method, so {@code logging.level.<package>}
 * controls these lines like any other line of that class.
 * <table>
 *   <caption>Log lines written by the aspect</caption>
 *   <tr><th>Situation</th><th>Level</th><th>Example</th></tr>
 *   <tr><td>call starts</td><td>DEBUG</td><td>{@code OrderService.placeOrder started}</td></tr>
 *   <tr><td>call ends</td><td>DEBUG</td><td>{@code OrderService.placeOrder completed in 42 ms}</td></tr>
 *   <tr><td>call ends, but slowly</td><td>WARN</td>
 *       <td>{@code OrderService.placeOrder completed in 3120 ms, slower than 2000 ms}</td></tr>
 *   <tr><td>expected exception (not found, conflict ...)</td><td>INFO</td>
 *       <td>{@code OrderService.getOrder ended with NotFoundException after 3 ms: Order ORD-9 was not found}</td></tr>
 *   <tr><td>any other exception</td><td>WARN</td>
 *       <td>{@code OrderService.placeOrder failed with IllegalStateException after 12 ms: ...}</td></tr>
 * </table>
 * DEBUG is off by default. Switch it on for one service or package with, for example,
 * {@code logging.level.com.ecom.order=DEBUG}.
 *
 * <p><b>Exceptions</b> are logged in one line, without the stack trace, and only once: at the method where they
 * first appeared, even when they pass through several services on their way out. The exception is then thrown on
 * unchanged. The stack trace is logged once by the code that finally handles the exception: the
 * {@code GlobalExceptionHandler} for REST calls (ERROR for unexpected errors), the Kafka error handler, the
 * scheduler. Logging it here as well would show every error twice.
 *
 * <p><b>Never logged:</b> argument values and return values. They can contain passwords, tokens or personal data.
 *
 * <p>For methods that return a stream ({@code Flux}, {@code SseEmitter}) the time is the time to create the
 * stream, not to send it.
 *
 * <p>Settings: {@link LoggingAspectProperties}. Registered by {@link LoggingAutoConfiguration}.
 */
@Aspect
public class LoggingAspect {

    private final long slowCallMillis;
    private final List<Class<?>> expectedExceptions;

    /** The exception this thread logged last, so an exception passing through several methods is logged once. */
    private final ThreadLocal<WeakReference<Throwable>> lastLoggedException = new ThreadLocal<>();

    public LoggingAspect(Duration slowCallThreshold, List<Class<?>> expectedExceptions) {
        this.slowCallMillis = slowCallThreshold.toMillis();
        this.expectedExceptions = List.copyOf(expectedExceptions);
    }

    /** Our own code: com.ecom and its sub-packages. */
    @Pointcut("within(com.ecom..*)")
    void applicationCode() {
    }

    /** Classes annotated with @Service or @RestController. */
    @Pointcut("@within(org.springframework.stereotype.Service)"
            + " || @within(org.springframework.web.bind.annotation.RestController)")
    void serviceOrController() {
    }

    @Pointcut("execution(public * *(..))")
    void publicMethod() {
    }

    @Around("applicationCode() && serviceOrController() && publicMethod()")
    public Object logCall(ProceedingJoinPoint call) throws Throwable {
        Class<?> type = ClassUtils.getUserClass(call.getTarget());
        Logger log = LoggerFactory.getLogger(type);
        String method = type.getSimpleName() + "." + call.getSignature().getName();

        log.debug("{} started", method);
        long start = System.nanoTime();
        try {
            Object result = call.proceed();
            long millis = millisSince(start);
            if (millis > slowCallMillis) {
                log.warn("{} completed in {} ms, slower than {} ms", method, millis, slowCallMillis);
            } else {
                log.debug("{} completed in {} ms", method, millis);
            }
            return result;
        } catch (Throwable ex) {
            logFailure(log, method, millisSince(start), ex);
            throw ex;
        }
    }

    private void logFailure(Logger log, String method, long millis, Throwable ex) {
        if (isLoggedAlready(ex)) {
            return;
        }
        // The last argument is the message (a String), not the exception: SLF4J prints no stack trace.
        String exceptionName = ex.getClass().getSimpleName();
        if (isExpected(ex)) {
            log.info("{} ended with {} after {} ms: {}", method, exceptionName, millis, ex.getMessage());
        } else {
            log.warn("{} failed with {} after {} ms: {}", method, exceptionName, millis, ex.getMessage());
        }
    }

    /** True when this thread already logged this very exception (it is passing through an outer method). */
    private boolean isLoggedAlready(Throwable ex) {
        WeakReference<Throwable> last = lastLoggedException.get();
        if (last != null && last.get() == ex) {
            return true;
        }
        // A weak reference does not keep the exception in memory after it has been handled.
        lastLoggedException.set(new WeakReference<>(ex));
        return false;
    }

    private boolean isExpected(Throwable ex) {
        return expectedExceptions.stream().anyMatch(type -> type.isInstance(ex));
    }

    private static long millisSince(long startNanos) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
    }
}
