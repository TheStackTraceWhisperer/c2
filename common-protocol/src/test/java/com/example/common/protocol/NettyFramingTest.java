package com.example.common.protocol;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.TooLongFrameException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class NettyFramingTest {

  @Test
  @DisplayName("newLengthFieldPrepender and newLengthFieldDecoder round-trip frames and return fresh instances")
  void testRoundTripAndFreshInstances() {
    var prepender1 = NettyFraming.newLengthFieldPrepender();
    var prepender2 = NettyFraming.newLengthFieldPrepender();
    var decoder1 = NettyFraming.newLengthFieldDecoder();
    var decoder2 = NettyFraming.newLengthFieldDecoder();

    assertThat(prepender1).isNotSameAs(prepender2);
    assertThat(decoder1).isNotSameAs(decoder2);

    EmbeddedChannel outbound = new EmbeddedChannel(prepender1);
    EmbeddedChannel inbound = new EmbeddedChannel(decoder1);
    try {
      ByteBuf payload = Unpooled.copiedBuffer("hello-netty", StandardCharsets.UTF_8);
      assertThat(outbound.writeOutbound(payload)).isTrue();

      int totalFramedBytes = 0;
      ByteBuf part;
      while ((part = outbound.readOutbound()) != null) {
        totalFramedBytes += part.readableBytes();
        inbound.writeInbound(part);
      }
      assertThat(totalFramedBytes).isEqualTo(4 + "hello-netty".length());

      ByteBuf decoded = inbound.readInbound();
      try {
        assertThat(decoded).isNotNull();
        assertThat(decoded.toString(StandardCharsets.UTF_8)).isEqualTo("hello-netty");
      } finally {
        if (decoded != null) {
          decoded.release();
        }
      }
    } finally {
      outbound.finishAndReleaseAll();
      inbound.finishAndReleaseAll();
    }
  }

  @Test
  @DisplayName("newLengthFieldDecoder rejects frames exceeding ProtocolConstants.MAX_FRAME_LENGTH")
  void testRejectsOversizedFrame() {
    EmbeddedChannel channel = new EmbeddedChannel(NettyFraming.newLengthFieldDecoder());
    try {
      ByteBuf oversizedHeader = Unpooled.buffer(4);
      oversizedHeader.writeInt(ProtocolConstants.MAX_FRAME_LENGTH + 1);

      assertThatThrownBy(() -> channel.writeInbound(oversizedHeader))
        .isInstanceOf(TooLongFrameException.class);
    } finally {
      channel.finishAndReleaseAll();
    }
  }
}
