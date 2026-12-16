package com.reconengine.support;

import com.reconengine.shared.domain.FaultInjector;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.IntPredicate;

/** Test fault injector: throws at named points according to per-point rules. */
public class ToggleableFaultInjector implements FaultInjector {

    public static final class InjectedCrash extends RuntimeException {
        InjectedCrash(String point) {
            super("injected crash at " + point);
        }
    }

    private final Map<String, IntPredicate> rules = new ConcurrentHashMap<>();
    private final Map<String, Integer> hits = new ConcurrentHashMap<>();

    /** Crash at {@code point} when the predicate, given the 1-based hit count, is true. */
    public void crashWhen(String point, IntPredicate onHit) {
        rules.put(point, onHit);
    }

    public void crashRandomly(String point, double probability) {
        rules.put(point, hit -> ThreadLocalRandom.current().nextDouble() < probability);
    }

    public void reset() {
        rules.clear();
        hits.clear();
    }

    @Override
    public void at(String point) {
        IntPredicate rule = rules.get(point);
        if (rule == null) {
            return;
        }
        int hit = hits.merge(point, 1, Integer::sum);
        if (rule.test(hit)) {
            throw new InjectedCrash(point);
        }
    }
}
