package com.reconengine.shared.domain;

/**
 * Named points where tests can inject crashes, in the spirit of FoundationDB's "buggify". The production
 * implementation does nothing; the chaos test throws at random points to prove the crash-safety of the
 * refund pipeline.
 */
@FunctionalInterface
public interface FaultInjector {

    FaultInjector NONE = point -> {};

    void at(String point);
}
