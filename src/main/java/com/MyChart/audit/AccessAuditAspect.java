package com.MyChart.audit;

import com.MyChart.models.AccessOutcome;
import com.MyChart.services.AccessLogService;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.expression.MethodBasedEvaluationContext;
import org.springframework.core.DefaultParameterNameDiscoverer;
import org.springframework.core.Ordered;
import org.springframework.core.ParameterNameDiscoverer;
import org.springframework.core.annotation.AnnotationUtils;
import org.springframework.core.annotation.Order;
import org.springframework.expression.EvaluationException;
import org.springframework.expression.Expression;
import org.springframework.expression.ExpressionParser;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.lang.reflect.Method;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Writes an access-log entry around every {@link Audited} method.
 *
 * <p>It runs outside Spring Security's method interceptors (see {@link #ORDER}), so it sees the
 * {@link AccessDeniedException} that a failed {@code @PreAuthorize} throws and records it as DENIED.
 * It opens a transaction shared by the audited work and its ALLOWED event. DENIED events are
 * written in a separate transaction after the failed work rolls back.
 *
 * <p>Failing closed: if an allowed access cannot be logged, the request fails rather than returning
 * data without a log entry. A failure to log a denial is reported but never hides the denial itself.
 */
@Aspect
@Component
@Order(AccessAuditAspect.ORDER)
public class AccessAuditAspect {
    /**
     * After Spring's ExposeInvocationInterceptor (HIGHEST_PRECEDENCE + 1) but well before Spring
     * Security's method interceptors (which start at HIGHEST_PRECEDENCE + 100), so denials pass through here.
     */
    static final int ORDER = Ordered.HIGHEST_PRECEDENCE + 10;
    private static final Logger logger = LoggerFactory.getLogger(AccessAuditAspect.class);
    private final AccessLogService log;
    private final TransactionTemplate transaction;
    private final ExpressionParser parser = new SpelExpressionParser();
    private final ParameterNameDiscoverer parameterNames = new DefaultParameterNameDiscoverer();
    private final Map<String, Expression> expressions = new ConcurrentHashMap<>();

    public AccessAuditAspect(AccessLogService log, PlatformTransactionManager transactions) {
        this.log = log;
        this.transaction = new TransactionTemplate(transactions);
    }

    @Around("@annotation(com.MyChart.audit.Audited)")
    public Object audit(ProceedingJoinPoint call) throws Throwable {
        Method method = ((MethodSignature) call.getSignature()).getMethod();
        Audited audited = AnnotationUtils.findAnnotation(method, Audited.class);
        if (audited == null) return call.proceed();
        Object[] args = call.getArgs();
        try {
            return transaction.execute(status -> {
                try {
                    Object result = call.proceed();
                    log.record(audited.value(), AccessOutcome.ALLOWED,
                            uuid(audited.patient(), method, args, result), uuid(audited.resource(), method, args, result));
                    return result;
                } catch (RuntimeException | Error failure) {
                    throw failure;
                } catch (Throwable failure) {
                    throw new InvocationFailure(failure);
                }
            });
        } catch (AccessDeniedException denied) {
            try {
                log.denied(audited.value(),
                        uuid(audited.patient(), method, args, null), uuid(audited.resource(), method, args, null));
            } catch (RuntimeException failure) {
                logger.error("Could not record denied {} in the access log", audited.value(), failure);
            }
            throw denied;
        } catch (InvocationFailure failure) {
            throw failure.getCause();
        }
    }

    private static final class InvocationFailure extends RuntimeException {
        InvocationFailure(Throwable cause) { super(cause); }
    }

    private UUID uuid(String source, Method method, Object[] args, Object result) {
        if (source.isEmpty()) return null;
        var context = new MethodBasedEvaluationContext(null, method, args, parameterNames);
        context.setVariable("result", result);
        try {
            Object value = expressions.computeIfAbsent(source, parser::parseExpression).getValue(context);
            return value instanceof UUID id ? id : null;
        } catch (EvaluationException exception) {
            return null;
        }
    }
}
