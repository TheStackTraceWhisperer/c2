package com.example.client;

import com.example.client.handler.*;
import com.example.common.dto.PingMessage;
import com.example.common.protocol.ClientEnvelopeCodec;
import io.netty.buffer.ByteBuf;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.util.ResourceLeakDetector;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ClientLifecycleAndCodecTest {

  @BeforeAll
  static void enableParanoid() {
    ResourceLeakDetector.setLevel(ResourceLeakDetector.Level.PARANOID);
  }

  @Test
  @DisplayName("ClientMessageEncoder + ClientEnvelopeCodec + ClientEnvelopePayloadDecoder round-trips without leaks")
  void testClientCodecPipelineZeroLeak() {
    EmbeddedChannel channel = new EmbeddedChannel(
      new ClientEnvelopeCodec(),
      new ClientEnvelopePayloadDecoder(),
      new ClientMessageEncoder()
    );
    try {
      PingMessage ping = new PingMessage(999L, "hello");
      assertTrue(channel.writeOutbound(ping));
      ByteBuf wireBuf = channel.readOutbound();
      assertNotNull(wireBuf);

      assertTrue(channel.writeInbound(wireBuf));
      PingMessage decoded = channel.readInbound();
      assertEquals(ping, decoded);
      assertEquals(0, wireBuf.refCnt());
    } finally {
      channel.finishAndReleaseAll();
    }
  }

}
