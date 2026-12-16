package com.reconengine.simulator.upi;

import com.reconengine.payment.application.port.UpiSwitchGateway;
import com.reconengine.payment.domain.Payment;
import com.reconengine.payment.domain.SwitchOutcome;
import com.reconengine.simulator.SimulatorProperties;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.stereotype.Component;

/**
 * Sandbox UPI switch. Answers most requests immediately; the rest time out, and their real outcome is only
 * discoverable later through a status check, just like the live system.
 */
@Component
public class SimulatedUpiSwitch implements UpiSwitchGateway {

    private final SimulatorProperties properties;
    private final Map<UUID, SwitchOutcome> finalOutcomes = new ConcurrentHashMap<>();
    private final AtomicLong rrnSequence = new AtomicLong(System.currentTimeMillis() % 10_000_000_000L);

    public SimulatedUpiSwitch(SimulatorProperties properties) {
        this.properties = properties;
    }

    @Override
    public SwitchOutcome collect(Payment payment) {
        double roll = ThreadLocalRandom.current().nextDouble();
        String rrn = nextRrn();
        if (roll < properties.switchSuccessRate()) {
            return remember(payment.id(), new SwitchOutcome.Succeeded(rrn));
        }
        if (roll < properties.switchSuccessRate() + properties.switchFailureRate()) {
            return remember(payment.id(), new SwitchOutcome.Failed(rrn, "U30: debit failed at remitter bank"));
        }
        // Timeout: the payer's bank decided, but we did not hear back.
        finalOutcomes.put(
                payment.id(),
                ThreadLocalRandom.current().nextBoolean()
                        ? new SwitchOutcome.Succeeded(rrn)
                        : new SwitchOutcome.Failed(rrn, "U69: collect request expired"));
        return new SwitchOutcome.Pending("switch timeout");
    }

    @Override
    public SwitchOutcome checkStatus(UUID paymentId) {
        return finalOutcomes.getOrDefault(paymentId, new SwitchOutcome.Pending("transaction not found at switch"));
    }

    private SwitchOutcome remember(UUID paymentId, SwitchOutcome outcome) {
        finalOutcomes.put(paymentId, outcome);
        return outcome;
    }

    private String nextRrn() {
        return "5" + String.format("%011d", rrnSequence.incrementAndGet() % 100_000_000_000L);
    }
}
