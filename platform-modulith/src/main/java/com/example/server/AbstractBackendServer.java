package com.example.server;

import com.example.common.codec.ForySerializationProvider;
import com.example.common.dto.PingMessage;
import com.example.common.dto.PongMessage;
import com.example.common.handler.InboundDispatchHandler;
import com.example.common.handler.IndexedPacketRouter;
import com.example.common.protocol.MessageType;
import com.example.common.protocol.ProtocolConstants;
import com.example.server.codec.BackendForySerializationProvider;
import com.example.server.protocol.BackendEnvelopeCodec;
import com.example.server.protocol.SessionDisconnectedEvent;
import io.netty.bootstrap.Bootstrap;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandler;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.nio.NioDatagramChannel;
import io.netty.handler.codec.LengthFieldBasedFrameDecoder;
import io.netty.handler.codec.LengthFieldPrepender;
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
    group = new NioEventLoopGroup(1);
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
      .initialMaxStreamsBidirectional(4096)
      .tokenHandler(InsecureQuicTokenHandler.INSTANCE)
      .streamHandler(new ChannelInitializer<QuicStreamChannel>() {
        @Override
        protected void initChannel(QuicStreamChannel ch) {
          ch.pipeline().addLast(
            new LengthFieldBasedFrameDecoder(ProtocolConstants.MAX_FRAME_LENGTH, 0, 4, 0, 4),
            new LengthFieldPrepender(4),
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
}