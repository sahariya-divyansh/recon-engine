package com.reconengine.shared.security;

import java.util.function.Supplier;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * Who is acting right now: the authenticated user for HTTP requests, or a named system actor for background
 * jobs. Written into every database transaction so audit triggers can attribute each change.
 */
public final class CurrentActor {

    private static final ThreadLocal<String> SYSTEM_ACTOR = new ThreadLocal<>();

    private CurrentActor() {}

    public static String get() {
        String system = SYSTEM_ACTOR.get();
        if (system != null) {
            return system;
        }
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.isAuthenticated() ? "user:" + auth.getName() : "system:unknown";
    }

    public static <T> T runAs(String systemActor, Supplier<T> work) {
        String previous = SYSTEM_ACTOR.get();
        SYSTEM_ACTOR.set("system:" + systemActor);
        try {
            return work.get();
        } finally {
            if (previous == null) {
                SYSTEM_ACTOR.remove();
            } else {
                SYSTEM_ACTOR.set(previous);
            }
        }
    }

    public static void runAs(String systemActor, Runnable work) {
        runAs(systemActor, () -> {
            work.run();
            return null;
        });
    }
}
