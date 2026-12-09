package com.digitalbank.fx.cbar;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.MathContext;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Map;

/**
 * Parses the CBAR daily rates file:
 * <pre>{@code
 * <ValCurs Date="09.12.2026" Name="...">
 *   <ValType Type="Xarici valyutalar">
 *     <Valute Code="USD"><Nominal>1</Nominal><Name>1 ABŞ dolları</Name><Value>1.7</Value></Valute>
 *     <Valute Code="JPY"><Nominal>100</Nominal>...<Value>1.1302</Value></Valute>
 * }</pre>
 * The file comes from outside the bank, so the parser is hardened against XXE: DOCTYPE
 * declarations and external entities are refused.
 */
public final class CbarXmlParser {

    static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");

    private CbarXmlParser() {
    }

    public static RateTable parse(InputStream xml) {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            Document document = factory.newDocumentBuilder().parse(xml);

            Element root = document.getDocumentElement();
            if (!"ValCurs".equals(root.getTagName())) {
                throw new CbarException("Unexpected root element " + root.getTagName());
            }
            LocalDate date = LocalDate.parse(root.getAttribute("Date"), DATE);
            Map<String, BigDecimal> rates = new HashMap<>();
            NodeList valutes = root.getElementsByTagName("Valute");
            for (int i = 0; i < valutes.getLength(); i++) {
                Element valute = (Element) valutes.item(i);
                String code = valute.getAttribute("Code").trim().toUpperCase();
                try {
                    BigDecimal nominal = new BigDecimal(text(valute, "Nominal"));
                    BigDecimal value = new BigDecimal(text(valute, "Value"));
                    if (code.matches("[A-Z]{3}") && nominal.signum() > 0 && value.signum() > 0) {
                        rates.put(code, value.divide(nominal, MathContext.DECIMAL64));
                    }
                } catch (NumberFormatException ex) {
                    // precious metals are quoted per troy ounce ("1 t.u."): not a currency, skip
                }
            }
            if (rates.isEmpty()) {
                throw new CbarException("CBAR file for " + date + " contains no rates");
            }
            return new RateTable(date, rates);
        } catch (CbarException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new CbarException("Cannot parse CBAR rates: " + ex.getMessage(), ex);
        }
    }

    private static String text(Element parent, String tag) {
        NodeList nodes = parent.getElementsByTagName(tag);
        if (nodes.getLength() == 0) {
            throw new CbarException("Missing <" + tag + "> in <Valute Code=\"" + parent.getAttribute("Code") + "\">");
        }
        return nodes.item(0).getTextContent().trim();
    }
}
