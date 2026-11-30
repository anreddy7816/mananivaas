package com.mananivaas.common.openapi;

import java.lang.reflect.Type;
import java.math.BigDecimal;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springdoc.core.customizers.OperationCustomizer;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.fasterxml.jackson.databind.JavaType;
import com.mananivaas.billing.BillingController;
import com.mananivaas.common.web.Paging;
import com.mananivaas.identity.AuthController;

import io.swagger.v3.core.converter.AnnotatedType;
import io.swagger.v3.core.converter.ModelConverter;
import io.swagger.v3.core.converter.ModelConverterContext;
import io.swagger.v3.core.jackson.ModelResolver;
import io.swagger.v3.core.jackson.TypeNameResolver;
import io.swagger.v3.core.util.Json31;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.parameters.Parameter;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.servers.Server;
import io.swagger.v3.oas.models.tags.Tag;

/**
 * OpenAPI document (spec §6): everything that holds for the whole API (errors, security, money as strings, paging,
 * idempotency) is added here, so controllers only describe what is specific to an operation.
 */
@Configuration
@ConditionalOnProperty(name = "springdoc.api-docs.enabled", havingValue = "true")
public class OpenApiConfig {
    private static final String BEARER = "bearerAuth";
    private static final String PROBLEM = "Problem";

    private static final String TENANT_PREFIX = "/api/v1/apartments/{apartmentId}";
    private static final Set<String> RATE_LIMITED = Set.of(
            "/api/v1/auth/login", "/api/v1/auth/refresh", "/api/v1/auth/password-reset/request",
            "/api/v1/auth/password-reset/confirm", "/api/v1/auth/invite/accept", "/api/v1/auth/mfa/verify",
            "/api/v1/me/mfa/setup", "/api/v1/me/mfa/enable", "/api/v1/me/mfa/disable", "/api/v1/me/mfa/recovery-codes",
            "/api/v1/webhooks/payments/{provider}");

    private static final String INTRO = """
            REST API for apartment society billing, payments, expenses and statements.

            * **Authentication**: send the access token from `POST /api/v1/auth/login` as `Authorization: Bearer ...`. \
            The refresh token is an HttpOnly cookie.
            * **Tenancy**: society routes are under `/api/v1/apartments/{apartmentId}`. An unknown or foreign society or \
            object answers 404; a member without the permission gets 403. Roles are read from the database per request.
            * **Money**: decimal strings in INR, e.g. `"2500.00"`; never parse them as floating point.
            * **Errors**: RFC 9457 `application/problem+json` with a stable `code`.
            * **Paging**: `page` is zero-based; `size` defaults to 20, at most 100.""";

    private static Tag tag(String name, String description) {
        return new Tag().name(name).description(description);
    }

    @Bean
    OpenAPI apartmentOpenApi() {
        return new OpenAPI()
                .info(new Info().title("MyApartment API").version("v1").description(INTRO))
                .servers(List.of(new Server().url("/").description("This server")))
                .addSecurityItem(new SecurityRequirement().addList(BEARER))
                .components(new Components().addSecuritySchemes(BEARER, new SecurityScheme()
                        .type(SecurityScheme.Type.HTTP).scheme("bearer").bearerFormat("JWT")
                        .description("Short-lived access token from login, refresh or MFA verification")))
                .tags(List.of(
                        tag("Authentication", "Login, token refresh, logout, password reset and invitation acceptance"),
                        tag("Two-step verification", "TOTP enrolment, verification and recovery"),
                        tag("My account", "The signed-in user, their societies and preferences"),
                        tag("Platform", "Platform operator: society onboarding and provider link verification"),
                        tag("Society settings", "Society profile and configuration"),
                        tag("Flats", "Blocks and flats"),
                        tag("Members", "Memberships, invitations and flat occupancy"),
                        tag("Imports", "Bulk onboarding from CSV/XLSX"),
                        tag("Billing", "Billing rules, invoices, adjustments and dues"),
                        tag("Payments", "Manually recorded payments, confirmation, reversal and advance credit"),
                        tag("Online payments", "Provider links, payment orders, checkout and refunds"),
                        tag("Settlements", "Provider settlements"),
                        tag("Payment events", "Review and retry of provider events"),
                        tag("Webhooks", "Signed provider callbacks"),
                        tag("Receipts", "Receipts and receipt PDFs"),
                        tag("Accounts", "Cash, bank and clearing accounts and the cashbook"),
                        tag("Reconciliation", "Bank statement import and matching"),
                        tag("Vendors and categories", "Expense vendors and categories"),
                        tag("Expenses", "Expense drafting, approval, payment and correction"),
                        tag("Attachments", "Malware-scanned supporting files"),
                        tag("Water", "Tanker deliveries and water cost"),
                        tag("Statements", "Monthly statements and period locks"),
                        tag("Dashboard", "Financial summary for staff"),
                        tag("Exports", "CSV and PDF exports"),
                        tag("Notices", "Bilingual notices"),
                        tag("Notifications", "Dues reminders and the delivery log"),
                        tag("Audit", "Audit trail"),
                        tag("Mock gateway", "Simulated payment provider (development and test only)"),
                        tag("Development", "Local development helpers (dev profile only)")));
    }

    /** Stable operation ids ({@code billing_generate}) and the required permission with the roles holding it. */
    @Bean
    OperationCustomizer operationDetails() {
        return (op, handler) -> {
            String owner = handler.getBeanType().getSimpleName().replaceFirst("Controller$", "");
            op.setOperationId(Character.toLowerCase(owner.charAt(0)) + owner.substring(1) + "_" + handler.getMethod().getName());
            ApiPermission permission = handler.getMethodAnnotation(ApiPermission.class);
            if (permission != null) {
                String roles = permission.value().roles().stream().map(r -> "`" + r.name() + "`").collect(Collectors.joining(", "));
                append(op, "**Permission:** `" + permission.value().name() + "` (" + roles + ")");
            }
            return op;
        };
    }

    /** Standard errors and parameters, derived from the route so that new endpoints get them too. */
    @Bean
    OpenApiCustomizer standardResponses() {
        return api -> {
            api.getComponents().addSchemas(PROBLEM, problemSchema());
            // Only tags this deployment actually serves (mock gateway and dev mailbox are conditional).
            Set<String> used = api.getPaths().values().stream().flatMap(p -> p.readOperations().stream())
                    .flatMap(o -> o.getTags().stream()).collect(Collectors.toSet());
            api.setTags(api.getTags().stream().filter(t -> used.contains(t.getName())).toList());
            api.getPaths().forEach((path, item) -> item.readOperationsMap().forEach((method, op) -> {
                if (path.startsWith("/api/v1/platform/")) {
                    append(op, "**Requires:** platform super admin");
                }
                describeParameters(op);
                addErrors(path, method, op);
            }));
        };
    }

    private static void addErrors(String path, PathItem.HttpMethod method, Operation op) {
        boolean open = op.getSecurity() != null && op.getSecurity().isEmpty();
        boolean tenant = path.startsWith(TENANT_PREFIX);
        boolean write = method != PathItem.HttpMethod.GET;
        boolean input = op.getRequestBody() != null || (op.getParameters() != null && !op.getParameters().isEmpty());
        if (input) {
            error(op, "400", "Malformed request or failed validation (`VALIDATION_FAILED`, `MALFORMED_REQUEST`, ...)");
        }
        if (!open) {
            error(op, "401", "Missing, invalid or expired access token (`UNAUTHENTICATED`)");
        }
        if (tenant || path.startsWith("/api/v1/platform/") || path.startsWith("/api/v1/dev/")) {
            error(op, "403", tenant && write
                    ? "Permission missing (`PERMISSION_DENIED`), second factor needed, or society suspended (`TENANT_SUSPENDED`)"
                    : "Permission missing (`PERMISSION_DENIED`) or second factor needed");
        }
        if (tenant) {
            error(op, "404", "Unknown or foreign society (`TENANT_NOT_FOUND`) or object");
        } else if (path.contains("{")) {
            error(op, "404", "Object not found");
        }
        if (tenant && write) {
            error(op, "409", "Conflict with current data (`STALE_VERSION`, `DATA_CONFLICT`, ...)");
            error(op, "422", "The request is valid but breaks a business rule; see `code`");
        }
        if (RATE_LIMITED.contains(path)) {
            error(op, "429", "Too many attempts (`RATE_LIMITED`)");
        }
        error(op, "500", "Unexpected error (`INTERNAL_ERROR`)");
    }

    /** Keeps the description of a response declared on the operation itself. */
    private static void error(Operation op, String status, String description) {
        op.getResponses().putIfAbsent(status, new ApiResponse().description(description));
        op.getResponses().forEach((code, response) -> {
            if (code.startsWith("4") || code.startsWith("5")) {
                response.setContent(new Content().addMediaType("application/problem+json",
                        new MediaType().schema(new Schema<>().$ref("#/components/schemas/" + PROBLEM))));
            }
        });
    }

    private static void describeParameters(Operation op) {
        if (op.getParameters() == null) {
            return;
        }
        for (Parameter p : op.getParameters()) {
            if (p.getSchema() == null) {
                continue;
            }
            switch (p.getName()) {
                case "apartmentId" -> describe(p, "Society id");
                case "page" -> {
                    describe(p, "Zero-based page number");
                    p.getSchema().setMinimum(BigDecimal.ZERO);
                    p.getSchema().setDefault(0);
                }
                case "size" -> {
                    describe(p, "Page size");
                    p.getSchema().setMinimum(BigDecimal.ONE);
                    p.getSchema().setMaximum(BigDecimal.valueOf(Paging.MAX_SIZE));
                    p.getSchema().setDefault(Paging.DEFAULT_SIZE);
                }
                case BillingController.IDEMPOTENCY_HEADER -> {
                    // Optional in the method signature only so that its absence gets a specific error code.
                    describe(p, "Unique per logical request: a retry with the same key and body returns the first result; "
                            + "with another body, 409 `IDEMPOTENCY_KEY_REUSED`");
                    p.setRequired(true);
                    p.getSchema().setPattern("^[A-Za-z0-9_-]{8,100}$");
                }
                case AuthController.CSRF_HEADER -> {
                    describe(p, "CSRF defence for the cookie-authenticated endpoints (ADR-0004): must be `"
                            + AuthController.CSRF_VALUE + "`");
                    p.setRequired(true);
                    p.setExample(AuthController.CSRF_VALUE);
                }
                default -> { }
            }
        }
    }

    private static void describe(Parameter p, String text) {
        if (p.getDescription() == null) {
            p.setDescription(text);
        }
    }

    private static void append(Operation op, String text) {
        String d = op.getDescription();
        op.setDescription(d == null || d.isBlank() ? text : d + "\n\n" + text);
    }

    private static Schema<?> typed(String type, String format) {
        Schema<?> s = new Schema<>();
        s.setType(type);
        s.setTypes(Set.of(type));
        s.setFormat(format);
        return s;
    }

    private static Schema<?> string() {
        return typed("string", null);
    }

    private static Schema<?> object(Map<String, Schema<?>> properties) {
        Schema<?> s = typed("object", null);
        new TreeMap<>(properties).forEach(s::addProperty);
        return s;
    }

    /** What {@code ProblemFactory} produces (ADR-0002). */
    private static Schema<?> problemSchema() {
        Schema<?> errors = typed("array", null);
        errors.setDescription("Field errors; empty when the problem is not about a field");
        errors.setItems(object(Map.of("field", string(), "code", string(), "message", string())));
        Schema<?> code = string();
        code.setDescription("Stable, machine-readable error code");
        Schema<?> problem = object(Map.of("type", typed("string", "uri"), "title", string(), "status", typed("integer", null),
                "detail", string(), "instance", typed("string", "uri"), "code", code, "errors", errors, "correlationId", string()));
        problem.setDescription("RFC 9457 problem details");
        problem.setRequired(List.of("type", "title", "status", "code", "errors"));
        return problem;
    }

    /**
     * Nested DTOs are named after their owner ({@code ExpenseService.ReasonRequest} becomes
     * {@code ExpenseReasonRequest}); by simple name alone springdoc would silently merge different types.
     */
    @Bean
    ModelResolver apiModelResolver() {
        return new ModelResolver(Json31.mapper(), new OwnerPrefixedNames()).openapi31(true);
    }

    static final class OwnerPrefixedNames extends TypeNameResolver {
        @Override
        protected String nameForClass(Class<?> cls, Set<Options> options) {
            String name = super.nameForClass(cls, options);
            Class<?> owner = cls.getEnclosingClass();
            if (owner == null) {
                return name;
            }
            String prefix = owner.getSimpleName().replaceFirst("(Service|Controller|Dtos)$", "");
            return name.startsWith(prefix) ? name : prefix + name;
        }
    }

    /** Matches {@code JsonConfig}: every BigDecimal travels as a decimal string. */
    @Bean
    ModelConverter decimalsAsStringsConverter() {
        return new ModelConverter() {
            @Override
            @SuppressWarnings("rawtypes")
            public Schema resolve(AnnotatedType type, ModelConverterContext context, Iterator<ModelConverter> chain) {
                Type t = type.getType();
                Class<?> raw = t instanceof JavaType j ? j.getRawClass() : t instanceof Class<?> c ? c : null;
                if (raw == BigDecimal.class) {
                    Schema<?> s = typed("string", "decimal");
                    s.setExample("2500.00");
                    return s;
                }
                return chain.hasNext() ? chain.next().resolve(type, context, chain) : null;
            }
        };
    }
}
