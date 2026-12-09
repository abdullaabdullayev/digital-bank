package com.digitalbank.fx.exception;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.ws.soap.SoapFault;
import org.springframework.ws.soap.server.endpoint.AbstractSoapFaultDefinitionExceptionResolver;
import org.springframework.ws.soap.server.endpoint.SoapFaultDefinition;

import javax.xml.namespace.QName;
import java.util.Locale;

/**
 * Turns exceptions into SOAP faults:
 * <ul>
 *   <li>{@link FxException}: Client or Server fault with its message and a {@code <fx:code>} detail
 *       entry, so clients can react without parsing text;</li>
 *   <li>anything else: a Server fault with a generic message; internals are only logged.</li>
 * </ul>
 */
public class FxFaultResolver extends AbstractSoapFaultDefinitionExceptionResolver {

    public static final String NAMESPACE = "http://digitalbank.com/fx/v1";
    static final QName CODE = new QName(NAMESPACE, "code", "fx");
    private static final Logger log = LoggerFactory.getLogger(FxFaultResolver.class);

    public FxFaultResolver() {
        setOrder(Ordered.HIGHEST_PRECEDENCE);
    }

    @Override
    protected SoapFaultDefinition getFaultDefinition(Object endpoint, Exception ex) {
        SoapFaultDefinition definition = new SoapFaultDefinition();
        definition.setLocale(Locale.ENGLISH);
        if (ex instanceof FxException fx) {
            definition.setFaultCode(fx.isClientError() ? SoapFaultDefinition.CLIENT : SoapFaultDefinition.SERVER);
            definition.setFaultStringOrReason(fx.getMessage());
        } else {
            log.error("Unexpected error in SOAP endpoint", ex);
            definition.setFaultCode(SoapFaultDefinition.SERVER);
            definition.setFaultStringOrReason("Internal error");
        }
        return definition;
    }

    @Override
    protected void customizeFault(Object endpoint, Exception ex, SoapFault fault) {
        if (ex instanceof FxException fx) {
            fault.addFaultDetail().addFaultDetailElement(CODE).addText(fx.code().name());
        }
    }
}
