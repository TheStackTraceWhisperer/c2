package catalyst.server.core;

import catalyst.protocol.codec.ForySerializationProvider;
import catalyst.protocol.system.PingMessage;
import catalyst.protocol.system.PongMessage;
import catalyst.protocol.handler.InboundDispatchHandler;
import catalyst.protocol.handler.IndexedPacketRouter;
import catalyst.protocol.MessageType;
import catalyst.protocol.NettyFraming;
import catalyst.protocol.ProtocolConstants;
import catalyst.server.codec.BackendForySerializationProvider;
import catalyst.server.protocol.BackendEnvelopeCodec;
import catalyst.server.protocol.SessionDisconnectedEvent;
import io.netty.bootstrap.Bootstrap;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandler;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.nio.NioDatagramChannel;
import io.netty.handler.ssl.util.SelfSignedCertificate;
import io.netty.incubator.codec.quic.*;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;

import java.net.InetSocketAddress;
import java.util.concurrent.TimeUnit;

@Slf4j
public abstract class AbstractBackendServer {

  protected final String serviceName;
  protected final String bindHost;
  protected final int port;
  protected final IndexedPacketRouter router;

  private EventLoopGroup group;
  private Channel channel;

  protected AbstractBackendServer(String serviceName, String bindHost, int port) {
    this.serviceName = serviceName;
    this.bindHost = bindHost;
    this.port = port;
    this.router = new IndexedPacketRouter();
    this.router.<PingMessage>register(MessageType.PING, (ctx, ping) -> {
      if (ctx.channel().isActive()) {
        ctx.writeAndFlush(new PongMessage(ping.timestamp(), "PONG"));
      }
    });
  }

  public void start() throws Exception {
    int eventLoopThreads = resolveIntSetting(
        "app.server.event-loop-threads", "APP_SERVER_EVENT_LOOP_THREADS", 1, 1);
    int maxStreamsBidirectional = resolveIntSetting(
        "app.server.max-streams-bidirectional", "APP_SERVER_MAX_STREAMS_BIDIRECTIONAL", 4096, 64);

    group = new NioEventLoopGroup(eventLoopThreads);
    group.next().submit(this::warmupCodecs).sync();

    SelfSignedCertificate cert = new SelfSignedCertificate();
    QuicSslContext sslContext = QuicSslContextBuilder.forServer(cert.key(), null, cert.cert())
      .applicationProtocols(ProtocolConstants.ALPN_PROTOCOL)
      .build();

    ChannelHandler codec = new QuicServerCodecBuilder()
      .sslContext(sslContext)
      .maxIdleTimeout(30, TimeUnit.SECONDS)
      .initialMaxData(10000000)
      .initialMaxStreamDataBidirectionalLocal(1000000)
      .initialMaxStreamDataBidirectionalRemote(1000000)
      .initialMaxStreamsBidirectional(maxStreamsBidirectional)
      .tokenHandler(InsecureQuicTokenHandler.INSTANCE)
      .streamHandler(new ChannelInitializer<QuicStreamChannel>() {
        @Override
        protected void initChannel(QuicStreamChannel ch) {
          ch.pipeline().addLast(
            NettyFraming.newLengthFieldDecoder(),
            NettyFraming.newLengthFieldPrepender(),
            new BackendEnvelopeCodec(),
            new ServerEnvelopePayloadDecoder(),
            new ServerMessageEncoder(),
            new InboundDispatchHandler(router)
          );
        }
      })
      .build();

    Bootstrap bootstrap = new Bootstrap();
    channel = bootstrap.group(group)
      .channel(NioDatagramChannel.class)
      .handler(codec)
      .bind(new InetSocketAddress(bindHost, port))
      .sync()
      .channel();

    log.info("[{}-SERVER] listening on QUIC UDP {}:{}", serviceName, bindHost, port);
  }

  protected void warmupCodecs() {
    byte[] pingBytes = ForySerializationProvider.get().serialize(new PingMessage(0L, "warmup"));
    ForySerializationProvider.get().deserialize(pingBytes);
    byte[] pongBytes = ForySerializationProvider.get().serialize(new PongMessage(0L, "warmup"));
    ForySerializationProvider.get().deserialize(pongBytes);
    byte[] ctrlBytes = BackendForySerializationProvider.get().serialize(new SessionDisconnectedEvent(0L, 0L));
    BackendForySerializationProvider.get().deserialize(ctrlBytes);
  }

  @PreDestroy
  public void stop() {
    log.info("shutting down {} server...", serviceName);
    if (channel != null) channel.close();
    if (group != null) group.shutdownGracefully();
  }

  private static int resolveIntSetting(String sysProp, String envVar, int defaultValue, int minValue) {
    String raw = System.getProperty(sysProp);
    if (raw == null || raw.isBlank()) {
      raw = System.getenv(envVar);
    }
    if (raw == null || raw.isBlank()) {
      return defaultValue;
    }
    try {
      return Math.max(minValue, Integer.parseInt(raw.trim()));
    } catch (NumberFormatException e) {
      log.warn("Invalid integer '{}' for {}/{}; using default {}", raw, sysProp, envVar, defaultValue);
      return defaultValue;
    }
  }
}