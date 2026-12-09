package com.digitalbank.fx.cbar;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CbarXmlParserTest {

    @Test
    void parsesRatesPerUnit() {
        RateTable table = CbarXmlParser.parse(resource("/cbar/09.12.2026.xml"));

        assertThat(table.date()).isEqualTo(LocalDate.of(2026, 12, 9));
        assertThat(table.aznPerUnit("USD")).contains(new BigDecimal("1.7"));
        assertThat(table.aznPerUnit("JPY")).as("quoted per 100 yen").contains(new BigDecimal("0.011302"));
        assertThat(table.aznPerUnit("AZN")).contains(BigDecimal.ONE);
        assertThat(table.aznPerUnit("XAU")).as("non-numeric nominal is skipped").isEmpty();
    }

    @Test
    void refusesExternalEntities() {
        String xxe = """
                <?xml version="1.0"?>
                <!DOCTYPE ValCurs [<!ENTITY secret SYSTEM "file:///etc/passwd">]>
                <ValCurs Date="09.12.2026"><Valute Code="USD"><Nominal>1</Nominal><Value>&secret;</Value></Valute></ValCurs>
                """;

        assertThatThrownBy(() -> CbarXmlParser.parse(stream(xxe)))
                .isInstanceOf(CbarException.class)
                .hasMessageContaining("DOCTYPE");
    }

    @Test
    void rejectsUnexpectedDocuments() {
        assertThatThrownBy(() -> CbarXmlParser.parse(stream("<html><body>maintenance</body></html>")))
                .isInstanceOf(CbarException.class);
        assertThatThrownBy(() -> CbarXmlParser.parse(stream("<ValCurs Date=\"09.12.2026\"/>")))
                .isInstanceOf(CbarException.class)
                .hasMessageContaining("no rates");
    }

    private static InputStream resource(String path) {
        return CbarXmlParserTest.class.getResourceAsStream(path);
    }

    private static InputStream stream(String xml) {
        return new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8));
    }
}
