package com.digitalbank.transfer.client;

import com.digitalbank.common.error.BusinessException;
import com.digitalbank.transfer.exception.TransferErrorCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.oxm.jaxb.Jaxb2Marshaller;
import org.springframework.ws.client.core.WebServiceTemplate;
import org.springframework.ws.test.client.MockWebServiceServer;
import org.springframework.xml.transform.StringSource;

import javax.xml.namespace.QName;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.ws.test.client.RequestMatchers.anything;
import static org.springframework.ws.test.client.RequestMatchers.payload;
import static org.springframework.ws.test.client.ResponseCreators.withClientOrSenderFault;
import static org.springframework.ws.test.client.ResponseCreators.withException;
import static org.springframework.ws.test.client.ResponseCreators.withPayload;
import static org.springframework.ws.test.client.ResponseCreators.withServerOrReceiverFault;

/** The SOAP client against a mocked server: request shape, response mapping and fault translation. */
class ExchangeRateClientTest {

    private static final String NS = "http://digitalbank.com/fx/v1";

    private WebServiceTemplate template;
    private MockWebServiceServer server;
    private ExchangeRateClient client;

    @BeforeEach
    void setUp() {
        ExchangeRateClientConfig config = new ExchangeRateClientConfig();
        Jaxb2Marshaller marshaller = config.exchangeRateMarshaller();
        try {
            marshaller.afterPropertiesSet();
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
        template = config.exchangeRateTemplate(marshaller,
                new ExchangeRateProperties("http://fx.test/ws", Duration.ofSeconds(1), Duration.ofSeconds(1)));
        server = MockWebServiceServer.createServer(template);
        client = new ExchangeRateClient(template);
    }

    @Test
    void sendsConvertAmountAndMapsTheResponse() {
        server.expect(payload(new StringSource("""
<fx:ConvertAmountRequest xmlns:fx="%s"><fx:sourceCurrency>USD</fx:sourceCurrency><fx:targetCurrency>AZN</fx:targetCurrency><fx:amount>100.00</fx:amount></fx:ConvertAmountRequest>""".formatted(NS))))
                .andRespond(withPayload(new StringSource("""
<fx:ConvertAmountResponse xmlns:fx="%s"><fx:sourceAmount>100.00</fx:sourceAmount><fx:targetAmount>170.00</fx:targetAmount><fx:exchangeRate><fx:sourceCurrency>USD</fx:sourceCurrency><fx:targetCurrency>AZN</fx:targetCurrency><fx:rate>1.700000</fx:rate><fx:rateDate>2026-12-09</fx:rateDate><fx:provider>CBAR</fx:provider></fx:exchangeRate></fx:ConvertAmountResponse>""".formatted(NS))));

        ExchangeRateClient.Conversion conversion = client.convert("USD", "AZN", new BigDecimal("100.00"));

        assertThat(conversion.targetAmount()).isEqualByComparingTo("170.00");
        assertThat(conversion.rate()).isEqualByComparingTo("1.7");
        assertThat(conversion.rateDate()).isEqualTo(LocalDate.of(2026, 12, 9));
        server.verify();
    }

    @Test
    void unknownCurrencyFaultBecomesUnsupportedCurrencyPair() {
        server.expect(payload(new StringSource("<fx:ConvertAmountRequest xmlns:fx=\"" + NS + "\">"
                        + "<fx:sourceCurrency>USD</fx:sourceCurrency><fx:targetCurrency>XYZ</fx:targetCurrency>"
                        + "<fx:amount>1.00</fx:amount></fx:ConvertAmountRequest>")))
                .andRespond((uri, request, factory) -> {
                    var response = (org.springframework.ws.soap.SoapMessage) factory.createWebServiceMessage();
                    var fault = response.getSoapBody().addClientOrSenderFault("CBAR publishes no rate for XYZ",
                            Locale.ENGLISH);
                    fault.addFaultDetail().addFaultDetailElement(new QName(NS, "code", "fx")).addText("UNKNOWN_CURRENCY");
                    return response;
                });

        assertThatThrownBy(() -> client.convert("USD", "XYZ", new BigDecimal("1.00")))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(TransferErrorCode.UNSUPPORTED_CURRENCY_PAIR));
    }

    @Test
    void serverFaultsAndNetworkErrorsMeanUnavailable() {
        server.expect(anything())
                .andRespond(withServerOrReceiverFault("No official rates", Locale.ENGLISH));
        server.expect(anything())
                .andRespond(withClientOrSenderFault("Validation error", Locale.ENGLISH));
        server.expect(anything())
                .andRespond(withException(new java.io.IOException("Connection refused")));

        for (int i = 0; i < 3; i++) {
            assertThatThrownBy(() -> client.convert("EUR", "AZN", BigDecimal.TEN))
                    .isInstanceOfSatisfying(BusinessException.class, ex ->
                            assertThat(ex.getErrorCode()).isEqualTo(TransferErrorCode.EXCHANGE_RATE_UNAVAILABLE));
        }
        server.verify();
    }
}
