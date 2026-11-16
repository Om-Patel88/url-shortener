package com.ompatel.shortener.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashSet;
import java.util.Set;

import org.junit.jupiter.api.Test;

class CodeGeneratorTest {

    private final CodeGenerator codes = new CodeGenerator(2176451889127L);

    @Test
    void roundTrips() {
        long[] ids = {0, 1, 2, 61, 62, 12345, 999_999_999L, CodeGenerator.SPACE - 1};
        for (long id : ids) {
            assertThat(codes.decode(codes.encode(id))).isEqualTo(id);
        }
    }

    @Test
    void firstHundredThousandIdsGiveDistinctSevenCharCodes() {
        Set<String> seen = new HashSet<>();
        for (long id = 1; id <= 100_000; id++) {
            String code = codes.encode(id);
            assertThat(code).hasSize(7).matches("[0-9A-Za-z]{7}");
            seen.add(code);
        }
        assertThat(seen).hasSize(100_000);
    }

    @Test
    void consecutiveIdsDoNotLookSequential() {
        String a = codes.encode(1000);
        String b = codes.encode(1001);
        // they should differ in more than just the last character
        assertThat(a.substring(0, 5)).isNotEqualTo(b.substring(0, 5));
    }

    @Test
    void rejectsMultipliersThatAreNotCoprime() {
        assertThatThrownBy(() -> new CodeGenerator(1_000_000L)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CodeGenerator(31L * 1001)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CodeGenerator(1L)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CodeGenerator(CodeGenerator.SPACE + 1)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsIdsOutsideTheCodeSpace() {
        assertThatThrownBy(() -> codes.encode(-1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> codes.encode(CodeGenerator.SPACE)).isInstanceOf(IllegalArgumentException.class);
    }
}
