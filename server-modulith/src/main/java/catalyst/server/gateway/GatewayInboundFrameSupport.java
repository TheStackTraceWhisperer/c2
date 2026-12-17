package catalyst.server.gateway;

import catalyst.protocol.codec.ForySerializationProvider;
import catalyst.protocol.system.GatewayErrorResponse;
import catalyst.protocol.ClientEnvelope;
import catalyst.protocol.MessageType;
import catalyst.protocol.ServiceType;
import catalyst.server.gateway.session.GatewayClientSession;
import catalyst.server.gateway.session.EndpointKey;
import catalyst.server.protocol.BackendEnvelope;
import io.netty.buffer.ByteBuf;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import lombok.extern.slf4j.Slf4j;

/**
 * Package-private frame construction and error/rejection emission helpers for {@link GatewayInboundStreamHandler}.
 */
@Slf4j
final class GatewayInboundFrameSupport {

  private GatewayInboundFrameSupport() {
  }

  static BackendEnvelope toBackendEnvelope(ClientEnvelope msg, long sessionId, GatewayClientSession session) {
    long characterId = (session != null) ? session.getCharacterId() : 0L;
    ByteBuf retainedPayload = (msg.payload() != null) ? msg.payload().retain() : null;
    return new BackendEnvelope(sessionId, characterId, msg.serviceId(), msg.messageId(), retainedPayload);
  }

  static void handleValidationRejection(ChannelHandlerContext ctx, Channel clientStream, ClientEnvelope msg,
                                        long sessionId, GatewayIngressValidator.IngressRejection r) {
    log.warn("[{}] {} svc: {}, msg: {} from Session #{}.{}",
      r.logTag(), r.logReason(), msg.serviceId(), msg.messageId(), sessionId,
      r.severConnection() ? " Terminating connection." : "");
    if (r.severConnection()) {
      sendErrorAndSever(ctx, clientStream, r.error());
    } else {
      sendError(ctx, r.error());
    }
  }

  static void sendServiceUnavailable(ChannelHandlerContext ctx, EndpointKey endpointKey,
                                     short rejectedMsgId, String message) {
    if (ctx.channel().isActive()) {
      sendError(ctx, new GatewayErrorResponse(
        GatewayErrorResponse.ERROR_SERVICE_UNAVAILABLE, endpointKey.serviceId(), rejectedMsgId, message
      ));
    }
  }

  static void sendError(ChannelHandlerContext ctx, GatewayErrorResponse errorResponse) {
    byte[] bytes = ForySerializationProvider.get().serialize(errorResponse);
    ByteBuf payload = ctx.alloc().buffer(bytes.length).writeBytes(bytes);
    ClientEnvelope envelope = new ClientEnvelope(ServiceType.SYSTEM, MessageType.GATEWAY_ERROR_RESPONSE, payload);
    ctx.writeAndFlush(envelope).addListener((ChannelFutureListener) f -> {
      if (!f.isSuccess()) {
        log.error("[GATEWAY] Failed to send error frame to client: {}",
          f.cause() != null ? f.cause().getMessage() : "unknown");
      }
    });
  }

  static void sendErrorAndSever(ChannelHandlerContext ctx, Channel clientStream, GatewayErrorResponse errorResponse) {
    byte[] bytes = ForySerializationProvider.get().serialize(errorResponse);
    ByteBuf payload = ctx.alloc().buffer(bytes.length).writeBytes(bytes);
    ClientEnvelope envelope = new ClientEnvelope(ServiceType.SYSTEM, MessageType.GATEWAY_ERROR_RESPONSE, payload);
    ctx.writeAndFlush(envelope).addListener((ChannelFutureListener) f -> {
      if (!f.isSuccess()) {
        log.error("[GATEWAY] Failed to send error frame before severing: {}",
          f.cause() != null ? f.cause().getMessage() : "unknown");
      }
      clientStream.close();
      if (clientStream.parent() != null && clientStream.parent().isActive()) {
        log.warn("[GATEWAY-SECURITY] Defensively closing QuicChannel for session after security violation");
        clientStream.parent().close();
      }
    });
  }
}
