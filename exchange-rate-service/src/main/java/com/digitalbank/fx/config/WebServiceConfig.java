package com.digitalbank.fx.config;

import com.digitalbank.fx.exception.FxFaultResolver;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.ws.config.annotation.WsConfigurer;
import org.springframework.ws.server.EndpointInterceptor;
import org.springframework.ws.soap.server.endpoint.interceptor.PayloadValidatingInterceptor;

import java.time.Clock;
import java.time.ZoneId;
import java.util.List;

@Configuration
public class WebServiceConfig implements WsConfigurer {

    /** CBAR publishes rates per Baku calendar day. */
    public static final ZoneId BAKU = ZoneId.of("Asia/Baku");

    private final PayloadValidatingInterceptor validation;

    public WebServiceConfig() {
        this.validation = schemaValidation();
    }

    /**
     * Rejects requests that break the XSD (wrong currency format, negative amount, ...) with a
     * Client fault before they reach the endpoint, and checks our own responses too.
     */
    private static PayloadValidatingInterceptor schemaValidation() {
        PayloadValidatingInterceptor interceptor = new PayloadValidatingInterceptor();
        interceptor.setSchema(new ClassPathResource("wsdl/exchange-rate-types.xsd"));
        interceptor.setValidateRequest(true);
        interceptor.setValidateResponse(true);
        try {
            interceptor.afterPropertiesSet();
        } catch (Exception ex) {
            throw new IllegalStateException("Cannot load the exchange-rate schema", ex);
        }
        return interceptor;
    }

    @Override
    public void addInterceptors(List<EndpointInterceptor> interceptors) {
        interceptors.add(validation);
    }

    @Bean
    FxFaultResolver fxFaultResolver() {
        return new FxFaultResolver();
    }

    @Bean
    Clock clock() {
        return Clock.system(BAKU);
    }
}
