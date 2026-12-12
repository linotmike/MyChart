package com.MyChart.audit;

import com.MyChart.models.AccessAction;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Records every call of the annotated service method in the access log, including calls that the
 * method's {@code @PreAuthorize} check denies.
 *
 * <p>{@link #patient()} and {@link #resource()} are SpEL expressions over the method's parameters
 * ({@code #patientId}) and its return value ({@code #result}). Use safe navigation for the result,
 * as in {@code #result?.id()}, because it is null when access is denied.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface Audited {
    AccessAction value();

    String patient() default "";

    String resource() default "";
}
