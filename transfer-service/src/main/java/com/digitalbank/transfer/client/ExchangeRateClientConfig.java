package com.digitalbank.transfer.client;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.oxm.jaxb.Jaxb2Marshaller;
import org.springframework.ws.client.core.WebServiceTemplate;
import org.springframework.ws.transport.http.HttpUrlConnectionMessageSender;

@Configuration
@EnableConfigurationProperties(ExchangeRateProperties.class)
public class ExchangeRateClientConfig {

    /** JAXB classes generated from the service's XSD (module {@code exchange-rate-contract}). */
    static final String CONTRACT_PACKAGE = "com.digitalbank.fx.contract";

    @Bean
    Jaxb2Marshaller exchangeRateMarshaller() {
        Jaxb2Marshaller marshaller = new Jaxb2Marshaller();
        marshaller.setContextPath(CONTRACT_PACKAGE);
        return marshaller;
    }

    @Bean
    WebServiceTemplate exchangeRateTemplate(Jaxb2Marshaller exchangeRateMarshaller, ExchangeRateProperties properties) {
        HttpUrlConnectionMessageSender sender = new HttpUrlConnectionMessageSender();
        // a slow rate service must not hold HTTP threads of the transfer API
        sender.setConnectionTimeout(properties.connectTimeout());
        sender.setReadTimeout(properties.readTimeout());
        WebServiceTemplate template = new WebServiceTemplate(exchangeRateMarshaller);
        template.setDefaultUri(properties.url());
        template.setMessageSender(sender);
        return template;
    }
}
