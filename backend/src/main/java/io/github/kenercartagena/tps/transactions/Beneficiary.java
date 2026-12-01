package io.github.kenercartagena.tps.transactions;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Who receives a payment, outside TPS: part of what the client asked for, so a retry that
 * names another beneficiary is a different request (its fingerprint differs).
 *
 * @param name          1 to {@value #MAX_NAME_LENGTH} characters, stripped
 * @param accountNumber the beneficiary's account at its own institution: 4 to 34
 *                      uppercase letters and digits (an IBAN fits)
 */
public record Beneficiary(String name, String accountNumber) {

    public static final int MAX_NAME_LENGTH = 100;

    /** Same rule as the request validation and the database constraint. */
    public static final String ACCOUNT_NUMBER_FORMAT = "^[A-Z0-9]{4,34}$";

    private static final Pattern ACCOUNT_NUMBER = Pattern.compile(ACCOUNT_NUMBER_FORMAT);

    public Beneficiary {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(accountNumber, "accountNumber");
        name = name.strip();
        if (name.isEmpty() || name.length() > MAX_NAME_LENGTH) {
            throw new IllegalArgumentException("A beneficiary name is 1 to 100 characters");
        }
        if (!ACCOUNT_NUMBER.matcher(accountNumber).matches()) {
            throw new IllegalArgumentException(
                    "A beneficiary account number is 4 to 34 uppercase letters and digits");
        }
    }
}
