package ua.obs.statement.interfaces.rest;

import static java.lang.annotation.ElementType.PARAMETER;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

import java.lang.annotation.Documented;
import java.lang.annotation.Retention;
import java.lang.annotation.Target;
import org.springframework.security.core.annotation.AuthenticationPrincipal;

/** Identity and company are resolved by Auth; account access is checked per request. */
@Documented
@Target(PARAMETER)
@Retention(RUNTIME)
@AuthenticationPrincipal
public @interface CurrentCustomer {}
