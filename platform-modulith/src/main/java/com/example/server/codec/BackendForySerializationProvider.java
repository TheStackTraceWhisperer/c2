package com.example.server.codec;

import com.example.common.codec.ForySerializationProvider;
import com.example.server.protocol.SessionDisconnectedEvent;
import com.example.server.protocol.SetSessionAuthStateControlMessage;
import com.example.server.protocol.SetSessionCharacterControlMessage;
import com.example.server.protocol.SetSessionWorldControlMessage;
import com.example.server.protocol.SetSessionZoneControlMessage;
import com.example.server.protocol.ZoneTransferAbortedControlMessage;
import com.example.server.protocol.ZoneTransferFailedControlMessage;
import com.example.server.protocol.ZoneTransferRequestControlMessage;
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
