package com.mananivaas.common.openapi;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import com.mananivaas.membership.Permission;

/**
 * Documentation only: names the permission the service enforces, so the OpenAPI description can list the roles from
 * the {@link Permission} matrix. It grants and checks nothing; {@code TenantAccess.require} does ({@code OpenApiIT}
 * compares the two).
 */
@Documented
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface ApiPermission {
    Permission value();
}
