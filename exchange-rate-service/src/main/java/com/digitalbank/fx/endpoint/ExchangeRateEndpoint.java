package com.digitalbank.fx.endpoint;

import com.digitalbank.fx.contract.ConvertAmountRequest;
import com.digitalbank.fx.contract.ConvertAmountResponse;
import com.digitalbank.fx.contract.ExchangeRate;
import com.digitalbank.fx.contract.GetExchangeRateRequest;
import com.digitalbank.fx.contract.GetExchangeRateResponse;
import com.digitalbank.fx.contract.ListRatesRequest;
import com.digitalbank.fx.contract.ListRatesResponse;
import com.digitalbank.fx.exception.FxFaultResolver;
import com.digitalbank.fx.service.ExchangeRateService;
import org.springframework.ws.server.endpoint.annotation.Endpoint;
import org.springframework.ws.server.endpoint.annotation.PayloadRoot;
import org.springframework.ws.server.endpoint.annotation.RequestPayload;
import org.springframework.ws.server.endpoint.annotation.ResponsePayload;

import javax.xml.datatype.DatatypeConfigurationException;
import javax.xml.datatype.DatatypeFactory;
import javax.xml.datatype.XMLGregorianCalendar;
import java.time.LocalDate;

/**
 * SOAP operations of the WSDL ({@code /ws/exchange-rates.wsdl}). Requests and responses are
 * validated against the XSD by an interceptor, so the code here only maps between the generated
 * contract classes and the service.
 */
@Endpoint
public class ExchangeRateEndpoint {

    private static final String NS = FxFaultResolver.NAMESPACE;
    private static final DatatypeFactory DATATYPES;

    static {
        try {
            DATATYPES = DatatypeFactory.newInstance();
        } catch (DatatypeConfigurationException ex) {
            throw new ExceptionInInitializerError(ex);
        }
    }

    private final ExchangeRateService rates;

    public ExchangeRateEndpoint(ExchangeRateService rates) {
        this.rates = rates;
    }

    @PayloadRoot(namespace = NS, localPart = "GetExchangeRateRequest")
    @ResponsePayload
    public GetExchangeRateResponse getExchangeRate(@RequestPayload GetExchangeRateRequest request) {
        GetExchangeRateResponse response = new GetExchangeRateResponse();
        response.setExchangeRate(toXml(rates.rate(request.getSourceCurrency(), request.getTargetCurrency(),
                toDate(request.getDate()))));
        return response;
    }

    @PayloadRoot(namespace = NS, localPart = "ConvertAmountRequest")
    @ResponsePayload
    public ConvertAmountResponse convertAmount(@RequestPayload ConvertAmountRequest request) {
        ExchangeRateService.Conversion conversion =
                rates.convert(request.getSourceCurrency(), request.getTargetCurrency(), request.getAmount());
        ConvertAmountResponse response = new ConvertAmountResponse();
        response.setSourceAmount(conversion.sourceAmount());
        response.setTargetAmount(conversion.targetAmount());
        response.setExchangeRate(toXml(conversion.quote()));
        return response;
    }

    @PayloadRoot(namespace = NS, localPart = "ListRatesRequest")
    @ResponsePayload
    public ListRatesResponse listRates(@RequestPayload ListRatesRequest request) {
        ListRatesResponse response = new ListRatesResponse();
        rates.list(toDate(request.getDate())).forEach(q -> response.getExchangeRate().add(toXml(q)));
        return response;
    }

    private static ExchangeRate toXml(ExchangeRateService.Quote quote) {
        ExchangeRate rate = new ExchangeRate();
        rate.setSourceCurrency(quote.source());
        rate.setTargetCurrency(quote.target());
        rate.setRate(quote.rate());
        rate.setRateDate(DATATYPES.newXMLGregorianCalendar(quote.rateDate().toString()));
        rate.setProvider(ExchangeRateService.PROVIDER);
        return rate;
    }

    private static LocalDate toDate(XMLGregorianCalendar date) {
        return date == null ? null : LocalDate.of(date.getYear(), date.getMonth(), date.getDay());
    }
}
