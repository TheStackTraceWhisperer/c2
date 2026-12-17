package catalyst.server.gateway;

import catalyst.protocol.system.GatewayErrorResponse;
import catalyst.protocol.ClientEnvelope;
import catalyst.protocol.ServiceType;
import catalyst.server.gateway.backend.BackendStreamFactory;
import catalyst.server.gateway.backend.GatewayBackendRelayHandler;
import catalyst.server.gateway.session.GatewayClientSession;
import catalyst.server.gateway.session.EndpointKey;
import catalyst.server.protocol.BackendEnvelope;
import catalyst.server.protocol.EndpointTarget;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.handler.codec.CorruptedFrameException;
import io.netty.handler.codec.TooLongFrameException;
import io.netty.incubator.codec.quic.QuicChannel;
import io.netty.incubator.codec.quic.QuicStreamChannel;
import io.netty.util.ReferenceCountUtil;
import io.netty.util.concurrent.Future;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;

@Slf4j
@RequiredArgsConstructor
public class GatewayInboundStreamHandler extends SimpleChannelInboundHandler<ClientEnvelope> {

  private static final int MAX_PENDING_ENVELOPES = 128;

  private final QuicGateway gateway;
  private final Map<EndpointKey, Queue<BackendEnvelope>> pendingQueues = new ConcurrentHashMap<>();
  private final Map<EndpointKey, Boolean> connectingFlags = new ConcurrentHashMap<>();

  @Override
  protected void channelRead0(ChannelHandlerContext ctx, ClientEnvelope msg) {
    Channel clientStream = ctx.channel();
    GatewayClientSession session = resolveSession(clientStream);
    if (session != null) {
      session.setClientStreamChannel(clientStream);
    }
    long sessionId = (session != null) ? session.getSessionId() : 0L;

    Optional<GatewayIngressValidator.IngressRejection> rejection = GatewayIngressValidator.validate(msg, session);
    if (rejection.isPresent()) {
      GatewayInboundFrameSupport.handleValidationRejection(ctx, clientStream, msg, sessionId, rejection.get());
      return;
    }

    EndpointTarget endpoint = gateway.getConnectionManager().resolveEndpoint(msg.serviceId(), session);
    if (endpoint == null) {
      log.error("[GATEWAY] No destination endpoint resolved for svc: {} on Session #{}", msg.serviceId(), sessionId);
      GatewayInboundFrameSupport.sendError(ctx, new GatewayErrorResponse(
        GatewayErrorResponse.ERROR_SERVICE_UNAVAILABLE, msg.serviceId(), msg.messageId(), "Service unavailable"
      ));
      return;
    }

    EndpointKey endpointKey = new EndpointKey(msg.serviceId(), endpoint.host(), endpoint.port());
    BackendEnvelope backendEnvelope = GatewayInboundFrameSupport.toBackendEnvelope(msg, sessionId, session);
    forwardOrEnqueue(ctx, clientStream, session, endpointKey, backendEnvelope);
  }

  private void forwardOrEnqueue(ChannelHandlerContext ctx, Channel clientStream, GatewayClientSession session,
                                EndpointKey endpointKey, BackendEnvelope backendEnvelope) {
    Channel backendStream = (session != null) ? session.getBackendStreams().get(endpointKey) : null;
    if (backendStream == null || !backendStream.isActive()) {
      enqueueAndConnect(ctx, session, endpointKey, backendEnvelope);
      return;
    }
    backendStream.writeAndFlush(backendEnvelope).addListener((ChannelFutureListener) future -> {
      if (!future.isSuccess()) {
        Throwable cause = future.cause();
        log.error("[GATEWAY] Failed to forward to backend stream for {}: {}",
          endpointKey, cause != null ? cause.getMessage() : "unknown");
      }
    });
    if (!backendStream.isWritable()) {
      clientStream.config().setAutoRead(false);
    }
  }

  private void enqueueAndConnect(ChannelHandlerContext ctx, GatewayClientSession session,
                                 EndpointKey endpointKey, BackendEnvelope envelope) {
    Queue<BackendEnvelope> queue = pendingQueues.computeIfAbsent(endpointKey, k -> new ConcurrentLinkedQueue<>());
    if (queue.size() >= MAX_PENDING_ENVELOPES) {
      log.warn("[GATEWAY] Pending queue full ({} envelopes) for {} on Session #{}",
        MAX_PENDING_ENVELOPES, endpointKey, session != null ? session.getSessionId() : 0L);
      ReferenceCountUtil.release(envelope);
      GatewayInboundFrameSupport.sendError(ctx, new GatewayErrorResponse(
        GatewayErrorResponse.ERROR_RATE_LIMITED, endpointKey.serviceId(), envelope.messageId(),
        "Pending queue limit exceeded"
      ));
      return;
    }
    queue.add(envelope);

    if (Boolean.TRUE.equals(connectingFlags.putIfAbsent(endpointKey, Boolean.TRUE))) {
      return;
    }

    gateway.getConnectionManager()
      .getConnection(endpointKey.serviceId(), endpointKey.host(), endpointKey.port(), ctx.channel().eventLoop())
      .addListener((Future<QuicChannel> connFuture) -> onConnectComplete(ctx, session, endpointKey, connFuture));
  }

  private void onConnectComplete(ChannelHandlerContext ctx, GatewayClientSession session,
                                 EndpointKey endpointKey, Future<QuicChannel> connFuture) {
    if (!connFuture.isSuccess()) {
      BackendStreamFactory.runOnEventLoop(
        ctx.channel().eventLoop(), () -> handleConnectFailure(ctx, endpointKey, connFuture.cause())
      );
      return;
    }
    BackendStreamFactory.openBidirectionalStream(
        connFuture.getNow(), ctx.channel(), session, gateway.getControlRouter())
      .addListener((Future<QuicStreamChannel> streamFuture) -> onStreamOpenComplete(ctx, session, endpointKey, streamFuture));
  }

  private void onStreamOpenComplete(ChannelHandlerContext ctx, GatewayClientSession session,
                                    EndpointKey endpointKey, Future<QuicStreamChannel> streamFuture) {
    if (streamFuture.isSuccess()) {
      QuicStreamChannel ch = streamFuture.getNow();
      BackendStreamFactory.runOnEventLoop(ctx.channel().eventLoop(), () -> handleStreamSuccess(ctx, session, endpointKey, ch));
    } else {
      BackendStreamFactory.runOnEventLoop(
        ctx.channel().eventLoop(), () -> handleStreamFailure(ctx, endpointKey, streamFuture.cause())
      );
    }
  }

  private void handleConnectFailure(ChannelHandlerContext ctx, EndpointKey endpointKey, Throwable cause) {
    log.error("[GATEWAY] Failed to get connection for {}: {}",
      endpointKey, cause != null ? cause.getMessage() : "unknown");
    connectingFlags.remove(endpointKey);
    short rejectedMsgId = drainAndRelease(endpointKey);
    GatewayInboundFrameSupport.sendServiceUnavailable(ctx, endpointKey, rejectedMsgId, "Backend service unavailable");
  }

  private void handleStreamSuccess(ChannelHandlerContext ctx, GatewayClientSession session,
                                   EndpointKey endpointKey, Channel ch) {
    if (!ctx.channel().isActive() || isStaleZoneStream(session, endpointKey)) {
      connectingFlags.remove(endpointKey);
      ch.close();
      drainAndRelease(endpointKey);
      return;
    }

    if (session != null) {
      session.getBackendStreams().put(endpointKey, ch);
      ch.closeFuture().addListener((ChannelFutureListener) f -> onBackendStreamClosed(ctx, session, endpointKey, ch));
    }
    connectingFlags.remove(endpointKey);
    log.info("[GATEWAY] Backend stream established for {}. Flushing pending frames...", endpointKey);
    flushPendingQueue(endpointKey, ch);

    if (!ch.isWritable()) {
      ctx.channel().config().setAutoRead(false);
    }
  }

  private static void onBackendStreamClosed(ChannelHandlerContext ctx, GatewayClientSession session,
                                            EndpointKey endpointKey, Channel ch) {
    session.getBackendStreams().remove(endpointKey, ch);
    if (ctx.channel().isActive() && GatewayBackendRelayHandler.allBackendStreamsWritable(session)) {
      BackendStreamFactory.runOnEventLoop(ctx.channel().eventLoop(), () -> {
        if (ctx.channel().isActive()) {
          ctx.channel().config().setAutoRead(true);
        }
      });
    }
  }

  private static boolean isStaleZoneStream(GatewayClientSession session, EndpointKey endpointKey) {
    if (session == null || endpointKey.serviceId() != ServiceType.ZONE) {
      return false;
    }
    EndpointTarget currentTarget = session.getZoneEndpoint();
    if (currentTarget == null
        || !currentTarget.host().equals(endpointKey.host())
        || currentTarget.port() != endpointKey.port()) {
      log.info("[GATEWAY] Dropping stale zone stream for {} after zone target moved to {}",
        endpointKey, currentTarget);
      return true;
    }
    return false;
  }

  private void flushPendingQueue(EndpointKey endpointKey, Channel ch) {
    Queue<BackendEnvelope> queue = pendingQueues.remove(endpointKey);
    if (queue == null) {
      return;
    }
    BackendEnvelope queuedEnvelope;
    while ((queuedEnvelope = queue.poll()) != null) {
      ch.writeAndFlush(queuedEnvelope).addListener((ChannelFutureListener) wf -> {
        if (!wf.isSuccess()) {
          Throwable cause = wf.cause();
          log.error("[GATEWAY] Failed to flush queued frame to backend {}: {}",
            endpointKey, cause != null ? cause.getMessage() : "unknown");
        }
      });
    }
  }

  private void handleStreamFailure(ChannelHandlerContext ctx, EndpointKey endpointKey, Throwable cause) {
    log.error("[GATEWAY] Failed to open stream for {}: {}",
      endpointKey, cause != null ? cause.getMessage() : "unknown");
    connectingFlags.remove(endpointKey);
    short rejectedMsgId = drainAndRelease(endpointKey);
    GatewayInboundFrameSupport.sendServiceUnavailable(ctx, endpointKey, rejectedMsgId, "Backend stream unavailable");
  }

  @Override
  public void channelWritabilityChanged(ChannelHandlerContext ctx) throws Exception {
    Channel clientStream = ctx.channel();
    GatewayClientSession session = resolveSession(clientStream);
    if (session != null) {
      boolean writable = clientStream.isWritable();
      boolean allBackendsWritable = syncBackendAutoRead(session, writable);
      if (writable && allBackendsWritable) {
        clientStream.config().setAutoRead(true);
      }
    }
    super.channelWritabilityChanged(ctx);
  }

  private static boolean syncBackendAutoRead(GatewayClientSession session, boolean writable) {
    boolean allBackendsWritable = true;
    for (Channel stream : session.getBackendStreams().values()) {
      if (!stream.isActive()) {
        continue;
      }
      BackendStreamFactory.runOnEventLoop(stream.eventLoop(), () -> {
        if (stream.isActive()) {
          stream.config().setAutoRead(writable);
        }
      });
      if (!stream.isWritable()) {
        allBackendsWritable = false;
      }
    }
    return allBackendsWritable;
  }

  private short drainAndRelease(EndpointKey endpointKey) {
    short firstMessageId = 0;
    Queue<BackendEnvelope> queue = pendingQueues.remove(endpointKey);
    if (queue != null) {
      BackendEnvelope env;
      while ((env = queue.poll()) != null) {
        if (firstMessageId == 0) {
          firstMessageId = env.messageId();
        }
        ReferenceCountUtil.release(env);
      }
    }
    return firstMessageId;
  }

  @Override
  public void channelInactive(ChannelHandlerContext ctx) throws Exception {
    pendingQueues.keySet().forEach(this::drainAndRelease);
    connectingFlags.clear();
    super.channelInactive(ctx);
  }

  @Override
  public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
    log.error("[GATEWAY] Inbound stream error: {}", cause.getMessage(), cause);

    if (cause instanceof TooLongFrameException || cause instanceof CorruptedFrameException ||
        cause instanceof IndexOutOfBoundsException || cause instanceof IllegalArgumentException) {
      Channel streamChannel = ctx.channel();
      if (streamChannel.isActive()) {
        GatewayInboundFrameSupport.sendErrorAndSever(ctx, streamChannel, new GatewayErrorResponse(
          GatewayErrorResponse.ERROR_MALFORMED_PAYLOAD, ServiceType.GATEWAY, (short) 0,
          "Malformed or oversized payload: " + cause.getMessage()
        ));
        return;
      }
      if (streamChannel.parent() != null && streamChannel.parent().isActive()) {
        log.warn("[GATEWAY-SECURITY] Terminating QuicChannel due to protocol violation from stream {}", streamChannel);
        streamChannel.parent().close();
      }
    }
    ctx.close();
  }

  private static GatewayClientSession resolveSession(Channel ch) {
    GatewayClientSession session = (ch.parent() != null) ? ch.parent().attr(GatewayClientSession.KEY).get() : null;
    return (session != null) ? session : ch.attr(GatewayClientSession.KEY).get();
  }
}
