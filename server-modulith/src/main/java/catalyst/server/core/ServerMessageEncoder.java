package catalyst.server.core;

import catalyst.protocol.codec.ForySerializationProvider;
import catalyst.protocol.MessageType;
import catalyst.protocol.PacketMessage;
import catalyst.protocol.ServiceType;
import catalyst.server.codec.BackendForySerializationProvider;
import catalyst.server.protocol.BackendEnvelope;
import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;
import io.netty.handler.codec.MessageToMessageEncoder;

import java.util.List;

public class ServerMessageEncoder extends MessageToMessageEncoder<PacketMessage> {

  public ServerMessageEncoder() {
    super(PacketMessage.class);
  }

  @Override
  protected void encode(ChannelHandlerContext ctx, PacketMessage msg, List<Object> out) {
    Long sessionId = ctx.channel().attr(SessionContext.SESSION_ID).get();
    long sid = (sessionId != null) ? sessionId : 0L;

    Long characterId = ctx.channel().attr(SessionContext.CHARACTER_ID).get();
    long cid = (characterId != null) ? characterId : 0L;

    boolean internalFrame = msg.serviceId() == ServiceType.GATEWAY
      || msg.messageId() == MessageType.SESSION_DISCONNECTED;
    byte[] bytes = internalFrame
      ? BackendForySerializationProvider.get().serialize(msg)
      : ForySerializationProvider.get().serialize(msg);
    ByteBuf payloadBuf = ctx.alloc().buffer(bytes.length).writeBytes(bytes);

    out.add(new BackendEnvelope(sid, cid, msg.serviceId(), msg.messageId(), payloadBuf));
  }
}