package com.mananivaas.common.util;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.mananivaas.common.util.CsvSafe;

class CsvSafeTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "=HYPERLINK(\"http://evil\")|\"'=HYPERLINK(\"\"http://evil\"\")\"",
            "+1+1|\"'+1+1\"",
            "-2+3|\"'-2+3\"",
            "@SUM(A1)|\"'@SUM(A1)\"",
            "plain|plain",
            "a,b|\"a,b\"",
            "నిర్వహణ రుసుము|నిర్వహణ రుసుము"
    })
    void neutralizesFormulasAndQuotes(String input, String expected) {
        assertThat(CsvSafe.cell(input)).isEqualTo(expected);
    }
}
