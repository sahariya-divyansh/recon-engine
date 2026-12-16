package com.reconengine.shared.error;

/** The request breaks a business rule, e.g. a checker approving their own proposal. */
public class BusinessRuleException extends RuntimeException {

    public BusinessRuleException(String message) {
        super(message);
    }
}
