package catalyst.client.sdk.session;

import catalyst.client.sdk.ClientStepPolicy;
import catalyst.client.sdk.state.ClientState;

import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * Deterministic policy-driven step runner for headless drivers, bots, and integration tests.
 */
public final class ClientStepRunner {

    public record StepContext(int stepIndex, float dtSeconds, long nowMs, ClientState state) {
    }

    private ClientStepRunner() {
    }

    public static int run(
            ClientSession session,
            ClientStepPolicy policy,
            float callerDtSeconds,
            LongSupplier clockMs,
            Consumer<StepContext> onStep
    ) {
        ClientStepPolicy effectivePolicy = policy != null ? policy : ClientStepPolicy.singleStep();
        LongSupplier effectiveClock = clockMs != null ? clockMs : System::currentTimeMillis;
        int stepsCompleted = 0;
        ClientState state = session.getClientState();
        while (effectivePolicy.continueStepping(stepsCompleted, state)) {
            float dt = effectivePolicy.stepDeltaSeconds(stepsCompleted, callerDtSeconds);
            long nowMs = effectiveClock.getAsLong();
            session.step(dt, nowMs);
            if (onStep != null) {
                onStep.accept(new StepContext(stepsCompleted, dt, nowMs, state));
            }
            stepsCompleted++;
        }
        return stepsCompleted;
    }
}
