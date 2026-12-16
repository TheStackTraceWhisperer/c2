package catalyst.server.codec;

import catalyst.protocol.codec.ForySerializationProvider;
import catalyst.server.protocol.SessionDisconnectedEvent;
import catalyst.server.protocol.SetSessionAuthStateControlMessage;
import catalyst.server.protocol.SetSessionCharacterControlMessage;
import catalyst.server.protocol.SetSessionWorldControlMessage;
import catalyst.server.protocol.SetSessionZoneControlMessage;
import catalyst.server.protocol.ZoneTransferAbortedControlMessage;
import catalyst.server.protocol.ZoneTransferFailedControlMessage;
import catalyst.server.protocol.ZoneTransferRequestControlMessage;
import org.apache.fory.ThreadSafeFory;

import java.util.Map;

public final class BackendForySerializationProvider {

  private static final ThreadSafeFory FORY = ForySerializationProvider.createWithAdditional(Map.of(
    // Gateway Control Plane (1 - 49)
    1, SetSessionAuthStateControlMessage.class,
    2, SetSessionCharacterControlMessage.class,
    3, SetSessionWorldControlMessage.class,
    4, SetSessionZoneControlMessage.class,
    5, ZoneTransferRequestControlMessage.class,
    6, ZoneTransferAbortedControlMessage.class,
    7, ZoneTransferFailedControlMessage.class,
    // Backend-only events (50 - 99 range)
    99, SessionDisconnectedEvent.class
  ));

  public static ThreadSafeFory get() {
    return FORY;
  }

  private BackendForySerializationProvider() {}
}
