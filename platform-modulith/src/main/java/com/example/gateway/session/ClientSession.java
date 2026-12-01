package com.example.gateway.session;

import com.example.gateway.BackendConnectionManager;
import com.example.gateway.ratelimit.TokenBucket;
import com.example.server.protocol.EndpointTarget;
import io.netty.channel.Channel;
import io.netty.incubator.codec.quic.QuicChannel;
import io.netty.util.AttributeKey;
import lombok.Getter;
import lombok.Setter;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

@Getter
public class ClientSession {

  public static final AttributeKey<ClientSession> KEY = AttributeKey.valueOf("CLIENT_SESSION");

  public record ZoneRoutingState(int zoneId, EndpointTarget endpoint) {}

  private final long sessionId;
  private final QuicChannel quicChannel;
  private final TokenBucket rateLimiter;

  @Setter private volatile boolean authenticated = false;
  @Setter private volatile long accountId = 0L;
  @Setter private volatile long characterId = 0L;

  @Setter private volatile int currentWorldId = 0;
  @Setter private volatile EndpointTarget worldEndpoint = null;

  @Setter private volatile Channel clientStreamChannel = null;

  private final AtomicReference<ZoneRoutingState> zoneRouting =
    new AtomicReference<>(new ZoneRoutingState(0, null));

  private final Map<BackendConnectionManager.EndpointKey, Channel> backendStreams = new ConcurrentHashMap<>();

  public ClientSession(long sessionId, QuicChannel quicChannel, long maxBurst, long tokensPerSecond) {
    this.sessionId = sessionId;
    this.quicChannel = quicChannel;
    this.rateLimiter = new TokenBucket(maxBurst, tokensPerSecond);
  }

  public int getCurrentZoneId() {
    return zoneRouting.get().zoneId();
  }

  public void setCurrentZoneId(int currentZoneId) {
    zoneRouting.updateAndGet(cur -> new ZoneRoutingState(currentZoneId, cur.endpoint()));
  }

  public EndpointTarget getZoneEndpoint() {
    return zoneRouting.get().endpoint();
  }

  public void setZoneEndpoint(EndpointTarget zoneEndpoint) {
    zoneRouting.updateAndGet(cur -> new ZoneRoutingState(cur.zoneId(), zoneEndpoint));
  }

  public ZoneRoutingState swapZone(int newZoneId, EndpointTarget newEndpoint) {
    return zoneRouting.getAndSet(new ZoneRoutingState(newZoneId, newEndpoint));
  }
}