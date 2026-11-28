package com.example.server.codec;

import com.example.common.codec.ForySerializationProvider;
import com.example.server.protocol.SessionDisconnectedEvent;
import com.example.server.protocol.SetSessionAuthStateControlMessage;
import com.example.server.protocol.SetSessionCharacterControlMessage;
import com.example.server.protocol.SetSessionWorldControlMessage;
import com.example.server.protocol.SetSessionZoneControlMessage;
import org.apache.fory.Fory;
import org.apache.fory.ThreadSafeFory;
import org.apache.fory.config.CompatibleMode;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

public final class BackendForySerializationProvider {

  private static final Map<Integer, Class<?>> BACKEND_ONLY_CLASSES;

  static {
    Map<Integer, Class<?>> map = new LinkedHashMap<>();
    // Gateway Control Plane (1 - 49)
    map.put(1, SetSessionAuthStateControlMessage.class);
    map.put(2, SetSessionCharacterControlMessage.class);
    map.put(3, SetSessionWorldControlMessage.class);
    map.put(4, SetSessionZoneControlMessage.class);
    // Backend-only events (50 - 99 range)
    map.put(99, SessionDisconnectedEvent.class);
    BACKEND_ONLY_CLASSES = Collections.unmodifiableMap(map);
  }

  private static final ThreadSafeFory FORY = Fory.builder()
    .withXlang(true)
    .withCompatibleMode(CompatibleMode.COMPATIBLE)
    .requireClassRegistration(true)
    .buildThreadSafeFory();

  static {
    BACKEND_ONLY_CLASSES.forEach((id, clazz) -> FORY.register(clazz, id));

    // Common DTOs and System Diagnostics (50 - 499)
    ForySerializationProvider.registerCommon(FORY);
  }

  public static Map<Integer, Class<?>> registeredBackendOnlyClasses() {
    return BACKEND_ONLY_CLASSES;
  }

  public static ThreadSafeFory get() {
    return FORY;
  }

  private BackendForySerializationProvider() {}
}