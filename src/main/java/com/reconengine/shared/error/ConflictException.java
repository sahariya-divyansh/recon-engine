package com.reconengine.shared.error;

/** The request is valid but conflicts with the current state, e.g. a duplicate file or a concurrent update. */
public class ConflictException extends RuntimeException {

    public ConflictException(String message) {
        super(message);
    }
}
