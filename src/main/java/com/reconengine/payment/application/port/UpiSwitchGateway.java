package com.reconengine.payment.application.port;

import com.reconengine.payment.domain.Payment;
import com.reconengine.payment.domain.SwitchOutcome;
import java.util.UUID;

/** The UPI switch (NPCI via the sponsor bank). Implementations must time out and return Pending, never hang. */
public interface UpiSwitchGateway {

    SwitchOutcome collect(Payment payment);

    SwitchOutcome checkStatus(UUID paymentId);
}
