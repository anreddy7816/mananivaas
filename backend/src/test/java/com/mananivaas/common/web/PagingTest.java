package com.mananivaas.common.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

import com.mananivaas.common.error.ApiException;
import com.mananivaas.common.web.Paging;

class PagingTest {
    private static final Map<String, String> WL = Map.of("flatCode", "flatCode");

    @Test
    void defaultsTo20() {
        Pageable p = Paging.of(null, null, null, WL, Sort.by("flatCode"));
        assertThat(p.getPageSize()).isEqualTo(20);
        assertThat(p.getPageNumber()).isZero();
    }

    @Test
    void rejectsOversizedPages() {
        assertThatThrownBy(() -> Paging.of(0, 101, null, WL, Sort.unsorted()))
                .isInstanceOf(ApiException.class).extracting("code").isEqualTo("INVALID_PAGINATION");
    }

    @Test
    void onlyWhitelistedSort() {
        assertThat(Paging.of(0, 10, "flatCode,desc", WL, Sort.unsorted()).getSort().getOrderFor("flatCode").isDescending()).isTrue();
        assertThatThrownBy(() -> Paging.of(0, 10, "passwordHash", WL, Sort.unsorted()))
                .isInstanceOf(ApiException.class).extracting("code").isEqualTo("INVALID_SORT");
    }
}
