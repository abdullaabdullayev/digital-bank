package com.digitalbank.account.iban;

import java.math.BigInteger;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Builds and validates Azerbaijani IBANs (ISO 13616).
 * <p>
 * Format, 28 characters: {@code AZ} + 2 check digits + 4-letter bank code + 20-character account
 * number, e.g. {@code AZ21NABZ00000000137010001944}. Check digits follow the ISO 7064 MOD 97-10
 * scheme: move the first four characters to the end, replace letters with numbers
 * (A=10 ... Z=35) and the remainder modulo 97 must be 1.
 */
public final class IbanGenerator {

    public static final int LENGTH = 28;
    private static final Pattern FORMAT = Pattern.compile("AZ\\d{2}[A-Z]{4}[A-Z0-9]{20}");
    private static final BigInteger NINETY_SEVEN = BigInteger.valueOf(97);

    private final String bankCode;

    public IbanGenerator(String bankCode) {
        if (bankCode == null || !bankCode.matches("[A-Z]{4}")) {
            throw new IllegalArgumentException("Bank code must be 4 upper-case letters");
        }
        this.bankCode = bankCode;
    }

    /** Creates the IBAN for a sequential account number. */
    public String generate(long accountSequence) {
        if (accountSequence <= 0) {
            throw new IllegalArgumentException("Account sequence must be positive");
        }
        String bban = bankCode + String.format(Locale.ROOT, "%020d", accountSequence);
        int check = 98 - mod97(bban + "AZ00");
        return "AZ" + String.format(Locale.ROOT, "%02d", check) + bban;
    }

    public static boolean isValid(String iban) {
        if (iban == null) {
            return false;
        }
        String normalized = iban.replace(" ", "").toUpperCase(Locale.ROOT);
        if (!FORMAT.matcher(normalized).matches()) {
            return false;
        }
        return mod97(normalized.substring(4) + normalized.substring(0, 4)) == 1;
    }

    private static int mod97(String value) {
        StringBuilder digits = new StringBuilder(value.length() * 2);
        for (char c : value.toCharArray()) {
            digits.append(Character.isLetter(c) ? String.valueOf(c - 'A' + 10) : c);
        }
        return new BigInteger(digits.toString()).mod(NINETY_SEVEN).intValue();
    }
}
