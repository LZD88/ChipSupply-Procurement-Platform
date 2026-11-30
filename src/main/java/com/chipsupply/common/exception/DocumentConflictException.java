package com.chipsupply.common.exception;

/** A business conflict with a stable machine-readable reason. */
public class DocumentConflictException extends BusinessException {
    private final String reason;
    public DocumentConflictException(String reason, String message) {
        super(message);
        this.reason = reason;
    }
    public String getReason() { return reason; }
}
