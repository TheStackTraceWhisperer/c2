package catalyst.client.sdk;

import catalyst.client.sdk.state.ClientConnectionState;
import catalyst.client.sdk.state.ClientState;

import java.util.function.BooleanSupplier;

/**
 * Policy controlling headless/driver stepping cadence for {@code ClientSession},
 * paralleling {@code ApplicationLoopPolicy} in {@code client-engine}.
 */
public interface ClientStepPolicy {

    boolean continueStepping(int stepsCompleted, ClientState state);

    default float stepDeltaSeconds(int stepIndex, float callerDeltaSeconds) {
        return callerDeltaSeconds;
    }

    /** Executes exactly one step per invocation regardless of connection state. */
    static ClientStepPolicy singleStep() {
        return (stepsCompleted, state) -> stepsCompleted == 0;
    }

    /** Executes up to {@code maxSteps} deterministic steps with fixed {@code fixedDtSeconds}. */
    static ClientStepPolicy fixedSteps(int maxSteps, float fixedDtSeconds) {
        int clampedMax = Math.max(0, maxSteps);
        float safeDt = Float.isFinite(fixedDtSeconds) && fixedDtSeconds > 0.0f ? fixedDtSeconds : 0.0f;
        return new ClientStepPolicy() {
            @Override
            public boolean continueStepping(int stepsCompleted, ClientState state) {
                return stepsCompleted < clampedMax;
            }

            @Override
            public float stepDeltaSeconds(int stepIndex, float callerDeltaSeconds) {
                return safeDt;
            }
        };
    }

    /** Continues stepping while connected and {@code keepRunning} evaluates true. */
    static ClientStepPolicy whileConnected(BooleanSupplier keepRunning, float fixedDtSeconds) {
        float safeDt = Float.isFinite(fixedDtSeconds) && fixedDtSeconds > 0.0f ? fixedDtSeconds : 0.0f;
        return new ClientStepPolicy() {
            @Override
            public boolean continueStepping(int stepsCompleted, ClientState state) {
                boolean connected = state != null && state.getConnectionState() != ClientConnectionState.DISCONNECTED;
                boolean externalContinue = keepRunning == null || keepRunning.getAsBoolean();
                return connected && externalContinue;
            }

            @Override
            public float stepDeltaSeconds(int stepIndex, float callerDeltaSeconds) {
                return safeDt;
            }
        };
    }
}
