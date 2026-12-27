package ua.obs.statement.domain.operation;

/** Counterparty as reported by the bank. Every part may be absent. */
public record Counterparty(String iban, String name, String taxId) {
    public static final Counterparty UNKNOWN = new Counterparty(null, null, null);

    public Counterparty {
        if (iban != null && !(Rules.token(iban, 34) && iban.matches("[A-Z0-9]+"))) throw new PostingRejected("INVALID_COUNTERPARTY_IBAN");
        if (name != null && !Rules.text(name, 255)) throw new PostingRejected("INVALID_COUNTERPARTY_NAME");
        if (taxId != null && !taxId.matches("[A-Za-z0-9]{1,20}")) throw new PostingRejected("INVALID_COUNTERPARTY_TAX_ID");
    }
}
