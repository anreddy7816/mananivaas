package com.mananivaas.common.web;

import java.util.Map;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

import com.mananivaas.common.error.ApiException;

/** Bounded pagination with a per-endpoint sort whitelist (ADR-0002). */
public final class Paging {
    public static final int DEFAULT_SIZE = 20;
    public static final int MAX_SIZE = 100;

    private Paging() {
    }

    /**
     * @param sort      client value like {@code "flatCode,asc"}; may be null
     * @param whitelist client sort key to entity property
     */
    public static Pageable of(Integer page, Integer size, String sort, Map<String, String> whitelist, Sort defaultSort) {
        int p = page == null ? 0 : page;
        int s = size == null ? DEFAULT_SIZE : size;
        if (p < 0 || s < 1 || s > MAX_SIZE) {
            throw ApiException.badRequest("INVALID_PAGINATION", "page must be >= 0 and size between 1 and " + MAX_SIZE);
        }
        Sort resolved = defaultSort;
        if (sort != null && !sort.isBlank()) {
            String[] parts = sort.split(",");
            String property = whitelist.get(parts[0].trim());
            if (property == null || parts.length > 2) {
                throw ApiException.badRequest("INVALID_SORT", "Unsupported sort field");
            }
            Sort.Direction dir = parts.length == 2 && parts[1].trim().equalsIgnoreCase("desc")
                    ? Sort.Direction.DESC : Sort.Direction.ASC;
            resolved = Sort.by(dir, property);
        }
        return PageRequest.of(p, s, resolved);
    }
}
