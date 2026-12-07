package com.marianciuc.nexifly.billing.ksef.fa3;

import java.util.List;

/** An FA(3) document the bundled XSD rejects; {@code violations} are the validator's messages, in document order. */
public class Fa3ValidationException extends RuntimeException {

    private final transient List<String> violations;

    public Fa3ValidationException(List<String> violations) {
        super("FA(3) document is not valid against the XSD: " + String.join("; ", violations));
        this.violations = List.copyOf(violations);
    }

    public List<String> violations() {
        return violations;
    }
}
