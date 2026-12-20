package tz.co.msingi.cims.common.exception;

import lombok.Getter;

/**
 * A request that is well-formed but violates a business rule (e.g. window closed,
 * fee not paid). Mapped to HTTP 422 with a stable machine-readable code.
 */
@Getter
public class BusinessRuleException extends RuntimeException {
    private final String code;
    /** b424: optional structured detail the screen shows instead of a long sentence (null for most). */
    private final Object details;

    public BusinessRuleException(String code, String message) {
        this(code, message, null);
    }

    public BusinessRuleException(String code, String message, Object details) {
        super(message);
        this.code = code;
        this.details = details;
    }
}
