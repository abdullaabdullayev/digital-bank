package com.digitalbank.fx.endpoint;

import com.digitalbank.fx.contract.ConvertAmountRequest;
import com.digitalbank.fx.contract.ConvertAmountResponse;
import com.digitalbank.fx.contract.ExchangeRate;
import com.digitalbank.fx.contract.GetExchangeRateRequest;
import com.digitalbank.fx.contract.GetExchangeRateResponse;
import com.digitalbank.fx.contract.ListRatesRequest;
import com.digitalbank.fx.contract.ListRatesResponse;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.oxm.jaxb.Jaxb2Marshaller;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;
import org.springframework.ws.client.core.WebServiceTemplate;
import org.springframework.ws.soap.client.SoapFaultClientException;
import org.springframework.ws.soap.SoapFaultDetailElement;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import javax.xml.datatype.DatatypeFactory;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMResult;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.time.Clock;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The SOAP service over real HTTP, called the way transfer-service calls it (JAXB +
 * WebServiceTemplate). CBAR is replaced by a local HTTP server that serves the sample files and
 * counts requests; "today" is fixed to 9 December 2026.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers(disabledWithoutDocker = true)
class ExchangeRateEndpointIntegrationTest {

    @Container
    @ServiceConnection(name = "redis")
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379);

    private static final Map<String, AtomicInteger> CBAR_CALLS = new ConcurrentHashMap<>();
    private static final HttpServer CBAR = startCbarStub();

    @LocalServerPort
    int port;

    @Autowired
    StringRedisTemplate redis;

    private WebServiceTemplate soap;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("bank.cbar.base-url", () -> "http://localhost:" + CBAR.getAddress().getPort());
    }

    @TestConfiguration
    static class FixedClock {
        @Bean
        @Primary
        Clock testClock() {
            ZoneId baku = ZoneId.of("Asia/Baku");
            return Clock.fixed(ZonedDateTime.of(2026, 12, 9, 10, 0, 0, 0, baku).toInstant(), baku);
        }
    }

    @AfterAll
    static void stopCbar() {
        CBAR.stop(0);
    }

    @BeforeEach
    void setUp() throws Exception {
        Jaxb2Marshaller marshaller = new Jaxb2Marshaller();
        marshaller.setContextPath("com.digitalbank.fx.contract");
        marshaller.afterPropertiesSet();
        soap = new WebServiceTemplate(marshaller);
        soap.setDefaultUri("http://localhost:" + port + "/ws");
        redis.delete(redis.keys("exchange-rate-service:*"));
        CBAR_CALLS.clear();
    }

    @Test
    void wsdlAndSchemaArePublished() {
        RestClient http = RestClient.create("http://localhost:" + port);
        assertThat(http.get().uri("/ws/exchange-rates.wsdl").retrieve().body(String.class))
                .contains("ConvertAmount", "GetExchangeRate", "ListRates");
        assertThat(http.get().uri("/ws/exchange-rate-types.xsd").retrieve().body(String.class))
                .contains("ConvertAmountRequest");
    }

    @Test
    void crossRateThroughAzn() {
        GetExchangeRateRequest request = new GetExchangeRateRequest();
        request.setSourceCurrency("EUR");
        request.setTargetCurrency("USD");

        ExchangeRate rate = ((GetExchangeRateResponse) soap.marshalSendAndReceive(request)).getExchangeRate();

        assertThat(rate.getRate()).isEqualByComparingTo("1.080000"); // 1.8360 / 1.7
        assertThat(rate.getRateDate().toXMLFormat()).isEqualTo("2026-12-09");
        assertThat(rate.getProvider()).isEqualTo("CBAR");
    }

    @Test
    void convertsAndRoundsHalfEven() {
        ConvertAmountResponse response = convert("USD", "AZN", "100.00");
        assertThat(response.getTargetAmount()).isEqualByComparingTo("170.00");
        assertThat(response.getExchangeRate().getRate()).isEqualByComparingTo("1.7");

        // 0.03 AZN / 1.7 = 0.017647... -> 0.02
        assertThat(convert("AZN", "USD", "0.03").getTargetAmount()).isEqualByComparingTo("0.02");
    }

    @Test
    void ratesOfADayAreFetchedOnceAndCachedInRedis() {
        convert("USD", "AZN", "1.00");
        convert("EUR", "AZN", "1.00");
        convert("USD", "EUR", "5.00");

        assertThat(CBAR_CALLS.get("09.12.2026")).hasValue(1);
        assertThat(redis.hasKey("exchange-rate-service:v1:cbar-rates::2026-12-09")).isTrue();
    }

    @Test
    void fallsBackToTheLatestPublishedDay() throws Exception {
        GetExchangeRateRequest request = new GetExchangeRateRequest();
        request.setSourceCurrency("EUR");
        request.setTargetCurrency("AZN");
        request.setDate(DatatypeFactory.newInstance().newXMLGregorianCalendar("2026-12-07"));

        ExchangeRate rate = ((GetExchangeRateResponse) soap.marshalSendAndReceive(request)).getExchangeRate();

        assertThat(rate.getRateDate().toXMLFormat()).isEqualTo("2026-12-05");
        assertThat(rate.getRate()).isEqualByComparingTo("1.82");
    }

    @Test
    void listsAllRatesAgainstAzn() {
        ListRatesResponse response = (ListRatesResponse) soap.marshalSendAndReceive(new ListRatesRequest());

        assertThat(response.getExchangeRate()).extracting(ExchangeRate::getSourceCurrency)
                .containsExactly("EUR", "JPY", "USD");
        assertThat(response.getExchangeRate()).allMatch(r -> r.getTargetCurrency().equals("AZN"));
    }

    @Test
    void unknownCurrencyIsAClientFaultWithCode() {
        assertThatThrownBy(() -> convert("USD", "XYZ", "1.00"))
                .isInstanceOfSatisfying(SoapFaultClientException.class, fault -> {
                    assertThat(fault.getFaultCode().getLocalPart()).isEqualTo("Client");
                    assertThat(faultCode(fault)).isEqualTo("UNKNOWN_CURRENCY");
                });
    }

    @Test
    void missingRatesAreAServerFault() throws Exception {
        GetExchangeRateRequest request = new GetExchangeRateRequest();
        request.setSourceCurrency("USD");
        request.setTargetCurrency("AZN");
        request.setDate(DatatypeFactory.newInstance().newXMLGregorianCalendar("2026-11-01"));

        assertThatThrownBy(() -> soap.marshalSendAndReceive(request))
                .isInstanceOfSatisfying(SoapFaultClientException.class, fault -> {
                    assertThat(fault.getFaultCode().getLocalPart()).isEqualTo("Server");
                    assertThat(faultCode(fault)).isEqualTo("RATES_UNAVAILABLE");
                });
    }

    @Test
    void requestsThatBreakTheSchemaAreRejected() {
        assertThatThrownBy(() -> convert("usd", "AZN", "1.00"))
                .isInstanceOf(SoapFaultClientException.class)
                .hasMessageContaining("Validation error");
        assertThatThrownBy(() -> convert("USD", "AZN", "-5.00"))
                .isInstanceOf(SoapFaultClientException.class);
        assertThat(CBAR_CALLS).isEmpty();
    }

    private ConvertAmountResponse convert(String from, String to, String amount) {
        ConvertAmountRequest request = new ConvertAmountRequest();
        request.setSourceCurrency(from);
        request.setTargetCurrency(to);
        request.setAmount(new BigDecimal(amount));
        return (ConvertAmountResponse) soap.marshalSendAndReceive(request);
    }

    private static String faultCode(SoapFaultClientException fault) {
        try {
            Iterator<SoapFaultDetailElement> entries = fault.getSoapFault().getFaultDetail().getDetailEntries();
            DOMResult result = new DOMResult();
            TransformerFactory.newInstance().newTransformer().transform(entries.next().getSource(), result);
            return result.getNode().getFirstChild().getTextContent();
        } catch (Exception ex) {
            throw new AssertionError(ex);
        }
    }

    private static HttpServer startCbarStub() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/", exchange -> {
                String day = exchange.getRequestURI().getPath().replaceAll("^/|\\.xml$", "");
                CBAR_CALLS.computeIfAbsent(day, d -> new AtomicInteger()).incrementAndGet();
                try (InputStream file = ExchangeRateEndpointIntegrationTest.class
                        .getResourceAsStream("/cbar/" + day + ".xml")) {
                    if (file == null) {
                        exchange.sendResponseHeaders(404, -1);
                    } else {
                        byte[] body = file.readAllBytes();
                        exchange.getResponseHeaders().add("Content-Type", "text/xml");
                        exchange.sendResponseHeaders(200, body.length);
                        try (OutputStream out = exchange.getResponseBody()) {
                            out.write(body);
                        }
                    }
                } finally {
                    exchange.close();
                }
            });
            server.start();
            return server;
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
