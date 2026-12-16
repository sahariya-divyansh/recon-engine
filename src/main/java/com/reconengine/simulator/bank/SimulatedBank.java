package com.reconengine.simulator.bank;

import com.reconengine.refund.application.port.RefundGateway;
import com.reconengine.refund.domain.BankResult;
import com.reconengine.refund.domain.Refund;
import com.reconengine.simulator.SimulatorProperties;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.stereotype.Component;

/**
 * Sandbox bank refund API with realistic failure modes: transient rejections, timeouts before execution,
 * and the nasty one, timeouts after execution. It counts executions per refund reference, which is what
 * the chaos test checks to prove that no refund is ever paid twice.
 */
@Component
public class SimulatedBank implements RefundGateway {

    private final Map<String, String> executed = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> executionCounts = new ConcurrentHashMap<>();
    private final AtomicInteger sequence = new AtomicInteger();
    private volatile SimulatorProperties properties;

    public SimulatedBank(SimulatorProperties properties) {
        this.properties = properties;
    }

    /** Lets tests change failure rates at runtime. */
    public void reconfigure(SimulatorProperties properties) {
        this.properties = properties;
    }

    @Override
    public BankResult submit(Refund refund) {
        SimulatorProperties p = properties;
        String existing = executed.get(refund.refundRef());
        if (existing != null && p.bankDeduplicatesRefunds()) {
            return new BankResult.Executed(existing);
        }
        double roll = ThreadLocalRandom.current().nextDouble();
        if (roll < p.refundRejectRate()) {
            return new BankResult.Rejected("U16: risk threshold exceeded, retry later", true);
        }
        roll -= p.refundRejectRate();
        if (roll < p.refundTimeoutBeforeExecutionRate()) {
            return new BankResult.Unknown("read timeout");
        }
        roll -= p.refundTimeoutBeforeExecutionRate();
        String bankRefundId = execute(refund.refundRef());
        if (roll < p.refundTimeoutAfterExecutionRate()) {
            return new BankResult.Unknown("read timeout");
        }
        return new BankResult.Executed(bankRefundId);
    }

    @Override
    public BankResult status(String refundRef) {
        String bankRefundId = executed.get(refundRef);
        return bankRefundId == null ? new BankResult.NotFound() : new BankResult.Executed(bankRefundId);
    }

    public int executionsOf(String refundRef) {
        AtomicInteger count = executionCounts.get(refundRef);
        return count == null ? 0 : count.get();
    }

    public Map<String, AtomicInteger> executionCounts() {
        return Map.copyOf(executionCounts);
    }

    public void reset() {
        executed.clear();
        executionCounts.clear();
    }

    private String execute(String refundRef) {
        executionCounts.computeIfAbsent(refundRef, ref -> new AtomicInteger()).incrementAndGet();
        String bankRefundId = "BRF" + sequence.incrementAndGet();
        executed.put(refundRef, bankRefundId);
        return bankRefundId;
    }
}
