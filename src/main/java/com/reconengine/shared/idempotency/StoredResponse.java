package com.reconengine.shared.idempotency;

public record StoredResponse(int status, String body, boolean replayed) {

    public static StoredResponse of(int status, String body) {
        return new StoredResponse(status, body, false);
    }
}
