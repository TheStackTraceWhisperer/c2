package com.example.common.protocol;

import io.netty.handler.codec.LengthFieldBasedFrameDecoder;
import io.netty.handler.codec.LengthFieldPrepender;

/**
 * Factory methods for the shared 4-byte length-prefixed Netty framing codecs.
 */
public final class NettyFraming {

  private NettyFraming() {}

  /**
   * Creates a decoder for 4-byte length-prefixed frames bounded by {@link ProtocolConstants#MAX_FRAME_LENGTH}.
   */
  public static LengthFieldBasedFrameDecoder newLengthFieldDecoder() {
    return new LengthFieldBasedFrameDecoder(ProtocolConstants.MAX_FRAME_LENGTH, 0, 4, 0, 4);
  }

  /**
   * Creates an encoder that prepends a 4-byte big-endian frame length header.
   */
  public static LengthFieldPrepender newLengthFieldPrepender() {
    return new LengthFieldPrepender(4);
  }
}
