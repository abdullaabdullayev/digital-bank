package com.digitalbank.account.iban;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class IbanGeneratorTest {

    private final IbanGenerator generator = new IbanGenerator("DGBK");

    @Test
    void generatesValidAzerbaijaniIban() {
        String iban = generator.generate(1_000_001);

        assertThat(iban).hasSize(IbanGenerator.LENGTH).startsWith("AZ").contains("DGBK00000000000001000001");
        assertThat(IbanGenerator.isValid(iban)).isTrue();
    }

    @Test
    void differentSequencesGiveDifferentValidIbans() {
        for (long seq = 1; seq <= 500; seq++) {
            assertThat(IbanGenerator.isValid(generator.generate(seq))).as("sequence %d", seq).isTrue();
        }
        assertThat(generator.generate(1)).isNotEqualTo(generator.generate(2));
    }

    @Test
    void acceptsPublishedExampleIban() {
        assertThat(IbanGenerator.isValid("AZ21NABZ00000000137010001944")).isTrue();
        assertThat(IbanGenerator.isValid("AZ21 NABZ 0000 0000 1370 1000 1944")).isTrue();
    }

    @Test
    void rejectsWrongCheckDigitsAndFormat() {
        assertThat(IbanGenerator.isValid("AZ22NABZ00000000137010001944")).isFalse();
        assertThat(IbanGenerator.isValid("AZ21NABZ0000000013701000194")).isFalse();
        assertThat(IbanGenerator.isValid("DE21NABZ00000000137010001944")).isFalse();
        assertThat(IbanGenerator.isValid(null)).isFalse();
    }

    @Test
    void rejectsInvalidInput() {
        assertThatThrownBy(() -> new IbanGenerator("db1")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> generator.generate(0)).isInstanceOf(IllegalArgumentException.class);
    }
}
