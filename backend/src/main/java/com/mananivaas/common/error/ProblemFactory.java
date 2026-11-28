package com.mananivaas.common.error;

import java.net.URI;
import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;

import com.mananivaas.common.web.CorrelationIdFilter;

/** Builds RFC 9457 problem details with the extra members defined in ADR-0002. */
public final class ProblemFactory {
    private ProblemFactory() {
    }

    public static ProblemDetail of(HttpStatus status, String code, String detail, List<ApiException.FieldError> errors) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(status, detail);
        pd.setType(URI.create("https://myapartment.example/problems/" + code.toLowerCase().replace('_', '-')));
        pd.setTitle(status.getReasonPhrase());
        pd.setProperty("code", code);
        pd.setProperty("errors", errors == null ? List.of() : errors);
        pd.setProperty("correlationId", CorrelationIdFilter.current());
        return pd;
    }
}
