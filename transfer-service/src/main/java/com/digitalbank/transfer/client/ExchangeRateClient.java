package com.digitalbank.transfer.client;

import com.digitalbank.common.error.BusinessException;
import com.digitalbank.fx.contract.ConvertAmountRequest;
import com.digitalbank.fx.contract.ConvertAmountResponse;
import com.digitalbank.transfer.exception.TransferErrorCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.oxm.XmlMappingException;
import org.springframework.ws.WebServiceException;
import org.springframework.ws.client.core.WebServiceTemplate;
import org.springframework.ws.soap.SoapFaultDetail;
import org.springframework.ws.soap.SoapFaultDetailElement;
import org.springframework.ws.soap.client.SoapFaultClientException;

import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMResult;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Iterator;
import java.util.Map;

/**
 * SOAP client of exchange-rate-service ({@code ConvertAmount} operation).
 * <p>
 * Faults are translated into the transfer API's own errors: an unknown currency is the caller's
 * mistake ({@code 422}); anything else (service down, timeout, no official rates) means the
 * transfer cannot be priced right now ({@code 503}) and nothing is stored.
 */
@Component
public class ExchangeRateClient {

    private static final Logger log = LoggerFactory.getLogger(ExchangeRateClient.class);

    private final WebServiceTemplate soap;

    public ExchangeRateClient(WebServiceTemplate exchangeRateTemplate) {
        this.soap = exchangeRateTemplate;
    }

    /** @param rate 1 unit of the source currency in the target currency */
    public record Conversion(BigDecimal targetAmount, BigDecimal rate, LocalDate rateDate) {
    }

    public Conversion convert(String sourceCurrency, String targetCurrency, BigDecimal amount) {
        ConvertAmountRequest request = new ConvertAmountRequest();
        request.setSourceCurrency(sourceCurrency);
        request.setTargetCurrency(targetCurrency);
        request.setAmount(amount);
        try {
            ConvertAmountResponse response = (ConvertAmountResponse) soap.marshalSendAndReceive(request);
            var rate = response.getExchangeRate();
            var date = rate.getRateDate();
            return new Conversion(response.getTargetAmount(), rate.getRate(),
                    LocalDate.of(date.getYear(), date.getMonth(), date.getDay()));
        } catch (SoapFaultClientException fault) {
            String code = faultCode(fault);
            if ("UNKNOWN_CURRENCY".equals(code)) {
                throw new BusinessException(TransferErrorCode.UNSUPPORTED_CURRENCY_PAIR,
                        "No exchange rate for " + sourceCurrency + " to " + targetCurrency,
                        Map.of("sourceCurrency", sourceCurrency, "targetCurrency", targetCurrency));
            }
            log.warn("Exchange-rate service fault {}: {}", code, fault.getFaultStringOrReason());
            throw unavailable();
        } catch (WebServiceException | XmlMappingException ex) {
            log.warn("Exchange-rate service call failed: {}", ex.getMessage());
            throw unavailable();
        }
    }

    private static BusinessException unavailable() {
        return new BusinessException(TransferErrorCode.EXCHANGE_RATE_UNAVAILABLE,
                "Exchange rates are temporarily unavailable; retry the transfer later");
    }

    /** Reads the {@code <fx:code>} detail entry of a fault, or {@code null}. */
    static String faultCode(SoapFaultClientException fault) {
        try {
            SoapFaultDetail detail = fault.getSoapFault().getFaultDetail();
            if (detail == null) {
                return null;
            }
            Iterator<SoapFaultDetailElement> entries = detail.getDetailEntries();
            while (entries.hasNext()) {
                SoapFaultDetailElement entry = entries.next();
                if ("code".equals(entry.getName().getLocalPart())) {
                    DOMResult result = new DOMResult();
                    TransformerFactory.newInstance().newTransformer().transform(entry.getSource(), result);
                    return result.getNode().getFirstChild().getTextContent().trim();
                }
            }
            return null;
        } catch (Exception ex) {
            return null;
        }
    }
}
