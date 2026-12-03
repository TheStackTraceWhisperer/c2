package com.example.gateway;

import com.example.common.dto.GatewayErrorResponse;
import com.example.common.protocol.ClientEnvelope;
import com.example.common.protocol.MessageType;
import com.example.common.protocol.ServiceType;
import com.example.gateway.session.ClientSession;

import java.util.Objects;
import java.util.Optional;

/**
 * Pure ingress validation policy for inbound client envelopes at the gateway edge.
 */
public final class GatewayIngressValidator {

  private static final short RESERVED_MESSAGE_ID_LIMIT = 50;

  /**
   * Rejection descriptor emitted when an inbound packet violates gateway security or rate limits.
   */
  public record IngressRejection(
    GatewayErrorResponse error,
    String logTag,
    String logReason,
    boolean severConnection
  ) {}

  private GatewayIngressValidator() {}

  /**
   * Validates rate limits, reserved/spoofed message bounds, authentication, and character-selection state.
   */
  public static Optional<IngressRejection> validate(ClientEnvelope msg, ClientSession session) {
    Objects.requireNonNull(msg, "msg must not be null");

    if (session != null && !session.getRateLimiter().tryConsume()) {
      return Optional.of(new IngressRejection(
        new GatewayErrorResponse(
          GatewayErrorResponse.ERROR_RATE_LIMITED,
          msg.serviceId(),
          msg.messageId(),
          "Rate limit exceeded"
        ),
        "GATEWAY-RATELIMIT",
        "Dropped packet (Rate limit exceeded)",
        true
      ));
    }

    if (isSpoofedOrReserved(msg)) {
      return Optional.of(new IngressRejection(
        new GatewayErrorResponse(
          GatewayErrorResponse.ERROR_MALFORMED_PAYLOAD,
          msg.serviceId(),
          msg.messageId(),
          "Forbidden internal or reserved message type"
        ),
        "GATEWAY-SECURITY",
        "Blocked spoofed/internal packet",
        true
      ));
    }

    if (requiresAuthentication(msg.serviceId()) && (session == null || !session.isAuthenticated())) {
      return Optional.of(new IngressRejection(
        new GatewayErrorResponse(
          GatewayErrorResponse.ERROR_UNAUTHENTICATED,
          msg.serviceId(),
          msg.messageId(),
          "Unauthenticated request"
        ),
        "GATEWAY-SECURITY",
        "Blocked unauthenticated access",
        true
      ));
    }

    if (requiresCharacterSelection(msg.serviceId()) && (session == null || session.getCharacterId() == 0L)) {
      return Optional.of(new IngressRejection(
        new GatewayErrorResponse(
          GatewayErrorResponse.ERROR_INVALID_SESSION_STATE,
          msg.serviceId(),
          msg.messageId(),
          "Character not selected"
        ),
        "GATEWAY-SECURITY",
        "Blocked out-of-state packet",
        true
      ));
    }

    return Optional.empty();
  }

  private static boolean isSpoofedOrReserved(ClientEnvelope msg) {
    return msg.serviceId() == ServiceType.GATEWAY
      || msg.messageId() < RESERVED_MESSAGE_ID_LIMIT
      || msg.messageId() == MessageType.SESSION_DISCONNECTED;
  }

  private static boolean requiresAuthentication(short serviceId) {
    return serviceId == ServiceType.LOBBY
      || serviceId == ServiceType.WORLD
      || serviceId == ServiceType.ZONE;
  }

  private static boolean requiresCharacterSelection(short serviceId) {
    return serviceId == ServiceType.WORLD || serviceId == ServiceType.ZONE;
  }
}
